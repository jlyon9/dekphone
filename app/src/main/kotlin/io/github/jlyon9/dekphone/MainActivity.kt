package io.github.jlyon9.dekphone

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.loadingindicator.LoadingIndicator
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import androidx.appcompat.R as A
import com.google.android.material.R as M
import java.util.Calendar
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var policy: Policy
    private lateinit var pin: PinStore
    private lateinit var updater: Updater
    private lateinit var content: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var busyCover: FrameLayout
    private lateinit var ui: Ui
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var scrollTo = 0
    private var resumed = false
    private var unlocked = false
    private var busy = false
    private var note: String? = null
    private var lastApps = emptyList<AppRow>()
    private var updateStatus: String? = null
    private var newVersion: Update? = null
    private var countdown: TextView? = null
    private var dialog: AlertDialog? = null
    private var timePicker: MaterialTimePicker? = null

    private val tick = object : Runnable {
        override fun run() {
            val left = policy.pauseRemaining
            countdown?.text = pauseText(left)
            if (countdown != null && left == 0L && !busy) work { policy.enforce() }
            main.postDelayed(this, 1000)
        }
    }

    /** Keeps the time left current while the screen stays open. */
    private val refresh = object : Runnable {
        override fun run() {
            if (!unlocked && !busy && (policy.quietHours.on || lastApps.any { it.left != null })) {
                scrollTo = scroller.scrollY
                load()
            }
            main.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        policy = Policy(this)
        pin = PinStore(this)
        updater = Updater(applicationContext, policy)
        ui = Ui(this)
        enableEdgeToEdge()
        content = ui.column()
        scroller = ScrollView(this).apply { clipToPadding = false; addView(content) }
        busyCover = busyCover()
        setContentView(FrameLayout(this).apply { addView(scroller); addView(busyCover) })
        ViewCompat.setOnApplyWindowInsetsListener(scroller) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val side = ui.dp(16)
            view.setPadding(bars.left + side, bars.top + side, bars.right + side, bars.bottom + side)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        when {
            policy.isPauseOverdue -> work { policy.enforce() }
            // You may have just turned on usage access.
            policy.isActive -> work { policy.checkLimits() }
            else -> load()
        }
        main.post(tick)
        main.postDelayed(refresh, REFRESH_MS)
    }

    /** Locks here, because Android can call onStop a second or more after you leave. */
    override fun onPause() {
        super.onPause()
        resumed = false
        unlocked = false
        note = null
        updateStatus = null
        newVersion = null
        // Leaves nothing on screen that the next person could use without the PIN.
        dialog?.dismiss()
        timePicker?.dismissAllowingStateLoss()
        timePicker = null
        show(lastApps)
        main.removeCallbacks(tick)
        main.removeCallbacks(refresh)
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.shutdown()
    }

    /** Runs [action] in the background, then redraws the screen. */
    private fun <T> inBackground(action: () -> T, done: (Result<T>) -> Unit) {
        if (busy) return
        busy = true
        scrollTo = scroller.scrollY
        showBusy(true)
        worker.execute {
            val result = runCatching(action).onFailure { Log.e(TAG, "Failed", it) }
            main.post {
                busy = false
                showBusy(false)
                done(result)
                if (!isDestroyed) load()
            }
        }
    }

    /** Blocks taps while Dek is working. */
    private fun busyCover() = FrameLayout(this).apply {
        visibility = View.GONE
        isClickable = true
        contentDescription = getString(R.string.working)
        addView(LoadingIndicator(context), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
    }

    /** The indicator waits a moment, so quick changes don't flash. */
    private fun showBusy(on: Boolean) {
        val indicator = busyCover.getChildAt(0)
        indicator.animate().cancel()
        indicator.alpha = 0f
        busyCover.visibility = if (on) View.VISIBLE else View.GONE
        if (on) indicator.animate().alpha(1f).setStartDelay(300)
    }

    private fun work(action: () -> List<String>) = inBackground(action, ::showResult)

    private fun showResult(result: Result<List<String>>) {
        note = result.fold(
            { if (it.isEmpty()) null else getString(R.string.could_not_change, it.joinToString()) },
            { it.toString() },
        )
    }

    private fun checkForUpdates() = inBackground(updater::newerVersion) { result ->
        newVersion = result.getOrNull()
        updateStatus = result.fold(
            { if (it == null) getString(R.string.up_to_date) else updateText(it, policy.developmentVersions) },
            { getString(R.string.check_failed) },
        )
        if (result.isFailure && unlocked) askForNetwork()
    }

    fun updateText(update: Update, developmentVersions: Boolean): String = getString(
        when {
            !developmentVersions -> R.string.update_available
            update.development -> R.string.update_development
            else -> R.string.update_stable
        },
        update.version,
    )

    /** Some phones, including those with LineageOS, can turn off network access for one app. */
    private fun askForNetwork() = confirm(R.string.network_question, R.string.network_yes) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun installUpdate(update: Update) = inBackground({ updater.install(update) }) {
        updateStatus = getString(R.string.update_failed)
    }

    private fun load() {
        worker.execute {
            val apps = if (policy.isOwner) policy.rows() else emptyList()
            main.post {
                if (isDestroyed || busy) return@post
                lastApps = apps
                show(apps)
                // Keeps your place in the list after you change a switch.
                val y = scrollTo
                scrollTo = 0
                scroller.post { scroller.scrollTo(0, y) }
            }
        }
    }

    private fun show(apps: List<AppRow>) = with(ui) {
        content.removeAllViews()
        countdown = null
        note?.let { words ->
            content.card(M.attr.colorErrorContainer) { text(words, color = M.attr.colorOnErrorContainer) }
        }
        val top = if (note == null) 0 else 12
        when {
            !policy.isOwner -> content.card(M.attr.colorPrimaryContainer, top) { title(R.string.not_managed) }
            !policy.isActive -> content.card(M.attr.colorPrimaryContainer, top) {
                title(R.string.setup_title)
                text(getString(R.string.setup_about), top = 8)
                button(R.string.set_pin, top = 24) { askNewPin { new -> work { policy.start(new) } } }
                button(R.string.release_early, A.attr.borderlessButtonStyle, top = 4) { confirmRelease() }
            }
            else -> showManaged(apps, top)
        }
    }

    private fun showManaged(apps: List<AppRow>, top: Int) = with(ui) {
        val left = policy.pauseRemaining
        val quiet = policy.isQuiet
        content.card(M.attr.colorPrimaryContainer, top) {
            title(if (left > 0) R.string.title_paused else if (quiet) R.string.quiet else R.string.title_on)
            if (quiet) text(getString(R.string.quiet_until, clockTime(policy.quietHours.end)), M.attr.textAppearanceTitleMedium, top = 8)
            if (left > 0) {
                countdown = text(pauseText(left), M.attr.textAppearanceTitleMedium, top = 8)
                button(R.string.end_pause, top = 24) { work { policy.endPause() } }
            } else if (unlocked) {
                button(R.string.pause, top = 24) { work { policy.startPause() } }
                text(getString(R.string.pause_about), M.attr.textAppearanceBodyMedium, top = 4).gravity = Gravity.CENTER
            }
            if (!unlocked) {
                val open = apps.filter { it.allowed && (!quiet || it.alwaysAllowed) }
                text(getString(R.string.allowed_apps, open.joinToString { it.label }), top = 8)
                val style = if (left > 0) M.attr.materialButtonOutlinedStyle else M.attr.materialButtonStyle
                button(R.string.unlock, style, top = if (left > 0) 8 else 24) { askPin() }
            }
        }
        if (unlocked) showSettings(apps, left > 0) else if (left == 0L && !quiet) showTimeLeft(apps.filter { it.allowed && it.limit > 0 })
    }

    private fun showTimeLeft(apps: List<AppRow>) = with(ui) {
        if (apps.isEmpty()) return@with
        content.card(M.attr.colorSurfaceContainer, top = 12) {
            text(getString(R.string.time_left), M.attr.textAppearanceTitleMedium)
            if (policy.needsUsageAccess) {
                text(getString(R.string.time_unknown), top = 12)
            } else {
                text(getString(R.string.time_resets), M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
                apps.forEach { app -> app.left?.let { timeRow(app.label, timeText(it), timeColor(it, app.limit)) } }
            }
        }
    }

    /** Green if the app is unused today, red if its time is nearly up, otherwise grey. */
    internal fun timeColor(left: Long, limit: Int) = when {
        left >= limit * MINUTE_MS -> A.attr.colorPrimary
        left < LOW_MS -> A.attr.colorError
        else -> M.attr.colorOnSurfaceVariant
    }

    internal fun timeText(left: Long) = when {
        left <= 0 -> getString(R.string.time_up)
        left < MINUTE_MS -> getString(R.string.time_under_minute)
        else -> getString(R.string.limit_short, left / MINUTE_MS)
    }

    private fun showSettings(apps: List<AppRow>, paused: Boolean) = with(ui) {
        if (policy.needsUsageAccess) {
            content.card(M.attr.colorErrorContainer, top = 12) {
                text(getString(R.string.usage_needed), color = M.attr.colorOnErrorContainer)
                button(R.string.usage_turn_on) { askForUsageAccess() }
            }
        }
        content.section(R.string.apps)
        content.group(apps.map { app ->
            val wrong = !paused && app.hidden == app.allowed
            val label = when {
                !wrong -> app.label
                app.hidden -> getString(R.string.still_hidden, app.label)
                else -> getString(R.string.still_visible, app.label)
            }
            val limit = if (app.allowed) limitButton(app.label, app.limit) { askLimit(app) } else null
            switchRow(label, app.icon, app.allowed, limit) { on -> work { policy.setAllowed(app.pkg, on) } }
        })
        showQuietHours(apps.filter { it.allowed })
        content.section(R.string.settings)
        content.group(listOf(
            actionRow(R.string.reset) {
                confirm(R.string.reset_question, R.string.reset_yes) { work { policy.resetToEssentials() } }
            },
            actionRow(R.string.lock_message) { askLockMessage() },
            actionRow(R.string.change_pin) { askNewPin { new -> work { pin.set(new); emptyList() } } },
            actionRow(R.string.release, A.attr.colorError) { confirmRelease() },
        ))
        content.card(M.attr.colorSurfaceContainer, top = 32) {
            text(getString(R.string.version, updater.currentVersion), M.attr.textAppearanceTitleMedium)
            updateStatus?.let { text(it, color = M.attr.colorOnSurfaceVariant, top = 4) }
            newVersion?.let { update -> button(R.string.update) { installUpdate(update) } }
            button(R.string.check_updates, M.attr.materialButtonTonalStyle, top = if (newVersion == null) 16 else 4) {
                checkForUpdates()
            }
            settingSwitch(R.string.development, policy.developmentVersions, top = 16) { on ->
                newVersion = null
                updateStatus = null
                work { policy.developmentVersions = on; emptyList() }
            }
            text(getString(R.string.development_about), M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
        }
    }

    private fun showQuietHours(apps: List<AppRow>) = with(ui) {
        val hours = policy.quietHours
        val rows = mutableListOf(
            toggleRow(R.string.quiet_use, R.string.quiet_about, hours.on) { on -> work { policy.setQuietHours(hours.copy(on = on)) } }
        )
        if (hours.on) {
            rows += valueRow(R.string.quiet_start, clockTime(hours.start)) {
                askTime(R.string.quiet_start, hours.start) { work { policy.setQuietHours(hours.copy(start = it)) } }
            }
            rows += valueRow(R.string.quiet_end, clockTime(hours.end)) {
                askTime(R.string.quiet_end, hours.end) { work { policy.setQuietHours(hours.copy(end = it)) } }
            }
            val open = apps.filter { it.alwaysAllowed }.joinToString("") { ", " + it.label }
            rows += valueRow(R.string.always_allowed, getString(R.string.phone_settings) + open) { askAlwaysAllowed(apps) }
        }
        content.section(R.string.quiet)
        content.group(rows)
    }

    private fun clockTime(minute: Int): String {
        val time = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, minute / 60); set(Calendar.MINUTE, minute % 60) }
        return DateFormat.getTimeFormat(this).format(time.time)
    }

    private fun askTime(label: Int, minute: Int, use: (Int) -> Unit) {
        val format = if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H
        val picker = MaterialTimePicker.Builder().setTitleText(label).setTimeFormat(format)
            .setHour(minute / 60).setMinute(minute % 60).setPositiveButtonText(R.string.save).build()
        picker.addOnPositiveButtonClickListener { use(picker.hour * 60 + picker.minute) }
        timePicker = picker
        picker.show(supportFragmentManager, null)
    }

    private fun askAlwaysAllowed(apps: List<AppRow>) {
        val on = BooleanArray(apps.size) { apps[it].alwaysAllowed }
        dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.always_allowed)
            .setMultiChoiceItems(apps.map { it.label }.toTypedArray(), on) { _, i, checked -> on[i] = checked }
            .setPositiveButton(R.string.save) { _, _ ->
                val chosen = apps.filterIndexed { i, _ -> on[i] }.map { it.pkg }.toSet()
                work { policy.setAlwaysAllowed(chosen) }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun ViewGroup.title(words: Int) = with(ui) {
        text(getString(words), M.attr.textAppearanceHeadlineMediumEmphasized)
    }

    private fun ViewGroup.section(words: Int) = with(ui) {
        text(getString(words), M.attr.textAppearanceTitleMediumEmphasized, A.attr.colorPrimary, top = 32)
            .setPadding(dp(20), 0, dp(20), 0)
    }

    private fun confirmRelease() =
        confirm(R.string.release_question, R.string.release_yes) { work { policy.release() } }

    private fun pauseText(left: Long): String {
        val seconds = (left + 999) / 1000
        return getString(R.string.pause_left, seconds / 60, seconds % 60)
    }

    private fun askPin() {
        val wait = pin.waitMs()
        if (wait > 0) return message(getString(R.string.pin_wait, wait / 1000 + 1))
        val fields = ui.dialogFields()
        val field = with(ui) { fields.pinField(R.string.pin) }
        dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.pin_title).setView(fields)
            .setPositiveButton(R.string.unlock_short) { _, _ ->
                val typed = field.text.toString()
                worker.execute {
                    val ok = pin.check(typed)
                    main.post {
                        if (isDestroyed) return@post
                        if (ok) {
                            // Stays locked if you left the app during the check.
                            unlocked = resumed
                            load()
                        } else {
                            message(getString(R.string.pin_wrong))
                        }
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun askNewPin(use: (String) -> Unit) {
        val fields = ui.dialogFields()
        val first = with(ui) { fields.pinField(R.string.new_pin) }
        val second = with(ui) { fields.pinField(R.string.new_pin_again) }
        dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.setup_title).setView(fields)
            .setMessage(R.string.new_pin_warning)
            .setPositiveButton(R.string.save) { _, _ ->
                val typed = first.text.toString()
                when {
                    !PinStore.isValid(typed) -> message(getString(R.string.pin_length))
                    typed != second.text.toString() -> message(getString(R.string.pin_mismatch))
                    else -> use(typed)
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun askLimit(app: AppRow) {
        val fields = ui.dialogFields()
        val slider = with(ui) { fields.minutesSlider(app.limit) }
        dialog = MaterialAlertDialogBuilder(this).setTitle(app.label).setView(fields)
            .setPositiveButton(R.string.save) { _, _ ->
                val minutes = slider.value.toInt()
                inBackground({ policy.setLimit(app.pkg, minutes) }) { result ->
                    showResult(result)
                    if (unlocked && policy.needsUsageAccess) askForUsageAccess()
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun askForUsageAccess() = confirm(R.string.usage_question, R.string.network_yes) {
        val settings = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        try {
            startActivity(Intent(settings).setData(Uri.parse("package:$packageName")))
        } catch (e: ActivityNotFoundException) {
            startActivity(settings) // Some phones only have the full list of apps.
        }
    }

    private fun askLockMessage() {
        val fields = ui.dialogFields()
        val field = with(ui) { fields.messageField(R.string.lock_message_hint, R.string.lock_message_example, policy.lockMessage) }
        dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.lock_message).setView(fields)
            .setPositiveButton(R.string.save) { _, _ ->
                val words = field.text.toString()
                work { policy.lockMessage = words; emptyList() }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun confirm(question: Int, yes: Int, action: () -> Unit) {
        dialog = MaterialAlertDialogBuilder(this).setMessage(question)
            .setPositiveButton(yes) { _, _ -> action() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun message(words: String) {
        dialog = MaterialAlertDialogBuilder(this).setMessage(words).setPositiveButton(R.string.ok, null).show()
    }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val LOW_MS = 5 * MINUTE_MS
        const val REFRESH_MS = 60_000L
    }
}
