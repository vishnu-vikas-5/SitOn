package com.stillon.app.domain

import com.stillon.app.data.RoomStillOnRepository
import com.stillon.app.data.StillOnRepository
import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentWithHistory
import com.stillon.app.data.local.MonitoredAppEntity
import com.stillon.app.data.local.MonitoredChatEntity
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.domain.extract.ExtractionAction
import com.stillon.app.domain.extract.IncomingMessage
import com.stillon.app.domain.extract.RuleBasedEventExtractor
import com.stillon.app.domain.pipeline.CommitmentPipeline
import com.stillon.app.domain.pipeline.PipelineOutcome
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventExtractorAndPipelineTest {

  private val zone = ZoneId.of("Asia/Kolkata")
  // Monday, 2026-12-14 09:00 IST
  private val baseMondayMs =
    ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
  private val extractor = RuleBasedEventExtractor(zoneId = zone)

  private fun msg(text: String, timestampMs: Long = baseMondayMs, chat: String = "Project Team") =
    IncomingMessage(
      appPackage = "com.whatsapp",
      chatTitle = chat,
      sender = "Ananya",
      text = text,
      timestampMs = timestampMs,
    )

  @Test
  fun batchOf28Messages_extractsNewChangedCancelledAmbiguousChatterAndTanglish() = runTest {
    data class Case(
      val name: String,
      val text: String,
      val existing: List<String> = emptyList(),
      val expectedPlanRelated: Boolean,
      val expectedAction: ExtractionAction,
      val expectedDate: String? = null,
      val expectedTime: String? = null,
      val expectedVenueContains: String? = null,
      val maxConfidence: Float = 1.0f,
      val minConfidence: Float = 0.0f,
    )

    val cases =
      listOf(
        // 1-6: New plans & relative date resolution
        Case(
          name = "01_new_review_friday_10am",
          text = "Review on Friday 10 AM",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-18",
          expectedTime = "10:00",
          minConfidence = 0.70f,
        ),
        Case(
          name = "02_new_tomorrow_standup_venue",
          text = "Sprint standup tomorrow at 9:30 AM in Room 302",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-15",
          expectedTime = "09:30",
          expectedVenueContains = "Room 302",
          minConfidence = 0.75f,
        ),
        Case(
          name = "03_new_today_demo_zoom",
          text = "Client demo today 4:15 PM via Zoom",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-14",
          expectedTime = "16:15",
          expectedVenueContains = "Zoom",
          minConfidence = 0.75f,
        ),
        Case(
          name = "04_new_explicit_month_date_24h",
          text = "Final viva on 22 Dec at 14:30 in Auditorium",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-22",
          expectedTime = "14:30",
          expectedVenueContains = "Auditorium",
          minConfidence = 0.75f,
        ),
        Case(
          name = "05_new_numeric_date_hackathon_pitch",
          text = "Hackathon pitch on 19/12 at 11 AM at Seminar Hall",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-19",
          expectedTime = "11:00",
          expectedVenueContains = "Seminar Hall",
          minConfidence = 0.75f,
        ),
        Case(
          name = "06_new_day_after_tomorrow",
          text = "Design workshop day after tomorrow 2 PM on Google Meet",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-16",
          expectedTime = "14:00",
          expectedVenueContains = "Google Meet",
          minConfidence = 0.70f,
        ),

        // 7-12: Changed plans (shifted, postponed, extended, moved venue, rescheduled)
        Case(
          name = "07_changed_review_shifted_monday",
          text = "Review shifted to Monday",
          existing = listOf("Review"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedDate = "2026-12-21",
          minConfidence = 0.70f,
        ),
        Case(
          name = "08_changed_postponed_time",
          text = "Client demo postponed to 5:30 PM",
          existing = listOf("Client Demo"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedTime = "17:30",
          minConfidence = 0.70f,
        ),
        Case(
          name = "09_changed_extended_deadline",
          text = "Submission deadline extended to Saturday 11:59 PM",
          existing = listOf("Submission"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedDate = "2026-12-19",
          expectedTime = "23:59",
          minConfidence = 0.70f,
        ),
        Case(
          name = "10_changed_moved_venue",
          text = "Lab moved from Lab 1 to Lab 3",
          existing = listOf("Lab"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedVenueContains = "Lab 3",
          minConfidence = 0.70f,
        ),
        Case(
          name = "11_changed_from_to_time_picks_target",
          text = "Standup rescheduled from 9:30 AM to 11:00 AM tomorrow",
          existing = listOf("Standup"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedDate = "2026-12-15",
          expectedTime = "11:00",
          minConfidence = 0.75f,
        ),
        Case(
          name = "12_changed_preponed_hall",
          text = "Orientation preponed to Wednesday 9 AM in Hall B",
          existing = listOf("Orientation"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedDate = "2026-12-16",
          expectedTime = "09:00",
          expectedVenueContains = "Hall B",
          minConfidence = 0.75f,
        ),

        // 13-16: Cancelled plans
        Case(
          name = "13_cancelled_explicit",
          text = "Team standup cancelled today",
          existing = listOf("Team Standup"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CANCELLED,
          expectedDate = "2026-12-14",
          minConfidence = 0.70f,
        ),
        Case(
          name = "14_cancelled_called_off",
          text = "Guest lecture is called off",
          existing = listOf("Guest Lecture"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CANCELLED,
          minConfidence = 0.70f,
        ),
        Case(
          name = "15_cancelled_no_class",
          text = "No class tomorrow morning",
          existing = listOf("Class"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CANCELLED,
          expectedDate = "2026-12-15",
          minConfidence = 0.65f,
        ),
        Case(
          name = "16_cancelled_scrapped",
          text = "Friday quiz has been scrapped",
          existing = listOf("Quiz"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CANCELLED,
          expectedDate = "2026-12-18",
          minConfidence = 0.70f,
        ),

        // 17-20: Ambiguous / low-confidence (must NOT auto-overwrite with high confidence)
        Case(
          name = "17_ambiguous_tentative_maybe",
          text = "Maybe review shifted to Friday 4 PM?",
          existing = listOf("Review"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          maxConfidence = 0.64f,
        ),
        Case(
          name = "18_ambiguous_vague_later",
          text = "Meeting moved to later",
          existing = listOf("Meeting"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          maxConfidence = 0.64f,
        ),
        Case(
          name = "19_ambiguous_question_only",
          text = "Is the review at 10 AM tomorrow?",
          existing = listOf("Review"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          maxConfidence = 0.64f,
        ),
        Case(
          name = "20_ambiguous_or_times",
          text = "Demo at 3 PM or 4 PM tomorrow",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          maxConfidence = 0.64f,
        ),

        // 21-24: Unrelated chatter (must be ignored as NONE)
        Case(
          name = "21_chatter_gm",
          text = "Good morning everyone!",
          expectedPlanRelated = false,
          expectedAction = ExtractionAction.NONE,
        ),
        Case(
          name = "22_chatter_noted_ok",
          text = "Noted, thanks!",
          expectedPlanRelated = false,
          expectedAction = ExtractionAction.NONE,
        ),
        Case(
          name = "23_chatter_random_question",
          text = "Did anyone upload the PDF notes?",
          expectedPlanRelated = false,
          expectedAction = ExtractionAction.NONE,
        ),
        Case(
          name = "24_chatter_laugh",
          text = "Haha lol see you around",
          expectedPlanRelated = false,
          expectedAction = ExtractionAction.NONE,
        ),

        // 25-28: Mixed Tamil-English (Tanglish)
        Case(
          name = "25_tanglish_review_monday_shift",
          text = "review Monday ku shift aayiduchu",
          existing = listOf("Review"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedDate = "2026-12-21",
          minConfidence = 0.70f,
        ),
        Case(
          name = "26_tanglish_naalaiku_4_mani_demo",
          text = "naalaiku 4 maniku demo iruku",
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.NEW,
          expectedDate = "2026-12-15",
          expectedTime = "16:00",
          minConfidence = 0.70f,
        ),
        Case(
          name = "27_tanglish_cancel_aayiduchu",
          text = "standup innaiku cancel aayiduchu",
          existing = listOf("Standup"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CANCELLED,
          expectedDate = "2026-12-14",
          minConfidence = 0.70f,
        ),
        Case(
          name = "28_tanglish_venue_maathitanga",
          text = "Lab Room 204 ku maathitanga",
          existing = listOf("Lab"),
          expectedPlanRelated = true,
          expectedAction = ExtractionAction.CHANGED,
          expectedVenueContains = "Room 204",
          minConfidence = 0.65f,
        ),
      )

    for (c in cases) {
      val res = extractor.extract(msg(c.text), c.existing)
      assertEquals("${c.name}: isPlanRelated", c.expectedPlanRelated, res.isPlanRelated)
      assertEquals("${c.name}: action", c.expectedAction, res.action)
      if (c.expectedDate != null) {
        assertEquals("${c.name}: dateIso", c.expectedDate, res.dateIso)
      }
      if (c.expectedTime != null) {
        assertEquals("${c.name}: time24", c.expectedTime, res.time24)
      }
      if (c.expectedVenueContains != null) {
        assertTrue(
          "${c.name}: venue '${res.venue}' should contain '${c.expectedVenueContains}'",
          res.venue?.contains(c.expectedVenueContains, ignoreCase = true) == true,
        )
      }
      assertTrue(
        "${c.name}: confidence ${res.confidence} < min ${c.minConfidence}",
        res.confidence >= c.minConfidence,
      )
      assertTrue(
        "${c.name}: confidence ${res.confidence} > max ${c.maxConfidence}",
        res.confidence <= c.maxConfidence,
      )
    }
  }

  @Test
  fun pipeline_updatesExistingCommitmentWithoutDuplicate_andKeepsHistory() = runTest {
    val repo = FakeStillOnRepository()
    var now = baseMondayMs
    val pipeline = CommitmentPipeline(repo, extractor, clockMs = { now })

    val first = pipeline.processIncomingMessage(msg("Review on Friday 10 AM"))
    assertTrue(first is PipelineOutcome.CreatedCommitment)
    val id = (first as PipelineOutcome.CreatedCommitment).commitmentId

    now += 600_000L
    val second =
      pipeline.processIncomingMessage(
        msg("Review shifted to Monday", timestampMs = now)
      )
    assertTrue(second is PipelineOutcome.UpdatedCommitment)
    assertEquals(id, (second as PipelineOutcome.UpdatedCommitment).commitmentId)

    val all = repo.currentCommitments()
    assertEquals(1, all.size)
    assertEquals("2026-12-21", all.first().dateIso)
    assertEquals("10:00", all.first().time24)
    assertEquals(1, all.first().changeCount)

    val history = repo.historyFor(id)
    assertEquals(2, history.size)
    assertEquals("CREATED", history[0].fieldChanged)
    assertEquals("DATE", history[1].fieldChanged)
    assertEquals("Fri, 18 Dec", history[1].oldValue)
    assertEquals("Mon, 21 Dec", history[1].newValue)
    assertEquals("Review shifted to Monday", history[1].sourceMessage)
  }

  @Test
  fun pipeline_deduplicatesRepeatedGroupedNotificationLines() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val first = pipeline.processIncomingMessage(msg("Review on Friday 10 AM"))
    val duplicate = pipeline.processIncomingMessage(msg("Review on Friday 10 AM"))

    assertTrue(first is PipelineOutcome.CreatedCommitment)
    assertEquals(PipelineOutcome.DuplicateSkipped, duplicate)
    assertEquals(1, repo.currentCommitments().size)
  }

  @Test
  fun pipeline_routesAmbiguousMatchToNeedsReviewInsteadOfOverwriting() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    pipeline.processIncomingMessage(msg("Sprint Review on Friday 10 AM", chat = "CSE Team"))
    pipeline.processIncomingMessage(msg("Design Review on Thursday 2 PM", chat = "CSE Team"))

    // Ambiguous update when two reviews exist in same chat
    val outcome =
      pipeline.processIncomingMessage(
        msg("Review shifted to Monday", chat = "CSE Team", timestampMs = baseMondayMs + 500_000L)
      )

    assertTrue(outcome is PipelineOutcome.QueuedForReview)
    assertEquals(1, repo.openReviews().size)
    // Original commitments must remain untouched!
    val commitments = repo.currentCommitments()
    assertEquals(2, commitments.size)
    assertTrue(commitments.all { it.changeCount == 0 })

    // Confirming review applies the update cleanly
    val reviewId = (outcome as PipelineOutcome.QueuedForReview).reviewId
    val confirmed = pipeline.confirmReviewUpdateExisting(reviewId, commitments.first().id)
    assertTrue(confirmed)
    assertEquals(0, repo.openReviews().size)
    assertEquals("2026-12-21", repo.getCommitmentById(commitments.first().id)?.dateIso)
  }

  @Test
  fun pipeline_conflictingNewScheduleRoutesToNeedsReview() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val created = pipeline.processIncomingMessage(msg("Capstone Demo on Friday 10 AM"))
    assertTrue(created is PipelineOutcome.CreatedCommitment)

    val conflict =
      pipeline.processIncomingMessage(
        msg("Capstone Demo on Thursday 3 PM", timestampMs = baseMondayMs + 300_000L)
      )
    assertTrue(conflict is PipelineOutcome.QueuedForReview)
    assertFalse(repo.openReviews().isEmpty())
    assertNotNull(repo.openReviews().first().candidateCommitmentId)
  }
}

private class FakeStillOnRepository : StillOnRepository {
  private val commitments = MutableStateFlow<List<CommitmentEntity>>(emptyList())
  private val changes = MutableStateFlow<List<CommitmentChangeEntity>>(emptyList())
  private val reviews = MutableStateFlow<List<PendingReviewEntity>>(emptyList())
  private val apps = MutableStateFlow<List<MonitoredAppEntity>>(emptyList())
  private val chats = MutableStateFlow<List<MonitoredChatEntity>>(emptyList())
  private val processed = linkedSetOf<String>()

  private var nextCommitmentId = 1L
  private var nextChangeId = 1L
  private var nextReviewId = 1L

  fun currentCommitments(): List<CommitmentEntity> = commitments.value

  fun historyFor(commitmentId: Long): List<CommitmentChangeEntity> =
    changes.value.filter { it.commitmentId == commitmentId }

  fun openReviews(): List<PendingReviewEntity> = reviews.value.filter { !it.resolved }

  override fun observeCommitments(): Flow<List<CommitmentEntity>> = commitments

  override fun observeCommitmentWithHistory(id: Long): Flow<CommitmentWithHistory?> =
    commitments.map { list ->
      list.firstOrNull { it.id == id }?.let { c -> CommitmentWithHistory(c, historyFor(id)) }
    }

  override fun observeOpenReviews(): Flow<List<PendingReviewEntity>> =
    reviews.map { list -> list.filter { !it.resolved } }

  override fun observeOpenReviewCount(): Flow<Int> = observeOpenReviews().map { it.size }

  override fun observeMonitoredApps(): Flow<List<MonitoredAppEntity>> = apps

  override fun observeMonitoredChats(): Flow<List<MonitoredChatEntity>> = chats

  override suspend fun ensureDefaultAppsSeeded() {
    if (apps.value.isEmpty()) apps.value = RoomStillOnRepository.DEFAULT_MONITORED_APPS
  }

  override suspend fun getCommitmentsForChat(chatKey: String): List<CommitmentEntity> =
    commitments.value.filter { it.chatKey == chatKey }

  override suspend fun getCommitmentById(id: Long): CommitmentEntity? =
    commitments.value.firstOrNull { it.id == id }

  override suspend fun getChangesSince(sinceEpochMs: Long): List<CommitmentChangeEntity> =
    changes.value.filter { it.messageTimestamp >= sinceEpochMs }

  override suspend fun insertCommitment(commitment: CommitmentEntity): Long {
    val id = nextCommitmentId++
    commitments.value = commitments.value + commitment.copy(id = id)
    return id
  }

  override suspend fun updateCommitment(commitment: CommitmentEntity) {
    commitments.value =
      commitments.value.map { if (it.id == commitment.id) commitment else it }
  }

  override suspend fun insertChange(change: CommitmentChangeEntity): Long {
    val id = nextChangeId++
    changes.value = changes.value + change.copy(id = id)
    return id
  }

  override suspend fun getPendingReviewById(id: Long): PendingReviewEntity? =
    reviews.value.firstOrNull { it.id == id }

  override suspend fun insertPendingReview(review: PendingReviewEntity): Long {
    val id = nextReviewId++
    reviews.value = reviews.value + review.copy(id = id)
    return id
  }

  override suspend fun markReviewResolved(id: Long) {
    reviews.value = reviews.value.map { if (it.id == id) it.copy(resolved = true) else it }
  }

  override suspend fun isMessageAllowed(
    appPackage: String,
    chatTitle: String,
    strictChatFilter: Boolean,
  ): Boolean = true

  override suspend fun markMessageProcessedIfNew(fingerprint: String, receivedAt: Long): Boolean =
    processed.add(fingerprint)

  override suspend fun setAppEnabled(packageName: String, displayName: String, enabled: Boolean) {}

  override suspend fun addOrUpdateMonitoredChat(
    appPackage: String,
    chatTitle: String,
    enabled: Boolean,
  ) {}

  override suspend fun removeMonitoredChat(chatKey: String) {}

  override suspend fun clearDemoData() {
    commitments.value = emptyList()
    changes.value = emptyList()
    reviews.value = emptyList()
    processed.clear()
  }
}
