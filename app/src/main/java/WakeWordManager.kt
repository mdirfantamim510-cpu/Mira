package com.mira.connector.wakeword

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.mira.connector.core.AgentRuntime
import com.mira.connector.core.AgentState
import com.mira.connector.core.LanguagePref
import java.util.Locale

/**
 * Pluggable interface so an offline low-power wake-word engine
 * (e.g., Picovoice Porcupine or Vosk) can be dropped in later.
 */
interface WakeWordEngine {
    fun start(wakeWord: String, onWake: (trailingCommand: String?) -> Unit)
    fun updateWakeWord(wakeWord: String)
    fun updateLanguage(languagePref: LanguagePref)
    fun stop()
}

/**
 * Restart-safe, data-aware wake-word manager.
 * Pauses automatically when offline to avoid battery drain and crash loops.
 */
class WakeWordManager(
    private val context: Context,
    private val engine: WakeWordEngine = SpeechRecognizerWakeWordEngine(context)
) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var active = false
    private var currentWakeWord = "Mira"
    private var wakeCallback: ((String?) -> Unit)? = null

    fun start(wakeWord: String, languagePref: LanguagePref, onWake: (trailingCommand: String?) -> Unit) {
        engine.updateLanguage(languagePref)
        currentWakeWord = wakeWord.ifBlank { "Mira" }
        wakeCallback = onWake
        active = true
        registerNetworkMonitor()

        if (isInternetAvailable()) {
            AgentRuntime.setOnline(true)
            AgentRuntime.setState(AgentState.STANDBY)
            engine.start(currentWakeWord) { trailing ->
                playWakeCue()
                onWake(trailing)
            }
        } else {
            AgentRuntime.setOnline(false)
            AgentRuntime.setState(AgentState.OFFLINE)
        }
    }

    fun updateWakeWord(wakeWord: String) {
        currentWakeWord = wakeWord.ifBlank { "Mira" }
        engine.updateWakeWord(currentWakeWord)
    }

    fun updateLanguage(languagePref: LanguagePref) {
        engine.updateLanguage(languagePref)
    }

    fun pauseForActiveTurn() {
        engine.stop()
    }

    fun resumeStandby() {
        if (!active) return
        if (isInternetAvailable()) {
            AgentRuntime.setOnline(true)
            AgentRuntime.setState(AgentState.STANDBY)
            wakeCallback?.let { cb ->
                engine.start(currentWakeWord) { trailing ->
                    playWakeCue()
                    cb(trailing)
                }
            }
        } else {
            AgentRuntime.setOnline(false)
            AgentRuntime.setState(AgentState.OFFLINE)
        }
    }

    fun stop() {
        active = false
        engine.stop()
        unregisterNetworkMonitor()
    }

    private fun isInternetAvailable(): Boolean {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun registerNetworkMonitor() {
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                AgentRuntime.setOnline(true)
                if (active && AgentRuntime.agentState.value == AgentState.OFFLINE) {
                    resumeStandby()
                }
            }
            override fun onLost(network: Network) {
                AgentRuntime.setOnline(false)
                if (active) {
                    engine.stop()
                    AgentRuntime.setState(AgentState.OFFLINE)
                }
            }
        }
        networkCallback = callback
        cm.registerDefaultNetworkCallback(callback)
    }

    private fun unregisterNetworkMonitor() {
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun playWakeCue() {
        runCatching {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                .startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        }
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}

/**
 * Built-in fallback WakeWordEngine using a smart, restart-safe SpeechRecognizer loop
 * with Bengali/English fuzzy matching and exponential error backoff.
 */
class SpeechRecognizerWakeWordEngine(private val context: Context) : WakeWordEngine {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var targetWakeWord = "Mira"
    private var callback: ((String?) -> Unit)? = null
    private var backoffMs = 600L
    private var language = Locale.getDefault().toLanguageTag()

    override fun updateLanguage(languagePref: LanguagePref) {
        language = if (languagePref == LanguagePref.AUTO) Locale.getDefault().toLanguageTag() else languagePref.code
    }

    override fun start(wakeWord: String, onWake: (trailingCommand: String?) -> Unit) {
        targetWakeWord = wakeWord.ifBlank { "Mira" }
        callback = onWake
        running = true
        backoffMs = 600L
        handler.removeCallbacksAndMessages(null)
        handler.post { listenLoop() }
    }

    override fun updateWakeWord(wakeWord: String) {
        targetWakeWord = wakeWord.ifBlank { "Mira" }
    }

    override fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        handler.post { destroyRecognizer() }
    }

    private fun listenLoop() {
        if (!running) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return

        destroyRecognizer()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    if (!running) return
                    // Longer backoff on busy/network errors to protect battery
                    backoffMs = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 500L
                        else -> (backoffMs * 2).coerceAtMost(8000L)
                    }
                    handler.postDelayed({ listenLoop() }, backoffMs)
                }

                override fun onResults(results: Bundle?) {
                    backoffMs = 600L
                    val heard = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (!checkWakeMatch(heard)) {
                        if (running) handler.postDelayed({ listenLoop() }, 400L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { recognizer?.startListening(intent) }
    }

    private fun checkWakeMatch(raw: String): Boolean {
        if (!running || raw.isBlank()) return false
        val normalized = raw.lowercase(Locale.getDefault()).trim()
        val target = targetWakeWord.lowercase(Locale.getDefault()).trim()

        val aliases = mutableSetOf(target, "hey $target", "hi $target", "ok $target")
        if (target == "mira" || target == "মিরা" || target == "मीरा") {
            aliases.addAll(listOf("mira", "meera", "myrah", "মিরা", "মীরা", "হে মিরা", "मीरा", "मिरा"))
        }

        val matched = aliases.firstOrNull { normalized.contains(it) } ?: return false
        val trailing = normalized.substringAfter(matched, "").trim().ifBlank { null }

        running = false
        destroyRecognizer()
        callback?.invoke(trailing)
        return true
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.destroy()
        }
        recognizer = null
    }
}
