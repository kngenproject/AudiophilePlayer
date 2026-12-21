package com.audiophile.player.audio.exclusive

import android.media.*
import android.os.Build
import androidx.annotation.RequiresApi

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class ExclusiveAudioManager(
    private val manager: AudioManager
) {
    private val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

    fun enable(
        device: AudioDeviceInfo,
        rate: Int,
        encoding: Int = AudioFormat.ENCODING_PCM_16BIT
    ): Boolean {
        val channelMask =
            AudioFormat.CHANNEL_OUT_STEREO

        val available =
            manager.getSupportedMixerAttributes(device)

        val matching = available.firstOrNull {
            it.mixerBehavior ==
                AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
            it.format.sampleRate == rate &&
            it.format.encoding == encoding &&
            it.format.channelMask == channelMask
        } ?: return false

        return manager.setPreferredMixerAttributes(
            attributes,
            device,
            matching
        )
    }

    fun disable(device: AudioDeviceInfo) {
        manager.clearPreferredMixerAttributes(
            attributes,
            device
        )
    }
}
