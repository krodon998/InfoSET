package me.rerere.rikkahub.data.files

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs

/** Decode actual samples locally; never fabricate amplitudes for unsupported files. */
internal suspend fun decodeSpeechWaveform(file: File, bins: Int = 64): List<Float> {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return emptyList()
        val format = extractor.getTrackFormat(track)
        if (!format.containsKey(MediaFormat.KEY_DURATION)) return emptyList()
        val duration = format.getLong(MediaFormat.KEY_DURATION).takeIf { it > 0 } ?: return emptyList()
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return emptyList()
        extractor.selectTrack(track)
        val codec = MediaCodec.createDecoderByType(mime)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()
        val data = FloatArray(bins)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
        val deadline = android.os.SystemClock.elapsedRealtime() + 4500
        while (!outputDone && android.os.SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val input = codec.getInputBuffer(index) ?: return emptyList()
                    input.clear()
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val decoded = codec.outputFormat
                rate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
                channels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                pcmEncoding = if (decoded.containsKey(MediaFormat.KEY_PCM_ENCODING)) decoded.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            } else if (index >= 0) {
                val buffer = codec.getOutputBuffer(index)
                if (buffer != null && info.size > 0) {
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    buffer.order(ByteOrder.nativeOrder())
                    val sampleBytes = when (pcmEncoding) {
                        AudioFormat.ENCODING_PCM_FLOAT -> 4
                        AudioFormat.ENCODING_PCM_16BIT -> 2
                        else -> return emptyList()
                    }
                    var sample = 0L
                    while (buffer.remaining() >= sampleBytes) {
                        val amplitude = if (sampleBytes == 4) abs(buffer.float).coerceIn(0f, 1f)
                            else abs(buffer.short.toInt()) / 32768f
                        val time = info.presentationTimeUs + sample / channels * 1_000_000L / rate
                        val bin = (time.coerceAtLeast(0) * bins / duration).toInt().coerceIn(0, bins - 1)
                        data[bin] = maxOf(data[bin], amplitude)
                        sample++
                    }
                }
                outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                codec.releaseOutputBuffer(index, false)
            }
        }
        if (!outputDone) return emptyList()
        return data.toList()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        return emptyList()
    } finally {
        runCatching { decoder?.stop() }
        runCatching { decoder?.release() }
        extractor.release()
    }
}
