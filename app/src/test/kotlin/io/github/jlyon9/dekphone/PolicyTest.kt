package io.github.jlyon9.dekphone

import android.app.AlarmManager
import android.content.IntentFilter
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
}
