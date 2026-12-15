package com.stillon.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CommitmentStatus {
  ACTIVE,
  CHANGED,
  CANCELLED,
}

@Entity(
  tableName = "commitments",
  indices = [Index(value = ["chatKey", "status"]), Index(value = ["dateIso"])],
)
data class CommitmentEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val title: String,
  val normalizedTitle: String,
  val dateIso: String? = null,
  val time24: String? = null,
  val venue: String? = null,
  val chatKey: String,
  val chatLabel: String,
  val appPackage: String,
  val status: CommitmentStatus = CommitmentStatus.ACTIVE,
  val changeCount: Int = 0,
  val lastChangedSummary: String? = null,
  val createdAt: Long,
  val updatedAt: Long,
)

@Entity(
  tableName = "commitment_changes",
  foreignKeys =
    [
      ForeignKey(
        entity = CommitmentEntity::class,
        parentColumns = ["id"],
        childColumns = ["commitmentId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index(value = ["commitmentId", "createdAt"])],
)
data class CommitmentChangeEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val commitmentId: Long,
  val action: String,
  val fieldChanged: String,
  val oldValue: String? = null,
  val newValue: String? = null,
  val sourceMessage: String,
  val sender: String,
  val messageTimestamp: Long,
  val extractorSource: String,
  val confidence: Float,
  val createdAt: Long,
  val rawOldValue: String? = null,
  val rawNewValue: String? = null,
)

@Entity(
  tableName = "pending_reviews",
  indices = [Index(value = ["resolved", "createdAt"])],
)
data class PendingReviewEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val candidateCommitmentId: Long? = null,
  val candidateTitle: String? = null,
  val suggestedTitle: String,
  val proposedAction: String,
  val proposedDateIso: String? = null,
  val proposedTime24: String? = null,
  val proposedVenue: String? = null,
  val chatKey: String,
  val chatLabel: String,
  val appPackage: String,
  val sender: String,
  val sourceMessage: String,
  val messageTimestamp: Long,
  val reason: String,
  val extractorSource: String,
  val confidence: Float,
  val resolved: Boolean = false,
  val createdAt: Long,
)

@Entity(tableName = "monitored_apps")
data class MonitoredAppEntity(
  @PrimaryKey val packageName: String,
  val displayName: String,
  val enabled: Boolean,
)

@Entity(tableName = "monitored_chats")
data class MonitoredChatEntity(
  @PrimaryKey val chatKey: String,
  val appPackage: String,
  val chatTitle: String,
  val enabled: Boolean = true,
)

@Entity(tableName = "processed_messages")
data class ProcessedMessageEntity(
  @PrimaryKey val fingerprint: String,
  val receivedAt: Long,
)
