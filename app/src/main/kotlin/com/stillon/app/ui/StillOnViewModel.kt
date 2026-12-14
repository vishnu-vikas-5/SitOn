package com.stillon.app.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.stillon.app.StillOnApp
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentWithHistory
import com.stillon.app.data.local.MonitoredAppEntity
import com.stillon.app.data.local.MonitoredChatEntity
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.data.local.StillOnSettings
import com.stillon.app.domain.extract.IncomingMessage
import com.stillon.app.domain.extract.ModelStatus
import com.stillon.app.domain.pipeline.PipelineOutcome
import com.stillon.app.notifications.NotificationAccessHelper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

  fun completeOnboarding() {
    settingsStore.setOnboardingCompleted(true)
  }

  fun importModelFromUri(uri: Uri) {
    viewModelScope.launch {
      _modelImportBusy.value = true
      try {
        val copiedPath =
          withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            val fileName = resolveDisplayName(uri) ?: "gemma.litertlm"
            val modelsDir = File(getApplication<Application>().filesDir, "models").apply { mkdirs() }
            val dest = File(modelsDir, fileName)
            resolver.openInputStream(uri)?.use { input ->
              dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext null
            dest.absolutePath
          }
        if (copiedPath != null) {
          settingsStore.setModelPath(copiedPath)
        }
      } finally {
        _modelImportBusy.value = false
      }
    }
  }

  fun clearModelSelection() {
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
