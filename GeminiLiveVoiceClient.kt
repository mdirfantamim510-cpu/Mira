package com.mira.connector.ai

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import com.mira.connector.core.AgentRuntime
import com.mira.connector.core.AgentSettings
import com.mira.connector.core.MessageRole
import com.mira.connector.core.ToolDefinitions
import com.mira.connector.device.ToolDispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional Gemini Multimodal Live API WebSocket client.
 * Streams 16kHz PCM mic audio up, plays 24kHz PCM audio down,
 * supports barge-in interruption, and dispatches Gemini toolCall events.
 */
class GeminiLiveVoiceClient(
    private val toolDispatcher: ToolDispatcher
) {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private val active = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private var player: ExecutorService? = null
    private var onClosed: ((String?) -> Unit)? = null
    @Volatile private var lastActivity = 0L
    @Volatile private var playbackEndsAt = 0L
    private val heard = StringBuilder()
    private val said = StringBuilder()

    val isActive: Boolean get() = active.get()

    // Close the session after silence so wake-word standby can resume (saves free quota)
    private val idleCheck = object : Runnable {
        override fun run() {
            if (!active.get()) return
            val quietSince = maxOf(lastActivity, playbackEndsAt)
            if (SystemClock.elapsedRealtime() - quietSince > 15_000L) finish(null)
            else handler.postDelayed(this, 1_000L)
        }
    }

    fun start(settings: AgentSettings, firstCommand: String?, onClosed: (String?) -> Unit) {
        if (!active.compareAndSet(false, true)) return
        this.onClosed = onClosed
        lastActivity = SystemClock.elapsedRealtime()
        playbackEndsAt = 0L
        heard.clear()
        said.clear()
        player = Executors.newSingleThreadExecutor()
        initAudioTrack()

        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${settings.apiKey}"
        webSocket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            private fun current(ws: WebSocket) = active.get() && ws === webSocket

            override fun onOpen(webSocket: WebSocket, response: Response) {
                sendSetup(webSocket, settings)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (current(webSocket)) handleServerMessage(webSocket, text, firstCommand)
            }

            // Gemini Live sends its JSON messages as binary frames
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (current(webSocket)) handleServerMessage(webSocket, bytes.utf8(), firstCommand)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (current(webSocket)) finish(t.message ?: "Live WebSocket connection failed.")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (current(webSocket)) finish(reason.ifBlank { null })
            }
        })
        handler.postDelayed(idleCheck, 1_000L)
    }

    private fun finish(reason: String?) {
        val callback = onClosed
        if (!active.get()) return
        stop()
        callback?.invoke(reason)
    }

    private fun sendSetup(ws: WebSocket, settings: AgentSettings) {
        val declarations = ToolDefinitions.buildFunctionDeclarations()
        for (i in 0 until declarations.length()) {
            declarations.getJSONObject(i).put("behavior", "BLOCKING")
        }
        val setup = JSONObject()
            .put("model", "models/${settings.liveModel}")
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", ToolDefinitions.buildSystemInstruction(settings)))
                )
            )
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declarations)))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        ws.send(JSONObject().put("setup", setup).toString())
    }

    @SuppressLint("MissingPermission")
    private fun startMicStreaming(ws: WebSocket) {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf
        )
        audioRecord?.startRecording()

        val record = audioRecord ?: return
        Thread {
            val buffer = ByteArray(minBuf)
            while (active.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val b64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                    val msg = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "audio",
                            JSONObject()
                                .put("mimeType", "audio/pcm;rate=16000")
                                .put("data", b64)
                        )
                    )
                    ws.send(msg.toString())
                } else if (read < 0) {
                    break
                }
            }
        }.start()
    }

    private fun initAudioTrack() {
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        audioTrack?.play()
    }

    private fun handleServerMessage(ws: WebSocket, raw: String, firstCommand: String?) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return

        if (root.has("setupComplete")) {
            if (!firstCommand.isNullOrBlank()) {
                AgentRuntime.addMessage(MessageRole.USER, firstCommand)
                ws.send(
                    JSONObject().put("realtimeInput", JSONObject().put("text", firstCommand)).toString()
                )
            }
            runCatching { startMicStreaming(ws) }.onFailure { finish("Microphone error: ${it.message}") }
            return
        }

        root.optJSONObject("toolCall")?.let { toolCallObj ->
            lastActivity = SystemClock.elapsedRealtime()
            val calls = toolCallObj.optJSONArray("functionCalls") ?: JSONArray()
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val fc = calls.getJSONObject(i)
                val name = fc.optString("name")
                val args = fc.optJSONObject("args") ?: JSONObject()
                responses.put(
                    JSONObject()
                        .put("id", fc.optString("id"))
                        .put("name", name)
                        .put("response", toolDispatcher.execute(name, args))
                )
            }
            ws.send(
                JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)).toString()
            )
            lastActivity = SystemClock.elapsedRealtime()
            return
        }

        val content = root.optJSONObject("serverContent") ?: return
        lastActivity = SystemClock.elapsedRealtime()

        content.optJSONObject("inputTranscription")?.let { heard.append(it.optString("text")) }
        content.optJSONObject("outputTranscription")?.let { said.append(it.optString("text")) }

        if (content.optBoolean("interrupted", false)) {
            player?.shutdownNow()
            player = Executors.newSingleThreadExecutor()
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.play()
            }
            playbackEndsAt = 0L
        }

        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                if (!inline.optString("mimeType").startsWith("audio/pcm")) continue
                val pcm = Base64.decode(inline.optString("data"), Base64.DEFAULT)
                // 24 kHz, 16-bit mono = 48 bytes per millisecond
                playbackEndsAt = maxOf(playbackEndsAt, SystemClock.elapsedRealtime()) + pcm.size / 48
                val track = audioTrack
                runCatching { player?.execute { runCatching { track?.write(pcm, 0, pcm.size) } } }
            }
        }

        if (content.optBoolean("turnComplete", false)) {
            AgentRuntime.addMessage(MessageRole.USER, heard.toString().trim())
            AgentRuntime.addMessage(MessageRole.ASSISTANT, said.toString().trim())
            heard.clear()
            said.clear()
        }
    }

    fun stop() {
        if (!active.getAndSet(false)) return
        onClosed = null
        handler.removeCallbacks(idleCheck)
        runCatching { webSocket?.close(1000, "User stopped") }
        webSocket = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        player?.shutdownNow()
        player = null
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
    }
}
