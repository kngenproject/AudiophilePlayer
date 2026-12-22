package com.audiophile.player

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.audiophile.player.audio.decoder.PcmStreamPlayer
import com.audiophile.player.audio.decoder.StreamTelemetry
import com.audiophile.player.audio.usb.UsbDacManager
import com.audiophile.player.library.AudioTrackItem
import com.audiophile.player.service.AudioPlaybackService

// Hidup selama proses aplikasi, tidak ikut mati bersama Activity
@SuppressLint("StaticFieldLeak")
object PlayerController {
    var queue by mutableStateOf<List<AudioTrackItem>>(emptyList())
        private set
    var index by mutableStateOf(-1)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(0L)
        private set
    var peakLevel by mutableStateOf(0f)
        private set
    var telemetry by mutableStateOf(StreamTelemetry())
        private set
    var shuffle by mutableStateOf(false)
        private set
    var repeatMode by mutableStateOf(0) // 0 mati, 1 semua, 2 satu
        private set
    var cover by mutableStateOf<Bitmap?>(null)
        private set

    val currentTrack: AudioTrackItem?
        get() = queue.getOrNull(index)

    private lateinit var app: Context
    private lateinit var player: PcmStreamPlayer
    private lateinit var audio: AudioManager
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var focusRequest: AudioFocusRequest
    private val main = Handler(Looper.getMainLooper())
    private var device: AudioDeviceInfo? = null
    private var order: List<Int> = emptyList()
    private var resumeOnFocus = false
    private var lastSave = 0L
    private var ready = false

    private val prefs
        get() = app.getSharedPreferences("player", Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (ready) return
        ready = true
        app = context.applicationContext
        audio = app.getSystemService(AudioManager::class.java)
        wakeLock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audiophile:playback")
        wakeLock.setReferenceCounted(false)
        shuffle = prefs.getBoolean("shuffle", false)
        repeatMode = prefs.getInt("repeat", 0)

        player = PcmStreamPlayer(
            context = app,
            onProgress = { pos, dur, peak ->
                positionMs = pos
                if (dur > 0) durationMs = dur
                peakLevel = peak
                if (System.currentTimeMillis() - lastSave > 5000L) savePosition()
            },
            onTelemetry = { telemetry = it },
            onStateChanged = { playing ->
                isPlaying = playing
                if (playing) {
                    wakeLock.acquire()
                } else {
                    peakLevel = 0f
                    if (wakeLock.isHeld) wakeLock.release()
                    savePosition()
                }
                notifyService()
            },
            onCompleted = { completed() }
        )

        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) resume()
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    else -> if (isPlaying) {
                        pause()
                        resumeOnFocus = true
                    }
                }
            }, main)
            .build()

        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                pause()
            }
        }, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))

        val dacs = UsbDacManager(app)
        device = dacs.scan().firstOrNull()?.deviceInfo
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { it.id == device?.id }) setOutput(null)
            }
        }, main)
    }

    fun setOutput(newDevice: AudioDeviceInfo?) {
        device = newDevice
        player.setOutputDevice(newDevice)
    }

    fun restore(tracks: List<AudioTrackItem>) {
        if (queue.isNotEmpty()) return
        val byId = tracks.associateBy { it.id }
        val ids = prefs.getString("queue", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }
        val saved = ids.mapNotNull { byId[it] }
        val found = saved.indexOfFirst { it.id == prefs.getLong("track", -1L) }
        if (found < 0) return
        queue = saved
        index = found
        positionMs = prefs.getLong("position", 0L)
        durationMs = saved[found].durationMs
        buildOrder()
        loadCover(saved[found])
    }

    fun play(newQueue: List<AudioTrackItem>, newIndex: Int, startMs: Long = 0L) {
        val track = newQueue.getOrNull(newIndex) ?: return
        val changed = newQueue != queue
        queue = newQueue
        index = newIndex
        positionMs = startMs
        durationMs = track.durationMs
        if (changed || order.size != newQueue.size) {
            buildOrder()
            prefs.edit().putString("queue", newQueue.joinToString(",") { it.id.toString() }).apply()
        }
        loadCover(track)
        savePosition()
        resumeOnFocus = false
        if (audio.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        player.playUri(track.uri, device, startMs)
        notifyService()
    }

    fun toggle() {
        if (isPlaying) pause() else resume()
    }

    fun pause() {
        resumeOnFocus = false
        if (isPlaying) player.togglePlayPause()
    }

    fun resume() {
        resumeOnFocus = false
        if (isPlaying || currentTrack == null) return
        if (!player.isActive) {
            play(queue, index, positionMs)
        } else if (audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            player.togglePlayPause()
        }
    }

    fun seekTo(ms: Long) {
        positionMs = ms
        if (player.isActive) player.seekTo(ms)
        notifyService()
    }

    fun next() = step(1)

    fun previous() {
        if (positionMs > 3000L) seekTo(0L) else step(-1)
    }

    fun toggleShuffle() {
        shuffle = !shuffle
        buildOrder()
        prefs.edit().putBoolean("shuffle", shuffle).apply()
    }

    fun cycleRepeat() {
        repeatMode = (repeatMode + 1) % 3
        prefs.edit().putInt("repeat", repeatMode).apply()
    }

    private fun step(offset: Int) {
        if (order.isEmpty()) return
        val at = order.indexOf(index).coerceAtLeast(0)
        play(queue, order[(at + offset + order.size) % order.size])
    }

    private fun completed() {
        when {
            repeatMode == 2 -> play(queue, index)
            repeatMode == 0 && order.indexOf(index) == order.lastIndex -> {
                positionMs = 0L
                savePosition()
                audio.abandonAudioFocusRequest(focusRequest)
                notifyService()
            }
            else -> step(1)
        }
    }

    private fun buildOrder() {
        val all = queue.indices.toList()
        order = if (shuffle && index in all) {
            listOf(index) + (all - index).shuffled()
        } else {
            all
        }
    }

    private fun savePosition() {
        val track = currentTrack ?: return
        lastSave = System.currentTimeMillis()
        prefs.edit().putLong("track", track.id).putLong("position", positionMs).apply()
    }

    private fun loadCover(track: AudioTrackItem) {
        cover = null
        Thread {
            val retriever = MediaMetadataRetriever()
            val image = try {
                retriever.setDataSource(app, track.uri)
                retriever.embeddedPicture?.let { bytes ->
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    options.inSampleSize = maxOf(1, maxOf(options.outWidth, options.outHeight) / 600)
                    options.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                }
            } catch (_: Exception) {
                null
            } finally {
                retriever.release()
            }
            main.post {
                if (currentTrack?.id == track.id) {
                    cover = image
                    notifyService()
                }
            }
        }.start()
    }

    private fun notifyService() {
        if (currentTrack == null) return
        try {
            app.startForegroundService(Intent(app, AudioPlaybackService::class.java))
        } catch (_: Exception) {
        }
    }
}
