package com.stillon.app.data.local

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import com.stillon.app.data.BackupChange
import com.stillon.app.data.BackupCommitment
import com.stillon.app.data.StillOnBackupCodec
import kotlinx.coroutines.flow.Flow

data class CommitmentWithHistory(
  @Embedded val commitment: CommitmentEntity,
  @Relation(parentColumn = "id", entityColumn = "commitmentId")
  val changes: List<CommitmentChangeEntity>,
)

@Dao
interface StillOnDao {

  @Query(
    """
    SELECT * FROM commitments
    ORDER BY
      CASE status WHEN 'CHANGED' THEN 0 WHEN 'ACTIVE' THEN 1 ELSE 2 END,
      COALESCE(dateIso, '9999-12-31') ASC,
      COALESCE(time24, '23:59') ASC,
      updatedAt DESC
    """
  )
  fun observeCommitments(): Flow<List<CommitmentEntity>>

  @Transaction
  @Query("SELECT * FROM commitments WHERE id = :id")
  fun observeCommitmentWithHistory(id: Long): Flow<CommitmentWithHistory?>

  @Transaction
  @Query("SELECT * FROM commitments WHERE id = :id")
  suspend fun getCommitmentWithHistory(id: Long): CommitmentWithHistory?

  @Query("SELECT * FROM commitments WHERE chatKey = :chatKey ORDER BY updatedAt DESC")
  suspend fun getCommitmentsForChat(chatKey: String): List<CommitmentEntity>

  @Query("SELECT * FROM commitments WHERE id = :id")
  suspend fun getCommitmentById(id: Long): CommitmentEntity?

  @Query("SELECT * FROM commitments ORDER BY createdAt ASC")
  suspend fun getAllCommitmentsSnapshot(): List<CommitmentEntity>

  @Query("SELECT * FROM commitment_changes WHERE id = :id")
  suspend fun getChangeById(id: Long): CommitmentChangeEntity?

  @Query("SELECT * FROM commitment_changes ORDER BY createdAt ASC")
  suspend fun getAllChangesSnapshot(): List<CommitmentChangeEntity>

  @Query("SELECT * FROM commitment_changes WHERE createdAt >= :sinceEpochMs ORDER BY createdAt DESC")
  fun observeChangesSince(sinceEpochMs: Long): Flow<List<CommitmentChangeEntity>>

  @Query("SELECT * FROM commitment_changes WHERE messageTimestamp >= :sinceEpochMs ORDER BY createdAt DESC")
  suspend fun getChangesSince(sinceEpochMs: Long): List<CommitmentChangeEntity>

  @Insert
  suspend fun insertCommitment(commitment: CommitmentEntity): Long

  @Update
  suspend fun updateCommitment(commitment: CommitmentEntity)

  @Insert
  suspend fun insertChange(change: CommitmentChangeEntity): Long

  @Query("SELECT * FROM pending_reviews WHERE resolved = 0 ORDER BY createdAt DESC")
  fun observeOpenReviews(): Flow<List<PendingReviewEntity>>

  @Query("SELECT COUNT(*) FROM pending_reviews WHERE resolved = 0")
  fun observeOpenReviewCount(): Flow<Int>

  @Query("SELECT * FROM pending_reviews WHERE id = :id")
  suspend fun getPendingReviewById(id: Long): PendingReviewEntity?

  @Insert
  suspend fun insertPendingReview(review: PendingReviewEntity): Long

  @Query("UPDATE pending_reviews SET resolved = 1 WHERE id = :id")
  suspend fun markReviewResolved(id: Long)

  @Query("SELECT * FROM monitored_apps ORDER BY displayName ASC")
  fun observeMonitoredApps(): Flow<List<MonitoredAppEntity>>

  @Query("SELECT * FROM monitored_apps WHERE enabled = 1")
  suspend fun getEnabledApps(): List<MonitoredAppEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMonitoredApp(app: MonitoredAppEntity)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertAppsIfMissing(apps: List<MonitoredAppEntity>)

  @Query("SELECT * FROM monitored_chats ORDER BY chatTitle ASC")
  fun observeMonitoredChats(): Flow<List<MonitoredChatEntity>>

  @Query("SELECT * FROM monitored_chats WHERE enabled = 1")
  suspend fun getEnabledChats(): List<MonitoredChatEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMonitoredChat(chat: MonitoredChatEntity)

  @Query("DELETE FROM monitored_chats WHERE chatKey = :chatKey")
  suspend fun deleteMonitoredChat(chatKey: String)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertProcessedMessage(entity: ProcessedMessageEntity): Long

  @Query("DELETE FROM processed_messages WHERE receivedAt < :olderThanEpochMs")
  suspend fun pruneOldProcessedMessages(olderThanEpochMs: Long)

  @Query("DELETE FROM commitments")
  suspend fun clearCommitments()

  @Query("DELETE FROM pending_reviews")
  suspend fun clearPendingReviews()

  @Query("DELETE FROM processed_messages")
  suspend fun clearProcessedMessages()

  @Transaction
  suspend fun replaceAllFromBackup(
    commitments: List<BackupCommitment>,
    changes: List<BackupChange>,
  ): List<CommitmentEntity> {
    clearPendingReviews()
    clearCommitments()
    clearProcessedMessages()
    val idMap = HashMap<Long, Long>(commitments.size)
    val inserted = ArrayList<CommitmentEntity>(commitments.size)
    for (item in commitments) {
      val entity = StillOnBackupCodec.toEntities(item)
      val newId = insertCommitment(entity)
      idMap[item.id] = newId
      inserted += entity.copy(id = newId)
    }
    for (change in changes) {
      val mappedCommitmentId = idMap[change.commitmentId] ?: continue
      insertChange(StillOnBackupCodec.toChangeEntity(change, mappedCommitmentId))
    }
    return inserted
  }
}
