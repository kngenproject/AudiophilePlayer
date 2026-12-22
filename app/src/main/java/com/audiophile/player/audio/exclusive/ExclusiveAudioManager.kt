package com.audiophile.player.audio.exclusive

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build

data class ExclusiveResult(
    val isBitPerfect: Boolean,
    val isDirectUsb: Boolean,
    val negotiatedRate: Int,
    val negotiatedEncoding: Int,
    val statusLabel: String
)

class ExclusiveAudioManager(
    private val manager: AudioManager
) {
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    fun configureForDevice(
        device: AudioDeviceInfo?,
        targetRate: Int,
        targetEncoding: Int
    ): ExclusiveResult {
        if (device == null) {
            return ExclusiveResult(
                isBitPerfect = false,
                isDirectUsb = false,
                negotiatedRate = targetRate,
                negotiatedEncoding = targetEncoding,
                statusLabel = "INTERNAL SPEAKER / SYSTEM MIXER"
            )
        }

        val supportedRates = device.sampleRates.toList()
        val chosenRate = when {
            supportedRates.isEmpty() -> targetRate
            supportedRates.contains(targetRate) -> targetRate
            else -> supportedRates.minByOrNull { kotlin.math.abs(it - targetRate) } ?: targetRate
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val channelMask = AudioFormat.CHANNEL_OUT_STEREO
            val available = try {
                manager.getSupportedMixerAttributes(device)
            } catch (_: Exception) {
                emptyList()
            }

            val bitPerfectCandidates = available.filter {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    it.format.channelMask == channelMask
            }

            val exactMatch = bitPerfectCandidates.firstOrNull {
                it.format.sampleRate == chosenRate && it.format.encoding == targetEncoding
            } ?: bitPerfectCandidates.firstOrNull {
                it.format.sampleRate == chosenRate
            } ?: bitPerfectCandidates.firstOrNull()

            if (exactMatch != null) {
                val applied = try {
                    manager.setPreferredMixerAttributes(attributes, device, exactMatch)
                } catch (_: Exception) {
                    false
                }
                if (applied) {
                    return ExclusiveResult(
                        isBitPerfect = true,
                        isDirectUsb = true,
                        negotiatedRate = exactMatch.format.sampleRate,
                        negotiatedEncoding = exactMatch.format.encoding,
                        statusLabel = "BIT-PERFECT USB EXCLUSIVE (ANDROID 14+)"
                    )
                }
            }
        }

        return ExclusiveResult(
            isBitPerfect = false,
            isDirectUsb = true,
            negotiatedRate = chosenRate,
            negotiatedEncoding = targetEncoding,
            statusLabel = "DIRECT USB DAC ROUTE (OS MIXER)"
        )
    }

    fun disable(device: AudioDeviceInfo?) {
        if (device != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                manager.clearPreferredMixerAttributes(attributes, device)
            } catch (_: Exception) {
            }
        }
    }
}
