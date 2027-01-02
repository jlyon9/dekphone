package io.github.jlyon9.dekphone

import java.time.Instant
import java.time.ZoneId

/** A daily window when most apps are closed. [start] and [end] are minutes after midnight. */
data class QuietHours(val on: Boolean, val start: Int, val end: Int) {
    fun isNow(now: Long): Boolean {
        val time = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val minute = time.hour * 60 + time.minute
        return on && if (start <= end) minute in start until end else minute >= start || minute < end
    }

    fun untilChange(now: Long): Long = minOf(next(start, now), next(end, now)) - now

    private fun next(minute: Int, now: Long): Long {
        val time = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        return (0L..1L).map { days ->
            time.toLocalDate().plusDays(days).atTime(minute / 60, minute % 60).atZone(time.zone).toInstant().toEpochMilli()
        }.first { it > now }
    }

    companion object {
        const val START = 21 * 60
        const val END = 6 * 60
    }
}
