package io.github.jlyon9.dekphone

import android.content.Context
import android.provider.Settings

/** Uses the time since boot, so changing the clock can't extend a pause and a restart ends it. */
data class Pause(val endsAt: Long, val boot: Int) {
    fun remaining(now: Long, currentBoot: Int): Long =
        if (boot == currentBoot) (endsAt - now).coerceIn(0, MAX_MS) else 0

    companion object {
        const val MAX_MS = 10 * 60 * 1000L
    }
}

fun bootCount(context: Context): Int =
    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
