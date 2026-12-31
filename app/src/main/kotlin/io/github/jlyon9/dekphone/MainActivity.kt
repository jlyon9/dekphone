package io.github.jlyon9.dekphone

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Without the PIN: what is allowed, and a button to end a pause.
 * With the PIN: app switches, pause, reset to Essentials, change PIN and release.
 */
class MainActivity : Activity() {
    private lateinit var policy: Policy
    private lateinit var pin: PinStore
    private lateinit var content: LinearLayout
    private lateinit var scroller: ScrollView
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var scrollTo = 0
    private var started = false
    private var unlocked = false
    private var busy = false
    private var note: String? = null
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
        if (policy.isOverdue()) work { policy.enforce() } else load()
        main.post(tick)
    }

    /** Leaving the app locks it again. */
    override fun onStop() {
        super.onStop()
        started = false
        unlocked = false
        note = null
        main.removeCallbacks(tick)
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.shutdown()
    }

    // ---- Work off the main thread, then redraw ----

    private fun work(action: () -> List<String>) {
        if (busy) return
        busy = true
        scrollTo = scroller.scrollY
        show(emptyList(), working = true)
        worker.execute {
            val result = try {
                action().takeIf { it.isNotEmpty() }?.let { getString(R.string.could_not_change, it.joinToString()) }
            } catch (e: Exception) {
                e.toString()
            }
            main.post {
                busy = false
                note = result
                if (!isDestroyed) load()
            }
        }
    }

    private fun load() {
        worker.execute {
            val apps = if (policy.isOwner) policy.apps() else emptyList()
            main.post {
                if (isDestroyed || busy) return@post
                show(apps)
                // Stay at the same place in the list after a switch is changed.
                val y = scrollTo
                scrollTo = 0
                scroller.post { scroller.scrollTo(0, y) }
            }
        }
    }

    // ---- The screen ----

    private fun show(apps: List<AppRow>, working: Boolean = false) {
        content.removeAllViews()
        countdown = null
        if (working) {
            text(R.string.working, 20f)
            return
        }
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
            confirm(R.string.reset_question, R.string.reset_yes) {
                work { policy.resetToEssentials() }
            }
        }
        button(R.string.change_pin) { askNewPin { new -> work { pin.set(new); emptyList() } } }
        button(R.string.release) { confirmRelease() }
    }

    private fun confirmRelease() =
        confirm(R.string.release_question, R.string.release_yes) { work { policy.release() } }

    private fun pauseText(left: Long): String {
        val seconds = (left + 999) / 1000
        return getString(R.string.pause_left, seconds / 60, seconds % 60)
    }

    // ---- Dialogs ----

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
                            // Ignore a correct PIN if the app was left while it was being checked.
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
            // Lines up with the button edges, which Android insets by 4dp.
            setPadding(dp(4), dp(top), dp(4), dp(6))
            content.addView(this)
        }

    /** One main action per screen is solid teal. The rest are quieter. */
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
        /** Space above a new section, in dp, so it's clear what belongs together. */
        const val SECTION_GAP = 32
    }
}
