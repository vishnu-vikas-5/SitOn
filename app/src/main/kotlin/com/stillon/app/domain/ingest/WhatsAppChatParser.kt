package com.stillon.app.domain.ingest

import com.stillon.app.domain.extract.IncomingMessage
import com.stillon.app.notifications.StillOnNotificationListener
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

data class ParsedChatBatch(
  val messages: List<IncomingMessage>,
  val skippedSystemLines: Int,
)

object WhatsAppChatParser {
  // iOS/macOS export: [15/12/2026, 5:10:22 PM] Sender: Text
  private val IOS_LINE =
    Regex("^\\s*[\\u200E\\u200F]*\\[(\\d{1,4}[/-]\\d{1,2}[/-]\\d{2,4}),\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?(?:[\\s\\u202F\\u00A0]*(?:AM|PM|am|pm))?)]\\s*([^:]+?):\\s*(.*)$")

  // Android export: 15/12/2026, 5:10 pm - Sender: Text
  private val ANDROID_LINE =
    Regex("^\\s*[\\u200E\\u200F]*(\\d{1,4}[/-]\\d{1,2}[/-]\\d{2,4}),\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?(?:[\\s\\u202F\\u00A0]*(?:AM|PM|am|pm))?)\\s*-\\s*([^:]+?):\\s*(.*)$")

  // System event without sender colon, e.g. 15/12/26, 5:00 pm - Messages and calls are end-to-end encrypted.
  private val TIMESTAMPED_SYSTEM_LINE =
    Regex("^\\s*[\\u200E\\u200F]*(?:\\[)?\\d{1,4}[/-]\\d{1,2}[/-]\\d{2,4},\\s*\\d{1,2}:\\d{2}.*?(?:]|-)\\s*[^:]+$")

  private val IGNORED_BODIES =
    listOf(
      "messages and calls are end-to-end encrypted",
      "<media omitted>",
      "image omitted",
      "video omitted",
      "audio omitted",
      "sticker omitted",
      "document omitted",
      "this message was deleted",
      "you deleted this message",
      "null",
    )

  fun inferChatLabelFromFilename(fileName: String?): String? {
    if (fileName.isNullOrBlank()) return null
    val noExt = fileName.substringBeforeLast('.').trim()
    val whatsappPrefix = "WhatsApp Chat with "
    val stripped =
      when {
        noExt.startsWith(whatsappPrefix, ignoreCase = true) ->
          noExt.substring(whatsappPrefix.length).trim()
        noExt.equals("_chat", ignoreCase = true) -> ""
        else -> noExt
      }
    return stripped.takeIf { it.isNotBlank() }
  }

  fun parse(
    rawText: String,
    chatTitle: String,
    appPackage: String = "com.whatsapp",
    fallbackTimestampMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): ParsedChatBatch {
    val cleanChat = chatTitle.trim().ifBlank { "Imported Chat" }
    val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
    val lines = normalized.split('\n')

    val parsed = mutableListOf<IncomingMessage>()
    var skippedSystem = 0
    var fallbackSeq = 0
    var lastWasExportLine = false

    for (rawLine in lines) {
      val line = rawLine.replace("\u200E", "").replace("\u200F", "").trimEnd()
      if (line.isBlank()) continue

      val iosMatch = IOS_LINE.matchEntire(line)
      val androidMatch = if (iosMatch == null) ANDROID_LINE.matchEntire(line) else null
      val match = iosMatch ?: androidMatch

      if (match != null) {
        val dateStr = match.groupValues[1]
        val timeStr = match.groupValues[2]
        val sender = match.groupValues[3].trim()
        val body = match.groupValues[4].trim()
        if (isIgnoredBody(body)) {
          skippedSystem++
          lastWasExportLine = false
          continue
        }
        val ts = parseExportTimestamp(dateStr, timeStr, zoneId) ?: (fallbackTimestampMs + (fallbackSeq++ * 1000L))
        parsed +=
          IncomingMessage(
            appPackage = appPackage,
            chatTitle = cleanChat,
            sender = sender.ifBlank { cleanChat },
            text = body,
            timestampMs = ts,
          )
        lastWasExportLine = true
        continue
      }

      if (TIMESTAMPED_SYSTEM_LINE.matches(line)) {
        skippedSystem++
        lastWasExportLine = false
        continue
      }

      // Only treat non-prefixed lines as multi-line continuations of a structured WhatsApp export line.
      val trimmed = line.trim()
      if (lastWasExportLine && parsed.isNotEmpty() && !hasPlainSenderPrefix(trimmed)) {
        val last = parsed.removeAt(parsed.lastIndex)
        val joined = "${last.text}\n$trimmed".trim()
        parsed += last.copy(text = joined)
      } else {
        lastWasExportLine = false
        val (sender, body) = StillOnNotificationListener.splitSenderPrefix(trimmed, cleanChat)
        if (isIgnoredBody(body)) {
          skippedSystem++
          continue
        }
        parsed +=
          IncomingMessage(
            appPackage = appPackage,
            chatTitle = cleanChat,
            sender = sender,
            text = body,
            timestampMs = fallbackTimestampMs + (fallbackSeq++ * 1000L),
          )
      }
    }

    return ParsedChatBatch(
      messages = parsed.sortedBy { it.timestampMs },
      skippedSystemLines = skippedSystem,
    )
  }

  private fun hasPlainSenderPrefix(line: String): Boolean {
    val idx = line.indexOf(':')
    if (idx !in 1..28) return false
    val prefix = line.substring(0, idx).trim()
    val body = line.substring(idx + 1).trim()
    return prefix.any { it.isLetter() } && body.isNotEmpty()
  }

  private fun isIgnoredBody(body: String): Boolean {
    val lower = body.trim().lowercase(Locale.ROOT)
    if (lower.isEmpty()) return true
    return IGNORED_BODIES.any { lower.contains(it) }
  }

  internal fun parseExportTimestamp(dateStr: String, timeStr: String, zoneId: ZoneId): Long? {
    val date = parseFlexibleDate(dateStr) ?: return null
    val time = parseFlexibleTime(timeStr) ?: LocalTime.of(9, 0)
    return runCatching { LocalDateTime.of(date, time).atZone(zoneId).toInstant().toEpochMilli() }
      .getOrNull()
  }

  private fun parseFlexibleDate(raw: String): LocalDate? {
    val parts = raw.trim().split('/', '-').mapNotNull { it.toIntOrNull() }
    if (parts.size != 3) return null
    return runCatching {
      val (year, month, day) =
        if (parts[0] >= 1000) {
          Triple(parts[0], parts[1], parts[2])
        } else {
          val yr = if (parts[2] < 100) 2000 + parts[2] else parts[2]
          if (parts[0] > 12) {
            Triple(yr, parts[1], parts[0])
          } else if (parts[1] > 12) {
            Triple(yr, parts[0], parts[1])
          } else {
            // WhatsApp India/global default is DD/MM/YY(YY)
            Triple(yr, parts[1], parts[0])
          }
        }
      LocalDate.of(year, month, day)
    }.getOrNull()
  }

  private fun parseFlexibleTime(raw: String): LocalTime? {
    val cleaned = raw.replace('\u202F', ' ').replace('\u00A0', ' ').trim().uppercase(Locale.ROOT)
    val amPm =
      when {
        cleaned.endsWith("AM") -> "AM"
        cleaned.endsWith("PM") -> "PM"
        else -> null
      }
    val numeric =
      cleaned.removeSuffix("AM").removeSuffix("PM").trim()
    val parts = numeric.split(':').mapNotNull { it.toIntOrNull() }
    if (parts.size < 2) return null
    var hour = parts[0]
    val minute = parts[1]
    val second = parts.getOrElse(2) { 0 }
    if (amPm == "AM" && hour == 12) hour = 0
    if (amPm == "PM" && hour in 1..11) hour += 12
    return runCatching { LocalTime.of(hour, minute, second) }.getOrNull()
  }
}
