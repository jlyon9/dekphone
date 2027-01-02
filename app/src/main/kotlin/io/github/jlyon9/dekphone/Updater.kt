package io.github.jlyon9.dekphone

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class Update(val version: String, val development: Boolean)

/** Checks GitHub for a newer version of Dek and installs it. Call it from a background thread. */
class Updater(private val context: Context, private val policy: Policy) {
    val currentVersion: String
        get() = context.packageManager.getPackageInfo(context.packageName, 0).versionName!!

    /** Null if this is the latest version. */
    fun newerVersion(): Update? =
        (if (policy.developmentVersions) latestOfAll() else latestStable()).takeIf { isNewer(it.version, currentVersion) }

    /** Never returns. Android closes Dek if the install succeeds, and a failure throws. */
    fun install(update: Update): Nothing {
        val apk = File(context.cacheDir, "dek.apk")
        try {
            download("$REPO/releases/download/v${update.version}/dek.apk", apk)
            policy.allowUpdate()
            throw IOException(installAndWait(apk))
        } finally {
            policy.enforce()
            apk.delete()
        }
    }

    /** Reads the version from the redirect. GitHub leaves out pre-releases. */
    private fun latestStable(): Update {
        val connection = open("$REPO/releases/latest").apply { instanceFollowRedirects = false }
        try {
            // getHeaderField hides connection errors, but responseCode throws them.
            val code = connection.responseCode
            if (code !in 300..399) throw IOException("HTTP $code")
            return Update(versionFrom(connection.getHeaderField("Location")), development = false)
        } finally {
            connection.disconnect()
        }
    }

    /** Includes pre-releases, which are the development versions. */
    private fun latestOfAll(): Update {
        val connection = open(RELEASES)
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return newest(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun download(url: String, to: File) {
        val connection = open(url)
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { input -> to.outputStream().use(input::copyTo) }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
    }

    /** Android only accepts an APK with the same app ID and signing key. */
    private fun installAndWait(apk: File): String {
        UpdateResultReceiver.results.clear()
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("dek.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            session.commit(resultIntent().intentSender)
        }
        return UpdateResultReceiver.results.poll(INSTALL_WAIT_SECONDS, TimeUnit.SECONDS) ?: "No answer from Android"
    }

    /** Android adds the result to this intent, so it must be mutable. */
    private fun resultIntent(): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context, 0, Intent(context, UpdateResultReceiver::class.java),
            mutable or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        private const val REPO = "https://github.com/jlyon9/dekphone"
        private const val RELEASES = "https://api.github.com/repos/jlyon9/dekphone/releases"
        private const val TIMEOUT_MS = 15_000
        private const val INSTALL_WAIT_SECONDS = 60L

        fun versionFrom(address: String?): String =
            Regex(".*/releases/tag/v(\\d+(\\.\\d+)*)").matchEntire(address.orEmpty())?.groupValues?.get(1)
                ?: throw IOException("Unexpected answer from GitHub: $address")

        /** The highest version in GitHub's list of releases. */
        fun newest(json: String): Update {
            val releases = JSONArray(json)
            return (0 until releases.length()).map(releases::getJSONObject)
                .mapNotNull { release ->
                    Regex("v(\\d+(\\.\\d+)*)").matchEntire(release.getString("tag_name"))
                        ?.let { Update(it.groupValues[1], release.getBoolean("prerelease")) }
                }
                .maxWithOrNull { a, b -> if (isNewer(a.version, b.version)) 1 else if (isNewer(b.version, a.version)) -1 else 0 }
                ?: throw IOException("No releases on GitHub")
        }

        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.split(".").map(String::toInt)
            val b = current.split(".").map(String::toInt)
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }
    }
}

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        results.add("Status $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
    }

    companion object {
        val results = LinkedBlockingQueue<String>()
    }
}
