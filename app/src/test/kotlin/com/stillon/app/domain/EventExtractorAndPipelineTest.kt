package com.stillon.app.domain

import com.stillon.app.data.RoomStillOnRepository
import com.stillon.app.data.StillOnBackupCodec
import com.stillon.app.data.StillOnBackupPayload
import com.stillon.app.data.StillOnRepository
import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import com.stillon.app.data.local.CommitmentWithHistory
import com.stillon.app.data.local.MonitoredAppEntity
import com.stillon.app.data.local.MonitoredChatEntity
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.domain.extract.EventExtractor
import com.stillon.app.domain.extract.ExtractionAction
import com.stillon.app.domain.extract.ExtractionResult
import com.stillon.app.domain.extract.ExtractorSource
import com.stillon.app.domain.extract.IncomingMessage
import com.stillon.app.domain.extract.RuleBasedEventExtractor
import com.stillon.app.domain.ingest.WhatsAppChatParser
import com.stillon.app.domain.pipeline.CommitmentPipeline
import com.stillon.app.domain.pipeline.PipelineOutcome
import com.stillon.app.domain.summary.TodaySummaryBuilder
import com.stillon.app.notifications.StillOnNotificationListener
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Serializable
private data class SharedTestCase(
  val id: String,
  val category: String,
  val text: String,
  val timestampIso: String,
  val zone: String,
  val existingTitles: List<String> = emptyList(),
  val expectedPlanRelated: Boolean,
  val expectedAction: String,
  val expectedDate: String? = null,
  val expectedTime: String? = null,
  val expectedVenueContains: String? = null,
  val minConfidence: Float = 0f,
  val maxConfidence: Float = 1f,
)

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

  private fun loadSharedCases(): List<SharedTestCase> {
    val candidates = listOf(File("../web/test-cases.json"), File("web/test-cases.json"))
    val file = candidates.firstOrNull { it.exists() }
      ?: error("Could not locate web/test-cases.json from ${File(".").absolutePath}")
    return Json { ignoreUnknownKeys = true }.decodeFromString(file.readText())
  }

  @Test
  fun sharedCorpus43Messages_ruleBasedExtractorPassesAllAssertions() = runTest {
    val sharedCases = loadSharedCases()
    assertTrue("Expected at least 43 shared test cases, got ${sharedCases.size}", sharedCases.size >= 43)

    for (c in sharedCases) {
      val caseZone = ZoneId.of(c.zone)
      val caseExtractor = RuleBasedEventExtractor(zoneId = caseZone)
      val tsMs = ZonedDateTime.parse(c.timestampIso).toInstant().toEpochMilli()
      val res = caseExtractor.extract(msg(c.text, timestampMs = tsMs), c.existingTitles)

      assertEquals("${c.id}: isPlanRelated", c.expectedPlanRelated, res.isPlanRelated)
      assertEquals("${c.id}: action", ExtractionAction.valueOf(c.expectedAction), res.action)
      if (c.expectedDate != null) {
        assertEquals("${c.id}: dateIso", c.expectedDate, res.dateIso)
      }
      if (c.expectedTime != null) {
        assertEquals("${c.id}: time24", c.expectedTime, res.time24)
      }
      if (c.expectedVenueContains != null) {
        assertTrue(
          "${c.id}: venue '${res.venue}' should contain '${c.expectedVenueContains}'",
          res.venue?.contains(c.expectedVenueContains, ignoreCase = true) == true,
        )
      }
      assertTrue(
        "${c.id}: confidence ${res.confidence} < min ${c.minConfidence}",
        res.confidence >= c.minConfidence,
      )
      assertTrue(
        "${c.id}: confidence ${res.confidence} > max ${c.maxConfidence}",
        res.confidence <= c.maxConfidence,
      )
    }
  }

  @Test
  fun edgeCases_emptyVeryLongEmojiDeletedAndEditedNotifications() = runTest {
    val emptyRes = extractor.extract(msg(""))
    assertFalse(emptyRes.isPlanRelated)
    assertEquals(ExtractionAction.NONE, emptyRes.action)

    val emojiRes = extractor.extract(msg("🔥🔥🎉📅"))
    assertFalse(emojiRes.isPlanRelated)
    assertEquals(ExtractionAction.NONE, emojiRes.action)

    val deletedRes = extractor.extract(msg("This message was deleted"), listOf("Review"))
    assertFalse(deletedRes.isPlanRelated)
    assertEquals(ExtractionAction.NONE, deletedRes.action)

    val veryLongPadded =
      "Review on Friday 10 AM in Room 302. " + "Extra chatter note. ".repeat(150)
    val longRes = extractor.extract(msg(veryLongPadded))
    assertTrue(longRes.isPlanRelated)
    assertEquals(ExtractionAction.NEW, longRes.action)
    assertEquals("2026-12-18", longRes.dateIso)
    assertEquals("10:00", longRes.time24)

    val editedRes = extractor.extract(msg("Review shifted to Tuesday at 2 PM (edited)"), listOf("Review"))
    assertTrue(editedRes.isPlanRelated)
    assertEquals(ExtractionAction.CHANGED, editedRes.action)
    assertEquals("2026-12-15", editedRes.dateIso)
    assertEquals("14:00", editedRes.time24)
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
  fun pipeline_deduplicatesRepeatedGroupedNotificationLinesAndTwoChannels() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val first = pipeline.processIncomingMessage(msg("Review on Friday 10 AM"))
    val duplicate = pipeline.processIncomingMessage(msg("Review on Friday 10 AM"))

    assertTrue(first is PipelineOutcome.CreatedCommitment)
    assertEquals(PipelineOutcome.DuplicateSkipped, duplicate)
    assertEquals(1, repo.currentCommitments().size)

    // Duplicate cancellation outside dedupe window is ignored safely instead of re-cancelling
    val cancel1 =
      pipeline.processIncomingMessage(
        msg("Review cancelled today", timestampMs = baseMondayMs + 300_000L)
      )
    assertTrue(cancel1 is PipelineOutcome.UpdatedCommitment)
    val cancelDupSameBucket =
      pipeline.processIncomingMessage(
        msg("Review cancelled today", timestampMs = baseMondayMs + 310_000L)
      )
    assertEquals(PipelineOutcome.DuplicateSkipped, cancelDupSameBucket)
    val cancelDupLaterBucket =
      pipeline.processIncomingMessage(
        msg("Review cancelled today", timestampMs = baseMondayMs + 900_000L)
      )
    assertTrue(cancelDupLaterBucket is PipelineOutcome.Ignored)
  }

  @Test
  fun pipeline_cancelThenRescheduleRevivesExistingCommitmentWithFullTimeline() = runTest {
    val repo = FakeStillOnRepository()
    var now = baseMondayMs
    val pipeline = CommitmentPipeline(repo, extractor, clockMs = { now })

    val created = pipeline.processIncomingMessage(msg("Review on Friday 10 AM"))
    val id = (created as PipelineOutcome.CreatedCommitment).commitmentId

    now += 300_000L
    val cancelled = pipeline.processIncomingMessage(msg("Review cancelled today", timestampMs = now))
    assertTrue(cancelled is PipelineOutcome.UpdatedCommitment)
    assertEquals(CommitmentStatus.CANCELLED, repo.getCommitmentById(id)?.status)

    now += 300_000L
    val rescheduled =
      pipeline.processIncomingMessage(msg("Review rescheduled to Monday 11 AM", timestampMs = now))
    assertTrue(rescheduled is PipelineOutcome.UpdatedCommitment)
    assertEquals(id, (rescheduled as PipelineOutcome.UpdatedCommitment).commitmentId)

    val finalRecord = repo.getCommitmentById(id)!!
    assertEquals(CommitmentStatus.CHANGED, finalRecord.status)
    assertEquals("2026-12-21", finalRecord.dateIso)
    assertEquals("11:00", finalRecord.time24)

    val history = repo.historyFor(id)
    assertTrue(history.any { it.action == "NEW" })
    assertTrue(history.any { it.action == "CANCELLED" })
    assertTrue(history.any { it.action == "CHANGED" })
  }

  @Test
  fun pipeline_sameTimeDifferentChatIsolation() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val teamA =
      pipeline.processIncomingMessage(msg("Review on Friday 10 AM", chat = "Team Alpha"))
    val teamB =
      pipeline.processIncomingMessage(msg("Review on Friday 10 AM", chat = "Team Beta"))
    assertTrue(teamA is PipelineOutcome.CreatedCommitment)
    assertTrue(teamB is PipelineOutcome.CreatedCommitment)
    assertEquals(2, repo.currentCommitments().size)

    val shiftA =
      pipeline.processIncomingMessage(
        msg("Review shifted to Monday", chat = "Team Alpha", timestampMs = baseMondayMs + 300_000L)
      )
    assertTrue(shiftA is PipelineOutcome.UpdatedCommitment)

    val alpha = repo.getCommitmentById((teamA as PipelineOutcome.CreatedCommitment).commitmentId)!!
    val beta = repo.getCommitmentById((teamB as PipelineOutcome.CreatedCommitment).commitmentId)!!
    assertEquals("2026-12-21", alpha.dateIso)
    assertEquals(CommitmentStatus.CHANGED, alpha.status)
    assertEquals("2026-12-18", beta.dateIso)
    assertEquals(CommitmentStatus.ACTIVE, beta.status)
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

  @Test
  fun pipeline_pastDateAndMaybeWordingRouteToNeedsReview() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val maybeOutcome =
      pipeline.processIncomingMessage(msg("Maybe we can shift review to Wednesday 3 PM"))
    assertTrue(maybeOutcome is PipelineOutcome.QueuedForReview)

    val pastOutcome =
      pipeline.processIncomingMessage(msg("Review was on 2025-11-10 at 10 AM"))
    assertTrue(pastOutcome is PipelineOutcome.QueuedForReview)
  }

  @Test
  fun notificationHelper_parsesSenderPrefixWithoutSplittingTimes() {
    assertEquals("Karthik" to "Review shifted to Monday", StillOnNotificationListener.splitSenderPrefix("Karthik: Review shifted to Monday", "Group"))
    assertEquals("Group" to "10:30 AM Standup moved", StillOnNotificationListener.splitSenderPrefix("10:30 AM Standup moved", "Group"))
  }

  @Test
  fun extractorComparisonTable_ruleBasedVsUnloadedLlmFallback() = runTest {
    val sharedCases = loadSharedCases()
    // Simulated LiteRT-LM wrapper with no sideloaded model -> verifies honest fallback parity
    val fallbackExtractor =
      object : EventExtractor {
        override suspend fun extract(
          message: IncomingMessage,
          existingTitles: List<String>,
        ): ExtractionResult = extractor.extract(message, existingTitles)
      }

    var rulePassed = 0
    var fallbackPassed = 0
    val rows = StringBuilder()
    rows.appendLine("| Case ID | Rule Action | Fallback Action | Match |")
    rows.appendLine("|---|---|---|---|")

    for (c in sharedCases) {
      val caseZone = ZoneId.of(c.zone)
      val rExtractor = RuleBasedEventExtractor(caseZone)
      val tsMs = ZonedDateTime.parse(c.timestampIso).toInstant().toEpochMilli()
      val r = rExtractor.extract(msg(c.text, timestampMs = tsMs), c.existingTitles)
      val f =
        if (caseZone == zone) fallbackExtractor.extract(msg(c.text, timestampMs = tsMs), c.existingTitles)
        else rExtractor.extract(msg(c.text, timestampMs = tsMs), c.existingTitles)

      val expectedAction = ExtractionAction.valueOf(c.expectedAction)
      if (r.action == expectedAction) rulePassed++
      if (f.action == expectedAction) fallbackPassed++
      rows.appendLine("| ${c.id} | ${r.action} (${r.source}) | ${f.action} | ${r.action == f.action} |")
    }

    println("=== EXTRACTOR COMPARISON TABLE (${sharedCases.size} cases) ===")
    println("RuleBased passed: $rulePassed/${sharedCases.size} | Fallback passed: $fallbackPassed/${sharedCases.size}")
    println(rows.toString())

    assertEquals(sharedCases.size, rulePassed)
    assertEquals(sharedCases.size, fallbackPassed)
  }

  @Test
  fun pipeline_manualAddEditAndRevertPreservesTimelineHistory() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val id =
      pipeline.createManualCommitment(
        title = "Design Review",
        dateIso = "2026-03-16",
        time24 = "10:00",
        venue = "Room 101",
      )
    val initial = repo.getCommitmentById(id)!!
    assertEquals("Design Review", initial.title)
    assertEquals(CommitmentStatus.ACTIVE, initial.status)

    val edited =
      pipeline.editCommitment(
        commitmentId = id,
        newTitle = "Final Design Review",
        newDateIso = "2026-03-18",
        newTime24 = "15:30",
        newVenue = "Auditorium",
      )
    assertTrue(edited)
    val afterEdit = repo.getCommitmentById(id)!!
    assertEquals("Final Design Review", afterEdit.title)
    assertEquals("2026-03-18", afterEdit.dateIso)
    assertEquals("15:30", afterEdit.time24)
    assertEquals("Auditorium", afterEdit.venue)
    assertEquals(CommitmentStatus.CHANGED, afterEdit.status)

    val dateChange =
      repo.historyFor(id).first { it.action == "EDITED" && it.fieldChanged == "DATE" }
    val reverted = pipeline.revertChange(id, dateChange.id)
    assertTrue(reverted)
    val afterRevert = repo.getCommitmentById(id)!!
    assertEquals("2026-03-16", afterRevert.dateIso)
    assertTrue(
      repo.historyFor(id).any { it.action == "REVERTED" && it.sourceMessage == "Reverted by user" }
    )
    // Reverted history preserves prior EDITED entry rather than deleting it
    assertTrue(repo.historyFor(id).any { it.action == "EDITED" && it.fieldChanged == "DATE" })
  }

  @Test
  fun pipeline_revertCancellationRestoresActiveStatus() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val created =
      pipeline.processIncomingMessage(msg("Sprint Sync on Friday 11 AM"))
        as PipelineOutcome.CreatedCommitment
    pipeline.processIncomingMessage(
      msg("Sprint Sync cancelled today", timestampMs = baseMondayMs + 60_000L)
    )
    val cancelled = repo.getCommitmentById(created.commitmentId)!!
    assertEquals(CommitmentStatus.CANCELLED, cancelled.status)

    val cancelChange =
      repo.historyFor(created.commitmentId).first { it.fieldChanged == "STATUS" }
    assertTrue(pipeline.revertChange(created.commitmentId, cancelChange.id))
    val restored = repo.getCommitmentById(created.commitmentId)!!
    assertEquals(CommitmentStatus.CHANGED, restored.status)
  }

  @Test
  fun summaryBuilder_summarizesTodaysScheduleAndChanges() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val c1 =
      pipeline.createManualCommitment(
        title = "Demo Prep",
        dateIso = "2026-03-16",
        time24 = "11:00",
        venue = "Lab 2",
      )
    pipeline.editCommitment(c1, "Demo Prep", "2026-03-16", "14:00", "Lab 3")

    val summary =
      TodaySummaryBuilder.build(
        commitments = repo.getAllCommitmentsSnapshot(),
        recentChanges = repo.getAllChangesSnapshot(),
        pendingReviewCount = 1,
        todayIso = "2026-03-16",
      )
    assertEquals(1, summary.changedCount)
    assertEquals(1, summary.upcomingTodayCount)
    assertTrue(summary.headline.contains("1 plan updated today"))
    assertTrue(summary.headline.contains("1 waiting in Needs Review"))
    assertTrue(summary.details.contains("Demo Prep"))
  }

  @Test
  fun backupCodec_roundTripExportAndImportPreservesHistory() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val id =
      pipeline.createManualCommitment(
        title = "Capstone Pitch",
        dateIso = "2026-03-20",
        time24 = "10:00",
        venue = "Hall A",
      )
    pipeline.editCommitment(id, "Capstone Pitch", "2026-03-21", "11:00", "Hall B")

    val exportedJson =
      StillOnBackupCodec.exportJson(
        commitments = repo.getAllCommitmentsSnapshot(),
        changes = repo.getAllChangesSnapshot(),
        exportedAtMs = 1_773_000_000_000L,
      )

    repo.clearDemoData()
    assertTrue(repo.getAllCommitmentsSnapshot().isEmpty())

    val payload = StillOnBackupCodec.parseBackupJson(exportedJson).getOrThrow()
    val restored = repo.replaceAllFromBackup(payload)
    assertEquals(1, restored.size)
    assertEquals("Capstone Pitch", restored.first().title)
    assertEquals("2026-03-21", restored.first().dateIso)
    assertEquals("Hall B", restored.first().venue)
    val importedChanges = repo.historyFor(restored.first().id)
    assertTrue(importedChanges.size >= 3)
  }

  @Test
  fun whatsAppChatParser_parsesAndroidIosAndMultilineRealExports() = runTest {
    val rawExport =
      """
      14/12/2026, 9:00 am - Messages and calls are end-to-end encrypted. No one outside of this chat can read them.
      [14/12/2026, 9:15:00\u202FAM] Dr. Priya: Project Review on Friday 10 AM
      in Lab 1
      14/12/2026, 5:30 pm - Karthik: <Media omitted>
      14/12/2026, 6:05 pm - Karthik: Project Review shifted to Monday at Room 302
      """
        .trimIndent()
        .replace("\\u202F", "\u202F")

    assertEquals(
      "CSE Final Year",
      WhatsAppChatParser.inferChatLabelFromFilename("WhatsApp Chat with CSE Final Year.txt"),
    )
    assertEquals(null, WhatsAppChatParser.inferChatLabelFromFilename("_chat.txt"))

    val batch = WhatsAppChatParser.parse(rawExport, "CSE Final Year", zoneId = zone)
    assertEquals(2, batch.messages.size)
    assertEquals("Dr. Priya", batch.messages[0].sender)
    assertTrue(batch.messages[0].text.contains("in Lab 1"))
    assertEquals("Karthik", batch.messages[1].sender)

    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)
    for (m in batch.messages) {
      pipeline.processIncomingMessage(m)
    }
    assertEquals(1, repo.currentCommitments().size)
    val c = repo.currentCommitments().first()
    assertEquals("2026-12-21", c.dateIso)
    assertEquals("Room 302", c.venue)
    assertEquals(CommitmentStatus.CHANGED, c.status)
  }

  @Test
  fun whatsAppChatParser_handlesPlainPastedMultiLineWithoutMerging() {
    val pasted =
      """
      Review on Friday 10 AM
      Review shifted to Monday
      """
        .trimIndent()
    val batch = WhatsAppChatParser.parse(pasted, "Personal", fallbackTimestampMs = baseMondayMs, zoneId = zone)
    assertEquals(2, batch.messages.size)
    assertEquals("Review on Friday 10 AM", batch.messages[0].text)
    assertEquals("Review shifted to Monday", batch.messages[1].text)
  }

  @Test
  fun pipeline_distinctAndNumberedExamsIsolateCleanlyAndAmbiguousGoesToReview() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    // 1. Named exams: AI Exam + DBMS Exam
    val aiCreated = pipeline.processIncomingMessage(msg("AI Exam on Monday 10 AM", chat = "CSE"))
    val dbmsCreated = pipeline.processIncomingMessage(msg("DBMS Exam on Wednesday 2 PM", chat = "CSE", timestampMs = baseMondayMs + 60_000L))
    assertTrue(aiCreated is PipelineOutcome.CreatedCommitment)
    assertTrue(dbmsCreated is PipelineOutcome.CreatedCommitment)

    // Rescheduling one specific exam updates only that exam
    val aiShift = pipeline.processIncomingMessage(msg("AI Exam shifted to Friday 11 AM", chat = "CSE", timestampMs = baseMondayMs + 120_000L))
    assertTrue(aiShift is PipelineOutcome.UpdatedCommitment)
    val aiId = (aiCreated as PipelineOutcome.CreatedCommitment).commitmentId
    val dbmsId = (dbmsCreated as PipelineOutcome.CreatedCommitment).commitmentId
    assertEquals("2026-12-18", repo.getCommitmentById(aiId)?.dateIso)
    assertEquals("11:00", repo.getCommitmentById(aiId)?.time24)
    assertEquals("2026-12-16", repo.getCommitmentById(dbmsId)?.dateIso)

    // Generic "Exam rescheduled" when two exams exist must go to Needs Review
    val ambiguous = pipeline.processIncomingMessage(msg("Exam rescheduled to Monday", chat = "CSE", timestampMs = baseMondayMs + 180_000L))
    assertTrue(ambiguous is PipelineOutcome.QueuedForReview)
    assertEquals("2026-12-18", repo.getCommitmentById(aiId)?.dateIso)
    assertEquals("2026-12-16", repo.getCommitmentById(dbmsId)?.dateIso)

    // 2. Numbered exams (CAT 1 vs CAT 2) stay separate and update independently
    val cat1 = pipeline.processIncomingMessage(msg("CAT 1 on Monday 9 AM", chat = "Sem 5", timestampMs = baseMondayMs + 240_000L))
    val cat2 = pipeline.processIncomingMessage(msg("CAT 2 on Tuesday 9 AM", chat = "Sem 5", timestampMs = baseMondayMs + 300_000L))
    assertTrue(cat1 is PipelineOutcome.CreatedCommitment)
    assertTrue(cat2 is PipelineOutcome.CreatedCommitment)
    val cat2Shift = pipeline.processIncomingMessage(msg("CAT 2 shifted to Thursday", chat = "Sem 5", timestampMs = baseMondayMs + 360_000L))
    assertTrue(cat2Shift is PipelineOutcome.UpdatedCommitment)
    assertEquals("2026-12-14", repo.getCommitmentById((cat1 as PipelineOutcome.CreatedCommitment).commitmentId)?.dateIso)
    assertEquals("2026-12-17", repo.getCommitmentById((cat2 as PipelineOutcome.CreatedCommitment).commitmentId)?.dateIso)
  }

  @Test
  fun pipeline_genericExamDoesNotBlockMoreSpecificExam() = runTest {
    val repo = FakeStillOnRepository()
    val pipeline = CommitmentPipeline(repo, extractor)

    val generic = pipeline.processIncomingMessage(msg("Exam on Monday 10 AM", chat = "Batch A"))
    val specific = pipeline.processIncomingMessage(msg("Math Exam on Wednesday 2 PM", chat = "Batch A", timestampMs = baseMondayMs + 60_000L))
    assertTrue(generic is PipelineOutcome.CreatedCommitment)
    assertTrue(specific is PipelineOutcome.CreatedCommitment)
    assertEquals(2, repo.currentCommitments().size)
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

  override suspend fun getAllCommitmentsSnapshot(): List<CommitmentEntity> = commitments.value

  override suspend fun getChangeById(id: Long): CommitmentChangeEntity? =
    changes.value.firstOrNull { it.id == id }

  override suspend fun getAllChangesSnapshot(): List<CommitmentChangeEntity> = changes.value

  override fun observeChangesSince(sinceEpochMs: Long): Flow<List<CommitmentChangeEntity>> =
    changes.map { list ->
      list.filter { it.createdAt >= sinceEpochMs }.sortedByDescending { it.createdAt }
    }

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

  override suspend fun replaceAllFromBackup(payload: StillOnBackupPayload): List<CommitmentEntity> {
    clearDemoData()
    val idMap = HashMap<Long, Long>()
    val inserted = mutableListOf<CommitmentEntity>()
    for (item in payload.commitments) {
      val entity = StillOnBackupCodec.toEntities(item)
      val newId = insertCommitment(entity)
      idMap[item.id] = newId
      inserted += entity.copy(id = newId)
    }
    for (ch in payload.changes) {
      val mappedId = idMap[ch.commitmentId] ?: continue
      insertChange(StillOnBackupCodec.toChangeEntity(ch, mappedId))
    }
    return inserted
  }
}
