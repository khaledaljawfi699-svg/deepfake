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
        const val ENVELOPE_BANDS = 32
    }

    /**
     * Decodes any audio URI (WAV, MP3, M4A, AAC, OGG, FLAC, etc.) into mono PCM float samples
     * along with the decoded sample rate.
     */
    fun extractDecodedPcmFromUri(context: Context, uri: Uri): DecodedPcm? {
        return try {
            AudioDecoder.decodeUri(context, uri)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode audio from Uri: $uri", e)
            null
        }
    }

    /**
     * Extracts mono PCM float samples from a Uri.
     */
    fun extractPcmFromUri(context: Context, uri: Uri): FloatArray {
        return extractDecodedPcmFromUri(context, uri)?.samples ?: FloatArray(0)
    }

    /**
     * Reads 16-bit PCM WAV or raw stream into mono float array in range [-1.0, 1.0].
     */
    fun extractPcmFromStream(stream: InputStream): FloatArray {
        val bytes = stream.readBytes()
        if (bytes.size < 44) return createSyntheticFallbackAudio()

        AudioDecoder.decodeWavStreamIfValid(bytes.inputStream())?.let {
            return it.samples
        }

        val sampleCount = bytes.size / 2
        if (sampleCount <= 0) return createSyntheticFallbackAudio()
        val floatSamples = FloatArray(sampleCount)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            floatSamples[i] = buffer.short / 32768.0f
        }
        return floatSamples
    }

    /**
     * Main analysis method: computes pitch, fundamental frequency, timbre features,
     * voiced spectral envelope, and 64-dimensional spectrogram embedding from PCM reference audio.
     */
    fun analyzePcm(
        pcmSamples: FloatArray,
        sampleRate: Int = 44100,
        referenceFileName: String? = null,
        referenceAudioUri: String? = null
    ): VoiceAnalysisResult {
        val startTime = System.currentTimeMillis()

        val validSamples = if (pcmSamples.isEmpty()) createSyntheticFallbackAudio() else pcmSamples
        val safeSampleRate = sampleRate.coerceIn(8000, 192000)
        val totalDurationMs = (validSamples.size * 1000L) / safeSampleRate

        // Compute peak frame energy for silence/noise floor gating
        var globalMaxRms = 0f
        var idx = 0
        while (idx < validSamples.size) {
            val end = (idx + FRAME_SIZE).coerceAtMost(validSamples.size)
            var sumSq = 0f
            for (k in idx until end) {
                sumSq += validSamples[k] * validSamples[k]
            }
            val rms = sqrt(sumSq / (end - idx).coerceAtLeast(1))
            if (rms > globalMaxRms) globalMaxRms = rms
            idx += HOP_SIZE
        }
        val voicedEnergyThreshold = (globalMaxRms * 0.08f).coerceAtLeast(0.004f)

        val minLag = (safeSampleRate / MAX_PITCH_HZ).toInt().coerceAtLeast(2)
        val maxLag = (safeSampleRate / MIN_PITCH_HZ).toInt().coerceAtMost(FRAME_SIZE / 2)

        val frameCount = ((validSamples.size - FRAME_SIZE) / HOP_SIZE).coerceAtLeast(1)
        val framePitches = mutableListOf<Float>()
        var totalVoicedFrames = 0

        val frameCentroids = mutableListOf<Float>()
        val frameFlatnesses = mutableListOf<Float>()
        val frameRolloffs = mutableListOf<Float>()
        val frameMfccs = ArrayList<FloatArray>(frameCount)

        val embeddingAccumulator = FloatArray(EMBEDDING_DIM)
        val envelopeAccumulator = FloatArray(ENVELOPE_BANDS)
        var envelopeFrameCount = 0

        val melFilterbankMfcc = createMelFilterbank(MEL_FILTERS, FRAME_SIZE / 2 + 1, safeSampleRate)
        val melFilterbankEmbedding = createMelFilterbank(EMBEDDING_DIM, FRAME_SIZE / 2 + 1, safeSampleRate)
        val melFilterbankEnvelope = createMelFilterbank(ENVELOPE_BANDS, FRAME_SIZE / 2 + 1, safeSampleRate)

        for (frameIdx in 0 until frameCount) {
            val startSample = frameIdx * HOP_SIZE
            val endSample = (startSample + FRAME_SIZE).coerceAtMost(validSamples.size)
            val frame = FloatArray(FRAME_SIZE) { i ->
                if (startSample + i < endSample) validSamples[startSample + i] else 0f
            }

            var r0 = 0f
            for (i in 0 until FRAME_SIZE) {
                r0 += frame[i] * frame[i]
            }
            val frameRms = sqrt(r0 / FRAME_SIZE)
            val isActiveFrame = frameRms >= voicedEnergyThreshold && r0 > 1e-4f

            var isVoicedFrame = false
            if (isActiveFrame && maxLag > minLag) {
                val acf = FloatArray(maxLag + 1)
                var maxR = 0f
                for (lag in minLag..maxLag) {
                    var rLag = 0f
                    var normA = 0f
                    var normB = 0f
                    val maxI = FRAME_SIZE - lag
                    for (i in 0 until maxI) {
                        val a = frame[i]
                        val b = frame[i + lag]
                        rLag += a * b
                        normA += a * a
                        normB += b * b
                    }
                    val denom = sqrt(normA * normB).coerceAtLeast(1e-8f)
                    val normCorr = rLag / denom
                    acf[lag] = normCorr
                    if (normCorr > maxR) maxR = normCorr
                }

                // Pick the first prominent local peak >= 85% of global max to prevent octave-halving errors
                if (maxR > 0.25f) {
                    val peakTarget = maxR * 0.85f
                    var bestLag = -1
                    for (lag in (minLag + 1) until maxLag) {
                        if (acf[lag] >= peakTarget && acf[lag] >= acf[lag - 1] && acf[lag] >= acf[lag + 1]) {
                            bestLag = lag
                            break
                        }
                    }
                    if (bestLag > 0) {
                        // Parabolic interpolation for sub-sample precision
                        val prev = acf[bestLag - 1]
                        val curr = acf[bestLag]
                        val next = acf[bestLag + 1]
                        val shiftDenom = (2f * (prev - 2f * curr + next))
                        val refinedLag = if (kotlin.math.abs(shiftDenom) > 1e-6f) {
                            bestLag + ((prev - next) / shiftDenom).coerceIn(-0.5f, 0.5f)
                        } else {
                            bestLag.toFloat()
                        }
                        val f0 = safeSampleRate.toFloat() / refinedLag
                        if (f0 in MIN_PITCH_HZ..MAX_PITCH_HZ) {
                            framePitches.add(f0)
                            totalVoicedFrames++
                            isVoicedFrame = true
                        }
                    }
                }
            }

            val powerSpectrum = Fft.powerSpectrum(frame)

            if (isActiveFrame || frameCount == 1) {
                frameCentroids.add(calculateSpectralCentroid(powerSpectrum, safeSampleRate))
                frameFlatnesses.add(calculateSpectralFlatness(powerSpectrum))
                frameRolloffs.add(calculateSpectralRolloff(powerSpectrum, safeSampleRate))
                frameMfccs.add(calculateMfcc(powerSpectrum, melFilterbankMfcc))
            }

            if (isVoicedFrame || (frameCount <= 3 && isActiveFrame)) {
                val envBands = applyMelFilterbank(powerSpectrum, melFilterbankEnvelope)
                for (b in 0 until ENVELOPE_BANDS) {
                    envelopeAccumulator[b] += sqrt(envBands[b].coerceAtLeast(0f))
                }
                envelopeFrameCount++
            }

            val bandEnergies = applyMelFilterbank(powerSpectrum, melFilterbankEmbedding)
            for (b in 0 until EMBEDDING_DIM) {
                embeddingAccumulator[b] += ln(bandEnergies[b] + 1e-6f)
            }
        }

        val pitchHz: Float
        val pitchMinHz: Float
        val pitchMaxHz: Float
        val pitchVariance: Float

        if (framePitches.isNotEmpty()) {
            framePitches.sort()
            pitchHz = framePitches[framePitches.size / 2]
            pitchMinHz = framePitches.first()
            pitchMaxHz = framePitches.last()

            val avg = framePitches.average().toFloat()
            val varSum = framePitches.sumOf { (it - avg).toDouble().pow(2.0) }
            pitchVariance = sqrt(varSum / framePitches.size).toFloat()
        } else {
            pitchHz = 150.0f
            pitchMinHz = 110.0f
            pitchMaxHz = 220.0f
            pitchVariance = 15.0f
        }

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

        // Normalize spectral envelope to unit RMS
        val spectralEnvelope = FloatArray(ENVELOPE_BANDS)
        if (envelopeFrameCount > 0) {
            var envNormSq = 0.0
            for (b in 0 until ENVELOPE_BANDS) {
                val avgMag = envelopeAccumulator[b] / envelopeFrameCount
                spectralEnvelope[b] = avgMag
                envNormSq += avgMag * avgMag
            }
            val envRms = sqrt(envNormSq / ENVELOPE_BANDS).toFloat().coerceAtLeast(1e-6f)
            for (b in 0 until ENVELOPE_BANDS) {
                spectralEnvelope[b] /= envRms
            }
        }

        val profile = VoiceProfile(
            pitchHz = pitchHz,
            pitchMinHz = pitchMinHz,
            pitchMaxHz = pitchMaxHz,
            pitchVariance = pitchVariance,
            timbreFeatures = timbreFeatures,
            spectrogramEmbedding = spectrogramEmbedding,
            sampleRate = safeSampleRate,
            durationMs = totalDurationMs,
            referenceFileName = referenceFileName,
            referenceAudioUri = referenceAudioUri,
            spectralEnvelope = spectralEnvelope
        )

        val endTime = System.currentTimeMillis()

        return VoiceAnalysisResult(
            profile = profile,
            analysisTimeMs = (endTime - startTime).coerceAtLeast(1L),
            totalFramesAnalyzed = frameCount,
            voicedFramesCount = totalVoicedFrames
        )
    }

    /**
     * Estimates the voiced Mel spectral envelope for a sample buffer (used for voice conversion matching).
     */
    fun extractVoicedSpectralEnvelope(samples: FloatArray, sampleRate: Int): FloatArray {
        val result = analyzePcm(samples, sampleRate)
        return result.profile.spectralEnvelope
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

    fun createMelFilterbank(numFilters: Int, numBins: Int, sampleRate: Int): Array<FloatArray> {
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
