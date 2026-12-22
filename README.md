<p align="center"><img src="assets/logo.png" width="160" alt="AudiophilePlayer Logo"/></p>

# AudiophilePlayer

Pemutar musik Android ringan dengan fokus pada rute audio **USB DAC** langsung dan mode **Bit-Perfect** (Android 14+), dibangun menggunakan **Kotlin**, **Jetpack Compose**, dan **Android MediaCodec / AudioTrack**.

---

## Fitur Utama

- **Deteksi Otomatis USB DAC:** Mendeteksi perangkat `USB_DEVICE` dan `USB_HEADSET` secara *real-time* saat terhubung atau dilepas, lengkap dengan informasi *sample rate*, *bit depth* (16/24/32-bit), dan *channel*.
- **Bit-Perfect USB Exclusive (Android 14+):** Menggunakan `AudioManager.setPreferredMixerAttributes()` (`MIXER_BEHAVIOR_BIT_PERFECT`) untuk mengirim aliran PCM tanpa *resampling* sistem saat didukung oleh DAC.
- **Direct PCM Decoding Engine:** Men-decode format **FLAC, WAV, MP3, AAC, dan OGG** melalui `MediaExtractor` + `MediaCodec` dan mengirimkannya langsung ke `AudioTrack` (`MODE_STREAM`).
- **Folder-Based Music Library:** Memindai penyimpanan lokal secara otomatis dan mengelompokkan lagu per folder untuk navigasi cepat.
- **Telemetri Sinyal Real-Time:** Menampilkan perbandingan langsung jalur sinyal sumber ke DAC (`SRC kHz/bit → DAC kHz/bit`), *bitrate* (kbps), status rute (`BIT-PERFECT` / `USB DIRECT` / `INTERNAL`), serta indikator level puncak (*VU bar*).
- **Background Playback Service:** Dilengkapi `ForegroundService` (`mediaPlayback`) agar pemutaran tetap berjalan lancar di latar belakang.

---

## Persyaratan Sistem

- **OS:** Android 10 (API 29) hingga Android 16 (API 36)
- **Bit-Perfect Mixer API:** Android 14 (API 34) ke atas + USB DAC eksternal yang mendukung format PCM yang sesuai
- **Hardware:** Ponsel Android dengan dukungan USB OTG / USB Host

---

## Unduh APK

APK siap pasang tersedia langsung di halaman **[Releases](../../releases)** repositori ini (diperbarui otomatis setiap ada pembaruan pada branch `main`).

---

## Kompilasi Manual (CLI / Termux / Linux)

```bash
git clone [https://github.com/kngenproject/AudiophilePlayer.git](https://github.com/kngenproject/AudiophilePlayer.git)
cd AudiophilePlayer
gradle --no-daemon assembleDebug
```

Hasil kompilasi berada di:
`app/build/outputs/apk/debug/app-debug.apk`

---

## Struktur Proyek

```text
app/src/main/java/com/audiophile/player/
├── MainActivity.kt                        # Antarmuka utama & kontrol pemutar
├── audio/
│   ├── decoder/PcmStreamPlayer.kt         # Decoder MediaCodec & telemetri PCM
│   ├── engine/AudioEngine.kt              # Wrapper AudioTrack MODE_STREAM
│   ├── exclusive/ExclusiveAudioManager.kt # Konfigurasi Bit-Perfect Android 14+
│   └── usb/UsbDacManager.kt               # Pemindai perangkat & kapabilitas USB DAC
├── library/MusicLibrary.kt                # Pemindai MediaStore & pengelompokan folder
└── service/AudioPlaybackService.kt        # Foreground service pemutaran latar belakang
```

---

## Lisensi

Proyek ini dirilis untuk keperluan pengembangan dan penggunaan audio pribadi.
