package com.audiophile.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import com.audiophile.player.MainActivity
import com.audiophile.player.PlayerController

class AudioPlaybackService : Service() {

    private lateinit var session: MediaSession

    override fun onCreate() {
        super.onCreate()
        PlayerController.init(this)
        val channel = NotificationChannel(CHANNEL_ID, "Pemutaran Musik", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        session = MediaSession(this, "AudiophilePlayer")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = PlayerController.resume()
            override fun onPause() = PlayerController.pause()
            override fun onSkipToNext() = PlayerController.next()
            override fun onSkipToPrevious() = PlayerController.previous()
            override fun onSeekTo(pos: Long) = PlayerController.seekTo(pos)
        })
        session.isActive = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> PlayerController.toggle()
            ACTION_NEXT -> PlayerController.next()
            ACTION_PREV -> PlayerController.previous()
        }
        refresh()
        return START_NOT_STICKY
    }

    private fun refresh() {
        val track = PlayerController.currentTrack
        val playing = PlayerController.isPlaying
        val cover = PlayerController.cover

        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, track?.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, track?.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, track?.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, PlayerController.durationMs)
        if (cover != null) metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
        session.setMetadata(metadata.build())

        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlayerController.positionMs,
                    if (playing) 1f else 0f
                )
                .build()
        )

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(track?.title ?: "Audiophile Player")
            .setContentText(track?.artist.orEmpty())
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setLargeIcon(cover)
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Prev", ACTION_PREV))
            .addAction(
                action(
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    "Play/Pause",
                    ACTION_TOGGLE
                )
            )
            .addAction(action(android.R.drawable.ic_media_next, "Next", ACTION_NEXT))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    private fun action(icon: Int, label: String, name: String): Notification.Action {
        val intent = Intent(this, AudioPlaybackService::class.java).setAction(name)
        val pending = PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pending).build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!PlayerController.isPlaying) stopSelf()
    }

    override fun onDestroy() {
        session.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "audiophile_playback_channel"
        private const val NOTIF_ID = 1001
        private const val ACTION_TOGGLE = "com.audiophile.player.TOGGLE"
        private const val ACTION_NEXT = "com.audiophile.player.NEXT"
        private const val ACTION_PREV = "com.audiophile.player.PREV"
    }
}
