package com.sajidalam.familygps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.util.Locale

class LocationSyncService : Service() {

    companion object {
        private const val CHANNEL_ID = "srk3_location_sync_channel"
        private const val NOTIFICATION_ID = 1002
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("SRK 3 GPS Sync Ready"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val systemName = intent?.getStringExtra("SYSTEM_NAME") ?: "SRK 3 Trading"
        val mode = intent?.getStringExtra("EXTRA_MODE")
            ?: intent?.getStringExtra(LocationService.EXTRA_MODE)
            ?: "office"
        startForeground(NOTIFICATION_ID, buildNotification("$systemName ($mode) Sync Active"))

        try {
            val forwardIntent = Intent(this, LocationService::class.java).apply {
                if (intent?.action == "ACTION_BOOKER_RETURN" || intent?.action == LocationService.ACTION_BOOKER_RETURN) {
                    action = LocationService.ACTION_BOOKER_RETURN
                }
                intent?.extras?.let { putExtras(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(forwardIntent)
            } else {
                startService(forwardIntent)
            }
        } catch (_: Exception) {
        }

        if (intent?.action == "ACTION_BOOKER_RETURN" || intent?.action == LocationService.ACTION_BOOKER_RETURN) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SRK 3 Location Sync Service",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SRK 3 Trading")
            .setContentText(contentText.uppercase(Locale.US))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
