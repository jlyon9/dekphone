package io.github.jlyon9.dekphone

import android.app.Dialog
import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.R as A
import com.google.android.material.R as M
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

/** Taps through the real screens on a simulated phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29, 33, 35], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenTest {
    private val phone = FakePhone()
    private val controller = Robolectric.buildActivity(MainActivity::class.java)
    private val screen: View get() = controller.get().window.decorView

    @Test fun setsPin() {
        open()
        tap("Set PIN")
        fillDialog(PIN, PIN)
        assertTrue(shows("Dek is on"))
        assertTrue(phone.isHidden(GAME))
    }

    @Test fun locksAsSoonAsYouLeave() {
        phone.policy.start(PIN)
        open()
        unlock()
        assertTrue(shows("Change PIN"))
        tap("Release this phone")
        val question = ShadowDialog.getLatestDialog()
        assertTrue(question.isShowing)

        controller.pause()
        assertFalse(question.isShowing)
        assertFalse(shows("Change PIN"))

        controller.resume()
        settle()
        assertFalse(shows("Change PIN"))
        unlock()
        assertTrue(shows("Change PIN"))
    }

    @Test fun wrongPinStaysLocked() {
        phone.policy.start(PIN)
        open()
        tap("Unlock")
        fillDialog("9999")
        assertFalse(shows("Change PIN"))
    }

    @Test fun switchesPauseAndRelease() {
        phone.policy.start(PIN)
        open()
        unlock()
        views(screen).filterIsInstance<CompoundButton>().first { it.contentDescription == "Game" }.performClick()
        settle()
        assertFalse(phone.isHidden(GAME))
        views(screen).filterIsInstance<CompoundButton>().first { it.contentDescription == "Game" }.performClick()
        settle()
        assertTrue(phone.isHidden(GAME))

        tap("Pause restrictions")
        assertTrue(phone.policy.pauseRemaining > 0)
        assertFalse(phone.isHidden(GAME))
        tap("End pause now")
        assertEquals(0L, phone.policy.pauseRemaining)
        assertTrue(phone.isHidden(GAME))

        tap("Release this phone")
        confirm(ShadowDialog.getLatestDialog())
        assertFalse(phone.policy.isActive)
        assertFalse(phone.isHidden(GAME))
    }

    @Test fun showsTimeLeftWithoutThePin() {
        phone.policy.start(PIN)
        open()
        assertFalse(shows("Time left today"))

        phone.allowUsageAccess(true)
        phone.policy.setLimit(CALCULATOR, 30)
        reopen()
        assertTrue(shows("Time left today"))
        assertTrue(shows("30 min"))
        assertTrue(shows("Usage resets at midnight"))
        assertFalse(shows("No limit"))

        phone.policy.startPause()
        reopen()
        assertFalse(shows("Time left today"))
        phone.policy.endPause()

        phone.allowUsageAccess(false)
        reopen()
        assertTrue(shows("Ask a parent to turn on usage access"))
        assertFalse(shows("30 min"))
    }

    @Test fun turnsOnQuietHours() {
        phone.policy.start(PIN)
        open()
        unlock()
        assertFalse(shows("Start time"))
        views(screen).filterIsInstance<CompoundButton>().first { it.contentDescription == "Use quiet hours" }.performClick()
        settle()
        assertTrue(phone.policy.quietHours.on)
        assertTrue(shows("9:00"))
        assertTrue(shows("6:00"))

        views(screen).first { it.hasOnClickListeners() && it is ViewGroup && views(it).any { v -> v is TextView && v.text == "Always allowed" } }.performClick()
        settle()
        val list = (ShadowDialog.getLatestDialog() as AlertDialog).listView
        list.performItemClick(null, 0, 0)
        confirm(ShadowDialog.getLatestDialog())
        assertTrue(phone.policy.rows().single { it.pkg == CALCULATOR }.alwaysAllowed)
    }

    @Test fun timePickerClosesWhenYouLeave() {
        phone.policy.start(PIN)
        phone.policy.setQuietHours(QuietHours(true, QuietHours.START, QuietHours.END))
        open()
        unlock()
        views(screen).first { it.hasOnClickListeners() && it is ViewGroup && views(it).any { v -> v is TextView && v.text == "Start time" } }.performClick()
        settle()
        val picker = ShadowDialog.getLatestDialog()
        assertTrue(picker.isShowing)
        controller.pause()
        settle()
        assertFalse(picker.isShowing)
    }

    @Test fun saysWhichKindOfUpdate() {
        phone.policy.start(PIN)
        open()
        val development = Update("0.4.0", development = true)
        val stable = Update("0.4.0", development = false)
        assertEquals("Development version 0.4.0 is available", controller.get().updateText(development, true))
        assertEquals("Stable version 0.4.0 is available", controller.get().updateText(stable, true))
        assertEquals("Version 0.4.0 is available", controller.get().updateText(stable, false))
    }

    @Test fun roundsTimeLeftDown() {
        open()
        val activity = controller.get()
        assertEquals("12 min", activity.timeText(12 * 60_000L + 59_000))
        assertEquals("1 min", activity.timeText(60_000))
        assertEquals("Less than 1 min", activity.timeText(59_999))
        assertEquals("Time's up", activity.timeText(0))
        assertEquals("Time's up", activity.timeText(-5_000))
    }

    @Test fun colorsTimeLeft() {
        open()
        val activity = controller.get()
        val minute = 60_000L
        assertEquals(A.attr.colorPrimary, activity.timeColor(30 * minute, 30))
        assertEquals(A.attr.colorPrimary, activity.timeColor(5 * minute, 5))
        assertEquals(M.attr.colorOnSurfaceVariant, activity.timeColor(30 * minute - 1, 30))
        assertEquals(M.attr.colorOnSurfaceVariant, activity.timeColor(5 * minute, 30))
        assertEquals(A.attr.colorError, activity.timeColor(5 * minute - 1, 30))
        assertEquals(A.attr.colorError, activity.timeColor(0, 30))
    }

    private fun reopen() {
        controller.pause().resume()
        settle()
    }

    private fun open() {
        controller.setup()
        settle()
    }

    private fun unlock() {
        tap("Unlock")
        fillDialog(PIN)
    }

    private fun fillDialog(vararg words: String) {
        val dialog = ShadowDialog.getLatestDialog()
        views(dialog.window!!.decorView).filterIsInstance<EditText>().zip(words).forEach { (field, text) -> field.setText(text) }
        confirm(dialog)
    }

    private fun confirm(dialog: Dialog) {
        (dialog as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        settle()
    }

    private fun tap(words: String) {
        views(screen).first { it is TextView && it.text.startsWith(words) }.performClick()
        settle()
    }

    private fun shows(words: String) = views(screen).any { it is TextView && it.text.startsWith(words) }

    private fun views(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    /** Lets Dek's background thread and the screen finish. */
    private fun settle() = repeat(10) {
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
    }
}
