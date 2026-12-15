package com.stillon.app.domain.extract

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

sealed interface ModelStatus {
  data object NotConfigured : ModelStatus

  data class Loading(val modelName: String) : ModelStatus

  data class Ready(val modelName: String, val backendName: String) : ModelStatus

  data class Unavailable(val reason: String) : ModelStatus
}

@Serializable
internal data class LlmExtractionJson(
  @SerialName("is_plan_related") val isPlanRelated: Boolean = false,
  val action: String = "NONE",
  val title: String? = null,
  @SerialName("date_iso") val dateIso: String? = null,
  @SerialName("time_24") val time24: String? = null,
  val venue: String? = null,
  val confidence: Float = 0f,
  val reason: String = "",
)

class LiteRtLmEventExtractor(
  private val context: Context,
  private val fallback: EventExtractor = RuleBasedEventExtractor(),
  private val inferenceTimeoutMs: Long = 4500L,
  private val zoneId: ZoneId = ZoneId.systemDefault(),
) : EventExtractor {

  private val executor = Executors.newSingleThreadExecutor()
  private val dispatcher = executor.asCoroutineDispatcher()
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private val mutex = Mutex()

  private var engine: Engine? = null
  private var loadedPath: String? = null
  private var loadedUseGpu: Boolean = false
  @Volatile var llmEnabled: Boolean = false

  private val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.NotConfigured)
  val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
  }

  fun configureModelAsync(modelPath: String?, preferGpu: Boolean) {
    scope.launch {
      mutex.withLock {
        if (modelPath.isNullOrBlank()) {
          closeEngineInternal()
          _modelStatus.value = ModelStatus.NotConfigured
          return@withLock
        }

        val file = File(modelPath)
        if (!file.exists() || !file.isFile || file.length() == 0L) {
          closeEngineInternal()
          _modelStatus.value = ModelStatus.Unavailable("Model file not found at $modelPath")
          return@withLock
        }

        if (engine != null && loadedPath == modelPath && loadedUseGpu == preferGpu) {
          return@withLock
        }

        closeEngineInternal()
        _modelStatus.value = ModelStatus.Loading(file.name)

        val backend = if (preferGpu) Backend.GPU() else Backend.CPU()
        val backendLabel = if (preferGpu) "GPU" else "CPU"
        try {
          val config =
            EngineConfig(
              modelPath = file.absolutePath,
              backend = backend,
              cacheDir = context.cacheDir.absolutePath,
            )
          val initialized = Engine(config).also { it.initialize() }
          engine = initialized
          loadedPath = modelPath
          loadedUseGpu = preferGpu
          _modelStatus.value = ModelStatus.Ready(file.name, backendLabel)
        } catch (e: Exception) {
          // Do not call close() on an Engine whose initialize() threw.
          engine = null
          loadedPath = null
          _modelStatus.value =
            ModelStatus.Unavailable("LiteRT-LM init failed (${e.message ?: "error"}); using rule parser")
        }
      }
    }
  }

  override suspend fun extract(
    message: IncomingMessage,
    existingTitles: List<String>,
  ): ExtractionResult {
    val activeEngine = engine
    if (!llmEnabled || activeEngine == null) {
      return fallback.extract(message, existingTitles)
    }

    val llmResult =
      withContext(dispatcher) {
        mutex.withLock {
          val currentEngine = engine ?: return@withLock null
          var conversation: Conversation? = null
          var completed = false
          val replyBuffer = StringBuilder()
          try {
            conversation =
              currentEngine.createConversation(
                ConversationConfig(
                  systemInstruction = Contents.of(SYSTEM_PROMPT),
                  samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
                )
              )
            val prompt = buildPrompt(message, existingTitles)
            val finishedWithinTimeout =
              withTimeoutOrNull(inferenceTimeoutMs) {
                conversation.sendMessageAsync(prompt).collect { chunk ->
                  replyBuffer.append(chunk.toString())
                }
                true
              } ?: false

            if (!finishedWithinTimeout) {
              conversation.cancelProcess()
              return@withLock null
            }
            completed = true
            parseLlmJson(replyBuffer.toString())
          } catch (_: Exception) {
            if (!completed) {
              runCatching { conversation?.cancelProcess() }
            }
            null
          } finally {
            runCatching { conversation?.close() }
          }
        }
      }

    return llmResult ?: fallback.extract(message, existingTitles)
  }

  suspend fun rephraseSummaryIfEnabled(plainSummary: String): String {
    if (!llmEnabled || engine == null || plainSummary.isBlank()) return plainSummary
    val rephrased =
      withContext(dispatcher) {
        mutex.withLock {
          val currentEngine = engine ?: return@withLock null
          var conversation: Conversation? = null
          var completed = false
          val replyBuffer = StringBuilder()
          try {
            conversation =
              currentEngine.createConversation(
                ConversationConfig(
                  systemInstruction =
                    Contents.of(
                      "Rephrase this daily schedule briefing in 1-2 short factual sentences. Do not invent or drop dates, times, or names."
                    ),
                  samplerConfig = SamplerConfig(topK = 8, topP = 0.9, temperature = 0.2),
                )
              )
            val finishedWithinTimeout =
              withTimeoutOrNull(3500L) {
                conversation.sendMessageAsync(plainSummary).collect { chunk ->
                  replyBuffer.append(chunk.toString())
                }
                true
              } ?: false
            if (!finishedWithinTimeout) {
              conversation.cancelProcess()
              return@withLock null
            }
            completed = true
            replyBuffer.toString().trim().takeIf { it.isNotBlank() && it.length <= 240 }
          } catch (_: Exception) {
            if (!completed) {
              runCatching { conversation?.cancelProcess() }
            }
            null
          } finally {
            runCatching { conversation?.close() }
          }
        }
      }
    return rephrased ?: plainSummary
  }

  private fun buildPrompt(message: IncomingMessage, existingTitles: List<String>): String {
    val zoned = Instant.ofEpochMilli(message.timestampMs).atZone(zoneId)
    val isoDate = zoned.toLocalDate().toString()
    val dayOfWeek = zoned.dayOfWeek.name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }
    val timeStr = zoned.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    val titlesJoined =
      if (existingTitles.isEmpty()) "None" else existingTitles.joinToString(", ")

    return """
      Message timestamp: $isoDate ($dayOfWeek) $timeStr
      Chat: ${message.chatTitle}
      Sender: ${message.sender}
      Existing commitments in this chat: $titlesJoined
      Message: "${message.text}"
      Return strictly one JSON object.
    """
      .trimIndent()
  }

  internal fun parseLlmJson(rawReply: String): ExtractionResult? {
    val start = rawReply.indexOf('{')
    val end = rawReply.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val slice = rawReply.substring(start, end + 1)
    val decoded = runCatching { json.decodeFromString<LlmExtractionJson>(slice) }.getOrNull() ?: return null
    val action =
      when (decoded.action.trim().uppercase(Locale.ROOT)) {
        "NEW" -> ExtractionAction.NEW
        "CHANGED" -> ExtractionAction.CHANGED
        "CANCELLED", "CANCELED" -> ExtractionAction.CANCELLED
        else -> ExtractionAction.NONE
      }

    return ExtractionResult(
      isPlanRelated = decoded.isPlanRelated && action != ExtractionAction.NONE,
      action = if (decoded.isPlanRelated) action else ExtractionAction.NONE,
      title = decoded.title?.trim()?.takeIf { it.isNotEmpty() },
      dateIso = decoded.dateIso?.trim()?.takeIf { ISO_DATE.matches(it) },
      time24 = decoded.time24?.trim()?.takeIf { TIME_24.matches(it) },
      venue = decoded.venue?.trim()?.takeIf { it.isNotEmpty() },
      confidence = decoded.confidence.coerceIn(0f, 1f),
      reason = decoded.reason.ifBlank { "Extracted on-device via LiteRT-LM" },
      source = ExtractorSource.LITERT_LM,
    )
  }

  private fun closeEngineInternal() {
    val current = engine
    engine = null
    loadedPath = null
    if (current != null) {
      runCatching { current.close() }
    }
  }

  fun shutdown() {
    scope.launch {
      mutex.withLock { closeEngineInternal() }
      executor.shutdown()
    }
  }

  companion object {
    private val ISO_DATE = Regex("^20\\d{2}-\\d{2}-\\d{2}$")
    private val TIME_24 = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    private val SYSTEM_PROMPT =
      """
      You extract schedule commitments and plan changes from chat messages (including English and Tamil-English / Tanglish).
      Resolve relative dates ("today", "tomorrow", "Monday", "naalaiku") using the provided Message timestamp.
      Respond with STRICT JSON ONLY (no markdown, no explanation) matching:
      {"is_plan_related":boolean,"action":"NEW|CHANGED|CANCELLED|NONE","title":string|null,"date_iso":"YYYY-MM-DD"|null,"time_24":"HH:mm"|null,"venue":string|null,"confidence":number,"reason":string}
      If uncertain or ambiguous, lower confidence below 0.6. If casual chatter, set is_plan_related=false and action="NONE".
      """
        .trimIndent()
  }
}
