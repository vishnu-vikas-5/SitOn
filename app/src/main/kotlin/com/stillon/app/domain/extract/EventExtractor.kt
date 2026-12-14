package com.stillon.app.domain.extract

enum class ExtractionAction {
  NEW,
  CHANGED,
  CANCELLED,
  NONE,
}

enum class ExtractorSource {
  RULE_BASED,
  LITERT_LM,
}

data class IncomingMessage(
  val appPackage: String,
  val chatTitle: String,
  val sender: String,
  val text: String,
  val timestampMs: Long,
)

data class ExtractionResult(
  val isPlanRelated: Boolean,
  val action: ExtractionAction,
  val title: String? = null,
  val dateIso: String? = null,
  val time24: String? = null,
  val venue: String? = null,
  val confidence: Float = 0f,
  val reason: String = "",
  val source: ExtractorSource = ExtractorSource.RULE_BASED,
)

interface EventExtractor {
  suspend fun extract(
    message: IncomingMessage,
    existingTitles: List<String> = emptyList(),
  ): ExtractionResult
}
