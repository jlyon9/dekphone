package io.github.jlyon9.dekphone

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager

/** Looks up installed apps by what they do. */
class Apps(private val context: Context) {
    private val pm = context.packageManager

    fun withIcon(): Set<String> = query(LAUNCHER).packages()

    fun browsers(): Set<String> = listOf("http", "https").flatMap { scheme ->
        query(Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://example.com")).addCategory(Intent.CATEGORY_BROWSABLE))
    }.packages()

    /** Hiding any of these could break calls, emergency alerts, typing, accessibility or the phone itself. */
    fun neverHide(): Set<String> {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val phone = system(Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))) +
            setOfNotNull(telecom.defaultDialerPackage, telecom.systemDialerPackage)
        val home = category(Intent.CATEGORY_HOME)
        val settings = system(Intent(Settings.ACTION_SETTINGS))
        val keyboards = context.getSystemService(InputMethodManager::class.java)
            .inputMethodList.map { it.packageName }.filter(::isSystem)
        val accessibility = context.getSystemService(AccessibilityManager::class.java)
            .installedAccessibilityServiceList.map { it.resolveInfo.serviceInfo.packageName }.filter(::isSystem)
        val core = query(LAUNCHER)
            .filter { it.uid % UIDS_PER_USER < Process.FIRST_APPLICATION_UID }.packages()
        return phone + emergency() + home + settings + keyboards + accessibility + core + context.packageName
    }

    /** Apps that show government alerts, or that hold emergency contacts and medical details. */
    private fun emergency(): Set<String> {
        val alerts = EMERGENCY_ALERTS.flatMap { pm.queryBroadcastReceivers(Intent(it), ANY_STATE) }
            .map { it.activityInfo.packageName }.filter(::isSystem)
        return alerts.toSet() + EMERGENCY_HELP.flatMap { system(Intent(it)) }
    }

    fun allowedBy(preset: Preset): Set<String> =
        preset.kinds.flatMap(::ofKind).toSet() - browsers() + preset.packages - preset.hide

    /** Until a parent chooses. Alarms come from the clock app. */
    fun allowedInQuietHours(): Set<String> = ofKind("clock") + ofKind("contacts")

    fun info(pkg: String): ApplicationInfo? = try {
        pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun ofKind(kind: String): Set<String> = when (kind) {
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

    /** Built-in apps only. Otherwise an installed app could claim to be the calendar. */
    private fun system(intent: Intent) = query(intent).packages().filter(::isSystem).toSet()

    private fun isSystem(pkg: String) = info(pkg)?.let { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 } ?: false

    /** Hidden apps only show up with MATCH_UNINSTALLED_PACKAGES. */
    private fun query(intent: Intent): List<ApplicationInfo> =
        pm.queryIntentActivities(intent, ANY_STATE)
            .map { it.activityInfo.applicationInfo }

    private fun List<ApplicationInfo>.packages() = map { it.packageName }.toSet()

    private companion object {
        val LAUNCHER: Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        const val UIDS_PER_USER = 100_000
        const val ANY_STATE = PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES

        /** Android 10 and Android 15 use different names for the same alert. */
        val EMERGENCY_ALERTS = listOf(
            "android.provider.Telephony.SMS_EMERGENCY_CB_RECEIVED",
            "android.provider.action.SMS_EMERGENCY_CB_RECEIVED",
        )
        val EMERGENCY_HELP = listOf(
            "android.telephony.action.EMERGENCY_ASSISTANCE",
            "android.settings.EDIT_EMERGENCY_INFO",
        )
    }
}
