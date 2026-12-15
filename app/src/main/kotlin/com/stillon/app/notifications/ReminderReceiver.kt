package com.stillon.app.notifications

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.stillon.app.MainActivity
import com.stillon.app.R

class ReminderReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (!ReminderScheduler.hasNotificationPermission(context)) return
    ReminderScheduler.ensureChannel(context)

    val commitmentId = intent.getLongExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, 0L)
    val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "Upcoming commitment"
    val scheduleLabel = intent.getStringExtra(ReminderScheduler.EXTRA_SCHEDULE_LABEL) ?: "In 30 minutes"
    val chatLabel = intent.getStringExtra(ReminderScheduler.EXTRA_CHAT_LABEL) ?: ""
    val statusLabel = intent.getStringExtra(ReminderScheduler.EXTRA_STATUS_LABEL) ?: "ACTIVE"

    val contentTitle =
      if (statusLabel == "CHANGED") "$title (Updated)" else title
    val contentText =
      if (chatLabel.isNotBlank()) "$scheduleLabel • $chatLabel" else scheduleLabel

    val openAppIntent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, commitmentId)
      }
    val openPendingIntent =
      PendingIntent.getActivity(
        context,
        commitmentId.toInt().coerceAtLeast(1),
        openAppIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notification =
      NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(contentTitle)
        .setContentText(contentText)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setAutoCancel(true)
        .setContentIntent(openPendingIntent)
        .build()

    val notificationId = (20000L + commitmentId).toInt()
    runCatching { NotificationManagerCompat.from(context).notify(notificationId, notification) }
  }
}
