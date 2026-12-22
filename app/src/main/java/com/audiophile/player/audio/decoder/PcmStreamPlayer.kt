package com.audiophile.player.audio.decoder

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.audiophile.player.audio.engine.AudioEngine
import com.audiophile.player.audio.exclusive.ExclusiveAudioManager
import com.audiophile.player.audio.exclusive.ExclusiveResult
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class StreamTelemetry(
    val sourceSampleRate: Int = 44100,
    val sourceBitDepth: Int = 16,
    val sourceBitrateKbps: Int = 0,
    val outputSampleRate: Int = 44100,
    val outputBitDepth: Int = 16,
    val codecMime: String = "-",
    val exclusiveStatus: String = "IDLE",
    val isBitPerfect: Boolean = false,
    val isDirectUsb: Boolean = false,
    val peakLevel: Float = 0f
)

class PcmStreamPlayer(
    private val context: Context,
    private val onProgress: (positionMs: Long, durationMs: Long, peak: Float) -> Unit,
    private val onTelemetry: (StreamTelemetry) -> Unit,
    private val onStateChanged: (isPlaying: Boolean) -> Unit,
    private val onCompleted: () -> Unit
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val exclusiveManager = ExclusiveAudioManager(audioManager)
    private val engine = AudioEngine()

    private var workerThread: Thread? = null
    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val pendingSeekMs = AtomicLong(-1L)

    @Volatile
    private var activeDevice: AudioDeviceInfo? = null

    @Volatile
    private var currentUri: Uri? = null

    @Volatile
    var durationMs: Long = 0L
        private set

    @Volatile
    var positionMs: Long = 0L
        private set

    fun setOutputDevice(device: AudioDeviceInfo?) {
        activeDevice = device
        engine.setPreferredDevice(device)
    }

    fun playUri(uri: Uri, device: AudioDeviceInfo?) {
        stop()
        currentUri = uri
        activeDevice = device
        isRunning.set(true)
        isPaused.set(false)
        pendingSeekMs.set(-1L)

        workerThread = Thread({
            decodeAndPlayLoop(uri)
        }, "AudiophilePcmThread").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun togglePlayPause() {
        if (!isRunning.get()) return
        val nextPaused = !isPaused.get()
        isPaused.set(nextPaused)
        if (nextPaused) {
            engine.pause()
            onStateChanged(false)
        } else {
            engine.play()
            onStateChanged(true)
        }
    }

    fun seekTo(ms: Long) {
        if (isRunning.get()) {
            pendingSeekMs.set(ms.coerceIn(0L, durationMs.coerceAtLeast(1L)))
        }
    }

    fun stop() {
        isRunning.set(false)
        isPaused.set(false)
        workerThread?.interrupt()
        try {
            workerThread?.join(500)
        } catch (_: Exception) {
        }
        workerThread = null
        engine.release()
        exclusiveManager.disable(activeDevice)
        onStateChanged(false)
    }

    private fun decodeAndPlayLoop(uri: Uri) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null

        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }

            if (audioTrackIndex < 0 || inputFormat == null) {
                isRunning.set(false)
                onStateChanged(false)
                return
            }

            extractor.selectTrack(audioTrackIndex)

            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: "audio/raw"
            val sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100

            val channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            durationMs = durationUs / 1000L

            val sourceBitrate = if (inputFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_BIT_RATE) / 1000
            } else 0

            val sourceBitDepth = detectSourceBitDepth(inputFormat, mime, sourceBitrate, sampleRate, channelCount)
            val desiredEncoding = encodingForBitDepth(sourceBitDepth)

            val dev = activeDevice
            val exclResult: ExclusiveResult = exclusiveManager.configureForDevice(
                device = dev,
                targetRate = sampleRate,
                targetEncoding = desiredEncoding
            )

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var negotiatedEncoding = exclResult.negotiatedEncoding
            var outputRate = exclResult.negotiatedRate
            var engineReady = engine.initialize(
                sampleRate = sampleRate,
                encoding = AudioFormat.ENCODING_PCM_16BIT,
                channelCount = channelCount,
                preferredDevice = dev
            )

            if (!engineReady) {
                isRunning.set(false)
                onStateChanged(false)
                return
            }

            engine.play()
            onStateChanged(true)

            onTelemetry(
                StreamTelemetry(
                    sourceSampleRate = sampleRate,
                    sourceBitDepth = sourceBitDepth,
                    sourceBitrateKbps = if (sourceBitrate > 0) sourceBitrate else (sampleRate * sourceBitDepth * channelCount) / 1000,
                    outputSampleRate = outputRate,
                    outputBitDepth = bitDepthFromEncoding(negotiatedEncoding),
                    codecMime = mime.removePrefix("audio/").uppercase(),
                    exclusiveStatus = exclResult.statusLabel,
                    isBitPerfect = exclResult.isBitPerfect,
                    isDirectUsb = exclResult.isDirectUsb
                )
            )

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEOS = false
            var sawOutputEOS = false
            var activePcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var activeChannels = channelCount
            var activeSampleRate = sampleRate
            var lastUiUpdate = 0L

            while (isRunning.get() && !sawOutputEOS) {
                val seekTarget = pendingSeekMs.getAndSet(-1L)
                if (seekTarget >= 0L) {
                    extractor.seekTo(seekTarget * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    engine.flush()
                    if (!isPaused.get()) engine.play()
                    sawInputEOS = false
                    sawOutputEOS = false
                    positionMs = seekTarget
                }

                if (isPaused.get()) {
                    try {
                        Thread.sleep(25)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                if (!sawInputEOS) {
                    val inIndex = codec.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex)
                        if (inBuffer != null) {
                            val sampleSize = extractor.readSampleData(inBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex, 0, 0, 0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                sawInputEOS = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIndex, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        activeSampleRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else sampleRate
                        activeChannels = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else channelCount
                        activePcmEncoding = if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioFormat.ENCODING_PCM_16BIT

                        engine.initialize(
                            sampleRate = activeSampleRate,
                            encoding = activePcmEncoding,
                            channelCount = activeChannels,
                            preferredDevice = activeDevice
                        )
                        engine.play()

                        onTelemetry(
                            StreamTelemetry(
                                sourceSampleRate = sampleRate,
                                sourceBitDepth = sourceBitDepth,
                                sourceBitrateKbps = if (sourceBitrate > 0) sourceBitrate else (sampleRate * sourceBitDepth * channelCount) / 1000,
                                outputSampleRate = activeSampleRate,
                                outputBitDepth = bitDepthFromEncoding(activePcmEncoding),
                                codecMime = mime.removePrefix("audio/").uppercase(),
                                exclusiveStatus = exclResult.statusLabel,
                                isBitPerfect = exclResult.isBitPerfect && activeSampleRate == sampleRate,
                                isDirectUsb = activeDevice != null
                            )
                        )
                    }

                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = ByteArray(bufferInfo.size)
                            outBuffer.get(chunk)

                            engine.write(chunk, 0, chunk.size)

                            positionMs = (bufferInfo.presentationTimeUs / 1000L).coerceAtLeast(0L)
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 80L) {
                                lastUiUpdate = now
                                val peak = calculateRmsPeak(chunk, activePcmEncoding)
                                onProgress(positionMs, durationMs, peak)
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEOS = true
                        }
                    }
                }
            }

            if (isRunning.get() && sawOutputEOS) {
                isRunning.set(false)
                onStateChanged(false)
                onCompleted()
            }
        } catch (_: Exception) {
            isRunning.set(false)
            onStateChanged(false)
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
            engine.release()
        }
    }

    private fun detectSourceBitDepth(
        format: MediaFormat,
        mime: String,
        bitrateKbps: Int,
        sampleRate: Int,
        channels: Int
    ): Int {
        if (format.containsKey("bits-per-sample")) {
            return format.getInteger("bits-per-sample")
        }
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            return bitDepthFromEncoding(format.getInteger(MediaFormat.KEY_PCM_ENCODING))
        }
        if (mime.contains("flac") || mime.contains("raw") || mime.contains("alac")) {
            val uncompressed16Kbps = (sampleRate * 16 * channels) / 1000
            if (bitrateKbps > uncompressed16Kbps * 1.15) return 24
        }
        return 16
    }

    private fun encodingForBitDepth(bits: Int): Int {
        return when {
            bits >= 32 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> AudioFormat.ENCODING_PCM_32BIT
            bits >= 24 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            else -> AudioFormat.ENCODING_PCM_16BIT
        }
    }

    private fun bitDepthFromEncoding(encoding: Int): Int {
        return when {
            encoding == AudioFormat.ENCODING_PCM_16BIT -> 16
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                encoding == AudioFormat.ENCODING_PCM_32BIT -> 32
            encoding == AudioFormat.ENCODING_PCM_FLOAT -> 32
            else -> 16
        }
    }

    private fun calculateRmsPeak(pcm: ByteArray, encoding: Int): Float {
        if (pcm.size < 4) return 0f
        var sumSq = 0.0
        var count = 0
        if (encoding == AudioFormat.ENCODING_PCM_16BIT) {
            var i = 0
            while (i + 1 < pcm.size) {
                val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort()
                val norm = sample / 32768.0
                sumSq += norm * norm
                count++
                i += 8
            }
        } else {
            val buf = ByteBuffer.wrap(pcm)
            while (buf.remaining() >= 4) {
                val norm = buf.int.toDouble() / Int.MAX_VALUE.toDouble()
                sumSq += norm * norm
                count++
                if (buf.remaining() >= 12) buf.position(buf.position() + 12)
            }
        }
        if (count == 0) return 0f
        return (sqrt(sumSq / count) * 2.4).toFloat().coerceIn(0f, 1f)
    }
}
