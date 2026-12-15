package com.stillon.app.data

import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentWithHistory
import com.stillon.app.data.local.MonitoredAppEntity
import com.stillon.app.data.local.MonitoredChatEntity
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.data.local.ProcessedMessageEntity
import com.stillon.app.data.local.StillOnDao
import kotlinx.coroutines.flow.Flow

interface StillOnRepository {
  fun observeCommitments(): Flow<List<CommitmentEntity>>

  fun observeCommitmentWithHistory(id: Long): Flow<CommitmentWithHistory?>

  fun observeOpenReviews(): Flow<List<PendingReviewEntity>>

  fun observeOpenReviewCount(): Flow<Int>

  fun observeMonitoredApps(): Flow<List<MonitoredAppEntity>>

  fun observeMonitoredChats(): Flow<List<MonitoredChatEntity>>

  suspend fun ensureDefaultAppsSeeded()

  suspend fun getCommitmentsForChat(chatKey: String): List<CommitmentEntity>

  suspend fun getCommitmentById(id: Long): CommitmentEntity?

  suspend fun getAllCommitmentsSnapshot(): List<CommitmentEntity>

  suspend fun getChangeById(id: Long): CommitmentChangeEntity?

  suspend fun getAllChangesSnapshot(): List<CommitmentChangeEntity>

  fun observeChangesSince(sinceEpochMs: Long): Flow<List<CommitmentChangeEntity>>

  suspend fun getChangesSince(sinceEpochMs: Long): List<CommitmentChangeEntity>

  suspend fun insertCommitment(commitment: CommitmentEntity): Long

  suspend fun updateCommitment(commitment: CommitmentEntity)

  suspend fun insertChange(change: CommitmentChangeEntity): Long

  suspend fun getPendingReviewById(id: Long): PendingReviewEntity?

  suspend fun insertPendingReview(review: PendingReviewEntity): Long

  suspend fun markReviewResolved(id: Long)

  suspend fun isMessageAllowed(appPackage: String, chatTitle: String, strictChatFilter: Boolean): Boolean

  suspend fun markMessageProcessedIfNew(fingerprint: String, receivedAt: Long): Boolean

  suspend fun setAppEnabled(packageName: String, displayName: String, enabled: Boolean)

  suspend fun addOrUpdateMonitoredChat(appPackage: String, chatTitle: String, enabled: Boolean = true)

  suspend fun removeMonitoredChat(chatKey: String)

  suspend fun clearDemoData()

  suspend fun replaceAllFromBackup(payload: StillOnBackupPayload): List<CommitmentEntity>
}

class RoomStillOnRepository(private val dao: StillOnDao) : StillOnRepository {

  override fun observeCommitments(): Flow<List<CommitmentEntity>> = dao.observeCommitments()

  override fun observeCommitmentWithHistory(id: Long): Flow<CommitmentWithHistory?> =
    dao.observeCommitmentWithHistory(id)

  override fun observeOpenReviews(): Flow<List<PendingReviewEntity>> = dao.observeOpenReviews()

  override fun observeOpenReviewCount(): Flow<Int> = dao.observeOpenReviewCount()

  override fun observeMonitoredApps(): Flow<List<MonitoredAppEntity>> = dao.observeMonitoredApps()

  override fun observeMonitoredChats(): Flow<List<MonitoredChatEntity>> = dao.observeMonitoredChats()

  override suspend fun ensureDefaultAppsSeeded() {
    dao.insertAppsIfMissing(DEFAULT_MONITORED_APPS)
  }

  override suspend fun getCommitmentsForChat(chatKey: String): List<CommitmentEntity> =
    dao.getCommitmentsForChat(chatKey)

  override suspend fun getCommitmentById(id: Long): CommitmentEntity? = dao.getCommitmentById(id)

  override suspend fun getAllCommitmentsSnapshot(): List<CommitmentEntity> =
    dao.getAllCommitmentsSnapshot()

  override suspend fun getChangeById(id: Long): CommitmentChangeEntity? = dao.getChangeById(id)

  override suspend fun getAllChangesSnapshot(): List<CommitmentChangeEntity> =
    dao.getAllChangesSnapshot()

  override fun observeChangesSince(sinceEpochMs: Long): Flow<List<CommitmentChangeEntity>> =
    dao.observeChangesSince(sinceEpochMs)

  override suspend fun getChangesSince(sinceEpochMs: Long): List<CommitmentChangeEntity> =
    dao.getChangesSince(sinceEpochMs)

  override suspend fun insertCommitment(commitment: CommitmentEntity): Long =
    dao.insertCommitment(commitment)

  override suspend fun updateCommitment(commitment: CommitmentEntity) =
    dao.updateCommitment(commitment)

  override suspend fun insertChange(change: CommitmentChangeEntity): Long =
    dao.insertChange(change)

  override suspend fun getPendingReviewById(id: Long): PendingReviewEntity? =
    dao.getPendingReviewById(id)

  override suspend fun insertPendingReview(review: PendingReviewEntity): Long =
    dao.insertPendingReview(review)

  override suspend fun markReviewResolved(id: Long) = dao.markReviewResolved(id)

  override suspend fun isMessageAllowed(
    appPackage: String,
    chatTitle: String,
    strictChatFilter: Boolean,
  ): Boolean {
    val enabledApps = dao.getEnabledApps()
    if (enabledApps.none { it.packageName == appPackage }) return false
    if (!strictChatFilter) return true
    val enabledChats = dao.getEnabledChats()
    if (enabledChats.isEmpty()) return false
    val normalizedIncoming = normalizeChatTitle(chatTitle)
    return enabledChats.any { chat ->
      (chat.appPackage == "*" || chat.appPackage == appPackage) &&
        normalizeChatTitle(chat.chatTitle) == normalizedIncoming
    }
  }

  override suspend fun markMessageProcessedIfNew(fingerprint: String, receivedAt: Long): Boolean {
    val rowId = dao.insertProcessedMessage(ProcessedMessageEntity(fingerprint, receivedAt))
    return rowId != -1L
  }

  override suspend fun setAppEnabled(packageName: String, displayName: String, enabled: Boolean) {
    dao.upsertMonitoredApp(
      MonitoredAppEntity(packageName = packageName, displayName = displayName, enabled = enabled)
    )
  }

  override suspend fun addOrUpdateMonitoredChat(
    appPackage: String,
    chatTitle: String,
    enabled: Boolean,
  ) {
    val cleanTitle = chatTitle.trim()
    if (cleanTitle.isEmpty()) return
    val key = buildChatKey(appPackage, cleanTitle)
    dao.upsertMonitoredChat(
      MonitoredChatEntity(
        chatKey = key,
        appPackage = appPackage,
        chatTitle = cleanTitle,
        enabled = enabled,
      )
    )
  }

  override suspend fun removeMonitoredChat(chatKey: String) {
    dao.deleteMonitoredChat(chatKey)
  }

  override suspend fun clearDemoData() {
    dao.clearPendingReviews()
    dao.clearCommitments()
    dao.clearProcessedMessages()
  }

  override suspend fun replaceAllFromBackup(payload: StillOnBackupPayload): List<CommitmentEntity> =
    dao.replaceAllFromBackup(payload.commitments, payload.changes)

  companion object {
    val DEFAULT_MONITORED_APPS =
      listOf(
        MonitoredAppEntity("com.whatsapp", "WhatsApp", enabled = true),
        MonitoredAppEntity("com.whatsapp.w4b", "WhatsApp Business", enabled = false),
        MonitoredAppEntity("com.google.android.apps.messaging", "Google Messages", enabled = true),
        MonitoredAppEntity("org.telegram.messenger", "Telegram", enabled = false),
        MonitoredAppEntity("com.Slack", "Slack", enabled = false),
        MonitoredAppEntity("com.discord", "Discord", enabled = false),
      )

    fun normalizeChatTitle(title: String): String =
      title.trim().lowercase().replace(Regex("\\s+"), " ")

    fun buildChatKey(appPackage: String, chatTitle: String): String =
      "${appPackage.trim().lowercase()}|${normalizeChatTitle(chatTitle)}"
  }
}
