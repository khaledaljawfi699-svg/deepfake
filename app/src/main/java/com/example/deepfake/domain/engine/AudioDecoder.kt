package com.example.deepfake.domain.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class DecodedPcm(
    val samples: FloatArray,
    val sampleRate: Int
)

object AudioDecoder {

    private const val TAG = "AudioDecoder"
    private const val TIMEOUT_US = 10_000L

    /**
     * Decodes any Android-supported audio URI (WAV, MP3, M4A/AAC, OGG/OPUS, FLAC, etc.)
     * into mono normalized float samples in [-1.0, 1.0].
     */
    fun decodeUri(
        context: Context,
        uri: Uri,
        targetSampleRate: Int? = null
    ): DecodedPcm? {
        // 1. Try direct uncompressed PCM WAV parsing first (fast, lossless, exact)
        val wavResult = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                decodeWavStreamIfValid(stream)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct WAV decode skipped for $uri: ${e.message}")
            null
        }

        val rawDecoded = wavResult ?: decodeWithMediaCodec(context, uri) ?: return null
        if (rawDecoded.samples.isEmpty()) return null

        return if (targetSampleRate != null && targetSampleRate > 0 && rawDecoded.sampleRate != targetSampleRate) {
            DecodedPcm(
                samples = resample(rawDecoded.samples, rawDecoded.sampleRate, targetSampleRate),
                sampleRate = targetSampleRate
            )
        } else {
            rawDecoded
        }
    }

    /**
     * Decodes compressed or non-WAV audio (MP3, M4A, AAC, OGG, FLAC, etc.) via MediaExtractor + MediaCodec.
     */
    fun decodeWithMediaCodec(context: Context, uri: Uri): DecodedPcm? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null

        try {
            extractor.setDataSource(context, uri, null)

            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            var mime: String? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME)
                if (trackMime?.startsWith("audio/") == true) {
                    audioTrackIndex = i
                    inputFormat = format
                    mime = trackMime
                    break
                }
            }

            if (audioTrackIndex < 0 || inputFormat == null || mime == null) {
                return null
            }

            extractor.selectTrack(audioTrackIndex)

            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            var channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val decodedFloats = ArrayList<Float>(sampleRate * 5)
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inputBufferIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputBufferIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputBufferIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputBufferIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val presentationTimeUs = extractor.sampleTime
                                codec.queueInputBuffer(
                                    inputBufferIndex,
                                    0,
                                    sampleSize,
                                    presentationTimeUs,
                                    0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = codec.outputFormat
                        if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = newFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outputBufferIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputBufferIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = ByteArray(bufferInfo.size)
                            outputBuffer.get(chunk)
                            appendPcmBytesAsMonoFloats(
                                bytes = chunk,
                                channels = channelCount.coerceAtLeast(1),
                                pcmEncoding = pcmEncoding,
                                out = decodedFloats
                            )
                        }
                        codec.releaseOutputBuffer(outputBufferIndex, false)

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (decodedFloats.isEmpty()) return null
            val monoSamples = FloatArray(decodedFloats.size)
            for (i in decodedFloats.indices) {
                monoSamples[i] = decodedFloats[i]
            }
            return DecodedPcm(samples = monoSamples, sampleRate = sampleRate)
        } catch (e: Exception) {
            Log.e(TAG, "MediaCodec decode failed for $uri", e)
            return null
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
        }
    }

    private fun appendPcmBytesAsMonoFloats(
        bytes: ByteArray,
        channels: Int,
        pcmEncoding: Int,
        out: ArrayList<Float>
    ) {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val totalFloats = bytes.size / 4
                val frames = totalFloats / channels
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += bb.float
                    }
                    out.add((sum / channels).coerceIn(-1f, 1f))
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val frames = bytes.size / channels
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val unsigned = bytes[f * channels + c].toInt() and 0xFF
                        sum += (unsigned - 128) / 128.0f
                    }
                    out.add((sum / channels).coerceIn(-1f, 1f))
                }
            }
            else -> {
                val totalShorts = bytes.size / 2
                val frames = totalShorts / channels
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += bb.short / 32768.0f
                    }
                    out.add((sum / channels).coerceIn(-1f, 1f))
                }
            }
        }
    }

    /**
     * Parses uncompressed RIFF/WAVE PCM (8/16/24/32-bit int or 32-bit IEEE float, mono or multi-channel).
     * Returns null if not a standard uncompressed PCM WAV (so MediaCodec can handle compressed WAV/MP3/M4A).
     */
    fun decodeWavStreamIfValid(stream: InputStream): DecodedPcm? {
        val bytes = stream.readBytes()
        if (bytes.size < 44) return null
        if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null

        var offset = 12
        var audioFormat = 0
        var channels = 1
        var sampleRate = 44100
        var bitsPerSample = 16
        var dataStart = -1
        var dataLength = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4)
            val chunkSize = ByteBuffer.wrap(bytes, offset + 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int
            val payloadStart = offset + 8
            if (chunkSize < 0 || payloadStart > bytes.size) break

            when (chunkId) {
                "fmt " -> {
                    if (chunkSize >= 16 && payloadStart + 16 <= bytes.size) {
                        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.getShort(payloadStart).toInt() and 0xFFFF
                        channels = bb.getShort(payloadStart + 2).toInt().coerceAtLeast(1)
                        sampleRate = bb.getInt(payloadStart + 4).coerceAtLeast(8000)
                        bitsPerSample = bb.getShort(payloadStart + 14).toInt()
                    }
                }
                "data" -> {
                    dataStart = payloadStart
                    dataLength = chunkSize.coerceAtMost(bytes.size - payloadStart)
                    break
                }
            }

            val padded = if (chunkSize % 2 == 1) chunkSize + 1 else chunkSize
            offset = payloadStart + padded
        }

        // Only handle standard PCM (1) or IEEE float (3) directly
        if (dataStart < 0 || dataLength <= 0 || (audioFormat != 1 && audioFormat != 3)) {
            return null
        }

        val bytesPerSample = bitsPerSample / 8
        if (bytesPerSample <= 0) return null
        val frameStride = bytesPerSample * channels
        val frameCount = dataLength / frameStride
        if (frameCount <= 0) return null

        val out = FloatArray(frameCount)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until frameCount) {
            var sum = 0f
            for (c in 0 until channels) {
                val pos = i * frameStride + c * bytesPerSample
                val sample = when {
                    audioFormat == 3 && bitsPerSample == 32 -> bb.getFloat(dataStart + pos)
                    bitsPerSample == 8 -> ((bytes[dataStart + pos].toInt() and 0xFF) - 128) / 128.0f
                    bitsPerSample == 16 -> bb.getShort(dataStart + pos) / 32768.0f
                    bitsPerSample == 24 -> {
                        val b0 = bytes[dataStart + pos].toInt() and 0xFF
                        val b1 = bytes[dataStart + pos + 1].toInt() and 0xFF
                        val b2 = bytes[dataStart + pos + 2].toInt()
                        val raw = b0 or (b1 shl 8) or (b2 shl 16)
                        raw / 8388608.0f
                    }
                    bitsPerSample == 32 -> bb.getInt(dataStart + pos) / 2147483648.0f
                    else -> return null
                }
                sum += sample
            }
            out[i] = (sum / channels).coerceIn(-1f, 1f)
        }

        return DecodedPcm(samples = out, sampleRate = sampleRate)
    }

    /**
     * Linear interpolation resampler for converting reference/synthesized audio sample rates.
     */
    fun resample(samples: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (samples.isEmpty() || fromRate <= 0 || toRate <= 0 || fromRate == toRate) {
            return samples
        }
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val outputLength = ((samples.size.toDouble() * toRate) / fromRate).toInt().coerceAtLeast(1)
        val result = FloatArray(outputLength)

        for (i in 0 until outputLength) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, samples.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, samples.size - 1)
            val frac = (srcPos - idx0).toFloat()
            result[i] = samples[idx0] * (1f - frac) + samples[idx1] * frac
        }
        return result
    }

    /**
     * Trims leading/trailing silence and caps duration to [maxSeconds] of active speech
     * so voice cloning models receive clean speaker audio.
     */
    fun trimAndCapReferenceAudio(
        samples: FloatArray,
        sampleRate: Int,
        maxSeconds: Float = 10.0f
    ): FloatArray {
        if (samples.isEmpty()) return samples

        var peak = 0f
        for (s in samples) {
            val a = abs(s)
            if (a > peak) peak = a
        }
        if (peak < 1e-5f) return samples

        val threshold = peak * 0.03f
        val padSamples = (0.15f * sampleRate).toInt()

        var firstSpeech = 0
        while (firstSpeech < samples.size && abs(samples[firstSpeech]) < threshold) {
            firstSpeech++
        }
        var lastSpeech = samples.size - 1
        while (lastSpeech > firstSpeech && abs(samples[lastSpeech]) < threshold) {
            lastSpeech--
        }

        val start = (firstSpeech - padSamples).coerceAtLeast(0)
        val end = (lastSpeech + padSamples).coerceAtMost(samples.size)
        val maxSamples = (maxSeconds * sampleRate).toInt().coerceAtLeast(sampleRate)
        val finalEnd = end.coerceAtMost(start + maxSamples)

        return if (finalEnd > start) {
            samples.copyOfRange(start, finalEnd)
        } else {
            samples.copyOfRange(0, samples.size.coerceAtMost(maxSamples))
        }
    }

    /**
     * Writes normalized mono 16-bit PCM WAV file.
     */
    fun writeWavFile(samples: FloatArray, file: File, sampleRate: Int) {
        val numChannels: Short = 1
        val bitsPerSample: Short = 16
        val pcmByteCount = samples.size * 2
        val totalDataLen = pcmByteCount + 36
        val byteRate = sampleRate * numChannels * bitsPerSample / 8

        FileOutputStream(file).use { out ->
            out.write(ByteArray(44))
            val buffer = ByteArray(pcmByteCount)
            for (i in samples.indices) {
                val shortVal = (samples[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                buffer[i * 2] = (shortVal.toInt() and 0xFF).toByte()
                buffer[i * 2 + 1] = ((shortVal.toInt() shr 8) and 0xFF).toByte()
            }
            out.write(buffer)
        }

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            raf.writeInt(Integer.reverseBytes(totalDataLen))
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            raf.writeInt(Integer.reverseBytes(16))
            raf.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt())
            raf.writeShort(java.lang.Short.reverseBytes(numChannels).toInt())
            raf.writeInt(Integer.reverseBytes(sampleRate))
            raf.writeInt(Integer.reverseBytes(byteRate))
            raf.writeShort(java.lang.Short.reverseBytes((numChannels * bitsPerSample / 8).toShort()).toInt())
            raf.writeShort(java.lang.Short.reverseBytes(bitsPerSample).toInt())
            raf.writeBytes("data")
            raf.writeInt(Integer.reverseBytes(pcmByteCount))
        }
    }

    fun normalizePcm(samples: FloatArray, targetPeak: Float = 0.88f): FloatArray {
        if (samples.isEmpty()) return samples
        var maxAmp = 0.0f
        for (s in samples) {
            val a = abs(s)
            if (a > maxAmp) maxAmp = a
        }
        if (maxAmp <= 1e-5f) return samples
        val scale = targetPeak / maxAmp
        val out = FloatArray(samples.size)
        for (i in samples.indices) {
            out[i] = (samples[i] * scale).coerceIn(-1.0f, 1.0f)
        }
        return out
    }
}
