package io.github.jlyon9.dekphone

import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import android.os.SystemClock
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowUsageStatsManager
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

const val PIN = "1234"
const val CALCULATOR = "com.example.calculator"
const val GAME = "com.example.game"

/** A simulated phone that Dek manages, with two built-in apps. */
class FakePhone {
    val context: Context = RuntimeEnvironment.getApplication()
    val dpm: DevicePolicyManager = context.getSystemService(DevicePolicyManager::class.java)
    val admin = ComponentName(context, AdminReceiver::class.java)
    /** Starts at noon, and moves with the simulated clock. */
    private val clock = {
        LocalDate.of(2026, 1, 15).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() +
            SystemClock.elapsedRealtime()
    }
    val policy = Policy(context, clock)
    private var nextUid = 10_100

    init {
        shadowOf(dpm).setDeviceOwner(admin)
        addApp(CALCULATOR, "Calculator")
        addActivity(CALCULATOR, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_CALCULATOR) })
        addApp(GAME, "Game")
    }

    fun isClosed(pkg: String) = dpm.isPackageSuspended(admin, pkg)

    fun allowUsageAccess(on: Boolean) = shadowOf(context.getSystemService(AppOpsManager::class.java)).setMode(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        if (on) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED,
    )

    /** Opens an app, waits, then closes it. */
    fun use(pkg: String, minutes: Long) {
        val usage = shadowOf(context.getSystemService(UsageStatsManager::class.java))
        usage.addEvent(event(pkg, Event.ACTIVITY_RESUMED))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes))
        usage.addEvent(event(pkg, Event.ACTIVITY_PAUSED))
    }

    private fun event(pkg: String, type: Int) =
        ShadowUsageStatsManager.EventBuilder.buildEvent().setPackage(pkg).setTimeStamp(clock()).setEventType(type).build()

    fun sleepUntilTomorrow() = ShadowSystemClock.advanceBy(Duration.ofDays(1))

    fun isHidden(pkg: String) = dpm.isApplicationHidden(admin, pkg)

    /** Adds a built-in app with an icon. */
    fun addApp(pkg: String, label: String) {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = label
                uid = nextUid++
                flags = ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_SYSTEM
            }
        })
        addActivity(pkg, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    fun addActivity(pkg: String, filter: IntentFilter) {
        val activity = ComponentName(pkg, "$pkg.Main")
        shadowOf(context.packageManager).addActivityIfNotPresent(activity)
        shadowOf(context.packageManager).addIntentFilterForActivity(activity, filter)
    }

    fun addReceiver(pkg: String, filter: IntentFilter) {
        val receiver = ComponentName(pkg, "$pkg.Receiver")
        shadowOf(context.packageManager).addReceiverIfNotPresent(receiver)
        shadowOf(context.packageManager).addIntentFilterForReceiver(receiver, filter)
    }
}
