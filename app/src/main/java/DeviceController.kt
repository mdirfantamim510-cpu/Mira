package com.mira.connector.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import com.mira.connector.accessibility.AgentAccessibilityService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class DeviceController(private val context: Context) {

    private var torchEnabled = false

    /** Android blocks background app launches unless an Accessibility Service is bound or Mira is on screen. */
    private fun launch(intent: Intent): Boolean {
        val service = AgentAccessibilityService.instance
        val process = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        val onScreen = process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        if (service == null && !onScreen) return false
        (service ?: context).startActivity(intent)
        return true
    }

    private val blocked =
        "Not done: Android blocks this while Mira is in the background. Enable Mira's Accessibility Service."

    fun openApp(appName: String): String {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val query = appName.trim().lowercase()

        // Exact match first, then contains match
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().trim().lowercase() == query
        } ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(query) ||
                it.activityInfo.packageName.lowercase().contains(query)
        } ?: return "Could not find an installed app matching '$appName'."

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return "App '${match.loadLabel(pm)}' has no launchable activity."

        if (!launch(launch)) return blocked
        return "Opened ${match.loadLabel(pm)}."
    }

    fun setVolume(streamType: String, levelPercent: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when (streamType.lowercase()) {
            "media", "music" -> AudioManager.STREAM_MUSIC
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }
        val clamped = levelPercent.coerceIn(0, 100)
        val max = audio.getStreamMaxVolume(stream)
        val target = ((clamped / 100f) * max).roundToInt()
        return try {
            audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            "Set $streamType volume to $clamped%."
        } catch (e: SecurityException) {
            "Permission denied for $streamType volume (DND policy may be active)."
        }
    }

    fun toggleFlashlight(enabled: Boolean): String {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "No flashlight found on this device."

        return try {
            cameraManager.setTorchMode(cameraId, enabled)
            torchEnabled = enabled
            if (enabled) "Flashlight turned ON." else "Flashlight turned OFF."
        } catch (e: Exception) {
            "Failed to toggle flashlight: ${e.message}"
        }
    }

    fun setBrightness(percent: Int): String {
        if (!Settings.System.canWrite(context)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launch(intent)
            return "WRITE_SETTINGS permission not granted. Opened the permission screen."
        }
        val value = ((percent.coerceIn(1, 100) / 100f) * 255f).roundToInt()
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS,
            value
        )
        return "Screen brightness set to ${percent.coerceIn(1, 100)}%."
    }

    fun openSettingsPanel(panel: String): String {
        val action = when (panel.lowercase()) {
            "wifi", "wi-fi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "mobile_data", "data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "dnd" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!launch(intent)) return blocked
        return "Opened $panel settings screen (Android restricts silent toggling)."
    }

    fun setAlarm(hour: Int, minute: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Mira Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            if (!launch(intent)) return blocked
            String.format(Locale.US, "Alarm set for %02d:%02d (%s).", hour, minute, label.ifBlank { "Mira Alarm" })
        }.getOrElse { "Could not open Clock app to set alarm: ${it.message}" }
    }

    fun setTimer(seconds: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Mira Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            if (!launch(intent)) return blocked
            "Timer started for ${seconds}s."
        }.getOrElse { "Could not open Clock app to start timer: ${it.message}" }
    }

    fun openDialer(phoneNumber: String): String {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${phoneNumber.trim()}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!launch(intent)) return blocked
        return "Opened dialer with $phoneNumber."
    }

    fun openSms(phoneNumber: String, message: String): String {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${phoneNumber.trim()}")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!launch(intent)) return blocked
        return "Opened SMS app to $phoneNumber with pre-filled message."
    }

    fun getDeviceStatus(): String {
        val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(net)
        val networkLabel = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            else -> "Connected"
        }

        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        return "Time: $timeStr | Battery: $batteryPct% (charging=$charging) | Network: $networkLabel | Flashlight: $torchEnabled"
    }
}
