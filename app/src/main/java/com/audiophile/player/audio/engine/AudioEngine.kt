package com.audiophile.player.audio.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

class AudioEngine {

    private var track: AudioTrack? = null

    fun initialize(
        sampleRate: Int = 44100,
        encoding: Int = AudioFormat.ENCODING_PCM_16BIT
    ): Boolean {
        release()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(encoding)
            .setChannelMask(
                AudioFormat.CHANNEL_OUT_STEREO
            )
            .build()

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(
                AudioAttributes.CONTENT_TYPE_MUSIC
            )
            .build()

        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            encoding
        )

        if (minBuffer <= 0) return false

        track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuffer * 4)
            .setTransferMode(
                AudioTrack.MODE_STREAM
            )
            .build()

        return track?.state == AudioTrack.STATE_INITIALIZED
    }

    fun play() {
        track?.play()
    }

    fun write(pcm: ByteArray, size: Int): Int {
        return track?.write(
            pcm, 0, size, AudioTrack.WRITE_BLOCKING
        ) ?: -1
    }

    fun stop() {
        if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) {
            track?.stop()
        }
    }

    fun release() {
        track?.release()
        track = null
    }
}
