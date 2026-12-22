package com.mira.connector.core

import java.util.UUID

enum class AgentState(val labelEn: String, val labelBn: String) {
    OFF("Off", "বন্ধ"),
    OFFLINE("Offline", "অফলাইন"),
    STANDBY("Standby", "অপেক্ষায়"),
    LISTENING("Listening", "শুনছে"),
    THINKING("Thinking", "ভাবছে"),
    ACTIVE("Active", "সক্রিয়")
}

enum class VoiceMode {
    STANDARD_STT_TTS,
    GEMINI_LIVE_WS
}

enum class FallbackMode {
    BACKGROUND_API,
    OPEN_GEMINI_APP
}

enum class LanguagePref(val code: String, val displayName: String) {
    AUTO("auto", "Auto"),
    BENGALI("bn-BD", "বাংলা"),
    ENGLISH("en-US", "English"),
    HINDI("hi-IN", "हिन्दी")
}

enum class MessageRole {
    USER,
    ASSISTANT,
    TOOL_LOG,
    SYSTEM_ERROR
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val toolName: String? = null
)

data class PendingConfirmation(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String,
    val toolName: String,
    val onConfirm: () -> String
)

data class AgentSettings(
    val apiKey: String = "",
    val restModel: String = "gemini-3.5-flash-lite",
    val liveModel: String = "gemini-3.8-live",
    val wakeWord: String = "Mira",
    val wakeWordEnabled: Boolean = true,
    val autoStartOnBoot: Boolean = false,
    val voiceMode: VoiceMode = VoiceMode.GEMINI_LIVE_WS,
    val fallbackMode: FallbackMode = FallbackMode.BACKGROUND_API,
    val languagePref: LanguagePref = LanguagePref.AUTO,
    val confirmSensitiveActions: Boolean = true
)

data class UiElement(
    val text: String,
    val contentDescription: String,
    val className: String,
    val clickable: Boolean,
    val scrollable: Boolean
)
