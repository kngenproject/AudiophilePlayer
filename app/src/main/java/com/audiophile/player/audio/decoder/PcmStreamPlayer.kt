package com.audiophile.player.audio.decoder

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.audiophile.player.audio.engine.AudioEngine
import com.audiophile.player.audio.exclusive.ExclusiveAudioManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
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
    // Tiap lagu punya sesi dan AudioTrack sendiri agar tidak saling menimpa
    private class Session(val uri: Uri) {
        val running = AtomicBoolean(true)
        val paused = AtomicBoolean(false)
        val seekMs = AtomicLong(-1L)
        val engine = AudioEngine()
        var thread: Thread? = null
    }

    private class Output(
        val rate: Int,
        val inChannels: Int,
        val inEncoding: Int,
        val outChannels: Int,
        val outEncoding: Int,
        val format: AudioFormat,
        val bitPerfect: Boolean,
        val telemetry: StreamTelemetry
    )

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val exclusive = ExclusiveAudioManager(audioManager)
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var session: Session? = null

    @Volatile
    private var activeDevice: AudioDeviceInfo? = null

    @Volatile
    var durationMs: Long = 0L
        private set

    @Volatile
    var positionMs: Long = 0L
        private set

    fun setOutputDevice(device: AudioDeviceInfo?) {
        val old = activeDevice
        if (old?.id == device?.id) return
        val s = session
        if (s == null || !s.running.get()) {
            exclusive.disable(old)
            activeDevice = device
            return
        }
        // DAC berganti: buka ulang jalur. DAC dicabut: pause.
        val pause = s.paused.get() || device == null
        start(s.uri, device, positionMs, pause)
        if (pause) onStateChanged(false)
    }

    val isActive: Boolean
        get() = session?.running?.get() == true

    fun playUri(uri: Uri, device: AudioDeviceInfo?, startMs: Long = 0L) {
        start(uri, device, startMs, false)
    }

    fun togglePlayPause() {
        val s = session ?: return
        if (!s.running.get()) return
        val pause = !s.paused.get()
        s.paused.set(pause)
        if (pause) s.engine.pause() else s.engine.play()
        onStateChanged(!pause)
    }

    fun seekTo(ms: Long) {
        session?.seekMs?.set(ms.coerceIn(0L, durationMs.coerceAtLeast(1L)))
    }

    fun stop() {
        val s = session
        session = null
        if (s != null) {
            s.running.set(false)
            s.engine.pause()
            s.thread?.interrupt()
            try {
                s.thread?.join(1000)
            } catch (_: InterruptedException) {
            }
        }
        exclusive.disable(activeDevice)
    }

    private fun start(uri: Uri, device: AudioDeviceInfo?, startMs: Long, paused: Boolean) {
        stop()
        activeDevice = device
        positionMs = startMs
        val s = Session(uri)
        s.paused.set(paused)
        if (startMs > 0L) s.seekMs.set(startMs)
        session = s
        s.thread = Thread({ decodeLoop(s) }, "AudiophilePcmThread").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun post(s: Session, block: () -> Unit) {
        main.post { if (session === s) block() }
    }

    private fun decodeLoop(s: Session) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var completed = false

        try {
            extractor.setDataSource(context, s.uri, null)
            var index = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    index = i
                    break
                }
            }
            check(index >= 0) { "Tidak ada trek audio" }
            val input = extractor.getTrackFormat(index)
            extractor.selectTrack(index)

            val mime = input.getString(MediaFormat.KEY_MIME) ?: "audio/raw"
            val sourceBits = sourceBitDepth(s.uri, input)
            durationMs = if (input.containsKey(MediaFormat.KEY_DURATION)) {
                input.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else 0L
            val bitrate = if (input.containsKey(MediaFormat.KEY_BIT_RATE)) {
                input.getInteger(MediaFormat.KEY_BIT_RATE) / 1000
            } else 0

            codec = createDecoder(mime, input, sourceBits)

            val info = MediaCodec.BufferInfo()
            var output: Output? = null
            var inputDone = false
            var verified = false
            var lastUi = 0L

            while (s.running.get()) {
                val seek = s.seekMs.getAndSet(-1L)
                if (seek >= 0L) {
                    extractor.seekTo(seek * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    s.engine.flush()
                    if (output != null && !s.paused.get()) s.engine.play()
                    inputDone = false
                    positionMs = seek
                }

                if (s.paused.get()) {
                    Thread.sleep(25)
                    continue
                }

                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000L)
                    if (i >= 0) {
                        val buffer = codec.getInputBuffer(i)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val o = codec.dequeueOutputBuffer(info, 10_000L)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Jalur baru dibuka setelah format PCM asli diketahui
                    val f = codec.outputFormat
                    val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    } else AudioFormat.ENCODING_PCM_16BIT

                    val old = output
                    if (old == null || old.rate != rate || old.inChannels != channels ||
                        old.inEncoding != encoding
                    ) {
                        if (old != null) s.engine.drain()
                        val kbps = if (bitrate > 0) bitrate else rate * sourceBits * channels / 1000
                        val next = openOutput(s, mime, rate, channels, encoding, sourceBits, kbps)
                        output = next
                        verified = false
                        if (!s.paused.get()) s.engine.play()
                        post(s) {
                            onTelemetry(next.telemetry)
                            onStateChanged(!s.paused.get())
                        }
                    }
                } else if (o >= 0) {
                    val out = output
                    val buffer = codec.getOutputBuffer(o)
                    if (out != null && buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val samples = readSamples(buffer, out.inEncoding)
                        val pcm = pack(samples, out.inChannels, out.outChannels, out.outEncoding)
                        writeFully(s, pcm)

                        // Verifikasi rute dan mixer benar-benar aktif
                        val routed = s.engine.routedDevice
                        if (!verified && out.bitPerfect && routed != null) {
                            verified = true
                            val dac = activeDevice
                            if (dac == null || routed.id != dac.id ||
                                !exclusive.isApplied(dac, out.format)
                            ) {
                                val failed = out.telemetry.copy(
                                    isBitPerfect = false,
                                    exclusiveStatus = "RUTE/MIXER TIDAK TERVERIFIKASI"
                                )
                                post(s) { onTelemetry(failed) }
                            }
                        }

                        positionMs = (info.presentationTimeUs / 1000L).coerceAtLeast(0L)
                        val now = System.currentTimeMillis()
                        if (now - lastUi >= 80L) {
                            lastUi = now
                            val position = positionMs
                            val level = peak(samples)
                            post(s) { onProgress(position, durationMs, level) }
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        s.engine.drain()
                        completed = true
                        break
                    }
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            val message = "ERROR: ${e.message ?: e.javaClass.simpleName}"
            post(s) {
                onTelemetry(StreamTelemetry(exclusiveStatus = message))
                onStateChanged(false)
            }
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            codec?.release()
            extractor.release()
            s.engine.release()
            val finished = completed && s.running.getAndSet(false)
            s.running.set(false)
            if (finished) {
                post(s) {
                    exclusive.disable(activeDevice)
                    onStateChanged(false)
                    onCompleted()
                }
            }
        }
    }

    private fun createDecoder(mime: String, input: MediaFormat, sourceBits: Int): MediaCodec {
        // Tanpa permintaan ini FLAC 24-bit didecode menjadi 16-bit
        val hiRes = sourceBits > 16 && mime != "audio/raw"
        if (hiRes) {
            input.setInteger(
                MediaFormat.KEY_PCM_ENCODING,
                if (sourceBits > 24) AudioFormat.ENCODING_PCM_32BIT else AudioFormat.ENCODING_PCM_FLOAT
            )
        }
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(input, null, null, 0)
        codec.start()
        return codec
    }

    private fun openOutput(
        s: Session,
        mime: String,
        rate: Int,
        channels: Int,
        encoding: Int,
        sourceBits: Int,
        kbps: Int
    ): Output {
        val device = activeDevice
        val result = exclusive.configure(device, rate, sourceBits)
        var format = result.format
        var status = result.status

        if (format != null && !s.engine.open(format, exclusive.attributes, device)) {
            exclusive.disable(device)
            format = null
            status = "AUDIOTRACK BIT-PERFECT GAGAL DIBUKA"
        }

        val perfectOpened = format != null
        if (format == null) {
            format = AudioFormat.Builder()
                .setSampleRate(rate)
                .setEncoding(
                    if (sourceBits > 16) AudioFormat.ENCODING_PCM_FLOAT
                    else AudioFormat.ENCODING_PCM_16BIT
                )
                .setChannelMask(
                    if (channels == 1) AudioFormat.CHANNEL_OUT_MONO
                    else AudioFormat.CHANNEL_OUT_STEREO
                )
                .build()
            check(s.engine.open(format, exclusive.attributes, device)) {
                "AudioTrack gagal: $rate Hz"
            }
        }

        val decodedLossless = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> sourceBits <= 16
            AudioFormat.ENCODING_PCM_FLOAT,
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> sourceBits <= 24
            AudioFormat.ENCODING_PCM_32BIT -> true
            else -> false
        }
        val bitPerfect = perfectOpened && decodedLossless && channels <= 2
        if (perfectOpened && !decodedLossless) status = "DECODER MENURUNKAN BIT DEPTH"
        if (channels > 2) status = "MULTICHANNEL: HANYA L/R"

        return Output(
            rate = rate,
            inChannels = channels,
            inEncoding = encoding,
            outChannels = format.channelCount,
            outEncoding = format.encoding,
            format = format,
            bitPerfect = bitPerfect,
            telemetry = StreamTelemetry(
                sourceSampleRate = rate,
                sourceBitDepth = sourceBits,
                sourceBitrateKbps = kbps,
                outputSampleRate = format.sampleRate,
                outputBitDepth = when (format.encoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> 16
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                    else -> 32
                },
                codecMime = mime.removePrefix("audio/").uppercase(),
                exclusiveStatus = status,
                isBitPerfect = bitPerfect,
                isDirectUsb = device != null
            )
        )
    }

    private fun writeFully(s: Session, pcm: ByteArray) {
        var offset = 0
        while (offset < pcm.size && s.running.get() && s.seekMs.get() < 0L) {
            if (s.paused.get()) {
                Thread.sleep(25)
                continue
            }
            val n = s.engine.write(pcm, offset, pcm.size - offset)
            check(n >= 0 || !s.running.get()) { "AudioTrack write error $n" }
            if (n > 0) offset += n else Thread.sleep(5)
        }
    }

    // Semua format dijadikan integer 32-bit rata kiri, tanpa dither/volume
    private fun readSamples(source: ByteBuffer, encoding: Int): IntArray {
        val b = source.slice().order(ByteOrder.nativeOrder())
        return when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT ->
                IntArray(b.remaining() / 2) { b.short.toInt() shl 16 }
            AudioFormat.ENCODING_PCM_24BIT_PACKED ->
                IntArray(b.remaining() / 3) {
                    val lo = b.get().toInt() and 0xFF
                    val mid = b.get().toInt() and 0xFF
                    val hi = b.get().toInt() and 0xFF
                    (lo shl 8) or (mid shl 16) or (hi shl 24)
                }
            AudioFormat.ENCODING_PCM_32BIT ->
                IntArray(b.remaining() / 4) { b.int }
            AudioFormat.ENCODING_PCM_FLOAT ->
                IntArray(b.remaining() / 4) {
                    (b.float.toDouble() * 8388608.0).roundToLong()
                        .coerceIn(-8388608L, 8388607L).toInt() shl 8
                }
            else -> error("Encoding PCM tidak didukung: $encoding")
        }
    }

    private fun pack(samples: IntArray, inCh: Int, outCh: Int, encoding: Int): ByteArray {
        val frames = samples.size / inCh
        val width = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 4
        }
        val out = ByteBuffer.allocate(frames * outCh * width).order(ByteOrder.nativeOrder())
        for (frame in 0 until frames) {
            for (ch in 0 until outCh) {
                val v = samples[frame * inCh + minOf(ch, inCh - 1)]
                when (encoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> out.putShort((v shr 16).toShort())
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                        out.put((v shr 8).toByte())
                        out.put((v shr 16).toByte())
                        out.put((v shr 24).toByte())
                    }
                    AudioFormat.ENCODING_PCM_FLOAT -> out.putFloat(v / 2147483648f)
                    else -> out.putInt(v)
                }
            }
        }
        return out.array()
    }

    private fun peak(samples: IntArray): Float {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i < samples.size) {
            val v = samples[i] / 2147483648.0
            sum += v * v
            count++
            i += 7
        }
        if (count == 0) return 0f
        return (sqrt(sum / count) * 2.4).toFloat().coerceIn(0f, 1f)
    }

    // Bit depth asli dibaca dari header FLAC/WAV, bukan ditebak dari bitrate
    private fun sourceBitDepth(uri: Uri, format: MediaFormat): Int {
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val head = ByteArray(65536)
                var size = 0
                while (size < head.size) {
                    val n = stream.read(head, size, head.size - size)
                    if (n < 0) break
                    size += n
                }
                fun u8(i: Int) = head[i].toInt() and 0xFF
                fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
                fun tag(i: Int) = String(head, i, 4, Charsets.US_ASCII)

                if (size >= 26 && tag(0) == "fLaC") {
                    return (((u8(20) and 1) shl 4) or (u8(21) ushr 4)) + 1
                }
                if (size >= 44 && tag(0) == "RIFF" && tag(8) == "WAVE") {
                    var p = 12
                    while (p + 8 <= size) {
                        val length = u16(p + 4) or (u16(p + 6) shl 16)
                        if (tag(p) == "fmt " && p + 24 <= size) {
                            val extensible = u16(p + 8) == 0xFFFE && p + 28 <= size
                            return if (extensible) u16(p + 26) else u16(p + 22)
                        }
                        if (length < 0) break
                        p += 8 + length + (length and 1)
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (format.containsKey("bits-per-sample")) return format.getInteger("bits-per-sample")
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            return when (format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
                else -> 16
            }
        }
        return 16
    }
}
