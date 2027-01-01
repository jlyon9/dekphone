package io.github.jlyon9.dekphone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

/** Shows the time left while Dek is paused. */
class PauseNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun show(left: Long, end: PendingIntent) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_pause), NotificationManager.IMPORTANCE_LOW)
        )
        val icon = Icon.createWithResource(context, R.drawable.ic_notification)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(icon)
                .setColor(context.getColor(R.color.accent))
                .setContentTitle(context.getString(R.string.title_paused))
                .setContentText(context.getString(R.string.pause_about))
                .setWhen(System.currentTimeMillis() + left)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setTimeoutAfter(left)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(icon, context.getString(R.string.end_pause), end).build())
                .build(),
        )
    }

    fun cancel() = manager.cancel(ID)

    private companion object {
        const val CHANNEL = "pause"
        const val ID = 1
    }
}
