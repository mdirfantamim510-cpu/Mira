package com.mira.connector.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Defines all phone-control tools exposed to Gemini.
 * In this reversed Connector architecture, Gemini is the master controller
 * and invokes these declarations whenever it needs to act on the phone.
 */
object ToolDefinitions {

    fun buildSystemInstruction(settings: AgentSettings): String {
        val langRule = when (settings.languagePref) {
            LanguagePref.BENGALI -> "Always reply in concise, natural Bengali (বাংলা)."
            LanguagePref.ENGLISH -> "Always reply in concise, natural English."
            LanguagePref.HINDI -> "Always reply in concise, natural Hindi (हिन्दी)."
            LanguagePref.AUTO -> "Match the user's language (Hindi, Bengali or English). Keep replies concise and voice-friendly."
        }
        return """
            You are ${settings.wakeWord} (মিরা), an Android phone-control connector powered by Gemini.
            You control the user's Android phone using the provided tool functions.
            Rules:
            - $langRule
            - Whenever the user asks to open an app, adjust volume/brightness/flashlight, set an alarm/timer, inspect the screen, tap a button, scroll, or navigate Back/Home, call the appropriate tool immediately.
            - For multi-step UI tasks, you may call open_app, then get_screen_elements, then tap_visible_text.
            - For restricted toggles (Wi-Fi, Bluetooth, Mobile Data, Airplane mode), call open_settings_panel instead of claiming you toggled them directly.
            - Never bypass banking/password restrictions.
            - Be brief and clear about what tool action succeeded or failed.
        """.trimIndent()
    }

    fun buildFunctionDeclarations(): JSONArray = JSONArray().apply {
        put(fn(
            name = "open_app",
            description = "Open an installed Android app by name (e.g., YouTube, WhatsApp, Camera, Settings).",
            properties = JSONObject().put(
                "app_name", prop("STRING", "Name of the app to launch.")
            ),
            required = listOf("app_name")
        ))

        put(fn(
            name = "set_volume",
            description = "Set device volume level as a percentage from 0 to 100.",
            properties = JSONObject()
                .put("stream_type", prop("STRING", "One of: media, ring, alarm, notification."))
                .put("level_percent", prop("INTEGER", "Volume level from 0 to 100.")),
            required = listOf("stream_type", "level_percent")
        ))

        put(fn(
            name = "toggle_flashlight",
            description = "Turn the camera flashlight/torch ON or OFF.",
            properties = JSONObject()
                .put("enabled", prop("BOOLEAN", "True to turn ON, false to turn OFF.")),
            required = listOf("enabled")
        ))

        put(fn(
            name = "set_brightness",
            description = "Set screen brightness percentage from 1 to 100 (requires WRITE_SETTINGS).",
            properties = JSONObject()
                .put("percent", prop("INTEGER", "Brightness percentage 1..100.")),
            required = listOf("percent")
        ))

        put(fn(
            name = "open_settings_panel",
            description = "Open a specific Android Settings screen (required on modern Android for restricted toggles like Wi-Fi, Bluetooth, Mobile Data, Airplane mode).",
            properties = JSONObject()
                .put("panel", prop("STRING", "One of: wifi, bluetooth, mobile_data, airplane, display, sound, dnd, accessibility, battery, settings.")),
            required = listOf("panel")
        ))

        put(fn(
            name = "set_alarm",
            description = "Set an alarm using the phone's Clock app (24-hour time).",
            properties = JSONObject()
                .put("hour", prop("INTEGER", "Hour in 24h format (0..23)."))
                .put("minute", prop("INTEGER", "Minute (0..59)."))
                .put("label", prop("STRING", "Optional label for the alarm.")),
            required = listOf("hour", "minute")
        ))

        put(fn(
            name = "set_timer",
            description = "Start a countdown timer using the phone's Clock app.",
            properties = JSONObject()
                .put("seconds", prop("INTEGER", "Duration in seconds."))
                .put("label", prop("STRING", "Optional label for the timer.")),
            required = listOf("seconds")
        ))

        put(fn(
            name = "prepare_call",
            description = "Open the phone dialer with a phone number (does not silently place the call).",
            properties = JSONObject()
                .put("phone_number", prop("STRING", "Phone number to dial.")),
            required = listOf("phone_number")
        ))

        put(fn(
            name = "prepare_sms",
            description = "Open the SMS messaging app with a recipient number and pre-filled message text.",
            properties = JSONObject()
                .put("phone_number", prop("STRING", "Recipient phone number."))
                .put("message", prop("STRING", "Message body.")),
            required = listOf("phone_number", "message")
        ))

        put(fn(
            name = "get_screen_elements",
            description = "Read visible non-sensitive text/clickable items on the current screen using AccessibilityService.",
            properties = JSONObject()
                .put("max_items", prop("INTEGER", "Maximum number of elements to return (default 40).")),
            required = emptyList()
        ))

        put(fn(
            name = "tap_visible_text",
            description = "Tap a visible button or element matching the given text via AccessibilityService.",
            properties = JSONObject()
                .put("text", prop("STRING", "Visible text or content description to tap.")),
            required = listOf("text")
        ))

        put(fn(
            name = "scroll_screen",
            description = "Scroll the current screen via AccessibilityService.",
            properties = JSONObject()
                .put("direction", prop("STRING", "One of: down, up, left, right.")),
            required = listOf("direction")
        ))

        put(fn(
            name = "press_system_action",
            description = "Trigger a global Android navigation action via AccessibilityService.",
            properties = JSONObject()
                .put("action", prop("STRING", "One of: back, home, recents, notifications.")),
            required = listOf("action")
        ))

        put(fn(
            name = "get_device_status",
            description = "Get battery level, charging state, network status, and current device time.",
            properties = JSONObject(),
            required = emptyList()
        ))
    }

    private fun fn(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>
    ): JSONObject {
        val params = JSONObject()
            .put("type", "OBJECT")
            .put("properties", properties)
        if (required.isNotEmpty()) {
            params.put("required", JSONArray(required))
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", params)
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)
}
