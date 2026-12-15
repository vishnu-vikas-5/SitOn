package com.stillon.app.data

import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class StillOnBackupPayload(
  val version: Int = 1,
  val exportedAt: Long,
  val commitments: List<BackupCommitment> = emptyList(),
  val changes: List<BackupChange> = emptyList(),
)

@Serializable
data class BackupCommitment(
  val id: Long,
  val title: String,
  val normalizedTitle: String,
  val dateIso: String? = null,
  val time24: String? = null,
  val venue: String? = null,
  val chatKey: String,
  val chatLabel: String,
  val appPackage: String,
  val status: String,
  val changeCount: Int = 0,
  val lastChangedSummary: String? = null,
  val createdAt: Long,
  val updatedAt: Long,
)

@Serializable
data class BackupChange(
  val commitmentId: Long,
  val action: String,
  val fieldChanged: String,
  val oldValue: String? = null,
  val newValue: String? = null,
  val rawOldValue: String? = null,
  val rawNewValue: String? = null,
  val sourceMessage: String,
  val sender: String,
  val messageTimestamp: Long,
  val extractorSource: String,
  val confidence: Float,
  val createdAt: Long,
)

object StillOnBackupCodec {
  private val json = Json {
    prettyPrint = true
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  fun exportJson(
    commitments: List<CommitmentEntity>,
    changes: List<CommitmentChangeEntity>,
    exportedAtMs: Long = System.currentTimeMillis(),
  ): String {
    val payload =
      StillOnBackupPayload(
        version = 1,
        exportedAt = exportedAtMs,
        commitments =
          commitments.map { c ->
            BackupCommitment(
              id = c.id,
              title = c.title,
              normalizedTitle = c.normalizedTitle,
              dateIso = c.dateIso,
              time24 = c.time24,
              venue = c.venue,
              chatKey = c.chatKey,
              chatLabel = c.chatLabel,
              appPackage = c.appPackage,
              status = c.status.name,
              changeCount = c.changeCount,
              lastChangedSummary = c.lastChangedSummary,
              createdAt = c.createdAt,
              updatedAt = c.updatedAt,
            )
          },
        changes =
          changes.map { ch ->
            BackupChange(
              commitmentId = ch.commitmentId,
              action = ch.action,
              fieldChanged = ch.fieldChanged,
              oldValue = ch.oldValue,
              newValue = ch.newValue,
              rawOldValue = ch.rawOldValue,
              rawNewValue = ch.rawNewValue,
              sourceMessage = ch.sourceMessage,
              sender = ch.sender,
              messageTimestamp = ch.messageTimestamp,
              extractorSource = ch.extractorSource,
              confidence = ch.confidence,
              createdAt = ch.createdAt,
            )
          },
      )
    return json.encodeToString(StillOnBackupPayload.serializer(), payload)
  }

  fun parseBackupJson(rawJson: String): Result<StillOnBackupPayload> = runCatching {
    val payload = json.decodeFromString(StillOnBackupPayload.serializer(), rawJson)
    require(payload.version == 1) { "Unsupported backup version: ${payload.version}" }
    payload
  }

  fun toEntities(
    commitment: BackupCommitment
  ): CommitmentEntity =
    CommitmentEntity(
      id = 0L,
      title = commitment.title,
      normalizedTitle = commitment.normalizedTitle,
      dateIso = commitment.dateIso,
      time24 = commitment.time24,
      venue = commitment.venue,
      chatKey = commitment.chatKey,
      chatLabel = commitment.chatLabel,
      appPackage = commitment.appPackage,
      status =
        runCatching { CommitmentStatus.valueOf(commitment.status) }
          .getOrDefault(CommitmentStatus.ACTIVE),
      changeCount = commitment.changeCount,
      lastChangedSummary = commitment.lastChangedSummary,
      createdAt = commitment.createdAt,
      updatedAt = commitment.updatedAt,
    )

  fun toChangeEntity(change: BackupChange, newCommitmentId: Long): CommitmentChangeEntity =
    CommitmentChangeEntity(
      id = 0L,
      commitmentId = newCommitmentId,
      action = change.action,
      fieldChanged = change.fieldChanged,
      oldValue = change.oldValue,
      newValue = change.newValue,
      rawOldValue = change.rawOldValue,
      rawNewValue = change.rawNewValue,
      sourceMessage = change.sourceMessage,
      sender = change.sender,
      messageTimestamp = change.messageTimestamp,
      extractorSource = change.extractorSource,
      confidence = change.confidence,
      createdAt = change.createdAt,
    )
}
