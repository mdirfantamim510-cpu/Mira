package com.mira.connector.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Lightweight in-process state bus shared by AgentForegroundService,
 * ToolDispatcher, and Jetpack Compose UI.
 */
object AgentRuntime {
    private val _agentState = MutableStateFlow(AgentState.OFF)
    val agentState: StateFlow<AgentState> = _agentState.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    fun setState(state: AgentState) {
        _agentState.value = state
    }

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
        if (!running) {
            _agentState.value = AgentState.OFF
            _liveTranscript.value = ""
        }
    }

    fun setOnline(online: Boolean) {
        _isOnline.value = online
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun setLiveTranscript(text: String) {
        _liveTranscript.value = text
    }

    fun addMessage(role: MessageRole, text: String, toolName: String? = null) {
        if (text.isBlank()) return
        _messages.update { current ->
            (current + ChatMessage(role = role, text = text, toolName = toolName)).takeLast(150)
        }
    }

    fun clearMessages() {
        _messages.value = emptyList()
    }

    fun requestConfirmation(confirmation: PendingConfirmation) {
        _pendingConfirmation.value = confirmation
    }

    fun clearConfirmation() {
        _pendingConfirmation.value = null
    }
}
