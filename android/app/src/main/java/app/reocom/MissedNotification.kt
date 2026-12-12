package app.reocom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.text.format.DateFormat
import java.util.Date

/** "Missed doorbell": posted when a ring goes unanswered, with the picture from the camera; a tap opens the history. */
object MissedNotification {
    private const val CHANNEL = "missed_rings"

    fun show(context: Context, entry: RingHistory.Entry, picture: Bitmap?) {
        // Android 13 and later asks the person first; without a yes, there is simply no notification.
        if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_missed), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, HistoryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val time = DateFormat.getTimeFormat(context).format(Date(entry.id))
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_q_bell)
            .setContentTitle(context.getString(R.string.missed_title))
            .setContentText("${entry.doorbellName} · $time")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
        if (picture != null) builder.setLargeIcon(picture).setStyle(Notification.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as Bitmap?))
        manager.notify((entry.id % Int.MAX_VALUE).toInt(), builder.build())
    }
}
