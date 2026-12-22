package com.audiophile.player.audio.engine

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack

class AudioEngine {

    private var track: AudioTrack? = null
    private var currentSampleRate: Int = 44100
    private var currentEncoding: Int = AudioFormat.ENCODING_PCM_16BIT

    fun initialize(
        sampleRate: Int = 44100,
        encoding: Int = AudioFormat.ENCODING_PCM_16BIT,
        channelCount: Int = 2,
        preferredDevice: AudioDeviceInfo? = null
    ): Boolean {
        release()

        val channelMask = if (channelCount <= 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(encoding)
            .setChannelMask(channelMask)
            .build()

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            channelMask,
            encoding
        )

        if (minBuffer <= 0) return false

        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuffer * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (preferredDevice != null) {
            audioTrack.preferredDevice = preferredDevice
        }

        track = audioTrack
        currentSampleRate = sampleRate
        currentEncoding = encoding
        return audioTrack.state == AudioTrack.STATE_INITIALIZED
    }

    fun setPreferredDevice(device: AudioDeviceInfo?) {
        track?.preferredDevice = device
    }

    fun play() {
        if (track?.state == AudioTrack.STATE_INITIALIZED) {
            track?.play()
        }
    }

    fun pause() {
        if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) {
            track?.pause()
        }
    }

    fun flush() {
        try {
            track?.pause()
            track?.flush()
        } catch (_: Exception) {
        }
    }

    fun write(pcm: ByteArray, offset: Int, size: Int): Int {
        val t = track ?: return -1
        if (t.state != AudioTrack.STATE_INITIALIZED) return -1
        return t.write(pcm, offset, size, AudioTrack.WRITE_BLOCKING)
    }

    fun stop() {
        try {
            if (track?.playState == AudioTrack.PLAYSTATE_PLAYING ||
                track?.playState == AudioTrack.PLAYSTATE_PAUSED
            ) {
                track?.stop()
            }
        } catch (_: Exception) {
        }
    }

    fun release() {
        try {
            stop()
            track?.release()
        } catch (_: Exception) {
        } finally {
            track = null
        }
    }
}
