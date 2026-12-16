package com.stillon.app.domain.extract

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

class RuleBasedEventExtractor(
  private val zoneId: ZoneId = ZoneId.systemDefault(),
) : EventExtractor {

  override suspend fun extract(
    message: IncomingMessage,
    existingTitles: List<String>,
  ): ExtractionResult {
    val trimmed = message.text.trim()
    if (trimmed.isBlank()) {
      return noneResult("Empty message")
    }
    if (trimmed.none { it.isLetterOrDigit() }) {
      return noneResult("Emoji or punctuation only")
    }

    // Strip common notification edit markers and bound very long forwards to prevent regex stalls.
    val raw =
      trimmed
        .replace(EDITED_SUFFIX_PATTERN, "")
        .trim()
        .let { if (it.length > 1000) it.take(1000) else it }

    val normalized = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
    if (DELETED_MESSAGE_PATTERNS.any { it.containsMatchIn(normalized) }) {
      return noneResult("Deleted message notification")
    }

    val baseDate = Instant.ofEpochMilli(message.timestampMs).atZone(zoneId).toLocalDate()

    if (isPureChatter(normalized)) {
      return noneResult("Casual chatter without schedule or plan cues")
    }

    val hasCancelCue = CANCEL_PATTERNS.any { it.containsMatchIn(normalized) }
    val hasChangeCue = CHANGE_PATTERNS.any { it.containsMatchIn(normalized) }
    val hasUncertaintyCue = UNCERTAINTY_PATTERNS.any { it.containsMatchIn(normalized) }
    val hasVagueTimeCue = VAGUE_TIME_PATTERNS.any { it.containsMatchIn(normalized) }

    val extractedDate = extractDateIso(normalized, baseDate, preferFutureOnSameDay = hasChangeCue)
    val extractedTime = extractTime24(normalized, preferUpdatedTarget = hasChangeCue)
    val extractedVenue = extractVenue(raw, preferUpdatedTarget = hasChangeCue)
    val hasEventKeyword = EVENT_KEYWORDS.any { it.containsMatchIn(normalized) }
    val hasScheduleDetails = extractedDate != null || extractedTime != null || extractedVenue != null

    val action =
      when {
        hasCancelCue && (hasEventKeyword || existingTitles.isNotEmpty() || hasScheduleDetails) ->
          ExtractionAction.CANCELLED
        hasChangeCue && (hasScheduleDetails || hasEventKeyword || existingTitles.isNotEmpty()) ->
          ExtractionAction.CHANGED
        hasEventKeyword && hasScheduleDetails -> ExtractionAction.NEW
        hasEventKeyword && looksLikeCommitmentAnnouncement(normalized) -> ExtractionAction.NEW
        (extractedDate != null && extractedTime != null) -> ExtractionAction.NEW
        else -> ExtractionAction.NONE
      }

    if (action == ExtractionAction.NONE) {
      return noneResult("No actionable commitment or plan change detected")
    }

    // Question-only messages like "is the review at 10 AM?" should not overwrite plans silently.
    val isQuestionOnly =
      raw.trimEnd().endsWith("?") &&
        !hasChangeCue &&
        !hasCancelCue &&
        QUESTION_START_PATTERN.containsMatchIn(normalized)
    if (isQuestionOnly) {
      return ExtractionResult(
        isPlanRelated = true,
        action = ExtractionAction.NEW,
        title = extractTitle(raw, existingTitles, allowExistingOverride = false),
        dateIso = extractedDate,
        time24 = extractedTime,
        venue = extractedVenue,
        confidence = 0.42f,
        reason = "Message is phrased as a question; needs confirmation",
        source = ExtractorSource.RULE_BASED,
      )
    }

    val title = extractTitle(raw, existingTitles, allowExistingOverride = action != ExtractionAction.NEW)
    val isPastDate =
      extractedDate != null &&
        runCatching { LocalDate.parse(extractedDate).isBefore(baseDate) }.getOrDefault(false)
    val confidence =
      computeConfidence(
        action = action,
        title = title,
        dateIso = extractedDate,
        time24 = extractedTime,
        venue = extractedVenue,
        hasEventKeyword = hasEventKeyword,
        hasUncertaintyCue = hasUncertaintyCue,
        hasVagueTimeCue = hasVagueTimeCue,
        hasMultipleTimes = hasMultipleAmbiguousTimes(normalized, hasChangeCue),
        isPastDate = isPastDate,
        rawText = raw,
      )

    val reason = buildString {
      append("Rule-based ${action.name.lowercase(Locale.ROOT)}")
      if (hasUncertaintyCue) append(" (tentative wording)")
      if (hasVagueTimeCue) append(" (vague time/date)")
      if (isPastDate) append(" (past date reference)")
      if (title.isNullOrBlank()) append(" (missing clear subject)")
    }

    return ExtractionResult(
      isPlanRelated = true,
      action = action,
      title = title,
      dateIso = extractedDate,
      time24 = extractedTime,
      venue = extractedVenue,
      confidence = confidence,
      reason = reason,
      source = ExtractorSource.RULE_BASED,
    )
  }

  private fun isPureChatter(normalized: String): Boolean {
    if (EXACT_CHATTER.contains(normalized.trim('.', '!', '?', ' '))) return true
    val hasAnyCue =
      CANCEL_PATTERNS.any { it.containsMatchIn(normalized) } ||
        CHANGE_PATTERNS.any { it.containsMatchIn(normalized) } ||
        EVENT_KEYWORDS.any { it.containsMatchIn(normalized) } ||
        TIME_PATTERN.containsMatchIn(normalized) ||
        RELATIVE_DAY_CUE.containsMatchIn(normalized)
    if (!hasAnyCue) return true
    return false
  }

  private fun looksLikeCommitmentAnnouncement(normalized: String): Boolean {
    return ANNOUNCEMENT_PATTERN.containsMatchIn(normalized) ||
      normalized.contains("tomorrow") ||
      normalized.contains("today") ||
      normalized.contains("naalaiku")
  }

  private fun extractDateIso(
    normalized: String,
    baseDate: LocalDate,
    preferFutureOnSameDay: Boolean,
  ): String? {
    // Check explicit ISO date YYYY-MM-DD
    ISO_DATE_PATTERN.find(normalized)?.let { match ->
      runCatching { LocalDate.parse(match.value) }.getOrNull()?.let { return it.toString() }
    }

    // Check dd/MM(/yyyy) or dd-MM(-yyyy)
    NUMERIC_DATE_PATTERN.find(normalized)?.let { match ->
      val day = match.groupValues[1].toIntOrNull()
      val month = match.groupValues[2].toIntOrNull()
      val yearRaw = match.groupValues[3].toIntOrNull()
      if (day != null && month != null && month in 1..12 && day in 1..31) {
        val year =
          when {
            yearRaw == null -> baseDate.year
            yearRaw < 100 -> 2000 + yearRaw
            else -> yearRaw
          }
        runCatching { LocalDate.of(year, month, day) }
          .getOrNull()
          ?.let { candidate ->
            val adjusted =
              if (yearRaw == null && candidate.isBefore(baseDate.minusDays(1))) {
                candidate.plusYears(1)
              } else {
                candidate
              }
            return adjusted.toString()
          }
      }
    }

    // Check month-name dates like "18 Dec" or "Dec 18"
    DAY_MONTH_PATTERN.find(normalized)?.let { match ->
      val day = match.groupValues[1].toIntOrNull()
      val month = parseMonth(match.groupValues[2])
      if (day != null && month != null) {
        return resolveMonthDay(baseDate, month, day)?.toString()
      }
    }
    MONTH_DAY_PATTERN.find(normalized)?.let { match ->
      val month = parseMonth(match.groupValues[1])
      val day = match.groupValues[2].toIntOrNull()
      if (day != null && month != null) {
        return resolveMonthDay(baseDate, month, day)?.toString()
      }
    }

    // Relative days (English + Tanglish)
    if (DAY_AFTER_TOMORROW_PATTERN.containsMatchIn(normalized)) {
      return baseDate.plusDays(2).toString()
    }
    if (TOMORROW_PATTERN.containsMatchIn(normalized)) {
      return baseDate.plusDays(1).toString()
    }
    if (TODAY_PATTERN.containsMatchIn(normalized)) {
      return baseDate.toString()
    }

    // Weekday names (if "from Friday to Monday", prefer the last/target weekday when changed)
    val weekdayMatches = WEEKDAY_PATTERN.findAll(normalized).toList()
    if (weekdayMatches.isNotEmpty()) {
      val chosenMatch = if (preferFutureOnSameDay) weekdayMatches.last() else weekdayMatches.first()
      val isNextPrefix = chosenMatch.groupValues[1].isNotBlank()
      val dow = parseDayOfWeek(chosenMatch.groupValues[2])
      if (dow != null) {
        val resolved =
          when {
            isNextPrefix -> baseDate.with(TemporalAdjusters.next(dow))
            preferFutureOnSameDay && baseDate.dayOfWeek == dow ->
              baseDate.with(TemporalAdjusters.next(dow))
            else -> baseDate.with(TemporalAdjusters.nextOrSame(dow))
          }
        return resolved.toString()
      }
    }

    return null
  }

  private fun resolveMonthDay(baseDate: LocalDate, month: Month, day: Int): LocalDate? {
    val thisYear = runCatching { LocalDate.of(baseDate.year, month, day) }.getOrNull() ?: return null
    return if (thisYear.isBefore(baseDate.minusDays(7))) thisYear.plusYears(1) else thisYear
  }

  private fun extractTime24(normalized: String, preferUpdatedTarget: Boolean): String? {
    val matches = mutableListOf<Pair<Int, String>>()

    TIME_PATTERN.findAll(normalized).forEach { match ->
      val hourRaw = match.groupValues[1].toIntOrNull() ?: return@forEach
      val minuteRaw =
        match.groupValues[2]
          .ifEmpty { match.groupValues[4] }
          .takeIf { it.isNotEmpty() }
          ?.toIntOrNull() ?: 0
      val meridiem =
        match.groupValues[3]
          .ifEmpty { match.groupValues[5] }
          .lowercase(Locale.ROOT)
      val tamilMani = match.groupValues[6].lowercase(Locale.ROOT)

      if (minuteRaw !in 0..59) return@forEach
      val hour24 =
        when {
          meridiem.startsWith("a") -> if (hourRaw == 12) 0 else hourRaw
          meridiem.startsWith("p") -> if (hourRaw == 12) 12 else hourRaw + 12
          tamilMani.isNotEmpty() -> {
            // In Indian/Tanglish schedule phrasing, 1..7 mani without AM/PM usually means PM, 8..11 means AM
            when {
              hourRaw in 1..7 -> hourRaw + 12
              hourRaw in 8..12 -> hourRaw
              else -> hourRaw
            }
          }
          else -> hourRaw
        }
      if (hour24 in 0..23) {
        matches += match.range.first to LocalTime.of(hour24, minuteRaw).format(TIME_FORMATTER)
      }
    }

    if (NOON_PATTERN.containsMatchIn(normalized)) {
      matches += (NOON_PATTERN.find(normalized)?.range?.first ?: 0) to "12:00"
    }

    if (matches.isEmpty()) return null
    val sorted = matches.sortedBy { it.first }
    return if (preferUpdatedTarget) sorted.last().second else sorted.first().second
  }

  private fun hasMultipleAmbiguousTimes(normalized: String, hasChangeCue: Boolean): Boolean {
    if (TIME_OR_TIME_PATTERN.containsMatchIn(normalized)) return true
    if (!hasChangeCue) return false
    return false
  }

  private fun extractVenue(raw: String, preferUpdatedTarget: Boolean): String? {
    if (preferUpdatedTarget) {
      UPDATED_VENUE_PATTERN.findAll(raw).lastOrNull()?.let { match ->
        val cleaned = cleanVenue(match.groupValues[1])
        if (cleaned != null) return cleaned
      }
    }

    EXPLICIT_VENUE_PATTERN.findAll(raw).toList().let { matches ->
      val chosen = if (preferUpdatedTarget) matches.lastOrNull() else matches.firstOrNull()
      if (chosen != null) {
        val cleaned = cleanVenue(chosen.groupValues[1])
        if (cleaned != null) return cleaned
      }
    }

    PLATFORM_VENUE_PATTERN.findAll(raw).toList().let { matches ->
      val chosen = if (preferUpdatedTarget) matches.lastOrNull() else matches.firstOrNull()
      if (chosen != null) return chosen.value.trim().replaceFirstChar { it.uppercase() }
    }

    return null
  }

  private fun cleanVenue(candidate: String): String? {
    val trimmed =
      candidate
        .trim()
        .trimEnd('.', ',', ';', '!', '?')
        .replace(Regex("\\s+(at|on|by|from|for|to)\\s+.*$", RegexOption.IGNORE_CASE), "")
        .trim()
    if (trimmed.length < 2) return null
    val lower = trimmed.lowercase(Locale.ROOT)
    if (
      lower in setOf("today", "tomorrow", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    ) {
      return null
    }
    return trimmed
  }

  private fun extractTitle(
    raw: String,
    existingTitles: List<String>,
    allowExistingOverride: Boolean = true,
  ): String? {
    val lower = raw.lowercase(Locale.ROOT)
    // For updates/cancellations, prefer an existing canonical title mentioned inside noisy phrasing
    if (allowExistingOverride) {
      existingTitles
        .sortedByDescending { it.length }
        .firstOrNull { candidate ->
          val c = candidate.trim().lowercase(Locale.ROOT)
          c.length >= 3 && Regex("\\b${Regex.escape(c)}\\b").containsMatchIn(lower)
        }
        ?.let { return it }
    }

    // Strip leading polite filler or mentions
    var working =
      raw
        .replace(Regex("^\\s*(hey|hi|hello|guys|team|all|fyi|update|note|reminder)[:!,\\s-]+", RegexOption.IGNORE_CASE), "")
        .replace(LEADING_TEMPORAL_PREFIX, "")
        .trim()

    // Cut at change/cancel/schedule preposition markers
    TITLE_CUT_PATTERN.find(working)?.let { cut ->
      if (cut.range.first >= 2) {
        working = working.substring(0, cut.range.first)
      }
    }

    // Remove Tamil suffixes attached before shift/cancel if left at the end
    working =
      working
        .replace(LEADING_TEMPORAL_PREFIX, "")
        .replace(
          Regex(
            "\\b(today|tomorrow|tmrw|naalaiku|nalaiku|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)\\b.*$",
            RegexOption.IGNORE_CASE,
          ),
          "",
        )
        .replace(Regex("\\b(ku|la|oda|nu)\\b\\s*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\b(is|are|was|has been|got|will be|aayiduchu|aachu)\\b\\s*$", RegexOption.IGNORE_CASE), "")
        .trim(' ', ':', '-', ',', '.', '!', '?')

    if (working.length in 2..60 && !GENERIC_PRONOUNS.contains(working.lowercase(Locale.ROOT))) {
      return toReadableTitle(working)
    }

    // Fallback: locate strongest event keyword with optional preceding modifier
    EVENT_SUBJECT_PATTERN.find(raw)?.let { match ->
      val cleaned = match.value.trim().replace(LEADING_TEMPORAL_PREFIX, "").trim()
      if (cleaned.length >= 2) return toReadableTitle(cleaned)
    }

    return null
  }

  private fun toReadableTitle(text: String): String =
    text
      .split(Regex("\\s+"))
      .filter { it.isNotBlank() }
      .joinToString(" ") { word ->
        if (word.all { it.isUpperCase() } && word.length <= 5) {
          word
        } else {
          word.replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) }
        }
      }

  private fun computeConfidence(
    action: ExtractionAction,
    title: String?,
    dateIso: String?,
    time24: String?,
    venue: String?,
    hasEventKeyword: Boolean,
    hasUncertaintyCue: Boolean,
    hasVagueTimeCue: Boolean,
    hasMultipleTimes: Boolean,
    isPastDate: Boolean,
    rawText: String,
  ): Float {
    var score = 0.50f
    if (!title.isNullOrBlank()) score += 0.18f
    if (hasEventKeyword) score += 0.12f
    if (dateIso != null) score += 0.12f
    if (time24 != null) score += 0.12f
    if (venue != null) score += 0.08f
    if (action == ExtractionAction.CANCELLED) score += 0.15f
    if (action == ExtractionAction.CHANGED && (dateIso != null || time24 != null || venue != null)) {
      score += 0.10f
    }

    if (hasUncertaintyCue) score -= 0.40f
    if (hasVagueTimeCue && dateIso == null && time24 == null && venue == null) score -= 0.35f
    if (hasMultipleTimes) score -= 0.45f
    if (isPastDate) score -= 0.35f
    if (action == ExtractionAction.CHANGED && dateIso == null && time24 == null && venue == null) {
      score -= 0.25f
    }
    if (rawText.trimEnd().endsWith("?")) score -= 0.25f
    if (title.isNullOrBlank()) score -= 0.15f

    val cappedMax = if (hasUncertaintyCue || hasMultipleTimes || isPastDate) 0.55f else 0.98f
    return score.coerceIn(0.05f, cappedMax)
  }

  private fun parseDayOfWeek(token: String): DayOfWeek? =
    when (token.lowercase(Locale.ROOT).take(3)) {
      "mon" -> DayOfWeek.MONDAY
      "tue" -> DayOfWeek.TUESDAY
      "wed" -> DayOfWeek.WEDNESDAY
      "thu" -> DayOfWeek.THURSDAY
      "fri" -> DayOfWeek.FRIDAY
      "sat" -> DayOfWeek.SATURDAY
      "sun" -> DayOfWeek.SUNDAY
      else -> null
    }

  private fun parseMonth(token: String): Month? =
    when (token.lowercase(Locale.ROOT).take(3)) {
      "jan" -> Month.JANUARY
      "feb" -> Month.FEBRUARY
      "mar" -> Month.MARCH
      "apr" -> Month.APRIL
      "may" -> Month.MAY
      "jun" -> Month.JUNE
      "jul" -> Month.JULY
      "aug" -> Month.AUGUST
      "sep" -> Month.SEPTEMBER
      "oct" -> Month.OCTOBER
      "nov" -> Month.NOVEMBER
      "dec" -> Month.DECEMBER
      else -> null
    }

  private fun noneResult(reason: String) =
    ExtractionResult(
      isPlanRelated = false,
      action = ExtractionAction.NONE,
      confidence = 0f,
      reason = reason,
      source = ExtractorSource.RULE_BASED,
    )

  companion object {
    private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    private val EXACT_CHATTER =
      setOf(
        "ok",
        "okay",
        "k",
        "kk",
        "noted",
        "thanks",
        "thank you",
        "thx",
        "gm",
        "good morning",
        "gn",
        "good night",
        "haha",
        "lol",
        "cool",
        "sure",
        "done",
        "sent",
      )

    private val GENERIC_PRONOUNS = setOf("it", "this", "that", "same", "update", "plan")

    private val LEADING_TEMPORAL_PREFIX =
      Regex(
        "^\\s*(?:next\\s+)?(?:today|tonight|tomorrow|tmrw|tmw|naalaiku|nalaiku|innaiku|inniku|iniku|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|tues|wed|thu|thurs|fri|sat|sun)(?:'s)?\\s+",
        RegexOption.IGNORE_CASE,
      )

    private val CANCEL_PATTERNS =
      listOf(
        Regex("\\b(cancel+|canceled|cancelled|called off|call off|scrapped|dropped)\\b"),
        Regex("\\bno\\s+(review|meeting|class|lab|session|standup|demo|lecture|practice)\\b"),
        Regex("\\bnot happening\\b"),
        Regex("\\bcancel\\s*(aayiduchu|ayiduchu|aachu|pannitanga|pannitaanga|agiduchu|panrom)\\b"),
      )

    private val EDITED_SUFFIX_PATTERN = Regex("\\s*(?:\\(edited\\)|\\[edited\\])\\s*$", RegexOption.IGNORE_CASE)

    private val DELETED_MESSAGE_PATTERNS =
      listOf(
        Regex("\\bthis message was deleted\\b"),
        Regex("\\byou deleted this message\\b"),
        Regex("\\bthis message was removed\\b"),
        Regex("^message deleted$"),
      )

    private val CHANGE_PATTERNS =
      listOf(
        Regex("\\b(shift|shifted|postpone|postponed|prepone|preponed|reschedule|rescheduled|reinstated|back on|move|moved|extend|extended|push|pushed|delay|delayed|update|updated|change|changed)\\b"),
        Regex("\\b(instead of|now at|now on|new time|new date|new venue|changed to|moved to|shifted to)\\b"),
        Regex("\\b(shift\\s*(aayiduchu|ayiduchu|aachu|pannitanga|pannitaanga)|postpone\\s*(aayiduchu|aachu)|extend\\s*(aayiduchu|aachu)|maathitanga|maathitaanga|mathitanga|late aagum)\\b"),
      )

    private val UNCERTAINTY_PATTERNS =
      listOf(
        Regex("\\b(maybe|might|probably|tentative|not sure|unsure|let's see|depends|if possible|could be)\\b"),
        Regex("\\b(theriyala|paakalam|parpom)\\b"),
      )

    private val VAGUE_TIME_PATTERNS =
      listOf(
        Regex("\\b(later|sometime|next week|evening|afternoon|morning|soon)\\b"),
      )

    private val QUESTION_START_PATTERN =
      Regex("^(is|are|was|were|will|can|could|should|what time|when is|where is|did|do)\\b")

    private val EVENT_KEYWORDS =
      listOf(
        Regex("\\b(review|meeting|meet|sync|standup|demo|viva|exam|test|quiz|submission|deadline|class|lecture|lab|workshop|seminar|interview|call|session|presentation|practice|rehearsal|match|dinner|lunch|coffee|appointment|hackathon|pitch|sprint|retro|panel|briefing|orientation|training)\\b"),
      )

    private val EVENT_SUBJECT_PATTERN =
      Regex(
        "(?:\\b[A-Za-z0-9&-]+\\s+){0,2}\\b(review|meeting|sync|standup|demo|viva|exam|quiz|submission|deadline|class|lecture|lab|workshop|seminar|interview|call|session|presentation|practice|rehearsal|match|dinner|lunch|appointment|hackathon|pitch|sprint|retro|panel|briefing|orientation|training)\\b",
        RegexOption.IGNORE_CASE,
      )

    private val ANNOUNCEMENT_PATTERN =
      Regex("\\b(scheduled|confirmed|booked|starts|starting|begins|on|at|in)\\b")

    private val ISO_DATE_PATTERN = Regex("\\b(20\\d{2}-\\d{2}-\\d{2})\\b")
    private val NUMERIC_DATE_PATTERN = Regex("\\b(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?\\b")
    private val DAY_MONTH_PATTERN =
      Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)\\b")
    private val MONTH_DAY_PATTERN =
      Regex("\\b(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b")

    private val DAY_AFTER_TOMORROW_PATTERN =
      Regex("\\b(day after tomorrow|naalanniku|nalanniku|naalaikku apparam)\\b")
    private val TOMORROW_PATTERN = Regex("\\b(tomorrow|tmrw|tmw|naalaiku|nalaiku|naalaikku)\\b")
    private val TODAY_PATTERN = Regex("\\b(today|tonight|tdy|innaiku|inniku|iniku)\\b")

    private val WEEKDAY_PATTERN =
      Regex("\\b(next\\s+)?(monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thu|friday|fri|saturday|sat|sunday|sun)\\b")

    private val RELATIVE_DAY_CUE =
      Regex("\\b(today|tonight|tomorrow|tmrw|naalaiku|nalaiku|innaiku|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)\\b")

    private val TIME_PATTERN =
      Regex("\\b([01]?\\d|2[0-3])(?:[:.](\\d{2})\\s*(am|pm)|:(\\d{2})|\\s*(am|pm)|\\s+(mani|maniku))\\b")

    // Group mapping helper: group 1 = hour, group 2 = optional :mm, group 3 or 4 = am/pm, group 5 = mani/maniku
    private val TIME_OR_TIME_PATTERN =
      Regex("\\b\\d{1,2}(?:[:.]\\d{2})?\\s*(?:am|pm)?\\s*(?:or|/)\\s*\\d{1,2}(?:[:.]\\d{2})?\\s*(?:am|pm)\\b")

    private val NOON_PATTERN = Regex("\\b(noon|12 noon)\\b")

    private val UPDATED_VENUE_PATTERN =
      Regex(
        "(?:venue|location|room|hall|place)\\s+(?:changed|moved|shifted|updated)?\\s*to\\s+([A-Za-z0-9][A-Za-z0-9\\s\\-]{1,35})|(?:moved|shifted)\\s+(?:from\\s+[A-Za-z0-9\\s\\-]+?\\s+)?to\\s+((?:room|hall|lab|block|lh|auditorium|seminar hall|conference room|zoom|google meet|meet|teams)[A-Za-z0-9\\s\\-]{0,25})",
        RegexOption.IGNORE_CASE,
      )

    private val EXPLICIT_VENUE_PATTERN =
      Regex(
        "(?:\\b(?:in|at)\\s+)?\\b((?:room|rm|hall|lab|block|lh|seminar hall|conference room|auditorium|office|library|cafeteria)\\s*[-#]?\\s*[A-Za-z0-9]{0,12}(?:\\s+[A-Za-z0-9]{1,10})?)",
        RegexOption.IGNORE_CASE,
      )

    private val PLATFORM_VENUE_PATTERN =
      Regex("\\b(google meet|zoom|ms teams|microsoft teams|teams|online)\\b", RegexOption.IGNORE_CASE)

    private val TITLE_CUT_PATTERN =
      Regex(
        "\\s+(?:is\\s+|are\\s+|has been\\s+|got\\s+)?(?:on|at|in|from|for|back on|scheduled|shifted|postponed|preponed|rescheduled|reinstated|moved|extended|pushed|delayed|updated|changed|cancel+ed|canceled|called off)\\b|\\s+->\\s+",
        RegexOption.IGNORE_CASE,
      )
  }
}
