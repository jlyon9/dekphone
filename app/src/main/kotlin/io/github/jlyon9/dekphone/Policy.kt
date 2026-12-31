package io.github.jlyon9.dekphone

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock

class AppRow(val pkg: String, val label: String, val icon: Drawable, val allowed: Boolean, val hidden: Boolean)

/**
 * Applies and removes the restrictions, which are on once a PIN is set.
 *
 * Functions that change apps return the packages they could not change.
 * They can take a second or two, so call them from a background thread.
 */
@SuppressLint("ApplySharedPref") // State must be on disk before the phone changes.
class Policy(context: Context) {
    private val context = context.applicationContext
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val admin = ComponentName(context, AdminReceiver::class.java)
    private val prefs = context.getSharedPreferences("policy", Context.MODE_PRIVATE)
    private val pin = PinStore(context)
    private val apps = Apps(this.context)
    private val preset by lazy {
        Preset.parse(context.assets.open("essentials.txt").bufferedReader().use { it.readText() })
    }

    val isOwner: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)
    val isActive: Boolean get() = isOwner && pin.isSet

    val pauseRemaining: Long
        get() = Pause(prefs.getLong("pauseEnds", 0), prefs.getInt("pauseBoot", -1))
            .remaining(SystemClock.elapsedRealtime(), bootCount(context))

    val isPauseOverdue: Boolean
        get() = isActive && prefs.contains("pauseEnds") && pauseRemaining == 0L

    private val allowed: Set<String> get() = prefs.getStringSet("allowed", emptySet())!!.toSet()

    /** Every package Dek has ever hidden, so [release] can undo all of it. */
    private val touched: Set<String> get() = prefs.getStringSet("touched", emptySet())!!.toSet()

    /** Leaves everything else alone, because blocking installs could interrupt phone setup. */
    fun hideBrowsersDuringSetup(): List<String> = locked {
        if (!isOwner || isActive) emptyList() else hide(apps.browsers() - apps.neverHide())
    }

    fun start(newPin: String): List<String> = locked {
        check(isOwner) { "Not device owner" }
        save("allowed", apps.allowedBy(preset))
        pin.set(newPin)
        apply()
    }

    fun resetToEssentials(): List<String> = locked {
        save("allowed", apps.allowedBy(preset))
        applyUnlessPaused()
    }

    fun setAllowed(pkg: String, allow: Boolean): List<String> = locked {
        save("allowed", if (allow) allowed + pkg else allowed - pkg)
        applyUnlessPaused()
    }

    fun startPause(): List<String> = locked {
        check(isActive) { "No PIN set" }
        val ends = SystemClock.elapsedRealtime() + Pause.MAX_MS
        check(prefs.edit().putLong("pauseEnds", ends).putInt("pauseBoot", bootCount(context)).commit())
        // Set before anything is lifted, so the pause always ends.
        setAlarm(ends)
        Preset.PAUSABLE.forEach { setRule(it, false) }
        unhide(touched)
    }

    fun endPause(): List<String> = locked {
        clearPause()
        if (isActive) apply() else emptyList()
    }

    /** Allows installs until [enforce] runs. The alarm runs it after 2 minutes if Dek stops during the update. */
    fun allowUpdate() = locked {
        setAlarm(SystemClock.elapsedRealtime() + UPDATE_LIMIT_MS)
        setRule("install-apps", false)
    }

    /** Restores the restrictions, or the alarm if a pause is still running. */
    fun enforce(): List<String> = locked {
        val left = pauseRemaining
        when {
            !isActive -> emptyList()
            left > 0 -> { setAlarm(SystemClock.elapsedRealtime() + left); emptyList() }
            else -> { clearPause(); apply() }
        }
    }

    /** Stays device owner if an app can't be unhidden, because only the device owner can unhide it. */
    fun release(): List<String> = locked {
        check(isOwner) { "Not device owner" }
        val stuck = unhide(touched)
        if (stuck.isNotEmpty()) return@locked stuck
        Preset.RULES.keys.forEach { setRule(it, false) }
        clearPause()
        @Suppress("DEPRECATION")
        dpm.clearDeviceOwnerApp(context.packageName)
        prefs.edit().clear().commit()
        pin.clear()
        emptyList()
    }

    fun rows(): List<AppRow> = locked {
        val allowed = allowed
        switchable().mapNotNull { pkg ->
            val info = apps.info(pkg) ?: return@mapNotNull null
            val label = info.loadLabel(context.packageManager).toString()
            val icon = info.loadIcon(context.packageManager)
            AppRow(pkg, label, icon, pkg in allowed, dpm.isApplicationHidden(admin, pkg))
        }.sortedWith(compareByDescending<AppRow> { it.allowed }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    private fun switchable(): Set<String> =
        apps.withIcon() + apps.browsers() + touched.filter { apps.info(it) != null } - apps.neverHide()

    private fun applyUnlessPaused() = if (pauseRemaining > 0) emptyList() else apply()

    private fun apply(): List<String> {
        Preset.RULES.keys.forEach { setRule(it, it in preset.rules) }
        val shouldHide = switchable() - allowed
        return unhide(touched - shouldHide) + hide(shouldHide)
    }

    private fun hide(packages: Set<String>): List<String> {
        save("touched", touched + packages)
        return packages.filterNot { setHidden(it, true) }
    }

    private fun unhide(packages: Set<String>): List<String> = packages.filterNot { setHidden(it, false) }

    private fun setHidden(pkg: String, hide: Boolean): Boolean {
        if (apps.info(pkg) == null) return true
        if (dpm.isApplicationHidden(admin, pkg) == hide) return true
        dpm.setApplicationHidden(admin, pkg, hide)
        return dpm.isApplicationHidden(admin, pkg) == hide
    }

    private fun setRule(rule: String, on: Boolean) {
        if (rule == "private-space" && Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val restriction = Preset.RULES.getValue(rule)
        if (on) dpm.addUserRestriction(admin, restriction) else dpm.clearUserRestriction(admin, restriction)
    }

    private fun save(key: String, value: Set<String>) {
        check(prefs.edit().putStringSet(key, value).commit()) { "Could not save" }
    }

    private fun clearPause() {
        alarms.cancel(alarmIntent(EXACT))
        alarms.cancel(alarmIntent(BACKUP))
        prefs.edit().remove("pauseEnds").remove("pauseBoot").commit()
    }

    /** Android 12 cancels exact alarms if you turn them off in Settings. The backup stays, but can be minutes late. */
    private fun setAlarm(at: Long) {
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(BACKUP))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(EXACT))
        }
    }

    private fun alarmIntent(id: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id, Intent(context, EnforceReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The screen and the receivers each create a Policy, so the lock is shared. */
    private fun <T> locked(block: () -> T): T = synchronized(LOCK, block)

    private companion object {
        val LOCK = Any()
        const val EXACT = 0
        const val BACKUP = 1
        const val UPDATE_LIMIT_MS = 2 * 60 * 1000L
    }
}
