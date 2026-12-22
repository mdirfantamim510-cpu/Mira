package com.mira.connector.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.content.pm.ServiceInfo
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.mira.connector.MainActivity
import com.mira.connector.MiraApp
import com.mira.connector.R
import com.mira.connector.ai.GeminiClient
import com.mira.connector.ai.GeminiLiveVoiceClient
import com.mira.connector.ai.StandardVoiceController
import com.mira.connector.core.AgentRuntime
import com.mira.connector.core.AgentState
import com.mira.connector.core.MessageRole
import com.mira.connector.core.VoiceMode
import com.mira.connector.device.ToolDispatcher
import com.mira.connector.wakeword.WakeWordManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AgentForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var toolDispatcher: ToolDispatcher
    private lateinit var geminiClient: GeminiClient
    private lateinit var voiceController: StandardVoiceController
    private lateinit var liveVoiceClient: GeminiLiveVoiceClient
    private lateinit var wakeWordManager: WakeWordManager
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val settingsStore = MiraApp.instance.settingsStore
        toolDispatcher = ToolDispatcher(this, settingsStore)
        geminiClient = GeminiClient(this, toolDispatcher)
        voiceController = StandardVoiceController(this)
        liveVoiceClient = GeminiLiveVoiceClient(toolDispatcher)
        wakeWordManager = WakeWordManager(this)

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mira::AgentWakeLock")

        // Keep notification and wake-word synchronized with live settings/state
        scope.launch {
            settingsStore.settings.collectLatest { s ->
                wakeWordManager.updateWakeWord(s.wakeWord)
                wakeWordManager.updateLanguage(s.languagePref)
                updateNotification(s.wakeWord, AgentRuntime.agentState.value)
            }
        }
        scope.launch {
            AgentRuntime.agentState.collectLatest { state ->
                val word = settingsStore.settings.value.wakeWord
                updateNotification(word, state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAgentCompletely()
                return START_NOT_STICKY
            }
            ACTION_SEND_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (text.isNotBlank()) handleUserPrompt(text)
            }
            ACTION_START_VOICE -> {
                startVoiceTurn()
            }
            ACTION_CLEAR_HISTORY -> {
                geminiClient.clearHistory()
                AgentRuntime.clearMessages()
            }
            else -> {
                val started = runCatching { ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    buildNotification(
                        MiraApp.instance.settingsStore.settings.value.wakeWord,
                        AgentState.STANDBY
                    ),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                ) }.isSuccess
                if (!started) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                AgentRuntime.setServiceRunning(true)
                val s = MiraApp.instance.settingsStore.settings.value
                if (s.wakeWordEnabled) {
                    wakeWordManager.start(s.wakeWord, s.languagePref) { trailing ->
                        onWakeWordDetected(trailing)
                    }
                } else {
                    AgentRuntime.setState(AgentState.STANDBY)
                }
            }
        }
        return START_STICKY
    }

    private fun onWakeWordDetected(trailingCommand: String?) {
        acquireShortWakeLock()
        AgentRuntime.setState(AgentState.ACTIVE)
        val settings = MiraApp.instance.settingsStore.settings.value
        if (settings.voiceMode == VoiceMode.GEMINI_LIVE_WS && settings.apiKey.isNotBlank()) {
            startVoiceTurn(trailingCommand)
        } else if (!trailingCommand.isNullOrBlank()) {
            handleUserPrompt(trailingCommand)
        } else {
            startVoiceTurn()
        }
    }

    private fun startVoiceTurn(firstCommand: String? = null) {
        if (liveVoiceClient.isActive) return
        val settings = MiraApp.instance.settingsStore.settings.value
        wakeWordManager.pauseForActiveTurn()
        voiceController.stopSpeaking()

        if (settings.voiceMode == VoiceMode.GEMINI_LIVE_WS && settings.apiKey.isNotBlank()) {
            AgentRuntime.setState(AgentState.ACTIVE)
            liveVoiceClient.start(settings, firstCommand) { closedReason ->
                scope.launch {
                    if (!closedReason.isNullOrBlank()) {
                        AgentRuntime.addMessage(MessageRole.SYSTEM_ERROR, "Live Voice closed: $closedReason")
                    }
                    resumeStandbyIfNeeded()
                }
            }
        } else {
            AgentRuntime.setState(AgentState.LISTENING)
            voiceController.startSingleCapture(
                languagePref = settings.languagePref,
                onResult = { spoken -> handleUserPrompt(spoken) },
                onError = { err ->
                    AgentRuntime.addMessage(MessageRole.SYSTEM_ERROR, err)
                    resumeStandbyIfNeeded()
                }
            )
        }
    }

    private fun handleUserPrompt(text: String) {
        val settings = MiraApp.instance.settingsStore.settings.value
        wakeWordManager.pauseForActiveTurn()
        AgentRuntime.addMessage(MessageRole.USER, text)
        AgentRuntime.setState(AgentState.THINKING)

        scope.launch {
            val result = geminiClient.sendWithTools(text, settings)
            result.fold(
                onSuccess = { reply ->
                    AgentRuntime.addMessage(MessageRole.ASSISTANT, reply)
                    voiceController.speak(reply, settings.languagePref) { resumeStandbyIfNeeded() }
                },
                onFailure = { err ->
                    AgentRuntime.addMessage(
                        MessageRole.SYSTEM_ERROR,
                        err.message ?: "Request failed."
                    )
                    resumeStandbyIfNeeded()
                }
            )
        }
    }

    private fun resumeStandbyIfNeeded() {
        val settings = MiraApp.instance.settingsStore.settings.value
        if (!AgentRuntime.isServiceRunning.value) return
        if (settings.wakeWordEnabled) {
            wakeWordManager.resumeStandby()
        } else {
            AgentRuntime.setState(AgentState.STANDBY)
        }
    }

    private fun stopAgentCompletely() {
        AgentRuntime.setServiceRunning(false)
        wakeWordManager.stop()
        liveVoiceClient.stop()
        voiceController.release()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireShortWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(10_000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun updateNotification(wakeWord: String, state: AgentState) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(NOTIF_ID, buildNotification(wakeWord, state))
    }

    private fun buildNotification(wakeWord: String, state: AgentState): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val contentText = when (state) {
            AgentState.STANDBY -> "Standby — Waiting for \"$wakeWord\""
            AgentState.LISTENING -> "Listening..."
            AgentState.THINKING -> "Gemini is thinking / running tools..."
            AgentState.ACTIVE -> "Active — Live conversation"
            AgentState.OFFLINE -> "Offline — Wake word paused"
            AgentState.OFF -> "Stopped"
        }

        return NotificationCompat.Builder(this, MiraApp.CHANNEL_AGENT)
            .setSmallIcon(R.drawable.ic_mira_notif)
            .setContentTitle("$wakeWord (মিরা)")
            .setContentText(contentText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, "Stop $wakeWord", stopIntent)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        wakeWordManager.stop()
        liveVoiceClient.stop()
        voiceController.release()
        releaseWakeLock()
        AgentRuntime.setServiceRunning(false)
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.mira.connector.action.START"
        const val ACTION_STOP = "com.mira.connector.action.STOP"
        const val ACTION_SEND_TEXT = "com.mira.connector.action.SEND_TEXT"
        const val ACTION_START_VOICE = "com.mira.connector.action.START_VOICE"
        const val ACTION_CLEAR_HISTORY = "com.mira.connector.action.CLEAR_HISTORY"
        const val EXTRA_TEXT = "extra_text"

        private fun hasMic(context: Context): Boolean {
            val ok = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!ok) AgentRuntime.addMessage(
                MessageRole.SYSTEM_ERROR,
                "Microphone permission is needed. Open Permissions (shield icon) and enable it."
            )
            return ok
        }

        fun start(context: Context) {
            if (!hasMic(context)) return
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        fun sendText(context: Context, text: String) {
            if (!hasMic(context)) return
            val intent = Intent(context, AgentForegroundService::class.java)
                .setAction(ACTION_SEND_TEXT)
                .putExtra(EXTRA_TEXT, text)
            context.startForegroundService(intent)
        }

        fun startVoice(context: Context) {
            if (!hasMic(context)) return
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_START_VOICE)
            context.startForegroundService(intent)
        }

        fun clearHistory(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_CLEAR_HISTORY)
            context.startService(intent)
        }
    }
}
