package io.github.jlyon9.dekphone

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

const val PIN = "1234"
const val CALCULATOR = "com.example.calculator"
const val GAME = "com.example.game"

/** A simulated phone that Dek manages, with two built-in apps. */
class FakePhone {
    val context: Context = RuntimeEnvironment.getApplication()
    val dpm: DevicePolicyManager = context.getSystemService(DevicePolicyManager::class.java)
    val admin = ComponentName(context, AdminReceiver::class.java)
    val policy = Policy(context)
    private var nextUid = 10_100

    init {
        shadowOf(dpm).setDeviceOwner(admin)
        addApp(CALCULATOR, "Calculator")
        addActivity(CALCULATOR, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_CALCULATOR) })
        addApp(GAME, "Game")
    }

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
