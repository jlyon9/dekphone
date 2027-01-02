package io.github.jlyon9.dekphone

import android.annotation.SuppressLint
import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock

class AppRow(
    val pkg: String,
    val label: String,
    val icon: Drawable,
    val allowed: Boolean,
    val hidden: Boolean,
    /** Minutes a day, or 0 for no limit. */
    val limit: Int,
    /** Milliseconds left today, or null if there is no limit or Dek can't count. */
    val left: Long?,
    /** Stays open during quiet hours. */
    val alwaysAllowed: Boolean,
)

/**
 * Applies and removes the restrictions, which are on once a PIN is set.
 *
 * Functions that change apps return the packages they could not change.
 * They can take a second or two, so call them from a background thread.
 */
@SuppressLint("ApplySharedPref") // State must be on disk before the phone changes.
class Policy(context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val context = context.applicationContext
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val admin = ComponentName(context, AdminReceiver::class.java)
    private val prefs = context.getSharedPreferences("policy", Context.MODE_PRIVATE)
    private val pin = PinStore(context)
    private val apps = Apps(this.context)
    private val usage = Usage(this.context)
    private val notification = PauseNotification(this.context)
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

    /** Daily limits in minutes, saved as "package=minutes". */
    private val limits: Map<String, Int>
        get() = prefs.getStringSet("limits", emptySet())!!.associate { it.substringBefore('=') to it.substringAfter('=').toInt() }

    /** Apps that are closed by a daily limit or quiet hours. */
    private val closed: Set<String> get() = prefs.getStringSet("timeUp", emptySet())!!.toSet()

    var quietHours: QuietHours
        get() = QuietHours(
            prefs.getBoolean("quiet", false),
            prefs.getInt("quietStart", QuietHours.START),
            prefs.getInt("quietEnd", QuietHours.END),
        )
        private set(hours) = check(
            prefs.edit().putBoolean("quiet", hours.on).putInt("quietStart", hours.start).putInt("quietEnd", hours.end).commit()
        )

    val isQuiet: Boolean get() = isActive && pauseRemaining == 0L && quietHours.isNow(clock())

    private val alwaysAllowed: Set<String>
        get() = prefs.getStringSet("alwaysAllowed", null)?.toSet() ?: apps.allowedInQuietHours()

    val needsUsageAccess: Boolean get() = isActive && limits.isNotEmpty() && !usage.hasAccess

    /** The phone shows this on its lock screen. */
    var lockMessage: String
        get() = dpm.deviceOwnerLockScreenInfo?.toString().orEmpty()
        set(words) = dpm.setDeviceOwnerLockScreenInfo(admin, words.trim().ifEmpty { null })

    /** Installs pre-releases from GitHub automatically. */
    var developmentVersions: Boolean
        get() = prefs.getBoolean("developmentVersions", false)
        set(on) {
            check(prefs.edit().putBoolean("developmentVersions", on).commit())
            UpdateJob.schedule(context, on)
        }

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

    /** 0 removes the limit. */
    fun setLimit(pkg: String, minutes: Int): List<String> = locked {
        val changed = if (minutes > 0) limits + (pkg to minutes) else limits - pkg
        save("limits", changed.map { "${it.key}=${it.value}" }.toSet())
        checkLimits()
    }

    fun setQuietHours(hours: QuietHours): List<String> = locked {
        quietHours = hours
        checkLimits()
    }

    fun setAlwaysAllowed(packages: Set<String>): List<String> = locked {
        save("alwaysAllowed", packages)
        checkLimits()
    }

    /**
     * Closes apps for daily limits and quiet hours, and sets an alarm for the next time that could change.
     *
     * Without usage access, every app with a limit stays closed. Otherwise, turning it off would remove the limits.
     */
    fun checkLimits(): List<String> = locked {
        if (!isActive || pauseRemaining > 0) return@locked emptyList()
        alarms.cancel(alarmIntent(LIMITS, EnforceReceiver.CHECK_LIMITS))
        val limits = limits.filterKeys { it in allowed && apps.info(it) != null }
        val quiet = quietHours
        if (limits.isEmpty() && !quiet.on) return@locked reopen(closed)
        val now = clock()
        val left = timeLeft(limits, now) ?: limits.mapValues { 0L }
        val over = left.filterValues { it <= 0 }.keys
        val next = (left.values.filter { it > 0 } + Usage.untilMidnight(now)).min()
        val change = if (quiet.on) quiet.untilChange(now) else Long.MAX_VALUE
        setLimitAlarm(SystemClock.elapsedRealtime() + minOf(next, change).coerceAtLeast(MIN_CHECK_MS), wake = change <= next)
        val close = if (quiet.isNow(now)) over + ((switchable() intersect allowed) - alwaysAllowed) else over
        reopen(closed - close) + close(close)
    }

    /** Null without usage access. */
    private fun timeLeft(limits: Map<String, Int>, now: Long): Map<String, Long>? {
        if (limits.isEmpty() || !usage.hasAccess) return null
        val used = usage.today(now)
        return limits.mapValues { (pkg, minutes) -> minutes * MINUTE_MS - (used[pkg] ?: 0) }
    }

    fun startPause(): List<String> = locked {
        check(isActive) { "No PIN set" }
        val ends = SystemClock.elapsedRealtime() + Pause.MAX_MS
        check(prefs.edit().putLong("pauseEnds", ends).putInt("pauseBoot", bootCount(context)).commit())
        // Set before anything is lifted, so the pause always ends.
        setAlarm(ends)
        Preset.PAUSABLE.forEach { setRule(it, false) }
        showPause()
        unhide(touched) + reopen(closed)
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
            left > 0 -> {
                setAlarm(SystemClock.elapsedRealtime() + left)
                showPause()
                emptyList()
            }
            else -> { clearPause(); apply() }
        }
    }

    /** Stays device owner if an app can't be unhidden, because only the device owner can unhide it. */
    fun release(): List<String> = locked {
        check(isOwner) { "Not device owner" }
        val stuck = unhide(touched) + reopen(closed)
        if (stuck.isNotEmpty()) return@locked stuck
        Preset.RULES.keys.forEach { setRule(it, false) }
        clearPause()
        alarms.cancel(alarmIntent(LIMITS, EnforceReceiver.CHECK_LIMITS))
        dpm.setShortSupportMessage(admin, null)
        lockMessage = ""
        UpdateJob.schedule(context, false)
        @Suppress("DEPRECATION")
        dpm.clearDeviceOwnerApp(context.packageName)
        prefs.edit().clear().commit()
        pin.clear()
        emptyList()
    }

    fun rows(): List<AppRow> = locked {
        val allowed = allowed
        val limits = limits
        val left = timeLeft(limits, clock())
        val alwaysAllowed = alwaysAllowed
        switchable().mapNotNull { pkg ->
            val info = apps.info(pkg) ?: return@mapNotNull null
            val label = info.loadLabel(context.packageManager).toString()
            val icon = info.loadIcon(context.packageManager)
            AppRow(pkg, label, icon, pkg in allowed, dpm.isApplicationHidden(admin, pkg), limits[pkg] ?: 0, left?.get(pkg), pkg in alwaysAllowed)
        }.sortedWith(compareByDescending<AppRow> { it.allowed }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    private fun switchable(): Set<String> =
        apps.withIcon() + apps.browsers() + touched.filter { apps.info(it) != null } - apps.neverHide()

    private fun applyUnlessPaused() = if (pauseRemaining > 0) emptyList() else apply()

    private fun apply(): List<String> {
        Preset.RULES.keys.forEach { setRule(it, it in preset.rules) }
        dpm.setShortSupportMessage(admin, context.getString(R.string.ask_parent))
        val shouldHide = switchable() - allowed
        return unhide(touched - shouldHide) + hide(shouldHide) + checkLimits()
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

    private fun close(packages: Set<String>): List<String> {
        if (packages.isEmpty()) return emptyList()
        save("timeUp", closed + packages)
        return dpm.setPackagesSuspended(admin, packages.toTypedArray(), true).toList()
    }

    private fun reopen(packages: Set<String>): List<String> {
        if (packages.isEmpty()) return emptyList()
        val installed = packages.filter { apps.info(it) != null }
        val stuck = dpm.setPackagesSuspended(admin, installed.toTypedArray(), false).toSet()
        save("timeUp", closed - packages + stuck)
        return stuck.toList()
    }

    private fun showPause() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            dpm.setPermissionGrantState(
                admin, context.packageName, Manifest.permission.POST_NOTIFICATIONS,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
        }
        notification.show(pauseRemaining, alarmIntent(END, EnforceReceiver.END_PAUSE))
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
        notification.cancel()
        alarms.cancel(alarmIntent(EXACT))
        alarms.cancel(alarmIntent(BACKUP))
        prefs.edit().remove("pauseEnds").remove("pauseBoot").commit()
    }

    /** Android 12 cancels exact alarms if you turn them off in Settings. The backup stays, but can be minutes late. */
    private fun setAlarm(at: Long) {
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(BACKUP))
        if (canBeExact) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(EXACT))
        }
    }

    /** A limit can wait while the screen is off. Quiet hours can't, because closed apps don't show notifications. */
    private fun setLimitAlarm(at: Long, wake: Boolean) {
        val intent = alarmIntent(LIMITS, EnforceReceiver.CHECK_LIMITS)
        when {
            wake && canBeExact -> alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent)
            wake -> alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent)
            canBeExact -> alarms.setExact(AlarmManager.ELAPSED_REALTIME, at, intent)
            else -> alarms.set(AlarmManager.ELAPSED_REALTIME, at, intent)
        }
    }

    private val canBeExact: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    private fun alarmIntent(id: Int, action: String? = null): PendingIntent = PendingIntent.getBroadcast(
        context, id, Intent(context, EnforceReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The screen and the receivers each create a Policy, so the lock is shared. */
    private fun <T> locked(block: () -> T): T = synchronized(LOCK, block)

    private companion object {
        val LOCK = Any()
        const val EXACT = 0
        const val BACKUP = 1
        const val LIMITS = 2
        const val END = 3
        const val MINUTE_MS = 60_000L
        const val MIN_CHECK_MS = 5_000L
        const val UPDATE_LIMIT_MS = 2 * 60 * 1000L
    }
}
