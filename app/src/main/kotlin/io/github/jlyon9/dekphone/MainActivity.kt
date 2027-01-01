package io.github.jlyon9.dekphone

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import androidx.appcompat.R as A
import com.google.android.material.R as M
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
    private var newVersion: String? = null
    private var countdown: TextView? = null
    private var dialog: AlertDialog? = null

    private val tick = object : Runnable {
        override fun run() {
            val left = policy.pauseRemaining
            countdown?.text = pauseText(left)
            if (countdown != null && left == 0L && !busy) work { policy.enforce() }
            main.postDelayed(this, 1000)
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
        show(lastApps)
        main.removeCallbacks(tick)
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
            { if (it == null) getString(R.string.up_to_date) else getString(R.string.update_available, it) },
            { getString(R.string.check_failed) },
        )
        if (result.isFailure && unlocked) askForNetwork()
    }

    /** Some phones, including those with LineageOS, can turn off network access for one app. */
    private fun askForNetwork() = confirm(R.string.network_question, R.string.network_yes) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun installUpdate(version: String) = inBackground({ updater.install(version) }) {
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
        content.card(M.attr.colorPrimaryContainer, top) {
            title(if (left > 0) R.string.title_paused else R.string.title_on)
            if (left > 0) {
                countdown = text(pauseText(left), M.attr.textAppearanceTitleMedium, top = 8)
                button(R.string.end_pause, top = 24) { work { policy.endPause() } }
            } else if (unlocked) {
                button(R.string.pause, top = 24) { work { policy.startPause() } }
                text(getString(R.string.pause_about), M.attr.textAppearanceBodyMedium, top = 4).gravity = Gravity.CENTER
            }
            if (!unlocked) {
                text(getString(R.string.allowed_apps, apps.filter { it.allowed }.joinToString { it.label }), top = 8)
                val style = if (left > 0) M.attr.materialButtonOutlinedStyle else M.attr.materialButtonStyle
                button(R.string.unlock, style, top = if (left > 0) 8 else 24) { askPin() }
            }
        }
        if (unlocked) showSettings(apps, left > 0)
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
            newVersion?.let { version -> button(R.string.update) { installUpdate(version) } }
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
}
