package com.stillon.app.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.stillon.app.StillOnApp
import com.stillon.app.domain.extract.IncomingMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class StillOnNotificationListener : NotificationListenerService() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onListenerDisconnected() {
    super.onListenerDisconnected()
    requestRebindSafely(applicationContext)
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (sbn == null) return
    val packageName = sbn.packageName ?: return
    if (packageName == applicationContext.packageName) return

    val notification = sbn.notification ?: return
    // WhatsApp and other messengers emit a GROUP_SUMMARY notification ("5 messages from 2 chats")
    // alongside per-conversation MessagingStyle notifications; skip the summary to avoid noise.
    if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

    val extractedMessages = extractMessagesFromNotification(packageName, notification, sbn.postTime)
    if (extractedMessages.isEmpty()) return

    val app = applicationContext as? StillOnApp ?: return
    serviceScope.launch {
      app.repository.ensureDefaultAppsSeeded()
      val strictChatFilter = app.settingsStore.settings.value.filterChatsStrictly
      for (incoming in extractedMessages) {
        val allowed =
          app.repository.isMessageAllowed(
            appPackage = incoming.appPackage,
            chatTitle = incoming.chatTitle,
            strictChatFilter = strictChatFilter,
          )
        if (!allowed) continue
        app.pipeline.processIncomingMessage(incoming)
      }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    serviceScope.cancel()
  }

  companion object {
    fun requestRebindSafely(context: Context) {
      if (NotificationAccessHelper.isNotificationAccessEnabled(context)) {
        runCatching {
          requestRebind(ComponentName(context, StillOnNotificationListener::class.java))
        }
      }
    }

    internal fun extractMessagesFromNotification(
      packageName: String,
      notification: Notification,
      fallbackTimestampMs: Long,
    ): List<IncomingMessage> {
      val extras = notification.extras ?: return emptyList()
      val fallbackTitle =
        extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
          ?.takeIf { it.isNotEmpty() }
          ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()

      val messagingStyle =
        runCatching {
          NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull()

      if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
        val chatTitle =
          messagingStyle.conversationTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackTitle
        if (chatTitle.isBlank()) return emptyList()

        val selfName = messagingStyle.user.name?.toString()?.trim()
        return messagingStyle.messages.mapNotNull { msg ->
          val text = msg.text?.toString()?.trim().orEmpty()
          if (text.isBlank()) return@mapNotNull null
          val sender =
            msg.person?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: chatTitle
          if (selfName != null && sender == selfName && selfName.equals("You", ignoreCase = true)) {
            return@mapNotNull null
          }
          val ts = if (msg.timestamp > 0L) msg.timestamp else fallbackTimestampMs
          IncomingMessage(
            appPackage = packageName,
            chatTitle = chatTitle,
            sender = sender,
            text = text,
            timestampMs = ts,
          )
        }
      }

      if (fallbackTitle.isBlank()) return emptyList()
      val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
      if (!textLines.isNullOrEmpty()) {
        return textLines.mapNotNull { line ->
          val raw = line?.toString()?.trim().orEmpty()
          if (raw.isBlank()) return@mapNotNull null
          val (sender, body) = splitSenderPrefix(raw, fallbackTitle)
          IncomingMessage(
            appPackage = packageName,
            chatTitle = fallbackTitle,
            sender = sender,
            text = body,
            timestampMs = fallbackTimestampMs,
          )
        }
      }

      val singleText =
        (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
          ?: extras.getCharSequence(Notification.EXTRA_TEXT))
          ?.toString()
          ?.trim()
          .orEmpty()
      if (singleText.isBlank()) return emptyList()

      return listOf(
        IncomingMessage(
          appPackage = packageName,
          chatTitle = fallbackTitle,
          sender = fallbackTitle,
          text = singleText,
          timestampMs = fallbackTimestampMs,
        )
      )
    }

    internal fun splitSenderPrefix(line: String, defaultSender: String): Pair<String, String> {
      val colonIdx = line.indexOf(':')
      if (colonIdx in 1..28) {
        val prefix = line.substring(0, colonIdx).trim()
        val body = line.substring(colonIdx + 1).trim()
        // Avoid splitting times like "10:30 AM"
        if (prefix.any { it.isLetter() } && body.isNotEmpty()) {
          return prefix to body
        }
      }
      return defaultSender to line
    }
  }
}
