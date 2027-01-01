package io.github.jlyon9.dekphone

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.time.Instant
import java.time.ZoneId

/** Counts how long each app was on screen today. */
class Usage(private val context: Context) {
    /** Only a person can turn this on, in Android Settings. */
    val hasAccess: Boolean
        get() = context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        ) == AppOpsManager.MODE_ALLOWED

    fun today(now: Long): Map<String, Long> {
        val midnight = midnight(now, 0)
        // Starts early to catch an app that was already open at midnight.
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(midnight - LOOK_BACK_MS, now)
        return timeOnScreen(read(events), midnight, now)
    }

    private fun read(events: UsageEvents?) = buildList {
        while (events != null && events.hasNextEvent()) {
            val event = Event().also(events::getNextEvent)
            add(Screen(event.packageName.orEmpty(), event.className.orEmpty(), event.eventType, event.timeStamp))
        }
    }

    data class Screen(val pkg: String, val name: String, val type: Int, val at: Long)

    companion object {
        private const val LOOK_BACK_MS = 6 * 60 * 60 * 1000L

        fun untilMidnight(now: Long): Long = midnight(now, 1) - now

        private fun midnight(now: Long, daysLater: Long): Long {
            val zone = ZoneId.systemDefault()
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return day.plusDays(daysLater).atStartOfDay(zone).toInstant().toEpochMilli()
        }

        /** Adds up the time each app had a screen open between [from] and [to]. */
        fun timeOnScreen(events: List<Screen>, from: Long, to: Long): Map<String, Long> {
            val total = mutableMapOf<String, Long>()
            val open = mutableMapOf<String, MutableSet<String>>()
            val since = mutableMapOf<String, Long>()
            var last = from

            fun close(pkg: String, at: Long) {
                open.remove(pkg)
                val start = maxOf(since.remove(pkg) ?: return, from)
                if (at > start) total.merge(pkg, at - start, Long::plus)
            }

            for (event in events) {
                when (event.type) {
                    Event.ACTIVITY_RESUMED -> {
                        open.getOrPut(event.pkg) { mutableSetOf() } += event.name
                        since.putIfAbsent(event.pkg, event.at)
                    }
                    Event.ACTIVITY_PAUSED -> {
                        val names = open[event.pkg]
                        if (names != null && names.remove(event.name) && names.isEmpty()) close(event.pkg, event.at)
                    }
                    Event.SCREEN_NON_INTERACTIVE, Event.DEVICE_SHUTDOWN -> open.keys.toList().forEach { close(it, event.at) }
                    // The phone lost power, so the last event is the best guess.
                    Event.DEVICE_STARTUP -> open.keys.toList().forEach { close(it, last) }
                }
                last = event.at
            }
            open.keys.toList().forEach { close(it, to) }
            return total
        }
    }
}
