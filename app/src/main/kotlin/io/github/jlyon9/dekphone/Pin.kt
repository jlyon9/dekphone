package io.github.jlyon9.dekphone

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Four free guesses, then a 30 second wait that doubles up to 15 minutes. */
object Lockout {
    fun delay(failures: Int): Long =
        if (failures < 5) 0 else (30_000L shl (failures - 5).coerceAtMost(5)).coerceAtMost(15 * 60_000L)

    /** A restart starts the full wait again. */
    fun remaining(failures: Int, failedAt: Long, failedBoot: Int, now: Long, boot: Int): Long {
        val start = if (boot == failedBoot) failedAt else 0
        return (delay(failures) - (now - start)).coerceAtLeast(0)
    }
}

object PinHash {
    private const val ITERATIONS = 150_000

    fun create(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val b64 = Base64.getEncoder()
        return "$ITERATIONS:${b64.encodeToString(salt)}:${b64.encodeToString(derive(pin, salt, ITERATIONS))}"
    }

    fun matches(pin: String, stored: String): Boolean {
        val (iterations, salt, hash) = stored.split(":")
        val b64 = Base64.getDecoder()
        return MessageDigest.isEqual(b64.decode(hash), derive(pin, b64.decode(salt), iterations.toInt()))
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, iterations, 256)).encoded
}

@SuppressLint("ApplySharedPref") // A wrong guess must be on disk before the next one.
class PinStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("pin", Context.MODE_PRIVATE)

    val isSet: Boolean get() = prefs.contains("hash")

    fun waitMs(): Long = Lockout.remaining(
        prefs.getInt("failures", 0), prefs.getLong("failedAt", 0), prefs.getInt("failedBoot", 0),
        SystemClock.elapsedRealtime(), bootCount(context),
    )

    fun set(pin: String) {
        require(isValid(pin))
        check(prefs.edit().clear().putString("hash", PinHash.create(pin)).commit())
    }

    fun check(pin: String): Boolean {
        val stored = prefs.getString("hash", null) ?: return false
        if (waitMs() > 0) return false
        // Counted before the check, so closing the app halfway doesn't give a free guess.
        check(
            prefs.edit()
                .putInt("failures", prefs.getInt("failures", 0) + 1)
                .putLong("failedAt", SystemClock.elapsedRealtime())
                .putInt("failedBoot", bootCount(context))
                .commit()
        )
        if (!PinHash.matches(pin, stored)) return false
        prefs.edit().remove("failures").remove("failedAt").remove("failedBoot").commit()
        return true
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    companion object {
        fun isValid(pin: String) = pin.length in 4..8 && pin.all { it in '0'..'9' }
    }
}
