package com.stillon.app

import android.app.Application
import com.stillon.app.data.RoomStillOnRepository
import com.stillon.app.data.StillOnRepository
import com.stillon.app.data.local.SettingsStore
import com.stillon.app.data.local.StillOnDatabase
import com.stillon.app.domain.extract.LiteRtLmEventExtractor
import com.stillon.app.domain.extract.RuleBasedEventExtractor
import com.stillon.app.domain.pipeline.CommitmentPipeline
import com.stillon.app.notifications.ReminderScheduler
import com.stillon.app.notifications.StillOnNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class StillOnApp : Application() {

  lateinit var database: StillOnDatabase
    private set

  lateinit var repository: StillOnRepository
    private set

  lateinit var settingsStore: SettingsStore
    private set

  lateinit var ruleBasedExtractor: RuleBasedEventExtractor
    private set

  lateinit var liteRtLmExtractor: LiteRtLmEventExtractor
    private set

  lateinit var pipeline: CommitmentPipeline
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    database = StillOnDatabase.getInstance(this)
    repository = RoomStillOnRepository(database.stillOnDao())
    settingsStore = SettingsStore(this)
    ruleBasedExtractor = RuleBasedEventExtractor()
    liteRtLmExtractor = LiteRtLmEventExtractor(context = this, fallback = ruleBasedExtractor)
    pipeline =
      CommitmentPipeline(
        repository = repository,
        extractor = liteRtLmExtractor,
        onCommitmentMutated = { commitment ->
          ReminderScheduler.syncForCommitment(
            context = this,
            commitment = commitment,
            remindersEnabled = settingsStore.settings.value.remindersEnabled,
          )
        },
      )

    appScope.launch { repository.ensureDefaultAppsSeeded() }
    StillOnNotificationListener.requestRebindSafely(this)
    ReminderScheduler.ensureChannel(this)
    appScope.launch {
      settingsStore.settings.collectLatest { settings ->
        liteRtLmExtractor.llmEnabled = settings.useLlmExtractor
        liteRtLmExtractor.configureModelAsync(
          modelPath = settings.modelPath,
          preferGpu = settings.preferGpu,
        )
        ReminderScheduler.syncAll(
          context = this@StillOnApp,
          commitments = repository.getAllCommitmentsSnapshot(),
          remindersEnabled = settings.remindersEnabled,
        )
      }
    }
  }

  override fun onTerminate() {
    super.onTerminate()
    liteRtLmExtractor.shutdown()
  }
}
