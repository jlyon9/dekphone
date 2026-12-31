package io.github.jlyon9.dekphone

/**
 * A pause, measured with the time since boot. Changing the phone's clock can't extend it,
 * and a restart ends it.
 */
data class Pause(val endsAt: Long, val boot: Int) {
    fun remaining(now: Long, currentBoot: Int): Long =
        if (boot == currentBoot) (endsAt - now).coerceIn(0, MAX_MS) else 0

    companion object {
        const val MAX_MS = 10 * 60 * 1000L
    }
}
