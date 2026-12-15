package com.stillon.app.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import com.stillon.app.domain.pipeline.CommitmentPipeline
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object ReminderScheduler {
  const val CHANNEL_ID = "stillon_reminders"
  const val EXTRA_COMMITMENT_ID = "commitment_id"
  const val EXTRA_TITLE = "title"
  const val EXTRA_SCHEDULE_LABEL = "schedule_label"
  const val EXTRA_CHAT_LABEL = "chat_label"
  const val EXTRA_STATUS_LABEL = "status_label"

  private const val LEAD_MINUTES = 30L

  fun ensureChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val existing = manager.getNotificationChannel(CHANNEL_ID)
    if (existing != null) return
    val channel =
      NotificationChannel(
        CHANNEL_ID,
        "Plan Reminders",
        NotificationManager.IMPORTANCE_DEFAULT,
      ).apply {
        description = "Local reminders scheduled 30 minutes before tracked commitments"
      }
    manager.createNotificationChannel(channel)
  }

  fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

  fun syncForCommitment(
    context: Context,
    commitment: CommitmentEntity,
    remindersEnabled: Boolean = true,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
  ) {
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    val pendingIntent = buildPendingIntent(context, commitment)

    if (!remindersEnabled || commitment.status == CommitmentStatus.CANCELLED) {
      alarmManager.cancel(pendingIntent)
      pendingIntent.cancel()
      return
    }

    val triggerAtMs = computeTriggerEpochMs(commitment, zoneId)
    if (triggerAtMs == null || triggerAtMs <= nowMs) {
      alarmManager.cancel(pendingIntent)
      pendingIntent.cancel()
      return
    }

    ensureChannel(context)
    // Use battery-friendly inexact idle-capable alarms so we don't require SCHEDULE_EXACT_ALARM
    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
  }

  fun cancelForCommitment(context: Context, commitment: CommitmentEntity) {
    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
    val pendingIntent = buildPendingIntent(context, commitment)
    alarmManager.cancel(pendingIntent)
    pendingIntent.cancel()
  }

  fun syncAll(
    context: Context,
    commitments: List<CommitmentEntity>,
    remindersEnabled: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
  ) {
    commitments.forEach { commitment ->
      syncForCommitment(context, commitment, remindersEnabled, nowMs, zoneId)
    }
  }

  internal fun computeTriggerEpochMs(
    commitment: CommitmentEntity,
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): Long? {
    val dateIso = commitment.dateIso ?: return null
    val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return null
    val eventTime =
      commitment.time24?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        ?: LocalTime.of(9, 0)
    val eventDateTime = LocalDateTime.of(date, eventTime)
    val triggerDateTime = eventDateTime.minusMinutes(LEAD_MINUTES)
    return triggerDateTime.atZone(zoneId).toInstant().toEpochMilli()
  }

  private fun buildPendingIntent(context: Context, commitment: CommitmentEntity): PendingIntent {
    val scheduleLabel =
      CommitmentPipeline.formatSchedule(commitment.dateIso, commitment.time24, commitment.venue)
    val intent =
      Intent(context, ReminderReceiver::class.java).apply {
        putExtra(EXTRA_COMMITMENT_ID, commitment.id)
        putExtra(EXTRA_TITLE, commitment.title)
        putExtra(EXTRA_SCHEDULE_LABEL, scheduleLabel)
        putExtra(EXTRA_CHAT_LABEL, commitment.chatLabel)
        putExtra(EXTRA_STATUS_LABEL, commitment.status.name)
      }
    val requestCode = (commitment.id and 0x7FFFFFFFL).toInt().coerceAtLeast(1)
    return PendingIntent.getBroadcast(
      context.applicationContext,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
