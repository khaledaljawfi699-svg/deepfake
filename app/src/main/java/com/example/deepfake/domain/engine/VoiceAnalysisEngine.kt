package com.example.deepfake.domain.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.deepfake.data.model.TimbreFeatures
import com.example.deepfake.data.model.VoiceAnalysisResult
import com.example.deepfake.data.model.VoiceProfile
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class VoiceAnalysisEngine {

    companion object {
        private const val TAG = "VoiceAnalysisEngine"
        private const val FRAME_SIZE = 2048
        private const val HOP_SIZE = 512
        private const val MIN_PITCH_HZ = 65.0f
        private const val MAX_PITCH_HZ = 400.0f
        private const val NUM_MFCC = 13
        private const val EMBEDDING_DIM = 64
        private const val MEL_FILTERS = 20
    }

    /**
     * Extracts PCM float samples from a Uri using ContentResolver stream.
     */
    fun extractPcmFromUri(context: Context, uri: Uri): FloatArray {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                extractPcmFromStream(stream)
            } ?: createSyntheticFallbackAudio()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract PCM from Uri: $uri", e)
            createSyntheticFallbackAudio()
        }
    }

    /**
     * Reads 16-bit PCM WAV or raw stream into float array in range [-1.0, 1.0].
     */
    fun extractPcmFromStream(stream: InputStream): FloatArray {
        val bytes = stream.readBytes()
        if (bytes.size < 44) return createSyntheticFallbackAudio()

        // Check if WAV header is present (starts with RIFF...WAVE)
        val dataOffset = if (String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") {
            // Find "data" chunk
            var offset = 12
            var foundData = false
            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4)
                val chunkSize = ByteBuffer.wrap(bytes, offset + 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN).int
                if (chunkId == "data") {
                    offset += 8
                    foundData = true
                    break
                }
                offset += 8 + chunkSize
            }
            if (foundData) offset else 44
        } else {
            0
        }

        val pcmByteCount = bytes.size - dataOffset
        if (pcmByteCount <= 1) return createSyntheticFallbackAudio()

        val sampleCount = pcmByteCount / 2
        val floatSamples = FloatArray(sampleCount)
        val buffer = ByteBuffer.wrap(bytes, dataOffset, pcmByteCount).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until sampleCount) {
            val shortVal = buffer.short
            floatSamples[i] = shortVal / 32768.0f
        }

        return if (floatSamples.isNotEmpty()) floatSamples else createSyntheticFallbackAudio()
    }

    /**
     * Main analysis method: computes pitch, fundamental frequency, timbre features,
     * and 64-dimensional spectrogram embedding calculations from PCM reference audio.
     */
    fun analyzePcm(
        pcmSamples: FloatArray,
        sampleRate: Int = 44100,
        referenceFileName: String? = null
    ): VoiceAnalysisResult {
        val startTime = System.currentTimeMillis()

        val validSamples = if (pcmSamples.isEmpty()) createSyntheticFallbackAudio() else pcmSamples
        val totalDurationMs = (validSamples.size * 1000L) / sampleRate

        // 1. Pitch & Fundamental Frequency (F0) Analysis via Autocorrelation
        val minLag = (sampleRate / MAX_PITCH_HZ).toInt().coerceAtLeast(1)
        val maxLag = (sampleRate / MIN_PITCH_HZ).toInt().coerceAtMost(FRAME_SIZE - 1)

        val frameCount = ((validSamples.size - FRAME_SIZE) / HOP_SIZE).coerceAtLeast(1)
        val framePitches = mutableListOf<Float>()

        // 2. Spectrogram and Timbre Data Collectors
        val framePowerSpectra = ArrayList<FloatArray>(frameCount)
        var totalVoicedFrames = 0

        val frameCentroids = mutableListOf<Float>()
        val frameFlatnesses = mutableListOf<Float>()
        val frameRolloffs = mutableListOf<Float>()
        val frameMfccs = ArrayList<FloatArray>(frameCount)

        val embeddingAccumulator = FloatArray(EMBEDDING_DIM)

        // Mel Filterbank setup for MFCC & Embedding
        val melFilterbankMfcc = createMelFilterbank(MEL_FILTERS, FRAME_SIZE / 2 + 1, sampleRate)
        val melFilterbankEmbedding = createMelFilterbank(EMBEDDING_DIM, FRAME_SIZE / 2 + 1, sampleRate)

        for (frameIdx in 0 until frameCount) {
            val startSample = frameIdx * HOP_SIZE
            val endSample = (startSample + FRAME_SIZE).coerceAtMost(validSamples.size)
            val frame = FloatArray(FRAME_SIZE) { i ->
                if (startSample + i < endSample) validSamples[startSample + i] else 0f
            }

            // --- Pitch Estimation (Autocorrelation) ---
            var r0 = 0f
            for (i in 0 until FRAME_SIZE) {
                r0 += frame[i] * frame[i]
            }

            if (r0 > 1e-4f) { // Voiced/Non-silent frame threshold
                var bestLag = -1
                var maxR = 0f

                for (lag in minLag..maxLag) {
                    var rLag = 0f
                    val maxI = FRAME_SIZE - lag
                    for (i in 0 until maxI) {
                        rLag += frame[i] * frame[i + lag]
                    }
                    if (rLag > maxR) {
                        maxR = rLag
                        bestLag = lag
                    }
                }

                if (bestLag > 0 && r0 > 0f && (maxR / r0) > 0.20f) {
                    val f0 = sampleRate.toFloat() / bestLag
                    if (f0 in MIN_PITCH_HZ..MAX_PITCH_HZ) {
                        framePitches.add(f0)
                        totalVoicedFrames++
                    }
                }
            }

            // --- Power Spectrum & Timbre Feature Extraction ---
            val powerSpectrum = Fft.powerSpectrum(frame)
            framePowerSpectra.add(powerSpectrum)

            // Centroid
            val centroid = calculateSpectralCentroid(powerSpectrum, sampleRate)
            frameCentroids.add(centroid)

            // Flatness
            val flatness = calculateSpectralFlatness(powerSpectrum)
            frameFlatnesses.add(flatness)

            // Rolloff
            val rolloff = calculateSpectralRolloff(powerSpectrum, sampleRate)
            frameRolloffs.add(rolloff)

            // MFCCs
            val mfcc = calculateMfcc(powerSpectrum, melFilterbankMfcc)
            frameMfccs.add(mfcc)

            // Spectrogram Embedding frame accumulator
            val bandEnergies = applyMelFilterbank(powerSpectrum, melFilterbankEmbedding)
            for (b in 0 until EMBEDDING_DIM) {
                embeddingAccumulator[b] += ln(bandEnergies[b] + 1e-6f)
            }
        }

        // --- Aggregate Pitch Parameters ---
        val pitchHz: Float
        val pitchMinHz: Float
        val pitchMaxHz: Float
        val pitchVariance: Float

        if (framePitches.isNotEmpty()) {
            framePitches.sort()
            pitchHz = framePitches[framePitches.size / 2] // Median F0
            pitchMinHz = framePitches.first()
            pitchMaxHz = framePitches.last()

            val avg = framePitches.average().toFloat()
            val varSum = framePitches.sumOf { (it - avg).toDouble().pow(2.0) }
            pitchVariance = sqrt(varSum / framePitches.size).toFloat()
        } else {
            // Default baseline if audio is quiet/unvoiced
            pitchHz = 150.0f
            pitchMinHz = 110.0f
            pitchMaxHz = 220.0f
            pitchVariance = 15.0f
        }

        // --- Aggregate Timbre Features ---
        val avgCentroid = if (frameCentroids.isNotEmpty()) frameCentroids.average().toFloat() else 1800.0f
        val avgFlatness = if (frameFlatnesses.isNotEmpty()) frameFlatnesses.average().toFloat() else 0.15f
        val avgRolloff = if (frameRolloffs.isNotEmpty()) frameRolloffs.average().toFloat() else 3500.0f

        val avgMfccs = FloatArray(NUM_MFCC)
        if (frameMfccs.isNotEmpty()) {
            for (i in 0 until NUM_MFCC) {
                var sum = 0f
                for (mfcc in frameMfccs) {
                    sum += mfcc[i]
                }
                avgMfccs[i] = sum / frameMfccs.size
            }
        }

        val timbreFeatures = TimbreFeatures(
            spectralCentroid = avgCentroid,
            spectralFlatness = avgFlatness,
            spectralRolloff = avgRolloff,
            mfccCoefficients = avgMfccs
        )

        // --- Compute L2-Normalized Spectrogram Embedding ---
        val spectrogramEmbedding = FloatArray(EMBEDDING_DIM)
        val validFrameCount = frameCount.coerceAtLeast(1)
        var l2NormSq = 0.0

        for (b in 0 until EMBEDDING_DIM) {
            val avgLogEnergy = embeddingAccumulator[b] / validFrameCount
            spectrogramEmbedding[b] = avgLogEnergy
            l2NormSq += avgLogEnergy * avgLogEnergy
        }

        val l2Norm = sqrt(l2NormSq).toFloat().coerceAtLeast(1e-6f)
        for (b in 0 until EMBEDDING_DIM) {
            spectrogramEmbedding[b] /= l2Norm
        }

        val profile = VoiceProfile(
            pitchHz = pitchHz,
            pitchMinHz = pitchMinHz,
            pitchMaxHz = pitchMaxHz,
            pitchVariance = pitchVariance,
            timbreFeatures = timbreFeatures,
            spectrogramEmbedding = spectrogramEmbedding,
            sampleRate = sampleRate,
            durationMs = totalDurationMs,
            referenceFileName = referenceFileName
        )

        val endTime = System.currentTimeMillis()

        return VoiceAnalysisResult(
            profile = profile,
            analysisTimeMs = endTime - startTime,
            totalFramesAnalyzed = frameCount,
            voicedFramesCount = totalVoicedFrames
        )
    }

    private fun calculateSpectralCentroid(powerSpectrum: FloatArray, sampleRate: Int): Float {
        var num = 0.0
        var den = 0.0
        val numBins = powerSpectrum.size
        val binWidth = (sampleRate / 2.0) / (numBins - 1)

        for (k in 0 until numBins) {
            val freq = k * binWidth
            val p = powerSpectrum[k]
            num += freq * p
            den += p
        }
        return if (den > 1e-6) (num / den).toFloat() else 1500.0f
    }

    private fun calculateSpectralFlatness(powerSpectrum: FloatArray): Float {
        var logSum = 0.0
        var meanSum = 0.0
        val kCount = powerSpectrum.size

        for (p in powerSpectrum) {
            val valClean = p.toDouble().coerceAtLeast(1e-10)
            logSum += ln(valClean)
            meanSum += valClean
        }

        val geometricMean = exp(logSum / kCount)
        val arithmeticMean = meanSum / kCount

        return if (arithmeticMean > 1e-10) {
            (geometricMean / arithmeticMean).toFloat().coerceIn(0.001f, 0.999f)
        } else {
            0.1f
        }
    }

    private fun calculateSpectralRolloff(powerSpectrum: FloatArray, sampleRate: Int): Float {
        val totalEnergy = powerSpectrum.sumOf { it.toDouble() }
        if (totalEnergy <= 1e-6) return 3000.0f

        val threshold = 0.85 * totalEnergy
        var cumulativeEnergy = 0.0
        val numBins = powerSpectrum.size
        val binWidth = (sampleRate / 2.0) / (numBins - 1)

        for (k in 0 until numBins) {
            cumulativeEnergy += powerSpectrum[k]
            if (cumulativeEnergy >= threshold) {
                return (k * binWidth).toFloat()
            }
        }
        return (sampleRate / 2.0f) * 0.85f
    }

    private fun calculateMfcc(powerSpectrum: FloatArray, melFilterbank: Array<FloatArray>): FloatArray {
        val melEnergies = applyMelFilterbank(powerSpectrum, melFilterbank)
        val logMelEnergies = FloatArray(melEnergies.size) { i ->
            ln(melEnergies[i] + 1e-6f)
        }
        return Fft.dctType2(logMelEnergies, NUM_MFCC)
    }

    private fun applyMelFilterbank(powerSpectrum: FloatArray, melFilterbank: Array<FloatArray>): FloatArray {
        val result = FloatArray(melFilterbank.size)
        for (i in melFilterbank.indices) {
            var sum = 0f
            val filter = melFilterbank[i]
            val limit = filter.size.coerceAtMost(powerSpectrum.size)
            for (k in 0 until limit) {
                sum += powerSpectrum[k] * filter[k]
            }
            result[i] = sum
        }
        return result
    }

    private fun createMelFilterbank(numFilters: Int, numBins: Int, sampleRate: Int): Array<FloatArray> {
        val minMel = hzToMel(50.0f)
        val maxMel = hzToMel(sampleRate / 2.0f)

        val melPoints = FloatArray(numFilters + 2)
        val melStep = (maxMel - minMel) / (numFilters + 1)
        for (i in melPoints.indices) {
            melPoints[i] = minMel + i * melStep
        }

        val binPoints = IntArray(melPoints.size) { i ->
            val hz = melToHz(melPoints[i])
            ((numBins - 1) * (hz / (sampleRate / 2.0f))).toInt().coerceIn(0, numBins - 1)
        }

        val filterbank = Array(numFilters) { FloatArray(numBins) }

        for (m in 1..numFilters) {
            val left = binPoints[m - 1]
            val center = binPoints[m]
            val right = binPoints[m + 1]

            val leftDist = (center - left).coerceAtLeast(1)
            for (k in left until center) {
                filterbank[m - 1][k] = (k - left).toFloat() / leftDist
            }

            val rightDist = (right - center).coerceAtLeast(1)
            for (k in center until right) {
                filterbank[m - 1][k] = (right - k).toFloat() / rightDist
            }
        }

        return filterbank
    }

    private fun hzToMel(hz: Float): Float = 2595.0f * log10(1.0f + hz / 700.0f)
    private fun melToHz(mel: Float): Float = 700.0f * (10.0f.pow(mel / 2595.0f) - 1.0f)

    private fun createSyntheticFallbackAudio(): FloatArray {
        // Generates 1 second of synthetic speech-like fundamental tone (160 Hz + harmonics)
        val sampleRate = 44100
        val durationSamples = sampleRate
        val samples = FloatArray(durationSamples)

        for (i in 0 until durationSamples) {
            val t = i.toFloat() / sampleRate
            val f0 = 160.0f
            val wave = 0.5f * sin(2.0 * Math.PI * f0 * t).toFloat() +
                    0.25f * sin(2.0 * Math.PI * (f0 * 2) * t).toFloat() +
                    0.12f * sin(2.0 * Math.PI * (f0 * 3) * t).toFloat()
            samples[i] = wave * 0.4f
        }
        return samples
    }
}
