package com.mira.connector.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mira.connector.core.AgentSettings
import com.mira.connector.core.FallbackMode
import com.mira.connector.core.LanguagePref
import com.mira.connector.core.VoiceMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore(context: Context) {

    private val prefs: SharedPreferences = createSecurePrefs(context)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AgentSettings> = _settings.asStateFlow()

    private fun createSecurePrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "mira_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            // Fallback only if keystore is unavailable on an unusual ROM
            context.getSharedPreferences("mira_fallback_prefs", Context.MODE_PRIVATE)
        }
    }

    private fun readSettings(): AgentSettings {
        return AgentSettings(
            apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
            restModel = prefs.getString(KEY_REST_MODEL, "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite",
            liveModel = prefs.getString(
                KEY_LIVE_MODEL,
                "gemini-3.8-live"
            ) ?: "gemini-3.8-live",
            wakeWord = (prefs.getString(KEY_WAKE_WORD, "Mira") ?: "Mira").ifBlank { "Mira" },
            wakeWordEnabled = prefs.getBoolean(KEY_WAKE_ENABLED, true),
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_BOOT, false),
            voiceMode = runCatching {
                VoiceMode.valueOf(prefs.getString(KEY_VOICE_MODE, VoiceMode.GEMINI_LIVE_WS.name)!!)
            }.getOrDefault(VoiceMode.GEMINI_LIVE_WS),
            fallbackMode = runCatching {
                FallbackMode.valueOf(prefs.getString(KEY_FALLBACK_MODE, FallbackMode.BACKGROUND_API.name)!!)
            }.getOrDefault(FallbackMode.BACKGROUND_API),
            languagePref = runCatching {
                LanguagePref.valueOf(prefs.getString(KEY_LANGUAGE, LanguagePref.AUTO.name)!!)
            }.getOrDefault(LanguagePref.AUTO),
            confirmSensitiveActions = prefs.getBoolean(KEY_CONFIRM_SENSITIVE, true)
        )
    }

    fun update(transform: (AgentSettings) -> AgentSettings) {
        val next = transform(_settings.value)
        val cleanWake = next.wakeWord.trim().ifBlank { "Mira" }
        val normalized = next.copy(wakeWord = cleanWake)
        prefs.edit()
            .putString(KEY_API_KEY, normalized.apiKey.trim())
            .putString(KEY_REST_MODEL, normalized.restModel.trim().ifBlank { "gemini-3.5-flash-lite" })
            .putString(KEY_LIVE_MODEL, normalized.liveModel.trim())
            .putString(KEY_WAKE_WORD, normalized.wakeWord)
            .putBoolean(KEY_WAKE_ENABLED, normalized.wakeWordEnabled)
            .putBoolean(KEY_AUTO_BOOT, normalized.autoStartOnBoot)
            .putString(KEY_VOICE_MODE, normalized.voiceMode.name)
            .putString(KEY_FALLBACK_MODE, normalized.fallbackMode.name)
            .putString(KEY_LANGUAGE, normalized.languagePref.name)
            .putBoolean(KEY_CONFIRM_SENSITIVE, normalized.confirmSensitiveActions)
            .apply()
        _settings.value = normalized
    }

    companion object {
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_REST_MODEL = "gemini_rest_model"
        private const val KEY_LIVE_MODEL = "gemini_live_model"
        private const val KEY_WAKE_WORD = "wake_word"
        private const val KEY_WAKE_ENABLED = "wake_word_enabled"
        private const val KEY_AUTO_BOOT = "auto_start_boot"
        private const val KEY_VOICE_MODE = "voice_mode"
        private const val KEY_FALLBACK_MODE = "fallback_mode"
        private const val KEY_LANGUAGE = "language_pref"
        private const val KEY_CONFIRM_SENSITIVE = "confirm_sensitive"
    }
}
