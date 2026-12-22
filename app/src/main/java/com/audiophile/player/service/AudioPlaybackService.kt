package com.audiophile.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.audiophile.player.MainActivity

class AudioPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "audiophile_playback_channel"
        const val NOTIF_ID = 1001
        const val ACTION_UPDATE = "com.audiophile.player.ACTION_UPDATE"
        const val ACTION_STOP = "com.audiophile.player.ACTION_STOP"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_SUBTITLE = "extra_subtitle"
        const val EXTRA_PLAYING = "extra_playing"

        fun updateNotification(
            context: Context,
            title: String,
            subtitle: String,
            isPlaying: Boolean
        ) {
            val intent = Intent(context, AudioPlaybackService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
                putExtra(EXTRA_PLAYING, isPlaying)
            }
            context.startForegroundService(intent)
        }

        fun stopService(context: Context) {
            context.stopService(Intent(context, AudioPlaybackService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Audiophile USB DAC Playback",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Bit-perfect USB DAC background audio engine"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Audiophile Player"
        val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "USB DAC Audio Engine Ready"
        val isPlaying = intent?.getBooleanExtra(EXTRA_PLAYING, false) ?: false

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(if (isPlaying) "▶ $subtitle" else "❚❚ $subtitle")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(isPlaying)
            .build()

        startForeground(
            NOTIF_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
