package com.audiophile.player.audio.engine

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack

class AudioEngine {

    @Volatile
    private var track: AudioTrack? = null
    private var frameBytes = 4
    private var bufferMs = 0L
    private var bytesWritten = 0L

    val routedDevice: AudioDeviceInfo?
        get() = try { track?.routedDevice } catch (_: Exception) { null }

    fun open(format: AudioFormat, attributes: AudioAttributes, device: AudioDeviceInfo?): Boolean {
        release()
        return try {
            val sampleBytes = when (format.encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> 2
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                else -> 4
            }
            frameBytes = sampleBytes * format.channelCount
            val mask = if (format.channelCount == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            val min = AudioTrack.getMinBufferSize(format.sampleRate, mask, format.encoding)
            val quarterSecond = format.sampleRate * frameBytes / 4
            val size = maxOf(min * 4, quarterSecond) / frameBytes * frameBytes
            bufferMs = size * 1000L / (format.sampleRate * frameBytes)

            val created = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (device != null) created.preferredDevice = device
            track = created
            bytesWritten = 0L
            created.state == AudioTrack.STATE_INITIALIZED
        } catch (_: Exception) {
            false
        }
    }

    fun play() {
        try { track?.play() } catch (_: Exception) {}
    }

    fun pause() {
        try { track?.pause() } catch (_: Exception) {}
    }

    fun flush() {
        try {
            track?.pause()
            track?.flush()
        } catch (_: Exception) {
        }
        bytesWritten = 0L
    }

    fun write(pcm: ByteArray, offset: Int, size: Int): Int {
        val t = track ?: return -1
        val n = t.write(pcm, offset, size, AudioTrack.WRITE_BLOCKING)
        if (n > 0) bytesWritten += n
        return n
    }

    // Tunggu sisa buffer habis supaya akhir lagu tidak terpotong
    fun drain() {
        val t = track ?: return
        try {
            t.stop()
            val frames = bytesWritten / frameBytes
            val deadline = System.currentTimeMillis() + bufferMs + 500
            while ((t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < frames &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(10)
            }
        } catch (_: Exception) {
        }
    }

    fun release() {
        try {
            track?.pause()
            track?.flush()
            track?.release()
        } catch (_: Exception) {
        } finally {
            track = null
        }
    }
}
