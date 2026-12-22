package com.audiophile.player.audio.exclusive

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build

data class ExclusiveResult(
    val format: AudioFormat?,
    val status: String
)

class ExclusiveAudioManager(private val manager: AudioManager) {

    // Harus sama persis untuk preferred mixer dan AudioTrack
    val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    fun configure(device: AudioDeviceInfo?, rate: Int, sourceBits: Int): ExclusiveResult {
        if (device == null) return ExclusiveResult(null, "INTERNAL / SYSTEM MIXER")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return ExclusiveResult(null, "BUTUH ANDROID 14+ UNTUK BIT-PERFECT")
        }
        return try {
            val perfect = manager.getSupportedMixerAttributes(device).filter {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    it.format.channelCount == 2
            }
            // Sample rate wajib sama, bit depth tidak boleh turun
            val match = perfect
                .filter { it.format.sampleRate == rate && bitsOf(it.format.encoding) >= sourceBits }
                .minByOrNull { bitsOf(it.format.encoding) }

            when {
                perfect.isEmpty() -> ExclusiveResult(null, "DAC/ROM TIDAK MENYEDIAKAN BIT-PERFECT")
                match == null -> ExclusiveResult(null, "DAC TIDAK MENDUKUNG $rate Hz / $sourceBits-bit")
                manager.setPreferredMixerAttributes(attributes, device, match) ->
                    ExclusiveResult(match.format, "BIT-PERFECT USB")
                else -> ExclusiveResult(null, "SISTEM MENOLAK MODE BIT-PERFECT")
            }
        } catch (e: Exception) {
            ExclusiveResult(null, "BIT-PERFECT GAGAL: ${e.javaClass.simpleName}")
        }
    }

    fun isApplied(device: AudioDeviceInfo, format: AudioFormat): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        val current = manager.getPreferredMixerAttributes(attributes, device) ?: return false
        return current.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
            current.format == format
    }

    fun disable(device: AudioDeviceInfo?) {
        if (device != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                manager.clearPreferredMixerAttributes(attributes, device)
            } catch (_: Exception) {
            }
        }
    }

    private fun bitsOf(encoding: Int): Int = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_FLOAT -> 24 // presisi integer efektif
        AudioFormat.ENCODING_PCM_32BIT -> 32
        else -> 0
    }
}
