package com.audiophile.player

import android.media.AudioDeviceInfo
import android.media.AudioDeviceCallback
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.audiophile.player.audio.usb.UsbDacManager
import com.audiophile.player.audio.usb.DacInfo

private val Background = Color(0xFF090D13)
private val SurfaceDark = Color(0xFF151D29)
private val Accent = Color(0xFF16D6A0)

class MainActivity : ComponentActivity() {

    private lateinit var dacManager: UsbDacManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        dacManager = UsbDacManager(this)

        setContent {
            var devices by remember {
                mutableStateOf(dacManager.scan())
            }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Background,
                    surface = SurfaceDark,
                    primary = Accent
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Background
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp)
                    ) {
                        Text(
                            "AUDIOPHILE",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Accent
                        )

                        Text(
                            "USB Music Player",
                            color = Color.LightGray
                        )

                        Spacer(Modifier.height(28.dp))

                        Text(
                            "OUTPUT DEVICE",
                            color = Accent,
                            style = MaterialTheme.typography.labelLarge
                        )

                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = {
                                devices = dacManager.scan()
                            }
                        ) {
                            Text("SCAN USB DAC")
                        }

                        Spacer(Modifier.height(16.dp))

                        if (devices.isEmpty()) {
                            Text(
                                "No USB DAC connected",
                                color = Color.Gray
                            )
                        }

                        LazyColumn {
                            items(devices) { dac ->
                                DacCard(dac)
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        Text(
                            "EXCLUSIVE AUDIO ENGINE",
                            color = Accent
                        )
                        Text(
                            "Android 10 - 16",
                            color = Color.Gray
                        )
                        Text(
                            "Bit-perfect: Not verified",
                            color = Color.Yellow
                        )
                    }
                }
            }
        }

        val audioManager =
            getSystemService(AudioManager::class.java)

        audioManager.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(
                    addedDevices: Array<out AudioDeviceInfo>
                ) {
                    // Refresh on USB connection
                    runOnUiThread {
                        // UI can refresh through lifecycle state
                    }
                }

                override fun onAudioDevicesRemoved(
                    removedDevices: Array<out AudioDeviceInfo>
                ) {
                    runOnUiThread {
                        // Handle DAC disconnection
                    }
                }
            },
            null
        )
    }
}

@Composable
private fun DacCard(dac: DacInfo) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = SurfaceDark
        )
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                dac.name,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium
            )

            Text(
                dac.type,
                color = Accent
            )

            Spacer(Modifier.height(8.dp))

            Text(
                "Sample Rates: ${
                    dac.sampleRates.joinToString()
                }",
                color = Color.LightGray
            )

            Text(
                "Channels: ${
                    dac.channels.joinToString()
                }",
                color = Color.LightGray
            )

            Text(
                "Encodings: ${
                    dac.encodings.joinToString()
                }",
                color = Color.LightGray
            )
        }
    }
}
