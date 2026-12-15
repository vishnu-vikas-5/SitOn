package com.stillon.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.stillon.app.StillOnApp
import com.stillon.app.data.StillOnBackupCodec
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentWithHistory
import com.stillon.app.data.local.MonitoredAppEntity
import com.stillon.app.data.local.MonitoredChatEntity
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.data.local.StillOnSettings
import com.stillon.app.domain.extract.IncomingMessage
import com.stillon.app.domain.extract.ModelStatus
import com.stillon.app.domain.ingest.WhatsAppChatParser
import com.stillon.app.domain.pipeline.PipelineOutcome
import com.stillon.app.domain.summary.TodaySummary
import com.stillon.app.domain.summary.TodaySummaryBuilder
import com.stillon.app.notifications.NotificationAccessHelper
import com.stillon.app.notifications.ReminderScheduler
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DemoLogEntry(
  val messageText: String,
  val chatTitle: String,
  val outcomeLabel: String,
  val timestampMs: Long,
)

class StillOnViewModel(application: Application) : AndroidViewModel(application) {

  private val app = application as StillOnApp
  private val repository = app.repository
  private val settingsStore = app.settingsStore
  private val pipeline = app.pipeline

  val commitments: StateFlow<List<CommitmentEntity>> =
    repository
      .observeCommitments()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val openReviews: StateFlow<List<PendingReviewEntity>> =
    repository
      .observeOpenReviews()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val openReviewCount: StateFlow<Int> =
    repository
      .observeOpenReviewCount()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

  val monitoredApps: StateFlow<List<MonitoredAppEntity>> =
    repository
      .observeMonitoredApps()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val monitoredChats: StateFlow<List<MonitoredChatEntity>> =
    repository
      .observeMonitoredChats()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val settings: StateFlow<StillOnSettings> = settingsStore.settings
  val modelStatus: StateFlow<ModelStatus> = app.liteRtLmExtractor.modelStatus

  private val _notificationAccessGranted =
    MutableStateFlow(NotificationAccessHelper.isNotificationAccessEnabled(application))
  val notificationAccessGranted: StateFlow<Boolean> = _notificationAccessGranted.asStateFlow()

  private val _demoLog = MutableStateFlow<List<DemoLogEntry>>(emptyList())
  val demoLog: StateFlow<List<DemoLogEntry>> = _demoLog.asStateFlow()

  private val _modelImportBusy = MutableStateFlow(false)
  val modelImportBusy: StateFlow<Boolean> = _modelImportBusy.asStateFlow()

  private val _modelError = MutableStateFlow<String?>(null)
  val modelError: StateFlow<String?> = _modelError.asStateFlow()

  private val _backupStatus = MutableStateFlow<String?>(null)
  val backupStatus: StateFlow<String?> = _backupStatus.asStateFlow()

  private val _chatImportStatus = MutableStateFlow<String?>(null)
  val chatImportStatus: StateFlow<String?> = _chatImportStatus.asStateFlow()

  private val startOfTodayMs: Long =
    LocalDate.now(ZoneId.systemDefault()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

  val todaySummary: StateFlow<TodaySummary> =
    combine(
        commitments,
        repository.observeChangesSince(startOfTodayMs),
        openReviewCount,
      ) { items, changes, reviewsCount ->
        TodaySummaryBuilder.build(
          commitments = items,
          recentChanges = changes,
          pendingReviewCount = reviewsCount,
        )
      }
      .stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        TodaySummaryBuilder.build(emptyList(), emptyList(), 0),
      )

  private val _aiSummaryText = MutableStateFlow<String?>(null)
  val aiSummaryText: StateFlow<String?> = _aiSummaryText.asStateFlow()

  init {
    viewModelScope.launch {
      combine(todaySummary, settings, modelStatus) { summary, currentSettings, status ->
          Triple(summary, currentSettings.useLlmExtractor, status is ModelStatus.Ready)
        }
        .collect { (summary, useLlm, ready) ->
          if (useLlm && ready && (summary.changedCount > 0 || summary.upcomingTodayCount > 0)) {
            val plain = summary.asSpokenOrPlainText()
            val rephrased = app.liteRtLmExtractor.rephraseSummaryIfEnabled(plain)
            _aiSummaryText.value = rephrased.takeIf { it != plain }
          } else {
            _aiSummaryText.value = null
          }
        }
    }
  }

  fun refreshNotificationAccess() {
    _notificationAccessGranted.value =
      NotificationAccessHelper.isNotificationAccessEnabled(getApplication())
  }

  fun observeCommitmentDetail(commitmentId: Long): Flow<CommitmentWithHistory?> =
    repository.observeCommitmentWithHistory(commitmentId)

  fun setAppEnabled(appEntity: MonitoredAppEntity, enabled: Boolean) {
    viewModelScope.launch {
      repository.setAppEnabled(appEntity.packageName, appEntity.displayName, enabled)
    }
  }

  fun addMonitoredChat(chatTitle: String, appPackage: String = "*") {
    viewModelScope.launch {
      repository.addOrUpdateMonitoredChat(appPackage = appPackage, chatTitle = chatTitle, enabled = true)
    }
  }

  fun removeMonitoredChat(chatKey: String) {
    viewModelScope.launch { repository.removeMonitoredChat(chatKey) }
  }

  fun setFilterChatsStrictly(strict: Boolean) {
    settingsStore.setFilterChatsStrictly(strict)
  }

  fun setPreferGpu(preferGpu: Boolean) {
    settingsStore.setPreferGpu(preferGpu)
  }

  fun setUseLlmExtractor(enabled: Boolean) {
    settingsStore.setUseLlmExtractor(enabled)
  }

  fun setRemindersEnabled(enabled: Boolean) {
    settingsStore.setRemindersEnabled(enabled)
  }

  fun setEnableVoiceQuery(enabled: Boolean) {
    settingsStore.setEnableVoiceQuery(enabled)
  }

  fun setEnableNoticeOcr(enabled: Boolean) {
    settingsStore.setEnableNoticeOcr(enabled)
  }

  fun clearBackupStatus() {
    _backupStatus.value = null
  }

  fun createManualCommitment(
    title: String,
    dateIso: String?,
    time24: String?,
    venue: String?,
    chatLabel: String = "Personal",
  ) {
    viewModelScope.launch {
      pipeline.createManualCommitment(
        title = title,
        dateIso = dateIso,
        time24 = time24,
        venue = venue,
        chatLabel = chatLabel,
      )
    }
  }

  fun editCommitment(
    commitmentId: Long,
    title: String,
    dateIso: String?,
    time24: String?,
    venue: String?,
  ) {
    viewModelScope.launch {
      pipeline.editCommitment(commitmentId, title, dateIso, time24, venue)
    }
  }

  fun revertChange(commitmentId: Long, changeId: Long) {
    viewModelScope.launch {
      pipeline.revertChange(commitmentId, changeId)
    }
  }

  fun ingestSharedText(
    sharedText: String,
    chatLabel: String,
    sender: String = "Shared",
    onResult: (PipelineOutcome) -> Unit = {},
  ) {
    viewModelScope.launch {
      val cleanChat = chatLabel.trim().ifBlank { "Shared Chat" }
      val outcome =
        pipeline.processIncomingMessage(
          IncomingMessage(
            appPackage = "com.stillon.shared",
            chatTitle = cleanChat,
            sender = sender,
            text = sharedText.trim(),
            timestampMs = System.currentTimeMillis(),
          ),
          bypassDeduplication = false,
        )
      onResult(outcome)
    }
  }

  fun exportBackupToUri(uri: Uri) {
    viewModelScope.launch {
      _backupStatus.value = "Exporting JSON backup..."
      val message =
        withContext(Dispatchers.IO) {
          runCatching {
            val allCommitments = repository.getAllCommitmentsSnapshot()
            val allChanges = repository.getAllChangesSnapshot()
            val payloadJson = StillOnBackupCodec.exportJson(allCommitments, allChanges)
            getApplication<Application>().contentResolver.openOutputStream(uri)?.use { stream ->
              stream.write(payloadJson.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open destination file for writing.")
            "Exported ${allCommitments.size} commitments & ${allChanges.size} timeline entries."
          }.getOrElse { err -> "Export failed: ${err.message ?: "unknown error"}" }
        }
      _backupStatus.value = message
    }
  }

  fun importBackupFromUri(uri: Uri) {
    viewModelScope.launch {
      _backupStatus.value = "Importing JSON backup..."
      val message =
        withContext(Dispatchers.IO) {
          runCatching {
            val raw =
              getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
              } ?: error("Could not read selected backup file.")
            val payload = StillOnBackupCodec.parseBackupJson(raw).getOrThrow()
            val restored = repository.replaceAllFromBackup(payload)
            ReminderScheduler.syncAll(
              context = getApplication(),
              commitments = restored,
              remindersEnabled = settings.value.remindersEnabled,
            )
            "Imported ${restored.size} commitments from local backup."
          }.getOrElse { err -> "Import failed: ${err.message ?: "invalid backup JSON"}" }
        }
      _backupStatus.value = message
    }
  }

  fun clearChatImportStatus() {
    _chatImportStatus.value = null
  }

  fun importRealChatFromUri(uri: Uri, chatLabelOverride: String? = null) {
    viewModelScope.launch {
      _chatImportStatus.value = "Reading chat file..."
      val summaryMsg =
        withContext(Dispatchers.IO) {
          runCatching {
            val fileName = resolveDisplayName(uri)
            val inferredChat =
              chatLabelOverride?.trim()?.takeIf { it.isNotEmpty() }
                ?: WhatsAppChatParser.inferChatLabelFromFilename(fileName)
                ?: "Imported Chat"
            val raw =
              getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
              } ?: error("Could not read selected chat file.")
            ingestTranscriptText(raw, inferredChat)
          }.getOrElse { err -> "Chat import failed: ${err.message ?: "unknown error"}" }
        }
      _chatImportStatus.value = summaryMsg
    }
  }

  fun importPastedRealMessages(rawText: String, chatLabel: String, onDone: () -> Unit = {}) {
    viewModelScope.launch {
      _chatImportStatus.value = "Processing messages..."
      val summaryMsg =
        withContext(Dispatchers.IO) {
          runCatching {
            ingestTranscriptText(rawText, chatLabel.trim().ifBlank { "Imported Chat" })
          }.getOrElse { err -> "Import failed: ${err.message ?: "unknown error"}" }
        }
      _chatImportStatus.value = summaryMsg
      onDone()
    }
  }

  private suspend fun ingestTranscriptText(rawText: String, chatTitle: String): String {
    val batch = WhatsAppChatParser.parse(rawText = rawText, chatTitle = chatTitle, appPackage = "com.whatsapp")
    if (batch.messages.isEmpty()) {
      return "No messages found in \"$chatTitle\"."
    }
    repository.addOrUpdateMonitoredChat("com.whatsapp", chatTitle, enabled = true)
    var created = 0
    var updated = 0
    var reviews = 0
    var skipped = 0
    for (msg in batch.messages) {
      when (pipeline.processIncomingMessage(msg, bypassDeduplication = false)) {
        is PipelineOutcome.CreatedCommitment -> created++
        is PipelineOutcome.UpdatedCommitment -> updated++
        is PipelineOutcome.QueuedForReview -> reviews++
        PipelineOutcome.DuplicateSkipped, is PipelineOutcome.Ignored -> skipped++
      }
    }
    return "Imported ${batch.messages.size} lines ($chatTitle): $created created, $updated updated, $reviews review, $skipped skipped."
  }

  fun completeOnboarding() {
    settingsStore.setOnboardingCompleted(true)
  }

  fun importModelFromUri(uri: Uri) {
    viewModelScope.launch {
      _modelImportBusy.value = true
      _modelError.value = null
      try {
        val result =
          withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            runCatching {
              resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val fileName = resolveDisplayName(uri)
            if (fileName.isNullOrBlank() || !fileName.endsWith(".litertlm", ignoreCase = true)) {
              return@withContext Result.failure<String>(
                IllegalArgumentException("Please select a valid .litertlm model file.")
              )
            }
            val modelsDir = File(getApplication<Application>().filesDir, "models").apply { mkdirs() }
            val dest = File(modelsDir, fileName)
            try {
              resolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
              } ?: return@withContext Result.failure<String>(
                IllegalStateException("Could not open the selected file.")
              )
              if (dest.length() < 1024L) {
                dest.delete()
                return@withContext Result.failure<String>(
                  IllegalArgumentException("Selected file is empty or too small to be a .litertlm model.")
                )
              }
              Result.success(dest.absolutePath)
            } catch (e: Exception) {
              dest.delete()
              Result.failure<String>(e)
            }
          }
        result
          .onSuccess { path -> settingsStore.setModelPath(path) }
          .onFailure { err -> _modelError.value = err.message ?: "Model import failed." }
      } finally {
        _modelImportBusy.value = false
      }
    }
  }

  fun clearModelSelection() {
    _modelError.value = null
    settingsStore.setModelPath(null)
  }

  fun confirmReviewUpdateExisting(reviewId: Long, targetCommitmentId: Long) {
    viewModelScope.launch { pipeline.confirmReviewUpdateExisting(reviewId, targetCommitmentId) }
  }

  fun confirmReviewCreateNew(reviewId: Long) {
    viewModelScope.launch { pipeline.confirmReviewCreateNew(reviewId) }
  }

  fun dismissReview(reviewId: Long) {
    viewModelScope.launch { pipeline.dismissReview(reviewId) }
  }

  fun injectDemoMessage(
    chatTitle: String,
    sender: String,
    text: String,
    appPackage: String = "com.whatsapp",
    timestampMs: Long = System.currentTimeMillis(),
    bypassDeduplication: Boolean = false,
  ) {
    viewModelScope.launch {
      val incoming =
        IncomingMessage(
          appPackage = appPackage,
          chatTitle = chatTitle,
          sender = sender,
          text = text,
          timestampMs = timestampMs,
        )
      val outcome = pipeline.processIncomingMessage(incoming, bypassDeduplication = bypassDeduplication)
      appendDemoLog(text, chatTitle, outcome)
    }
  }

  fun injectDemoSequence(messages: List<IncomingMessage>) {
    viewModelScope.launch {
      for (msg in messages) {
        val outcome = pipeline.processIncomingMessage(msg, bypassDeduplication = false)
        appendDemoLog(msg.text, msg.chatTitle, outcome)
      }
    }
  }

  fun clearDemoData() {
    viewModelScope.launch {
      repository.clearDemoData()
      _demoLog.value = emptyList()
    }
  }

  private fun appendDemoLog(text: String, chatTitle: String, outcome: PipelineOutcome) {
    val label =
      when (outcome) {
        PipelineOutcome.DuplicateSkipped -> "Duplicate skipped"
        is PipelineOutcome.Ignored -> "Ignored: ${outcome.reason}"
        is PipelineOutcome.CreatedCommitment -> "Created: ${outcome.title}"
        is PipelineOutcome.UpdatedCommitment -> "Updated: ${outcome.summary}"
        is PipelineOutcome.QueuedForReview -> "Needs review: ${outcome.reason}"
      }
    _demoLog.value =
      listOf(DemoLogEntry(text, chatTitle, label, System.currentTimeMillis())) + _demoLog.value
  }

  private fun resolveDisplayName(uri: Uri): String? {
    val cursor =
      getApplication<Application>().contentResolver.query(uri, null, null, null, null)
    cursor?.use {
      val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
      if (idx >= 0 && it.moveToFirst()) return it.getString(idx)
    }
    return uri.lastPathSegment?.substringAfterLast('/')
  }
}
