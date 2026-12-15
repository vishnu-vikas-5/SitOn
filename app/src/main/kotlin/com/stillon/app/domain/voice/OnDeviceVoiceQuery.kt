package com.stillon.app.domain.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.stillon.app.domain.summary.TodaySummary
import java.util.Locale

class OnDeviceVoiceQueryHelper(private val context: Context) {

  private var recognizer: SpeechRecognizer? = null

  fun isOfflineSpeechAvailable(): Boolean =
    runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

  fun hasAudioPermission(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
      PackageManager.PERMISSION_GRANTED

  fun listenForTodayQuery(
    currentSummary: () -> TodaySummary,
    onStatus: (String) -> Unit,
    onAnswer: (spokenQuery: String, answer: String) -> Unit,
    onError: (String) -> Unit,
  ) {
    if (!isOfflineSpeechAvailable()) {
      onError("On-device SpeechRecognizer is unavailable on this device.")
      return
    }
    if (!hasAudioPermission()) {
      onError("Microphone permission is required for offline voice query.")
      return
    }

    stop()
    val speech = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    recognizer = speech
    speech.setRecognitionListener(
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
          onStatus("Listening offline… say \"What changed today?\"")
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
          onStatus("Processing offline speech…")
        }

        override fun onError(error: Int) {
          onError("Voice query could not recognize speech (code $error).")
          stop()
        }

        override fun onResults(results: Bundle?) {
          val matches =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
          val spoken = matches.firstOrNull().orEmpty().trim()
          val answer = answerQuery(spoken, currentSummary())
          onAnswer(spoken.ifBlank { "(no speech)" }, answer)
          stop()
        }

        override fun onPartialResults(partialResults: Bundle?) {}

        override fun onEvent(eventType: Int, params: Bundle?) {}
      }
    )

    val intent =
      Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
      }
    runCatching { speech.startListening(intent) }
      .onFailure { err ->
        onError("Failed to start on-device recognizer: ${err.message ?: "error"}")
        stop()
      }
  }

  fun stop() {
    runCatching { recognizer?.destroy() }
    recognizer = null
  }

  companion object {
    fun answerQuery(spokenQuery: String, summary: TodaySummary): String {
      val norm = spokenQuery.lowercase(Locale.ROOT)
      val isChangeQuestion =
        norm.isBlank() ||
          norm.contains("change") ||
          norm.contains("today") ||
          norm.contains("shift") ||
          norm.contains("cancel") ||
          norm.contains("plan")
      return if (isChangeQuestion) {
        summary.asSpokenOrPlainText()
      } else {
        "Only local summary questions (like \"What changed today?\") are supported. ${summary.asSpokenOrPlainText()}"
      }
    }
  }
}
