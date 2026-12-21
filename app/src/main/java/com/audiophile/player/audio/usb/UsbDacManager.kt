package com.audiophile.player.audio.usb

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

data class DacInfo(
    val id: Int,
    val name: String,
    val type: String,
    val sampleRates: List<Int>,
    val encodings: List<Int>,
    val channels: List<Int>
)

class UsbDacManager(context: Context) {

    private val manager =
        context.getSystemService(AudioManager::class.java)

    fun scan(): List<DacInfo> {
        return manager.getDevices(
            AudioManager.GET_DEVICES_OUTPUTS
        ).filter {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }.map {
            DacInfo(
                id = it.id,
                name = it.productName.toString(),
                type = if (
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                ) "USB_HEADSET" else "USB_DEVICE",
                sampleRates = it.sampleRates.toList(),
                encodings = it.encodings.toList(),
                channels = it.channelCounts.toList()
            )
        }
    }
}
