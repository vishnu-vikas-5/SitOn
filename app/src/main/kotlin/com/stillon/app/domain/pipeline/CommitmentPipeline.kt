package com.stillon.app.domain.pipeline

import com.stillon.app.data.RoomStillOnRepository
import com.stillon.app.data.StillOnRepository
import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.domain.extract.EventExtractor
import com.stillon.app.domain.extract.ExtractionAction
import com.stillon.app.domain.extract.ExtractionResult
import com.stillon.app.domain.extract.IncomingMessage
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface PipelineOutcome {
  data object DuplicateSkipped : PipelineOutcome

  data class Ignored(val reason: String) : PipelineOutcome

  data class CreatedCommitment(val commitmentId: Long, val title: String) : PipelineOutcome

  data class UpdatedCommitment(val commitmentId: Long, val summary: String) : PipelineOutcome

  data class QueuedForReview(val reviewId: Long, val reason: String) : PipelineOutcome
}

class CommitmentPipeline(
  private val repository: StillOnRepository,
  private val extractor: EventExtractor,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
  private val onCommitmentMutated: (CommitmentEntity) -> Unit = {},
) {

  suspend fun processIncomingMessage(
    message: IncomingMessage,
    bypassDeduplication: Boolean = false,
  ): PipelineOutcome {
    val chatKey = RoomStillOnRepository.buildChatKey(message.appPackage, message.chatTitle)
    if (!bypassDeduplication) {
      val fingerprint = computeFingerprint(chatKey, message)
      val isNew = repository.markMessageProcessedIfNew(fingerprint, message.timestampMs)
      if (!isNew) return PipelineOutcome.DuplicateSkipped
    }

    val existingInChat = repository.getCommitmentsForChat(chatKey)
    val activeInChat = existingInChat.filter { it.status != CommitmentStatus.CANCELLED }
    val cancelledInChat = existingInChat.filter { it.status == CommitmentStatus.CANCELLED }
    val existingTitles = existingInChat.map { it.title }.distinct()

    val extraction = extractor.extract(message, existingTitles)
    if (!extraction.isPlanRelated || extraction.action == ExtractionAction.NONE) {
      return PipelineOutcome.Ignored(extraction.reason.ifBlank { "Not plan-related" })
    }

    return reconcile(message, chatKey, activeInChat, cancelledInChat, extraction)
  }

  private suspend fun reconcile(
    message: IncomingMessage,
    chatKey: String,
    activeInChat: List<CommitmentEntity>,
    cancelledInChat: List<CommitmentEntity>,
    extraction: ExtractionResult,
  ): PipelineOutcome {
    val now = clockMs()
    val candidates = rankCandidates(extraction.title, activeInChat)

    return when (extraction.action) {
      ExtractionAction.NEW -> handleNewAction(message, chatKey, candidates, extraction, now)
      ExtractionAction.CHANGED ->
        handleChangedAction(message, chatKey, activeInChat, cancelledInChat, candidates, extraction, now)
      ExtractionAction.CANCELLED ->
        handleCancelledAction(message, chatKey, activeInChat, cancelledInChat, candidates, extraction, now)
      ExtractionAction.NONE -> PipelineOutcome.Ignored("No action")
    }
  }

  private suspend fun handleNewAction(
    message: IncomingMessage,
    chatKey: String,
    candidates: List<ScoredCandidate>,
    extraction: ExtractionResult,
    now: Long,
  ): PipelineOutcome {
    val title = extraction.title?.takeIf { it.isNotBlank() } ?: "Upcoming Plan"
    val top = candidates.firstOrNull()

    // Check if an existing commitment in this same chat is genuinely the same plan (avoid blocking "Math Exam" under "Exam").
    if (top != null && isSamePlanTitle(title, top.commitment.normalizedTitle)) {
      val existing = top.commitment
      val sameDate = extraction.dateIso == null || extraction.dateIso == existing.dateIso
      val sameTime = extraction.time24 == null || extraction.time24 == existing.time24
      val sameVenue =
        extraction.venue == null ||
          extraction.venue.equals(existing.venue, ignoreCase = true)

      if (sameDate && sameTime && sameVenue) {
        return PipelineOutcome.Ignored("Already tracked: ${existing.title}")
      }

      // A NEW-phrased message with conflicting date/time/venue for an existing plan -> never overwrite silently.
      val reviewId =
        queueReview(
          message = message,
          chatKey = chatKey,
          candidate = existing,
          suggestedTitle = title,
          extraction = extraction,
          reason = "Conflicting schedule details for \"${existing.title}\"",
          now = now,
        )
      return PipelineOutcome.QueuedForReview(reviewId, "Conflicting schedule details")
    }

    if (extraction.confidence < CONFIDENCE_THRESHOLD_NEW ||
      (extraction.dateIso == null && extraction.time24 == null && extraction.venue == null)
    ) {
      val reviewId =
        queueReview(
          message = message,
          chatKey = chatKey,
          candidate = top?.takeIf { it.score >= 0.35f }?.commitment,
          suggestedTitle = title,
          extraction = extraction,
          reason = "Uncertain new plan: ${extraction.reason}",
          now = now,
        )
      return PipelineOutcome.QueuedForReview(reviewId, "Low confidence new plan")
    }

    val entity =
      CommitmentEntity(
        title = title,
        normalizedTitle = normalizeTitle(title),
        dateIso = extraction.dateIso,
        time24 = extraction.time24,
        venue = extraction.venue,
        chatKey = chatKey,
        chatLabel = message.chatTitle.trim(),
        appPackage = message.appPackage,
        status = CommitmentStatus.ACTIVE,
        changeCount = 0,
        lastChangedSummary = null,
        createdAt = now,
        updatedAt = now,
      )
    val commitmentId = repository.insertCommitment(entity)
    onCommitmentMutated(entity.copy(id = commitmentId))
    repository.insertChange(
      CommitmentChangeEntity(
        commitmentId = commitmentId,
        action = ExtractionAction.NEW.name,
        fieldChanged = "CREATED",
        oldValue = null,
        newValue = formatSchedule(entity.dateIso, entity.time24, entity.venue),
        sourceMessage = message.text,
        sender = message.sender,
        messageTimestamp = message.timestampMs,
        extractorSource = extraction.source.name,
        confidence = extraction.confidence,
        createdAt = now,
      )
    )
    return PipelineOutcome.CreatedCommitment(commitmentId, title)
  }

  private suspend fun handleChangedAction(
    message: IncomingMessage,
    chatKey: String,
    activeInChat: List<CommitmentEntity>,
    cancelledInChat: List<CommitmentEntity>,
    candidates: List<ScoredCandidate>,
    extraction: ExtractionResult,
    now: Long,
  ): PipelineOutcome {
    var resolution = pickSingleMatch(extraction.title, activeInChat, candidates)
    if (resolution is MatchResult.NoMatch && cancelledInChat.isNotEmpty()) {
      val cancelledMatch =
        rankCandidates(extraction.title, cancelledInChat).firstOrNull { it.score >= 0.70f }
      if (cancelledMatch != null) {
        resolution = MatchResult.Matched(cancelledMatch.commitment)
      }
    }
    if (resolution !is MatchResult.Matched) {
      val reason =
        when (resolution) {
          is MatchResult.Ambiguous ->
            "Unclear which plan in ${message.chatTitle} changed (${resolution.topCandidates.joinToString { it.title }})"
          MatchResult.NoMatch ->
            "Change detected, but no existing commitment matched in ${message.chatTitle}"
          is MatchResult.Matched -> ""
        }
      val suggestedCandidate =
        (resolution as? MatchResult.Ambiguous)?.topCandidates?.firstOrNull()
      val reviewId =
        queueReview(
          message = message,
          chatKey = chatKey,
          candidate = suggestedCandidate,
          suggestedTitle = extraction.title ?: suggestedCandidate?.title ?: "Plan Update",
          extraction = extraction,
          reason = reason,
          now = now,
        )
      return PipelineOutcome.QueuedForReview(reviewId, reason)
    }

    val target = resolution.commitment
    val hasConcreteUpdate =
      target.status == CommitmentStatus.CANCELLED ||
        (extraction.dateIso != null && extraction.dateIso != target.dateIso) ||
        (extraction.time24 != null && extraction.time24 != target.time24) ||
        (extraction.venue != null && !extraction.venue.equals(target.venue, ignoreCase = true))

    if (extraction.confidence < CONFIDENCE_THRESHOLD_CHANGE || !hasConcreteUpdate) {
      val reason =
        if (!hasConcreteUpdate) {
          "Update mentions \"${target.title}\" without a clear new date, time, or venue"
        } else {
          "Low-confidence change for \"${target.title}\": ${extraction.reason}"
        }
      val reviewId =
        queueReview(
          message = message,
          chatKey = chatKey,
          candidate = target,
          suggestedTitle = target.title,
          extraction = extraction,
          reason = reason,
          now = now,
        )
      return PipelineOutcome.QueuedForReview(reviewId, reason)
    }

    val summary = applyCommitmentUpdate(target, extraction, message, now)
    return PipelineOutcome.UpdatedCommitment(target.id, summary)
  }

  private suspend fun handleCancelledAction(
    message: IncomingMessage,
    chatKey: String,
    activeInChat: List<CommitmentEntity>,
    cancelledInChat: List<CommitmentEntity>,
    candidates: List<ScoredCandidate>,
    extraction: ExtractionResult,
    now: Long,
  ): PipelineOutcome {
    val resolution = pickSingleMatch(extraction.title, activeInChat, candidates)
    if (resolution is MatchResult.NoMatch && cancelledInChat.isNotEmpty()) {
      val alreadyCancelled =
        rankCandidates(extraction.title, cancelledInChat).firstOrNull { it.score >= 0.70f }
      if (alreadyCancelled != null) {
        return PipelineOutcome.Ignored("Already cancelled: ${alreadyCancelled.commitment.title}")
      }
    }
    if (resolution !is MatchResult.Matched) {
      val suggestedCandidate =
        (resolution as? MatchResult.Ambiguous)?.topCandidates?.firstOrNull()
      val reason =
        if (resolution is MatchResult.Ambiguous) {
          "Cancellation could refer to multiple plans in ${message.chatTitle}"
        } else {
          "Cancellation detected, but no matching commitment found in ${message.chatTitle}"
        }
      val reviewId =
        queueReview(
          message = message,
          chatKey = chatKey,
          candidate = suggestedCandidate,
          suggestedTitle = extraction.title ?: suggestedCandidate?.title ?: "Cancelled Plan",
          extraction = extraction,
          reason = reason,
          now = now,
        )
      return PipelineOutcome.QueuedForReview(reviewId, reason)
    }

    val target = resolution.commitment
    if (extraction.confidence < CONFIDENCE_THRESHOLD_CHANGE) {
      val reviewId =
        queueReview(
          message = message,
          chatKey = chatKey,
          candidate = target,
          suggestedTitle = target.title,
          extraction = extraction,
          reason = "Uncertain cancellation for \"${target.title}\"",
          now = now,
        )
      return PipelineOutcome.QueuedForReview(reviewId, "Uncertain cancellation")
    }

    val oldSchedule = formatSchedule(target.dateIso, target.time24, target.venue)
    val summary = "$oldSchedule → Cancelled"
    val updated =
      target.copy(
        status = CommitmentStatus.CANCELLED,
        changeCount = target.changeCount + 1,
        lastChangedSummary = summary,
        updatedAt = now,
      )
    repository.updateCommitment(updated)
    onCommitmentMutated(updated)
    repository.insertChange(
      CommitmentChangeEntity(
        commitmentId = target.id,
        action = ExtractionAction.CANCELLED.name,
        fieldChanged = "STATUS",
        oldValue = oldSchedule,
        newValue = "Cancelled",
        rawOldValue = target.status.name,
        rawNewValue = CommitmentStatus.CANCELLED.name,
        sourceMessage = message.text,
        sender = message.sender,
        messageTimestamp = message.timestampMs,
        extractorSource = extraction.source.name,
        confidence = extraction.confidence,
        createdAt = now,
      )
    )
    return PipelineOutcome.UpdatedCommitment(target.id, summary)
  }

  suspend fun confirmReviewUpdateExisting(reviewId: Long, targetCommitmentId: Long): Boolean {
    val review = repository.getPendingReviewById(reviewId) ?: return false
    val target = repository.getCommitmentById(targetCommitmentId) ?: return false
    val now = clockMs()
    val message =
      IncomingMessage(
        appPackage = review.appPackage,
        chatTitle = review.chatLabel,
        sender = review.sender,
        text = review.sourceMessage,
        timestampMs = review.messageTimestamp,
      )
    if (review.proposedAction == ExtractionAction.CANCELLED.name) {
      val oldSchedule = formatSchedule(target.dateIso, target.time24, target.venue)
      val updated =
        target.copy(
          status = CommitmentStatus.CANCELLED,
          changeCount = target.changeCount + 1,
          lastChangedSummary = "$oldSchedule → Cancelled",
          updatedAt = now,
        )
      repository.updateCommitment(updated)
      onCommitmentMutated(updated)
      repository.insertChange(
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = ExtractionAction.CANCELLED.name,
          fieldChanged = "STATUS",
          oldValue = oldSchedule,
          newValue = "Cancelled",
          rawOldValue = target.status.name,
          rawNewValue = CommitmentStatus.CANCELLED.name,
          sourceMessage = review.sourceMessage,
          sender = review.sender,
          messageTimestamp = review.messageTimestamp,
          extractorSource = review.extractorSource,
          confidence = 1.0f,
          createdAt = now,
        )
      )
    } else {
      val extraction =
        ExtractionResult(
          isPlanRelated = true,
          action = ExtractionAction.CHANGED,
          title = target.title,
          dateIso = review.proposedDateIso,
          time24 = review.proposedTime24,
          venue = review.proposedVenue,
          confidence = 1.0f,
          reason = "Confirmed by user",
        )
      applyCommitmentUpdate(target, extraction, message, now)
    }
    repository.markReviewResolved(reviewId)
    return true
  }

  suspend fun confirmReviewCreateNew(reviewId: Long): Long? {
    val review = repository.getPendingReviewById(reviewId) ?: return null
    val now = clockMs()
    val entity =
      CommitmentEntity(
        title = review.suggestedTitle,
        normalizedTitle = normalizeTitle(review.suggestedTitle),
        dateIso = review.proposedDateIso,
        time24 = review.proposedTime24,
        venue = review.proposedVenue,
        chatKey = review.chatKey,
        chatLabel = review.chatLabel,
        appPackage = review.appPackage,
        status =
          if (review.proposedAction == ExtractionAction.CANCELLED.name) {
            CommitmentStatus.CANCELLED
          } else {
            CommitmentStatus.ACTIVE
          },
        changeCount = 0,
        lastChangedSummary = null,
        createdAt = now,
        updatedAt = now,
      )
    val id = repository.insertCommitment(entity)
    onCommitmentMutated(entity.copy(id = id))
    repository.insertChange(
      CommitmentChangeEntity(
        commitmentId = id,
        action = ExtractionAction.NEW.name,
        fieldChanged = "CREATED",
        oldValue = null,
        newValue = formatSchedule(entity.dateIso, entity.time24, entity.venue),
        sourceMessage = review.sourceMessage,
        sender = review.sender,
        messageTimestamp = review.messageTimestamp,
        extractorSource = review.extractorSource,
        confidence = 1.0f,
        createdAt = now,
      )
    )
    repository.markReviewResolved(reviewId)
    return id
  }

  suspend fun dismissReview(reviewId: Long) {
    repository.markReviewResolved(reviewId)
  }

  private suspend fun applyCommitmentUpdate(
    target: CommitmentEntity,
    extraction: ExtractionResult,
    message: IncomingMessage,
    now: Long,
  ): String {
    val newDate = extraction.dateIso ?: target.dateIso
    val newTime = extraction.time24 ?: target.time24
    val newVenue = extraction.venue ?: target.venue

    val diffLabels = mutableListOf<String>()
    val changesToInsert = mutableListOf<CommitmentChangeEntity>()

    if (extraction.dateIso != null && extraction.dateIso != target.dateIso) {
      val oldLabel = formatDateLabel(target.dateIso)
      val newLabel = formatDateLabel(extraction.dateIso)
      diffLabels += "$oldLabel → $newLabel"
      changesToInsert +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = ExtractionAction.CHANGED.name,
          fieldChanged = "DATE",
          oldValue = oldLabel,
          newValue = newLabel,
          rawOldValue = target.dateIso,
          rawNewValue = extraction.dateIso,
          sourceMessage = message.text,
          sender = message.sender,
          messageTimestamp = message.timestampMs,
          extractorSource = extraction.source.name,
          confidence = extraction.confidence,
          createdAt = now,
        )
    }

    if (extraction.time24 != null && extraction.time24 != target.time24) {
      val oldLabel = formatTimeLabel(target.time24)
      val newLabel = formatTimeLabel(extraction.time24)
      diffLabels += "$oldLabel → $newLabel"
      changesToInsert +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = ExtractionAction.CHANGED.name,
          fieldChanged = "TIME",
          oldValue = oldLabel,
          newValue = newLabel,
          rawOldValue = target.time24,
          rawNewValue = extraction.time24,
          sourceMessage = message.text,
          sender = message.sender,
          messageTimestamp = message.timestampMs,
          extractorSource = extraction.source.name,
          confidence = extraction.confidence,
          createdAt = now,
        )
    }

    if (extraction.venue != null && !extraction.venue.equals(target.venue, ignoreCase = true)) {
      val oldLabel = target.venue ?: "Unset"
      val newLabel = extraction.venue
      diffLabels += "$oldLabel → $newLabel"
      changesToInsert +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = ExtractionAction.CHANGED.name,
          fieldChanged = "VENUE",
          oldValue = oldLabel,
          newValue = newLabel,
          rawOldValue = target.venue,
          rawNewValue = extraction.venue,
          sourceMessage = message.text,
          sender = message.sender,
          messageTimestamp = message.timestampMs,
          extractorSource = extraction.source.name,
          confidence = extraction.confidence,
          createdAt = now,
        )
    }

    if (changesToInsert.isEmpty()) {
      val oldSchedule =
        if (target.status == CommitmentStatus.CANCELLED) {
          "Cancelled"
        } else {
          formatSchedule(target.dateIso, target.time24, target.venue)
        }
      val newSchedule = formatSchedule(newDate, newTime, newVenue)
      diffLabels += "$oldSchedule → $newSchedule"
      changesToInsert +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = ExtractionAction.CHANGED.name,
          fieldChanged = if (target.status == CommitmentStatus.CANCELLED) "STATUS" else "SCHEDULE",
          oldValue = oldSchedule,
          newValue = newSchedule,
          rawOldValue = target.status.name,
          rawNewValue = CommitmentStatus.CHANGED.name,
          sourceMessage = message.text,
          sender = message.sender,
          messageTimestamp = message.timestampMs,
          extractorSource = extraction.source.name,
          confidence = extraction.confidence,
          createdAt = now,
        )
    }

    val summary = diffLabels.joinToString(" • ")
    val updated =
      target.copy(
        dateIso = newDate,
        time24 = newTime,
        venue = newVenue,
        status = CommitmentStatus.CHANGED,
        changeCount = target.changeCount + 1,
        lastChangedSummary = summary,
        updatedAt = now,
      )
    repository.updateCommitment(updated)
    onCommitmentMutated(updated)
    changesToInsert.forEach { repository.insertChange(it) }
    return summary
  }

  suspend fun createManualCommitment(
    title: String,
    dateIso: String?,
    time24: String?,
    venue: String?,
    chatLabel: String = "Personal",
    appPackage: String = "com.stillon.manual",
  ): Long {
    val cleanTitle = title.trim().ifBlank { "New Plan" }
    val cleanChat = chatLabel.trim().ifBlank { "Personal" }
    val cleanVenue = venue?.trim()?.takeIf { it.isNotEmpty() }
    val cleanDate = dateIso?.trim()?.takeIf { it.isNotEmpty() }
    val cleanTime = time24?.trim()?.takeIf { it.isNotEmpty() }
    val now = clockMs()
    val entity =
      CommitmentEntity(
        title = cleanTitle,
        normalizedTitle = normalizeTitle(cleanTitle),
        dateIso = cleanDate,
        time24 = cleanTime,
        venue = cleanVenue,
        chatKey = RoomStillOnRepository.buildChatKey(appPackage, cleanChat),
        chatLabel = cleanChat,
        appPackage = appPackage,
        status = CommitmentStatus.ACTIVE,
        changeCount = 0,
        lastChangedSummary = null,
        createdAt = now,
        updatedAt = now,
      )
    val id = repository.insertCommitment(entity)
    onCommitmentMutated(entity.copy(id = id))
    repository.insertChange(
      CommitmentChangeEntity(
        commitmentId = id,
        action = ExtractionAction.NEW.name,
        fieldChanged = "CREATED",
        oldValue = null,
        newValue = formatSchedule(cleanDate, cleanTime, cleanVenue),
        sourceMessage = "Added manually",
        sender = "You",
        messageTimestamp = now,
        extractorSource = "USER",
        confidence = 1.0f,
        createdAt = now,
      )
    )
    return id
  }

  suspend fun editCommitment(
    commitmentId: Long,
    newTitle: String,
    newDateIso: String?,
    newTime24: String?,
    newVenue: String?,
  ): Boolean {
    val target = repository.getCommitmentById(commitmentId) ?: return false
    val cleanTitle = newTitle.trim().ifBlank { target.title }
    val cleanDate = newDateIso?.trim()?.takeIf { it.isNotEmpty() }
    val cleanTime = newTime24?.trim()?.takeIf { it.isNotEmpty() }
    val cleanVenue = newVenue?.trim()?.takeIf { it.isNotEmpty() }
    val now = clockMs()

    val diffs = mutableListOf<String>()
    val entries = mutableListOf<CommitmentChangeEntity>()

    if (cleanTitle != target.title) {
      diffs += "${target.title} → $cleanTitle"
      entries +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = "EDITED",
          fieldChanged = "TITLE",
          oldValue = target.title,
          newValue = cleanTitle,
          rawOldValue = target.title,
          rawNewValue = cleanTitle,
          sourceMessage = "Edited by user",
          sender = "You",
          messageTimestamp = now,
          extractorSource = "USER",
          confidence = 1.0f,
          createdAt = now,
        )
    }
    if (cleanDate != target.dateIso) {
      val oldL = formatDateLabel(target.dateIso)
      val newL = formatDateLabel(cleanDate)
      diffs += "$oldL → $newL"
      entries +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = "EDITED",
          fieldChanged = "DATE",
          oldValue = oldL,
          newValue = newL,
          rawOldValue = target.dateIso,
          rawNewValue = cleanDate,
          sourceMessage = "Edited by user",
          sender = "You",
          messageTimestamp = now,
          extractorSource = "USER",
          confidence = 1.0f,
          createdAt = now,
        )
    }
    if (cleanTime != target.time24) {
      val oldL = formatTimeLabel(target.time24)
      val newL = formatTimeLabel(cleanTime)
      diffs += "$oldL → $newL"
      entries +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = "EDITED",
          fieldChanged = "TIME",
          oldValue = oldL,
          newValue = newL,
          rawOldValue = target.time24,
          rawNewValue = cleanTime,
          sourceMessage = "Edited by user",
          sender = "You",
          messageTimestamp = now,
          extractorSource = "USER",
          confidence = 1.0f,
          createdAt = now,
        )
    }
    if (cleanVenue != target.venue) {
      val oldL = target.venue ?: "Unset"
      val newL = cleanVenue ?: "Unset"
      diffs += "$oldL → $newL"
      entries +=
        CommitmentChangeEntity(
          commitmentId = target.id,
          action = "EDITED",
          fieldChanged = "VENUE",
          oldValue = oldL,
          newValue = newL,
          rawOldValue = target.venue,
          rawNewValue = cleanVenue,
          sourceMessage = "Edited by user",
          sender = "You",
          messageTimestamp = now,
          extractorSource = "USER",
          confidence = 1.0f,
          createdAt = now,
        )
    }
    if (entries.isEmpty()) return false

    val summary = diffs.joinToString(" • ")
    val updated =
      target.copy(
        title = cleanTitle,
        normalizedTitle = normalizeTitle(cleanTitle),
        dateIso = cleanDate,
        time24 = cleanTime,
        venue = cleanVenue,
        status = CommitmentStatus.CHANGED,
        changeCount = target.changeCount + 1,
        lastChangedSummary = summary,
        updatedAt = now,
      )
    repository.updateCommitment(updated)
    onCommitmentMutated(updated)
    entries.forEach { repository.insertChange(it) }
    return true
  }

  suspend fun revertChange(commitmentId: Long, changeId: Long): Boolean {
    val target = repository.getCommitmentById(commitmentId) ?: return false
    val change = repository.getChangeById(changeId) ?: return false
    if (change.commitmentId != commitmentId || change.action == "NEW" || change.action == "REVERTED") {
      return false
    }
    val now = clockMs()
    var updated = target
    when (change.fieldChanged) {
      "DATE" -> updated = target.copy(dateIso = change.rawOldValue)
      "TIME" -> updated = target.copy(time24 = change.rawOldValue)
      "VENUE" -> updated = target.copy(venue = change.rawOldValue)
      "TITLE" -> {
        val restoredTitle = change.rawOldValue ?: change.oldValue ?: target.title
        updated = target.copy(title = restoredTitle, normalizedTitle = normalizeTitle(restoredTitle))
      }
      "STATUS" -> {
        val restoredStatus =
          runCatching { CommitmentStatus.valueOf(change.rawOldValue ?: "ACTIVE") }
            .getOrDefault(CommitmentStatus.ACTIVE)
        updated = target.copy(status = restoredStatus)
      }
      else -> return false
    }

    val summary =
      "Reverted ${change.fieldChanged.lowercase(Locale.ROOT)}: ${change.newValue ?: ""} → ${change.oldValue ?: ""}"
    val finalUpdated =
      updated.copy(
        status = if (updated.status == CommitmentStatus.CANCELLED) CommitmentStatus.CANCELLED else CommitmentStatus.CHANGED,
        changeCount = target.changeCount + 1,
        lastChangedSummary = summary,
        updatedAt = now,
      )
    repository.updateCommitment(finalUpdated)
    onCommitmentMutated(finalUpdated)
    repository.insertChange(
      CommitmentChangeEntity(
        commitmentId = target.id,
        action = "REVERTED",
        fieldChanged = change.fieldChanged,
        oldValue = change.newValue,
        newValue = change.oldValue,
        rawOldValue = change.rawNewValue,
        rawNewValue = change.rawOldValue,
        sourceMessage = "Reverted by user",
        sender = "You",
        messageTimestamp = now,
        extractorSource = "USER",
        confidence = 1.0f,
        createdAt = now,
      )
    )
    return true
  }

  private suspend fun queueReview(
    message: IncomingMessage,
    chatKey: String,
    candidate: CommitmentEntity?,
    suggestedTitle: String,
    extraction: ExtractionResult,
    reason: String,
    now: Long,
  ): Long =
    repository.insertPendingReview(
      PendingReviewEntity(
        candidateCommitmentId = candidate?.id,
        candidateTitle = candidate?.title,
        suggestedTitle = suggestedTitle,
        proposedAction = extraction.action.name,
        proposedDateIso = extraction.dateIso,
        proposedTime24 = extraction.time24,
        proposedVenue = extraction.venue,
        chatKey = chatKey,
        chatLabel = message.chatTitle.trim(),
        appPackage = message.appPackage,
        sender = message.sender,
        sourceMessage = message.text,
        messageTimestamp = message.timestampMs,
        reason = reason,
        extractorSource = extraction.source.name,
        confidence = extraction.confidence,
        resolved = false,
        createdAt = now,
      )
    )

  private data class ScoredCandidate(val commitment: CommitmentEntity, val score: Float)

  private sealed interface MatchResult {
    data class Matched(val commitment: CommitmentEntity) : MatchResult

    data class Ambiguous(val topCandidates: List<CommitmentEntity>) : MatchResult

    data object NoMatch : MatchResult
  }

  private fun rankCandidates(
    extractedTitle: String?,
    activeInChat: List<CommitmentEntity>,
  ): List<ScoredCandidate> {
    if (activeInChat.isEmpty()) return emptyList()
    val normExtracted = normalizeTitle(extractedTitle ?: "")
    return activeInChat
      .map { commitment ->
        val score =
          if (normExtracted.isBlank()) {
            0f
          } else {
            titleSimilarity(normExtracted, commitment.normalizedTitle)
          }
        ScoredCandidate(commitment, score)
      }
      .sortedByDescending { it.score }
  }

  private fun pickSingleMatch(
    extractedTitle: String?,
    activeInChat: List<CommitmentEntity>,
    candidates: List<ScoredCandidate>,
  ): MatchResult {
    if (activeInChat.isEmpty()) return MatchResult.NoMatch

    val hasExplicitTitle = !extractedTitle.isNullOrBlank()
    if (!hasExplicitTitle) {
      return if (activeInChat.size == 1) {
        MatchResult.Matched(activeInChat.first())
      } else {
        MatchResult.Ambiguous(activeInChat.take(3))
      }
    }

    val top = candidates.first()
    val second = candidates.getOrNull(1)
    if (top.score >= 0.45f) {
      val closeRunnerUp = second != null && (top.score - second.score) < 0.15f && second.score >= 0.40f
      return if (closeRunnerUp) {
        MatchResult.Ambiguous(listOf(top.commitment, second.commitment))
      } else {
        MatchResult.Matched(top.commitment)
      }
    }

    return if (activeInChat.size == 1 && top.score == 0f) {
      // Title extracted didn't overlap cleanly with the only active plan in chat -> ask user!
      MatchResult.Ambiguous(activeInChat)
    } else if (candidates.size > 1) {
      MatchResult.Ambiguous(candidates.take(2).map { it.commitment })
    } else {
      MatchResult.NoMatch
    }
  }

  private fun isSamePlanTitle(newTitle: String, existingNormalized: String): Boolean {
    val normNew = normalizeTitle(newTitle)
    if (normNew.isBlank() || existingNormalized.isBlank()) return false
    if (normNew == existingNormalized) return true
    val tokensA = tokenize(normNew)
    val tokensB = tokenize(existingNormalized)
    val numsA = tokensA.filter { it.all(Char::isDigit) }.toSet()
    val numsB = tokensB.filter { it.all(Char::isDigit) }.toSet()
    if (numsA.isNotEmpty() && numsB.isNotEmpty() && numsA != numsB) return false
    if (tokensA.isEmpty() || tokensB.isEmpty()) return false
    val jaccard = tokensA.intersect(tokensB).size.toFloat() / tokensA.union(tokensB).size.toFloat()
    return jaccard >= 0.70f
  }

  private fun titleSimilarity(a: String, b: String): Float {
    if (a == b) return 1.0f
    val tokensA = tokenize(a)
    val tokensB = tokenize(b)
    val numsA = tokensA.filter { it.all(Char::isDigit) }.toSet()
    val numsB = tokensB.filter { it.all(Char::isDigit) }.toSet()
    if (numsA.isNotEmpty() && numsB.isNotEmpty() && numsA != numsB) {
      return 0.20f
    }
    if (a.contains(b) || b.contains(a)) return 0.80f
    if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
    val intersection = tokensA.intersect(tokensB).size.toFloat()
    val union = tokensA.union(tokensB).size.toFloat()
    return if (union == 0f) 0f else intersection / union
  }

  private fun tokenize(text: String): Set<String> =
    text
      .split(Regex("\\s+"))
      .map { it.trim() }
      .filter { (it.length >= 2 || it.all(Char::isDigit)) && it !in STOP_WORDS }
      .toSet()

  companion object {
    private const val CONFIDENCE_THRESHOLD_NEW = 0.65f
    private const val CONFIDENCE_THRESHOLD_CHANGE = 0.65f

    private val STOP_WORDS = setOf("the", "for", "and", "with", "our", "your", "this", "that")
    private val DATE_DISPLAY = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ROOT)
    private val TIME_DISPLAY = DateTimeFormatter.ofPattern("h:mm a", Locale.ROOT)

    fun normalizeTitle(title: String): String =
      title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()

    fun computeFingerprint(chatKey: String, message: IncomingMessage): String {
      val cleanSender = message.sender.trim().lowercase(Locale.ROOT)
      val cleanText = message.text.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
      // Bucket timestamp to 2-minute window to deduplicate WhatsApp re-posted grouped summaries
      val timeBucket = message.timestampMs / 120_000L
      val raw = "$chatKey|$cleanSender|$cleanText|$timeBucket"
      val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
      return digest.joinToString("") { "%02x".format(it) }
    }

    fun formatDateLabel(dateIso: String?): String {
      if (dateIso.isNullOrBlank()) return "Unscheduled"
      return runCatching { LocalDate.parse(dateIso).format(DATE_DISPLAY) }.getOrDefault(dateIso)
    }

    fun formatTimeLabel(time24: String?): String {
      if (time24.isNullOrBlank()) return "Time TBD"
      return runCatching { LocalTime.parse(time24).format(TIME_DISPLAY) }.getOrDefault(time24)
    }

    fun formatSchedule(dateIso: String?, time24: String?, venue: String?): String {
      val parts = mutableListOf<String>()
      if (!dateIso.isNullOrBlank()) parts += formatDateLabel(dateIso)
      if (!time24.isNullOrBlank()) parts += formatTimeLabel(time24)
      if (!venue.isNullOrBlank()) parts += venue
      return if (parts.isEmpty()) "TBD" else parts.joinToString(" • ")
    }
  }
}
