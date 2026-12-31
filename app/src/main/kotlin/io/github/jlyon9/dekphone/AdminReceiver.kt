package io.github.jlyon9.dekphone

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.concurrent.thread

class AdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        Log.i(TAG, "Setup complete. Could not hide: ${Policy(context).hideBrowsersDuringSetup()}")
    }
}

/** Puts the rules back at boot, when a pause runs out, and after this app is updated. */
class EnforceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread {
            try {
                Log.i(TAG, "Enforce (${intent.action ?: "pause over"}). Not changed: ${Policy(context).enforce()}")
            } catch (e: Exception) {
                Log.e(TAG, "Enforce failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}

const val TAG = "dek"
