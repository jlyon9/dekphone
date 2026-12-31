package io.github.jlyon9.dekphone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var policy: Policy
    private lateinit var pin: PinStore
    private lateinit var updater: Updater
    private lateinit var content: LinearLayout
    private lateinit var scroller: ScrollView
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var scrollTo = 0
    private var started = false
    private var unlocked = false
    private var busy = false
    private var note: String? = null
    private var updateStatus: String? = null
    private var newVersion: String? = null
    private var countdown: TextView? = null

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
        val pad = dp(20)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        scroller = ScrollView(this).apply { fitsSystemWindows = true; addView(content) }
        setContentView(scroller)
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (policy.isPauseOverdue) work { policy.enforce() } else load()
        main.post(tick)
    }

    override fun onStop() {
        super.onStop()
        started = false
        unlocked = false
        note = null
        updateStatus = null
        newVersion = null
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
        clear()
        text(R.string.working, 20f)
        worker.execute {
            val result = runCatching(action).onFailure { Log.e(TAG, "Failed", it) }
            main.post {
                busy = false
                done(result)
                if (!isDestroyed) load()
            }
        }
    }

    private fun work(action: () -> List<String>) = inBackground(action) { result ->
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
                show(apps)
                // Keeps your place in the list after you change a switch.
                val y = scrollTo
                scrollTo = 0
                scroller.post { scroller.scrollTo(0, y) }
            }
        }
    }

    private fun clear() {
        content.removeAllViews()
        countdown = null
    }

    private fun show(apps: List<AppRow>) {
        clear()
        note?.let { text(it) }
        when {
            !policy.isOwner -> text(R.string.not_managed, 20f)
            !policy.isActive -> {
                text(R.string.setup_title, 24f)
                text(R.string.setup_about, muted = true)
                button(R.string.set_pin, primary = true) { askNewPin { new -> work { policy.start(new) } } }
                button(R.string.release_early) { confirmRelease() }
            }
            else -> showManaged(apps)
        }
    }

    private fun showManaged(apps: List<AppRow>) {
        val left = policy.pauseRemaining
        text(if (left > 0) R.string.title_paused else R.string.title_on, 24f)
        if (left > 0) {
            countdown = text(pauseText(left), 18f)
            button(R.string.end_pause, primary = true) { work { policy.endPause() } }
        }
        if (!unlocked) {
            text(getString(R.string.allowed_apps, apps.filter { it.allowed }.joinToString { it.label }))
            button(R.string.unlock, primary = true) { askPin() }
            return
        }
        if (left == 0L) {
            button(R.string.pause, primary = true) { work { policy.startPause() } }
            text(R.string.pause_about, 14f, muted = true, top = 0)
        }
        text(R.string.apps, 20f, top = SECTION_GAP)
        for (app in apps) {
            content.addView(Switch(this).apply {
                val wrong = left == 0L && app.hidden == app.allowed
                text = when {
                    !wrong -> app.label
                    app.hidden -> getString(R.string.still_hidden, app.label)
                    else -> getString(R.string.still_visible, app.label)
                }
                textSize = 16f
                isChecked = app.allowed
                minHeight = dp(48)
                setOnCheckedChangeListener { _, on -> work { policy.setAllowed(app.pkg, on) } }
            })
        }
        text(R.string.settings, 20f, top = SECTION_GAP)
        button(R.string.reset) {
            confirm(R.string.reset_question, R.string.reset_yes) { work { policy.resetToEssentials() } }
        }
        button(R.string.change_pin) { askNewPin { new -> work { pin.set(new); emptyList() } } }
        button(R.string.release) { confirmRelease() }
        text(getString(R.string.version, updater.currentVersion), muted = true, top = SECTION_GAP)
        button(R.string.check_updates) { checkForUpdates() }
        updateStatus?.let { text(it) }
        newVersion?.let { version -> button(R.string.update, primary = true) { installUpdate(version) } }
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
        val field = pinField(R.string.pin)
        AlertDialog.Builder(this).setTitle(R.string.pin_title).setView(field)
            .setPositiveButton(R.string.unlock_short) { _, _ ->
                val typed = field.text.toString()
                worker.execute {
                    val ok = pin.check(typed)
                    main.post {
                        if (isDestroyed) return@post
                        if (ok) {
                            // Stays locked if you left the app during the check.
                            unlocked = started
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
        val first = pinField(R.string.new_pin)
        val second = pinField(R.string.new_pin_again)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(first)
            addView(second)
        }
        AlertDialog.Builder(this).setTitle(R.string.setup_title).setView(fields)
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

    private fun pinField(label: Int) = EditText(this).apply {
        setHint(label)
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }

    private fun confirm(question: Int, yes: Int, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(question)
            .setPositiveButton(yes) { _, _ -> action() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun message(words: String) {
        AlertDialog.Builder(this).setMessage(words).setPositiveButton(R.string.ok, null).show()
    }

    private fun text(words: Int, size: Float = 16f, muted: Boolean = false, top: Int = 6) =
        text(getString(words), size, muted, top)

    private fun text(words: String, size: Float = 16f, muted: Boolean = false, top: Int = 6): TextView =
        TextView(this).apply {
            text = words
            textSize = size
            setTextColor(getColor(if (muted) R.color.muted else R.color.ink))
            // Android insets buttons by 4dp, so this lines the text up with them.
            setPadding(dp(4), dp(top), dp(4), dp(6))
            content.addView(this)
        }

    private fun button(label: Int, primary: Boolean = false, action: () -> Unit): View =
        Button(this).apply {
            setText(label)
            isAllCaps = false
            textSize = 16f
            backgroundTintList = getColorStateList(if (primary) R.color.accent else R.color.quiet)
            setTextColor(getColor(if (primary) R.color.on_accent else R.color.accent))
            setOnClickListener { action() }
            content.addView(this)
        }

    private fun dp(size: Int) = (size * resources.displayMetrics.density).toInt()

    private companion object {
        const val SECTION_GAP = 32 // dp
    }
}
