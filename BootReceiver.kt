package com.mira.connector.receiver

import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.mira.connector.MainActivity
import com.mira.connector.MiraApp
import com.mira.connector.R
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mira.connector.data.SettingsStore
import com.mira.connector.service.AgentForegroundService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val settings = SettingsStore(context).settings.value
            if (settings.autoStartOnBoot) {
                // Android 14+ does not allow a microphone service to start from boot
                if (Build.VERSION.SDK_INT >= 34) showStartNotification(context)
                else AgentForegroundService.start(context)
            }
        }
    }

    private fun showStartNotification(context: Context) {
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).putExtra("start_agent", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, MiraApp.CHANNEL_AGENT)
            .setSmallIcon(R.drawable.ic_mira_notif)
            .setContentTitle("Mira")
            .setContentText("Tap to start voice standby")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(1002, notification)
    }
}
