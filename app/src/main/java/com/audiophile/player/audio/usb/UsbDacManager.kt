package com.audiophile.player.audio.usb

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build

data class DacInfo(
    val id: Int,
    val name: String,
    val type: String,
    val sampleRates: List<Int>,
    val encodings: List<Int>,
    val channels: List<Int>,
    val deviceInfo: AudioDeviceInfo
) {
    fun formattedEncodings(): String {
        if (encodings.isEmpty()) return "Auto PCM"
        return encodings.mapNotNull { enc ->
            when {
                enc == AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    enc == AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    enc == AudioFormat.ENCODING_PCM_32BIT -> "32-bit"
                enc == AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float"
                else -> null
            }
        }.distinct().joinToString(" / ").ifEmpty { "PCM" }
    }

    fun formattedRates(): String {
        if (sampleRates.isEmpty()) return "44.1 - 384 kHz (Adaptive)"
        return sampleRates.sorted().joinToString(", ") { rate ->
            if (rate % 1000 == 0) "${rate / 1000}k" else String.format("%.1fk", rate / 1000.0)
        }
    }
}

class UsbDacManager(context: Context) {

    private val manager = context.getSystemService(AudioManager::class.java)

    fun scan(): List<DacInfo> {
        return manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            .map {
                val rawName = it.productName?.toString()?.trim().orEmpty()
                DacInfo(
                    id = it.id,
                    name = rawName.ifEmpty { "USB Audio DAC #${it.id}" },
                    type = if (it.type == AudioDeviceInfo.TYPE_USB_HEADSET) "USB HEADSET DAC" else "USB AUDIO CLASS DAC",
                    sampleRates = it.sampleRates.toList(),
                    encodings = it.encodings.toList(),
                    channels = it.channelCounts.toList(),
                    deviceInfo = it
                )
            }
    }
}
