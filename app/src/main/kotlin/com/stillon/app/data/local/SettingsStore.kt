package com.stillon.app.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class StillOnSettings(
  val onboardingCompleted: Boolean = false,
  val filterChatsStrictly: Boolean = true,
  val modelPath: String? = null,
  val preferGpu: Boolean = false,
  val useLlmExtractor: Boolean = false,
  val remindersEnabled: Boolean = true,
  val enableVoiceQuery: Boolean = false,
  val enableNoticeOcr: Boolean = false,
)

class SettingsStore(context: Context) {
  private val prefs =
    context.applicationContext.getSharedPreferences("stillon_settings", Context.MODE_PRIVATE)

  private val _settings = MutableStateFlow(readSettings())
  val settings: StateFlow<StillOnSettings> = _settings.asStateFlow()

  private fun readSettings(): StillOnSettings =
    StillOnSettings(
      onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
      filterChatsStrictly = prefs.getBoolean(KEY_FILTER_CHATS_STRICTLY, true),
      modelPath = prefs.getString(KEY_MODEL_PATH, null),
      preferGpu = prefs.getBoolean(KEY_PREFER_GPU, false),
      useLlmExtractor = prefs.getBoolean(KEY_USE_LLM_EXTRACTOR, false),
      remindersEnabled = prefs.getBoolean(KEY_REMINDERS_ENABLED, true),
      enableVoiceQuery = prefs.getBoolean(KEY_ENABLE_VOICE_QUERY, false),
      enableNoticeOcr = prefs.getBoolean(KEY_ENABLE_NOTICE_OCR, false),
    )

  fun setOnboardingCompleted(completed: Boolean) {
    prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, completed).apply()
    _settings.value = readSettings()
  }

  fun setFilterChatsStrictly(strict: Boolean) {
    prefs.edit().putBoolean(KEY_FILTER_CHATS_STRICTLY, strict).apply()
    _settings.value = readSettings()
  }

  fun setModelPath(path: String?) {
    prefs.edit().putString(KEY_MODEL_PATH, path).apply()
    _settings.value = readSettings()
  }

  fun setPreferGpu(preferGpu: Boolean) {
    prefs.edit().putBoolean(KEY_PREFER_GPU, preferGpu).apply()
    _settings.value = readSettings()
  }

  fun setUseLlmExtractor(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_USE_LLM_EXTRACTOR, enabled).apply()
    _settings.value = readSettings()
  }

  fun setRemindersEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_REMINDERS_ENABLED, enabled).apply()
    _settings.value = readSettings()
  }

  fun setEnableVoiceQuery(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_ENABLE_VOICE_QUERY, enabled).apply()
    _settings.value = readSettings()
  }

  fun setEnableNoticeOcr(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_ENABLE_NOTICE_OCR, enabled).apply()
    _settings.value = readSettings()
  }

  companion object {
    private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
    private const val KEY_FILTER_CHATS_STRICTLY = "filter_chats_strictly"
    private const val KEY_MODEL_PATH = "model_path"
    private const val KEY_PREFER_GPU = "prefer_gpu"
    private const val KEY_USE_LLM_EXTRACTOR = "use_llm_extractor"
    private const val KEY_REMINDERS_ENABLED = "reminders_enabled"
    private const val KEY_ENABLE_VOICE_QUERY = "enable_voice_query"
    private const val KEY_ENABLE_NOTICE_OCR = "enable_notice_ocr"
  }
}
