package io.github.jlyon9.dekphone

import java.io.File
import android.app.usage.UsageEvents.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RulesTest {
    private val minute = 60_000L

    @Test fun shippedPresetIsValid() {
        val preset = Preset.parse(File("src/main/assets/essentials.txt").readText())
        assertEquals(Preset.KINDS, preset.kinds)
        assertTrue("com.android.vending" in preset.hide)
        assertTrue(preset.rules.containsAll(Preset.PAUSABLE))
        assertTrue("usb-debugging" in preset.rules)
    }

    @Test fun presetReadsPackagesAndIgnoresComments() {
        val preset = Preset.parse("# note\n allow  org.example.maps # why\n\nblock safe-mode")
        assertEquals(setOf("org.example.maps"), preset.packages)
        assertEquals(setOf("safe-mode"), preset.rules)
    }

    @Test fun presetRejectsMistakes() {
        for (bad in listOf("allow mesages", "block factory-reset", "hide", "allow a.b c.d", "hide camera")) {
            assertThrows(bad, IllegalArgumentException::class.java) { Preset.parse(bad) }
        }
    }

    @Test fun pauseEndsAfterTenMinutes() {
        val pause = Pause(endsAt = 1000 + Pause.MAX_MS, boot = 3)
        assertEquals(10 * minute, pause.remaining(1000, 3))
        assertEquals(1, pause.remaining(999 + Pause.MAX_MS, 3))
        assertEquals(0, pause.remaining(1000 + Pause.MAX_MS, 3))
    }

    @Test fun restartEndsPause() = assertEquals(0, Pause(Pause.MAX_MS, boot = 3).remaining(5, 4))

    @Test fun pauseNeverExceedsTenMinutes() =
        assertEquals(Pause.MAX_MS, Pause(99 * minute, boot = 1).remaining(0, 1))

    @Test fun waitsGrowAndStopAtFifteenMinutes() {
        assertEquals(
            listOf(0L, 0, 0, 0, 0, 30_000, minute, 2 * minute, 4 * minute, 8 * minute, 15 * minute, 15 * minute),
            (0..11).map(Lockout::delay),
        )
        assertEquals(15 * minute, Lockout.delay(1000))
    }

    @Test fun restartDoesNotShortenTheWait() {
        assertEquals(20_000, Lockout.remaining(5, failedAt = 100_000, failedBoot = 1, now = 110_000, boot = 1))
        assertEquals(25_000, Lockout.remaining(5, failedAt = 100_000, failedBoot = 1, now = 5_000, boot = 2))
    }

    @Test fun pinHash() {
        val stored = PinHash.create("123456")
        assertFalse("123456" in stored)
        assertTrue(PinHash.matches("123456", stored))
        assertFalse(PinHash.matches("123457", stored))
        assertFalse(stored == PinHash.create("123456"))
    }

    @Test fun pinFormat() {
        listOf("1234", "123456", "12345678").forEach { assertTrue(it, PinStore.isValid(it)) }
        listOf("", "123", "123a", "123456789").forEach { assertFalse(it, PinStore.isValid(it)) }
    }

    @Test fun newerVersions() {
        assertTrue(Updater.isNewer("0.1.3", "0.1.2"))
        assertTrue(Updater.isNewer("0.1.10", "0.1.9"))
        assertTrue(Updater.isNewer("1.0", "0.9.9"))
        assertFalse(Updater.isNewer("0.1.2", "0.1.2"))
        assertFalse(Updater.isNewer("0.1.0", "0.1.2"))
        assertFalse(Updater.isNewer("0.2", "0.2.0"))
    }

    @Test fun readsVersionFromGitHubAddress() {
        assertEquals("0.1.0", Updater.versionFrom("https://github.com/jlyon9/dekphone/releases/tag/v0.1.0"))
        for (bad in listOf(null, "", "https://github.com/login", "https://github.com/jlyon9/dekphone/releases/tag/v0.1-x")) {
            assertThrows(java.io.IOException::class.java) { Updater.versionFrom(bad) }
        }
    }

    @Test fun countsTimeOnScreen() {
        fun on(pkg: String, at: Long, name: String = "A") = Usage.Screen(pkg, name, Event.ACTIVITY_RESUMED, at)
        fun off(pkg: String, at: Long, name: String = "A") = Usage.Screen(pkg, name, Event.ACTIVITY_PAUSED, at)
        fun count(vararg events: Usage.Screen) = Usage.timeOnScreen(events.toList(), 100, 1000)

        assertEquals(mapOf("x" to 50L), count(on("x", 200), off("x", 250)))
        assertEquals("Open at midnight", mapOf("x" to 50L), count(on("x", 20), off("x", 150)))
        assertEquals("Only yesterday", emptyMap<String, Long>(), count(on("x", 20), off("x", 90)))
        assertEquals("Still open", mapOf("x" to 300L), count(on("x", 700)))
        assertEquals("Two screens in one app", mapOf("x" to 100L), count(on("x", 200), off("x", 250), on("x", 250, "B"), off("x", 300, "B")))
        assertEquals("Screen off", mapOf("x" to 50L), count(on("x", 200), Usage.Screen("android", "", Event.SCREEN_NON_INTERACTIVE, 250)))
        assertEquals(
            "Battery removed", mapOf("x" to 50L),
            count(on("x", 200), on("y", 250), off("y", 250), Usage.Screen("android", "", Event.DEVICE_STARTUP, 900)),
        )
    }

    @Test fun quietHoursRunOvernight() {
        fun at(hour: Int, minute: Int) =
            LocalDate.of(2026, 1, 15).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val night = QuietHours(true, 21 * 60, 6 * 60)
        assertFalse(night.isNow(at(20, 59)))
        assertTrue(night.isNow(at(21, 0)))
        assertTrue(night.isNow(at(0, 0)))
        assertTrue(night.isNow(at(5, 59)))
        assertFalse(night.isNow(at(6, 0)))
        assertFalse(night.copy(on = false).isNow(at(23, 0)))
        assertEquals(60 * 60_000L, night.untilChange(at(20, 0)))
        assertEquals(7 * 60 * 60_000L, night.untilChange(at(23, 0)))
        assertEquals(15 * 60 * 60_000L, night.untilChange(at(6, 0)))

        val school = QuietHours(true, 8 * 60, 15 * 60)
        assertTrue(school.isNow(at(8, 0)))
        assertFalse(school.isNow(at(15, 0)))
        assertFalse("Same start and end", QuietHours(true, 480, 480).isNow(at(8, 0)))
    }
}
