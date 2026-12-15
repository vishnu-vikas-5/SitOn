package com.stillon.app.domain.summary

import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import com.stillon.app.domain.pipeline.CommitmentPipeline
import java.time.LocalDate
import java.time.ZoneId

data class TodaySummary(
  val headline: String,
  val details: String,
  val changedCount: Int,
  val cancelledCount: Int,
  val upcomingTodayCount: Int,
  val pendingReviewCount: Int,
) {
  fun asSpokenOrPlainText(): String =
    if (details.isBlank()) headline else "$headline $details"
}

object TodaySummaryBuilder {
  fun build(
    commitments: List<CommitmentEntity>,
    recentChanges: List<CommitmentChangeEntity>,
    pendingReviewCount: Int,
    todayIso: String = LocalDate.now(ZoneId.systemDefault()).toString(),
  ): TodaySummary {
    val activeToday =
      commitments.filter { it.dateIso == todayIso && it.status != CommitmentStatus.CANCELLED }
    val changeUpdates =
      recentChanges.filter { it.action != "NEW" }
    val distinctUpdatedCommitments = changeUpdates.map { it.commitmentId }.distinct().size
    val cancelledTodayCount =
      changeUpdates.count { it.action == "CANCELLED" || (it.fieldChanged == "STATUS" && it.newValue == "Cancelled") }

    val commitmentsById = commitments.associateBy { it.id }

    if (commitments.isEmpty() && recentChanges.isEmpty() && pendingReviewCount == 0) {
      return TodaySummary(
        headline = "Nothing tracked yet.",
        details = "Incoming chat plans and schedule shifts will appear here automatically.",
        changedCount = 0,
        cancelledCount = 0,
        upcomingTodayCount = 0,
        pendingReviewCount = 0,
      )
    }

    val parts = mutableListOf<String>()
    if (distinctUpdatedCommitments > 0) {
      val planWord = if (distinctUpdatedCommitments == 1) "plan" else "plans"
      parts += "$distinctUpdatedCommitments $planWord updated today"
    }
    if (cancelledTodayCount > 0) {
      parts += "$cancelledTodayCount cancelled"
    }
    if (activeToday.isNotEmpty()) {
      val eventWord = if (activeToday.size == 1) "event" else "events"
      parts += "${activeToday.size} $eventWord on today's schedule"
    }
    if (pendingReviewCount > 0) {
      parts += "$pendingReviewCount waiting in Needs Review"
    }

    val headline =
      if (parts.isEmpty()) {
        "No plan changes recorded today."
      } else {
        parts.joinToString(" • ") + "."
      }

    val highlights = mutableListOf<String>()
    val seenCommitments = linkedSetOf<Long>()
    for (change in changeUpdates) {
      if (!seenCommitments.add(change.commitmentId)) continue
      val item = commitmentsById[change.commitmentId] ?: continue
      val changeLabel =
        when (change.action) {
          "CANCELLED" -> "${item.title} cancelled"
          "REVERTED" -> "${item.title} reverted (${change.newValue ?: ""})"
          "EDITED" -> "${item.title} edited (${change.oldValue ?: ""} → ${change.newValue ?: ""})"
          else -> "${item.title} (${change.oldValue ?: ""} → ${change.newValue ?: ""})"
        }
      highlights += changeLabel
      if (highlights.size >= 2) break
    }

    if (highlights.isEmpty() && activeToday.isNotEmpty()) {
      val nextItem = activeToday.first()
      highlights +=
        "Next today: ${nextItem.title} (${CommitmentPipeline.formatSchedule(null, nextItem.time24, nextItem.venue)})"
    }

    val details = highlights.joinToString(" • ")

    return TodaySummary(
      headline = headline,
      details = details,
      changedCount = distinctUpdatedCommitments,
      cancelledCount = cancelledTodayCount,
      upcomingTodayCount = activeToday.size,
      pendingReviewCount = pendingReviewCount,
    )
  }
}
