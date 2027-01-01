package io.github.jlyon9.dekphone

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.concurrent.thread

const val TAG = "dek"

class AdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        Log.i(TAG, "Setup complete. Could not hide: ${Policy(context).hideBrowsersDuringSetup()}")
    }
}

/** Runs at boot, when a pause or a daily limit runs out, when the clock changes, and after Dek is updated. */
class EnforceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread {
            try {
                val policy = Policy(context)
                val failed = when (intent.action) {
                    END_PAUSE -> policy.endPause()
                    CHECK_LIMITS, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> policy.checkLimits()
                    else -> policy.enforce()
                }
                Log.i(TAG, "${intent.action ?: "Pause over"}. Not changed: $failed")
            } catch (e: Exception) {
                Log.e(TAG, "Enforce failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val END_PAUSE = "io.github.jlyon9.dekphone.END_PAUSE"
        const val CHECK_LIMITS = "io.github.jlyon9.dekphone.CHECK_LIMITS"
    }
}
