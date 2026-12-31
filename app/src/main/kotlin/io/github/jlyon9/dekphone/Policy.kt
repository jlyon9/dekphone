package io.github.jlyon9.dekphone

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager

data class AppRow(val pkg: String, val label: String, val allowed: Boolean, val hidden: Boolean)

/**
 * Everything the app does as device owner. The rules are on once a parent has set a PIN.
 * Calls can be slow, so use a background thread.
 */
class Policy(context: Context) {
    private val context = context.applicationContext
    private val pm = context.packageManager
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val admin = ComponentName(context, AdminReceiver::class.java)
    private val prefs = context.getSharedPreferences("policy", Context.MODE_PRIVATE)
    private val pin = PinStore(context)
    private val preset by lazy {
        Preset.parse(context.assets.open("essentials.txt").bufferedReader().use { it.readText() })
    }

    val isOwner: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)
    val isActive: Boolean get() = isOwner && pin.isSet

    /** Milliseconds left in the current pause, or 0. */
    val pauseRemaining: Long
        get() = Pause(prefs.getLong("pauseEnds", 0), prefs.getInt("pauseBoot", -1))
            .remaining(SystemClock.elapsedRealtime(), bootCount(context))

    private val pauseOnRecord: Boolean get() = prefs.contains("pauseEnds")
    private val allowed: Set<String> get() = prefs.getStringSet("allowed", emptySet())!!.toSet()

    /** Packages this app has hidden at some point. Saved before hiding, so it can always be undone. */
    private val touched: Set<String> get() = prefs.getStringSet("touched", emptySet())!!.toSet()

    // ---- Actions. Each returns the packages that could not be changed. ----

    /** During phone setup, only browsers are hidden. Stricter rules could interrupt setup itself. */
    fun hideBrowsersDuringSetup(): List<String> = locked {
        if (!isOwner || isActive) emptyList() else hide(browsers() - neverHide())
    }

    /** Turns the rules on for the first time. */
    fun start(newPin: String): List<String> = locked {
        check(isOwner) { "Not device owner" }
        save("allowed", presetPackages())
        pin.set(newPin)
        apply()
    }

    fun resetToEssentials(): List<String> = locked {
        save("allowed", presetPackages())
        if (pauseRemaining > 0) emptyList() else apply()
    }

    fun setAllowed(pkg: String, allow: Boolean): List<String> = locked {
        save("allowed", if (allow) allowed + pkg else allowed - pkg)
        if (pauseRemaining > 0) emptyList() else apply()
    }

    /** Shows every app and allows installs. The alarm is set first, so the pause always ends. */
    fun startPause(): List<String> = locked {
        check(isActive) { "The rules are not on" }
        val ends = SystemClock.elapsedRealtime() + Pause.MAX_MS
        check(prefs.edit().putLong("pauseEnds", ends).putInt("pauseBoot", bootCount(context)).commit())
        setAlarm(ends)
        Preset.PAUSABLE.forEach { setRule(it, false) }
        unhide(touched)
    }

    fun endPause(): List<String> = locked {
        clearPause()
        if (isActive) apply() else emptyList()
    }

    /** Called at boot, when the alarm fires, after an app update, and when the app opens. */
    fun enforce(): List<String> = locked {
        val left = pauseRemaining
        when {
            !isActive -> emptyList()
            left > 0 -> { setAlarm(SystemClock.elapsedRealtime() + left); emptyList() }
            else -> { clearPause(); apply() }
        }
    }

    /** True if a pause has run out but the rules are not back yet. */
    fun isOverdue(): Boolean = isActive && pauseOnRecord && pauseRemaining == 0L

    /**
     * Undoes everything, then gives up device owner. If an app can't be unhidden, device owner
     * is kept, because only the device owner can unhide it.
     */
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

    /** Every app the parent can switch, with its real state as Android reports it. */
    fun apps(): List<AppRow> = locked {
        val allowedNow = allowed
        switchable().mapNotNull { pkg ->
            val info = appInfo(pkg) ?: return@mapNotNull null
            AppRow(pkg, info.loadLabel(pm).toString(), pkg in allowedNow, dpm.isApplicationHidden(admin, pkg))
        }.sortedWith(compareByDescending<AppRow> { it.allowed }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    // ---- How the rules are applied ----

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
        if (appInfo(pkg) == null) return true
        if (dpm.isApplicationHidden(admin, pkg) == hide) return true
        dpm.setApplicationHidden(admin, pkg, hide)
        return dpm.isApplicationHidden(admin, pkg) == hide
    }

    private fun setRule(rule: String, on: Boolean) {
        if (rule == "private-space" && Build.VERSION.SDK_INT < 35) return
        val restriction = Preset.RULES.getValue(rule)
        if (on) dpm.addUserRestriction(admin, restriction) else dpm.clearUserRestriction(admin, restriction)
    }

    // ---- Which apps are which ----

    /** Apps with an icon, plus all browsers, minus the ones that must never be hidden. */
    private fun switchable(): Set<String> =
        query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)).packages() +
            browsers() + touched.filter { appInfo(it) != null } - neverHide()

    private fun browsers(): Set<String> = listOf("http", "https").flatMap { scheme ->
        query(
            Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        )
    }.packages()

    /** Hiding any of these could break calls, typing, accessibility or the phone itself. */
    private fun neverHide(): Set<String> {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val phone = system(Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))) +
            setOfNotNull(telecom.defaultDialerPackage, telecom.systemDialerPackage)
        val home = system(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        val keyboards = context.getSystemService(InputMethodManager::class.java)
            .inputMethodList.map { it.packageName }
        val accessibility = context.getSystemService(AccessibilityManager::class.java)
            .installedAccessibilityServiceList.map { it.resolveInfo.serviceInfo.packageName }
        val core = query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
            .filter { it.uid % 100_000 < Process.FIRST_APPLICATION_UID }.packages()
        return phone + home + keyboards.filter(::isSystem) + accessibility.filter(::isSystem) + core +
            system(Intent(Settings.ACTION_SETTINGS)) + context.packageName
    }

    private fun presetPackages(): Set<String> =
        preset.kinds.flatMap(::packagesFor).toSet() - browsers() + preset.packages - preset.hide

    /** Only built-in apps count, so an installed app can't claim to be the calendar. */
    private fun packagesFor(kind: String): Set<String> = when (kind) {
        "messages" -> system(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))) +
            setOfNotNull(Telephony.Sms.getDefaultSmsPackage(context))
        "contacts" -> category(Intent.CATEGORY_APP_CONTACTS)
        "clock" -> system(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        "calculator" -> category(Intent.CATEGORY_APP_CALCULATOR)
        "calendar" -> category(Intent.CATEGORY_APP_CALENDAR)
        "camera" -> system(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        "photos" -> category(Intent.CATEGORY_APP_GALLERY)
        else -> error("Unknown kind: $kind")
    }

    private fun category(name: String) = system(Intent(Intent.ACTION_MAIN).addCategory(name))

    private fun system(intent: Intent) = query(intent).packages().filter(::isSystem).toSet()

    private fun isSystem(pkg: String) =
        appInfo(pkg)?.let { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 } ?: false

    private fun List<ApplicationInfo>.packages() = map { it.packageName }.toSet()

    /** MATCH_UNINSTALLED_PACKAGES is what makes apps that are already hidden show up. */
    private fun query(intent: Intent): List<ApplicationInfo> =
        pm.queryIntentActivities(
            intent, PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES
        ).map { it.activityInfo.applicationInfo }

    private fun appInfo(pkg: String): ApplicationInfo? = try {
        pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    // ---- Storage and the pause alarm ----

    private fun save(key: String, value: Set<String>) {
        check(prefs.edit().putStringSet(key, value).commit()) { "Could not save" }
    }

    private fun clearPause() {
        alarms.cancel(alarmIntent())
        prefs.edit().remove("pauseEnds").remove("pauseBoot").commit()
    }

    private fun setAlarm(at: Long) =
        alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent())

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, EnforceReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun <T> locked(block: () -> T): T = synchronized(LOCK, block)

    private companion object { val LOCK = Any() }
}
