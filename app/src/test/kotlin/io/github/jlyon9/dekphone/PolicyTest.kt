package io.github.jlyon9.dekphone

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.IntentFilter
import android.os.SystemClock
import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class PolicyTest {
    @Test @Config(sdk = [29, 35]) fun hidesAppsThatAreNotAllowed() {
        val phone = FakePhone()
        assertEquals(emptyList<String>(), phone.policy.start(PIN))
        assertTrue(phone.isHidden(GAME))
        assertFalse(phone.isHidden(CALCULATOR))
        phone.policy.startPause()
        assertFalse(phone.isHidden(GAME))
        phone.policy.endPause()
        assertTrue(phone.isHidden(GAME))
        phone.policy.release()
        assertFalse(phone.isHidden(GAME))
        assertFalse(phone.policy.isActive)
    }

    @Test @Config(sdk = [29, 35]) fun blocksUsbDebuggingUntilRelease() {
        val phone = FakePhone()
        val users = phone.context.getSystemService(UserManager::class.java)
        val blocked = { users.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES) }
        assertFalse(blocked())
        phone.policy.start(PIN)
        assertTrue(blocked())
        phone.policy.startPause()
        assertTrue(blocked())
        phone.policy.release()
        assertFalse(blocked())
    }

    @Test @Config(sdk = [29, 35]) fun neverHidesEmergencyApps() {
        val phone = FakePhone()
        val alerts = listOf(
            "android.provider.Telephony.SMS_EMERGENCY_CB_RECEIVED",
            "android.provider.action.SMS_EMERGENCY_CB_RECEIVED",
        ).mapIndexed { i, action ->
            "com.example.alerts$i".also { phone.addApp(it, "Alerts"); phone.addReceiver(it, IntentFilter(action)) }
        }
        val help = listOf(
            "android.telephony.action.EMERGENCY_ASSISTANCE",
            "android.settings.EDIT_EMERGENCY_INFO",
        ).mapIndexed { i, action ->
            "com.example.help$i".also { phone.addApp(it, "Help"); phone.addActivity(it, IntentFilter(action)) }
        }
        phone.policy.start(PIN)
        assertEquals(emptyList<String>(), (alerts + help).filter(phone::isHidden))
        assertTrue(phone.isHidden(GAME))
    }

    /** Earlier versions could hide an emergency app. */
    @Test @Config(sdk = [35]) fun updateBringsBackHiddenEmergencyApps() {
        val phone = FakePhone()
        phone.addApp("com.example.alerts", "Alerts")
        phone.policy.start(PIN)
        assertTrue(phone.isHidden("com.example.alerts"))
        phone.addReceiver("com.example.alerts", IntentFilter("android.provider.action.SMS_EMERGENCY_CB_RECEIVED"))
        phone.policy.enforce()
        assertFalse(phone.isHidden("com.example.alerts"))
    }

    /** Android 12 cancels exact alarms if you turn off the permission in Settings. */
    @Test @Config(sdk = [29, 31, 35]) fun pauseHasAlarmThatIsNotExact() {
        val phone = FakePhone()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        phone.policy.start(PIN)
        phone.policy.startPause()
        val alarms = shadowOf(phone.context.getSystemService(AlarmManager::class.java))
        assertEquals(2, alarms.scheduledAlarms.size)
        assertEquals(1, alarms.scheduledAlarms.count { it.windowLengthMs != 0L })
        phone.policy.endPause()
        assertEquals(0, alarms.scheduledAlarms.size)
    }

    @Test @Config(sdk = [31]) fun pauseWorksWithoutExactAlarms() {
        val phone = FakePhone()
        phone.policy.start(PIN)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        phone.policy.startPause()
        assertFalse(phone.isHidden(GAME))
        val alarms = shadowOf(phone.context.getSystemService(AlarmManager::class.java))
        assertEquals(1, alarms.scheduledAlarms.size)
        assertTrue(alarms.scheduledAlarms.single().windowLengthMs != 0L)
    }

    @Test @Config(sdk = [29, 31, 35]) fun dailyLimitClosesAppUntilMidnight() {
        val phone = FakePhone()
        phone.allowUsageAccess(true)
        phone.policy.start(PIN)
        phone.policy.setAllowed(GAME, true)
        phone.policy.setLimit(GAME, 30)
        phone.use(GAME, minutes = 20)
        phone.policy.checkLimits()
        assertFalse(phone.isClosed(GAME))
        phone.use(GAME, minutes = 10)
        phone.policy.checkLimits()
        assertTrue(phone.isClosed(GAME))
        assertFalse(phone.isClosed(CALCULATOR))

        phone.policy.startPause()
        assertFalse(phone.isClosed(GAME))
        phone.policy.endPause()
        assertTrue(phone.isClosed(GAME))

        phone.policy.setLimit(GAME, 60)
        assertFalse(phone.isClosed(GAME))
        phone.policy.setLimit(GAME, 15)
        assertTrue(phone.isClosed(GAME))
        phone.sleepUntilTomorrow()
        phone.policy.checkLimits()
        assertFalse(phone.isClosed(GAME))
    }

    @Test @Config(sdk = [29, 35]) fun limitAlarmIsSetForWhenTimeRunsOut() {
        val phone = FakePhone()
        phone.allowUsageAccess(true)
        phone.policy.start(PIN)
        phone.policy.setLimit(CALCULATOR, 30)
        phone.use(CALCULATOR, minutes = 20)
        phone.policy.checkLimits()
        val alarm = shadowOf(phone.context.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertEquals(10 * 60_000L, alarm.triggerAtMs - SystemClock.elapsedRealtime())
    }

    @Test @Config(sdk = [29, 35]) fun limitedAppsStayClosedWithoutUsageAccess() {
        val phone = FakePhone()
        phone.allowUsageAccess(false)
        phone.policy.start(PIN)
        phone.policy.setLimit(CALCULATOR, 30)
        assertTrue(phone.policy.needsUsageAccess)
        assertTrue(phone.isClosed(CALCULATOR))
        phone.allowUsageAccess(true)
        phone.policy.checkLimits()
        assertFalse(phone.isClosed(CALCULATOR))
    }

    @Test @Config(sdk = [29, 35]) fun countsTheTimeLeft() {
        val phone = FakePhone()
        fun left(pkg: String) = phone.policy.rows().single { it.pkg == pkg }.left
        phone.allowUsageAccess(true)
        phone.policy.start(PIN)
        phone.policy.setLimit(CALCULATOR, 30)
        assertEquals(30 * 60_000L, left(CALCULATOR))
        phone.use(CALCULATOR, minutes = 20)
        assertEquals(10 * 60_000L, left(CALCULATOR))
        assertEquals(null, left(GAME))
        phone.allowUsageAccess(false)
        assertEquals(null, left(CALCULATOR))
    }

    /** The simulated phone starts at noon. */
    @Test @Config(sdk = [29, 31, 35]) fun quietHoursCloseApps() {
        val phone = FakePhone()
        val noon = QuietHours(true, 11 * 60, 13 * 60)
        phone.policy.start(PIN)
        phone.policy.setAllowed(GAME, true)
        phone.policy.setQuietHours(noon)
        assertTrue(phone.policy.isQuiet)
        assertTrue(phone.isClosed(GAME))
        assertTrue(phone.isClosed(CALCULATOR))

        phone.policy.setAlwaysAllowed(setOf(CALCULATOR))
        assertFalse(phone.isClosed(CALCULATOR))
        assertTrue(phone.isClosed(GAME))

        phone.policy.startPause()
        assertFalse(phone.isClosed(GAME))
        phone.policy.endPause()
        assertTrue(phone.isClosed(GAME))

        phone.policy.setQuietHours(noon.copy(on = false))
        assertFalse(phone.isClosed(GAME))
    }

    @Test @Config(sdk = [29, 31, 35]) fun quietHoursStartAndEndOnTime() {
        val phone = FakePhone()
        val alarms = shadowOf(phone.context.getSystemService(AlarmManager::class.java))
        phone.policy.start(PIN)
        phone.policy.setQuietHours(QuietHours(true, 13 * 60, 14 * 60))
        assertFalse(phone.isClosed(CALCULATOR))
        repeat(2) { i ->
            val alarm = alarms.scheduledAlarms.single()
            assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, alarm.type)
            ShadowSystemClock.advanceBy(Duration.ofMillis(alarm.triggerAtMs - SystemClock.elapsedRealtime()))
            phone.policy.checkLimits()
            assertEquals(i == 0, phone.isClosed(CALCULATOR))
        }
    }

    @Test @Config(sdk = [29, 35]) fun limitsStillApplyInQuietHours() {
        val phone = FakePhone()
        phone.allowUsageAccess(true)
        phone.policy.start(PIN)
        phone.policy.setQuietHours(QuietHours(true, 11 * 60, 13 * 60))
        phone.policy.setAlwaysAllowed(setOf(CALCULATOR))
        phone.policy.setLimit(CALCULATOR, 5)
        phone.use(CALCULATOR, minutes = 5)
        phone.policy.checkLimits()
        assertTrue(phone.isClosed(CALCULATOR))
        phone.policy.release()
        assertFalse(phone.isClosed(CALCULATOR))
    }

    @Test @Config(sdk = [29, 35]) fun releaseRemovesLimits() {
        val phone = FakePhone()
        phone.policy.start(PIN)
        phone.policy.setLimit(CALCULATOR, 30)
        assertTrue(phone.dpm.getShortSupportMessage(phone.admin).contains("parent"))
        phone.policy.release()
        assertFalse(phone.isClosed(CALCULATOR))
        assertFalse(phone.policy.isActive)
    }

    @Test @Config(sdk = [29, 33, 35]) fun pauseNotificationEndsThePause() {
        val phone = FakePhone()
        val shown = shadowOf(phone.context.getSystemService(NotificationManager::class.java))
        phone.policy.start(PIN)
        phone.policy.startPause()
        val notification = shown.allNotifications.single()
        assertEquals("End pause now", notification.actions.single().title)
        assertEquals(EnforceReceiver.END_PAUSE, shadowOf(notification.actions.single().actionIntent).savedIntent.action)
        phone.policy.endPause()
        assertEquals(0, shown.size())
    }

    @Test @Config(sdk = [29, 35]) fun developmentVersionsUpdateByThemselves() {
        val phone = FakePhone()
        val jobs = phone.context.getSystemService(JobScheduler::class.java)
        phone.policy.start(PIN)
        assertEquals(0, jobs.allPendingJobs.size)
        phone.policy.developmentVersions = true
        assertEquals(1, jobs.allPendingJobs.size)
        phone.policy.release()
        assertEquals(0, jobs.allPendingJobs.size)
        assertFalse(phone.policy.developmentVersions)
    }

    @Test @Config(sdk = [35]) fun findsNewestVersion() {
        val json = """[{"tag_name":"v0.3.0","prerelease":false},{"tag_name":"v0.10.0","prerelease":true},
            {"tag_name":"test","prerelease":false},{"tag_name":"v0.9.1","prerelease":false}]"""
        assertEquals(Update("0.10.0", development = true), Updater.newest(json))
        assertEquals(Update("0.10.0", development = false), Updater.newest(json.replace("true", "false")))
    }
}
