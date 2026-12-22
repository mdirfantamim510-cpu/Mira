package com.mira.connector.ai

import android.content.Context
import android.content.Intent
import com.mira.connector.core.AgentSettings
import com.mira.connector.core.FallbackMode
import com.mira.connector.core.ToolDefinitions
import com.mira.connector.device.ToolDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiClient(
    private val context: Context,
    private val toolDispatcher: ToolDispatcher
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    // Compact rolling conversation history for multi-turn context
    private val conversationHistory = mutableListOf<JSONObject>()

    fun clearHistory() {
        conversationHistory.clear()
    }

    suspend fun sendWithTools(
        userText: String,
        settings: AgentSettings
    ): Result<String> = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            return@withContext if (settings.fallbackMode == FallbackMode.OPEN_GEMINI_APP) {
                val opened = openGeminiAppFallback(context, userText)
                if (opened) Result.success("API key সেট করা নেই — Google Gemini অ্যাপ খোলা হয়েছে।")
                else Result.failure(IllegalStateException("Gemini API key is missing and Google Gemini app is not installed."))
            } else {
                Result.failure(IllegalStateException("Gemini API key is missing. Add it in Settings."))
            }
        }

        // Append user message
        conversationHistory.add(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userText)))
        )
        trimHistory()

        val toolsArray = JSONArray().put(
            JSONObject().put("functionDeclarations", ToolDefinitions.buildFunctionDeclarations())
        )
        val systemInstruction = JSONObject().put(
            "parts", JSONArray().put(
                JSONObject().put("text", ToolDefinitions.buildSystemInstruction(settings))
            )
        )

        val url = "https://generativelanguage.googleapis.com/v1beta/models/${settings.restModel}:generateContent?key=${settings.apiKey}"

        // Multi-step function-calling loop (up to 6 chained tool calls per turn)
        repeat(6) {
            val payload = JSONObject()
                .put("system_instruction", systemInstruction)
                .put("contents", JSONArray(conversationHistory))
                .put("tools", toolsArray)

            val request = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val responseBody = try {
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        if (settings.fallbackMode == FallbackMode.OPEN_GEMINI_APP) {
                            openGeminiAppFallback(context, userText)
                        }
                        return@withContext Result.failure(
                            IllegalStateException("Gemini API HTTP ${resp.code}: ${body.take(240)}")
                        )
                    }
                    body
                }
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            }

            val root = JSONObject(responseBody)
            val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
                ?: return@withContext Result.failure(IllegalStateException("Empty response from Gemini."))
            val content = candidate.optJSONObject("content")
                ?: return@withContext Result.failure(IllegalStateException("Missing content in Gemini response."))

            val parts = content.optJSONArray("parts") ?: JSONArray()
            conversationHistory.add(content)

            val functionCalls = mutableListOf<JSONObject>()
            val textParts = mutableListOf<String>()

            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.has("functionCall")) {
                    functionCalls.add(part.getJSONObject("functionCall"))
                } else if (part.has("text")) {
                    textParts.add(part.getString("text"))
                }
            }

            if (functionCalls.isEmpty()) {
                val finalReply = textParts.joinToString("\n").trim()
                return@withContext Result.success(finalReply.ifBlank { "Done." })
            }

            // Execute all requested tools and send results back to Gemini
            val responseParts = JSONArray()
            for (fc in functionCalls) {
                val name = fc.optString("name")
                val args = fc.optJSONObject("args") ?: JSONObject()
                val toolResult = toolDispatcher.execute(name, args)
                val functionResponse = JSONObject()
                    .put("name", name)
                    .put("response", toolResult)
                if (fc.has("id")) functionResponse.put("id", fc.getString("id"))
                responseParts.put(JSONObject().put("functionResponse", functionResponse))
            }

            conversationHistory.add(
                JSONObject()
                    .put("role", "user")
                    .put("parts", responseParts)
            )
            trimHistory()
        }

        Result.success("Maximum tool steps reached for this request.")
    }

    private fun trimHistory() {
        while (conversationHistory.size > 24) {
            conversationHistory.removeAt(0)
        }
        // History must begin with a user text turn, never a tool call or tool response
        while (conversationHistory.isNotEmpty() && !isUserText(conversationHistory[0])) {
            conversationHistory.removeAt(0)
        }
    }

    private fun isUserText(content: JSONObject): Boolean =
        content.optString("role") == "user" &&
            content.optJSONArray("parts")?.optJSONObject(0)?.has("text") == true

    companion object {
        const val GEMINI_PACKAGE = "com.google.android.apps.bard"

        fun openGeminiAppFallback(context: Context, query: String): Boolean {
            return try {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage(GEMINI_PACKAGE)
                    putExtra(Intent.EXTRA_TEXT, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (e: Exception) {
                false
            }
        }
    }
}
