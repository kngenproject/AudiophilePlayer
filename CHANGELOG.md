# Changelog

Semua perubahan penting pada proyek **AudiophilePlayer** dicatat dalam file ini.

## [1.1.0] - 2026-12-22
### Added
- **PCM Stream Decoder & AudioEngine (`PcmStreamPlayer.kt` & `AudioEngine.kt`):** Mendukung pemutaran langsung FLAC, WAV, MP3, AAC, dan OGG melalui `MediaExtractor` + `MediaCodec` ke `AudioTrack` (`MODE_STREAM`).
- **Bit-Perfect & USB Direct Routing (`ExclusiveAudioManager.kt`):** Dukungan `MIXER_BEHAVIOR_BIT_PERFECT` pada Android 14+ (API 34+) serta rute langsung ke perangkat `TYPE_USB_DEVICE` / `TYPE_USB_HEADSET`.
- **Music Folder Library Scanner (`MusicLibrary.kt`):** Pemindaian otomatis file audio lokal yang dikelompokkan berdasarkan folder beserta tampilan *All Tracks*.
- **Foreground Playback Service (`AudioPlaybackService.kt`):** Menjaga pemutaran musik tetap berjalan stabil di latar belakang saat layar mati.
- **Walkman-Inspired Console UI (`MainActivity.kt`):** Telemetri *real-time* (`SRC kHz/bit -> DAC kHz/bit`), indikator *VU peak level*, pemilihan USB DAC aktif, *seekbar*, serta kontrol pemutaran lengkap.
- **Automated GitHub Releases CI:** Pembuatan APK *signed* otomatis dan publikasi langsung ke halaman GitHub Releases beserta *changelog*.

### Fixed
- Menghapus konflik `aapt2FromMavenOverride` dan `local.properties` khusus Termux saat proses kompilasi di GitHub Actions.
- Menyelaraskan `versionName` dan `versionCode` aplikasi agar otomatis mengikuti file `VERSION`.

## [1.0.2] - 2026-12-21
### Changed
- Pembaruan konfigurasi auto-build CI.

## [1.0.1] - 2026-12-21
### Changed
- Penyesuaian alur kompilasi otomatis.

## [1.0.0] - 2026-12-21
### Added
- Rilis awal kerangka deteksi USB DAC (`UsbDacManager`) dan antarmuka dasar Jetpack Compose.
