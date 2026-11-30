package com.example.deepfake.domain.engine

import com.example.deepfake.data.model.VoiceProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Transforms synthesized human speech to match a target speaker's voice profile
 * using WSOLA phase-coherent pitch shifting and zero-phase STFT spectral envelope transfer.
 */
object VoiceConversionProcessor {

    private const val STFT_SIZE = 1024
    private const val STFT_HOP = 256

    fun convertVoice(
        sourceSamples: FloatArray,
        sampleRate: Int,
        targetProfile: VoiceProfile,
        pitchModifier: Float = 1.0f
    ): FloatArray {
        if (sourceSamples.isEmpty()) return sourceSamples

        // 1. Analyze source TTS speech baseline pitch & voiced spectral envelope
        val analysisEngine = VoiceAnalysisEngine()
        val sourceAnalysis = analysisEngine.analyzePcm(sourceSamples, sampleRate)
        val sourceProfile = sourceAnalysis.profile

        val sourceF0 = sourceProfile.pitchHz.coerceIn(70f, 350f)
        val targetF0 = (targetProfile.pitchHz * pitchModifier).coerceIn(65f, 380f)
        val pitchRatio = (targetF0 / sourceF0).coerceIn(0.55f, 1.85f)

        // 2. Pitch cloning via WSOLA time-scale + resample (preserves speech speed cleanly)
        val pitchShifted = if (abs(pitchRatio - 1.0f) > 0.03f) {
            shiftPitchPsola(sourceSamples, sampleRate, sourceF0, pitchRatio)
        } else {
            sourceSamples
        }

        // 3. Re-analyze shifted audio spectral envelope and match target speaker's vocal tract
        val shiftedProfile = analysisEngine.analyzePcm(pitchShifted, sampleRate).profile
        val timbreMatched = applySpectralEnvelopeTransfer(
            samples = pitchShifted,
            sampleRate = sampleRate,
            sourceEnvelope = shiftedProfile.spectralEnvelope,
            targetEnvelope = targetProfile.spectralEnvelope,
            sourceCentroid = shiftedProfile.timbreFeatures.spectralCentroid,
            targetCentroid = targetProfile.timbreFeatures.spectralCentroid
        )

        return AudioDecoder.normalizePcm(timbreMatched, targetPeak = 0.88f)
    }

    /**
     * Phase-coherent pitch shifter using WSOLA (Waveform Similarity Overlap-Add)
     * time-scaling followed by resampling back to the exact original length.
     */
    fun shiftPitchPsola(
        samples: FloatArray,
        sampleRate: Int,
        @Suppress("UNUSED_PARAMETER") estimatedBaseF0: Float,
        pitchRatio: Float
    ): FloatArray {
        if (samples.size < 512 || abs(pitchRatio - 1.0f) <= 0.02f) return samples

        val clampedRatio = pitchRatio.coerceIn(0.5f, 2.0f)
        val targetMidLen = (samples.size * clampedRatio).roundToInt().coerceAtLeast(256)
        val stretched = wsolaTimeScale(samples, sampleRate, targetMidLen)

        return resampleToExactLength(stretched, samples.size)
    }

    private fun wsolaTimeScale(
        samples: FloatArray,
        sampleRate: Int,
        targetLength: Int
    ): FloatArray {
        val winSize = (sampleRate * 0.036f).roundToInt().coerceIn(256, 1536)
        val synHop = (winSize / 2).coerceAtLeast(128)
        val overlap = winSize - synHop
        val searchRadius = (sampleRate * 0.014f).roundToInt().coerceIn(64, synHop)

        if (samples.size <= winSize + searchRadius) {
            return resampleToExactLength(samples, targetLength)
        }

        val hann = FloatArray(winSize) { i ->
            0.5f * (1f - cos(2f * PI.toFloat() * i / (winSize - 1)))
        }

        val output = FloatArray(targetLength)
        val winSum = FloatArray(targetLength)

        // Copy first frame directly
        val firstCopy = winSize.coerceAtMost(targetLength).coerceAtMost(samples.size)
        for (i in 0 until firstCopy) {
            val w = hann[i]
            output[i] = samples[i] * w
            winSum[i] = w
        }

        val scale = targetLength.toDouble() / samples.size.toDouble()
        var synPos = synHop

        while (synPos < targetLength) {
            val nominalAna = (synPos / scale).roundToInt()
                .coerceIn(0, (samples.size - winSize).coerceAtLeast(0))

            // Find best alignment offset in [nominalAna - searchRadius, nominalAna + searchRadius]
            val minSearch = (nominalAna - searchRadius).coerceAtLeast(0)
            val maxSearch = (nominalAna + searchRadius).coerceAtMost((samples.size - winSize).coerceAtLeast(0))

            var bestAna = nominalAna
            if (maxSearch > minSearch && synPos + overlap <= targetLength) {
                var bestScore = Float.NEGATIVE_INFINITY
                val cmpLen = overlap.coerceAtMost(targetLength - synPos)
                for (cand in minSearch..maxSearch step 2) {
                    var dot = 0f
                    var normOut = 0f
                    var normCand = 0f
                    var i = 0
                    while (i < cmpLen) {
                        val wOut = winSum[synPos + i].coerceAtLeast(1e-4f)
                        val a = output[synPos + i] / wOut
                        val b = samples[cand + i]
                        dot += a * b
                        normOut += a * a
                        normCand += b * b
                        i += 2
                    }
                    val denom = sqrt(normOut * normCand).coerceAtLeast(1e-8f)
                    val score = dot / denom
                    if (score > bestScore) {
                        bestScore = score
                        bestAna = cand
                    }
                }
            }

            val copyLen = winSize.coerceAtMost(targetLength - synPos).coerceAtMost(samples.size - bestAna)
            for (i in 0 until copyLen) {
                val w = hann[i]
                output[synPos + i] += samples[bestAna + i] * w
                winSum[synPos + i] += w
            }

            synPos += synHop
        }

        for (i in output.indices) {
            val w = winSum[i]
            if (w > 1e-4f) {
                output[i] = (output[i] / w).coerceIn(-1f, 1f)
            }
        }
        return output
    }

    private fun resampleToExactLength(samples: FloatArray, targetLength: Int): FloatArray {
        if (samples.isEmpty() || targetLength <= 0 || samples.size == targetLength) return samples
        if (targetLength == 1) return floatArrayOf(samples[0])
        val out = FloatArray(targetLength)
        val scale = (samples.size - 1).toDouble() / (targetLength - 1).toDouble()
        for (i in 0 until targetLength) {
            val pos = i * scale
            val idx0 = pos.toInt().coerceIn(0, samples.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, samples.size - 1)
            val frac = (pos - idx0).toFloat()
            out[i] = samples[idx0] * (1f - frac) + samples[idx1] * frac
        }
        return out
    }

    /**
     * Zero-phase STFT overlap-add spectral envelope filter.
     * Matches the vocal-tract spectral balance and brightness of [targetEnvelope] and [targetCentroid].
     */
    fun applySpectralEnvelopeTransfer(
        samples: FloatArray,
        sampleRate: Int,
        sourceEnvelope: FloatArray,
        targetEnvelope: FloatArray,
        sourceCentroid: Float,
        targetCentroid: Float
    ): FloatArray {
        if (samples.size < STFT_SIZE) return samples

        val numBins = STFT_SIZE / 2 + 1
        val binGain = buildSmoothSpectralGain(
            numBins = numBins,
            sampleRate = sampleRate,
            sourceEnvelope = sourceEnvelope,
            targetEnvelope = targetEnvelope,
            sourceCentroid = sourceCentroid,
            targetCentroid = targetCentroid
        )

        val hann = FloatArray(STFT_SIZE) { i ->
            0.5f * (1f - cos(2f * PI.toFloat() * i / (STFT_SIZE - 1)))
        }

        val output = FloatArray(samples.size)
        val winSum = FloatArray(samples.size)

        val real = FloatArray(STFT_SIZE)
        val imag = FloatArray(STFT_SIZE)

        var start = 0
        while (start + STFT_SIZE <= samples.size) {
            for (i in 0 until STFT_SIZE) {
                real[i] = samples[start + i] * hann[i]
                imag[i] = 0f
            }

            Fft.fft(real, imag)

            real[0] *= binGain[0]
            imag[0] *= binGain[0]
            for (k in 1 until STFT_SIZE / 2) {
                val g = binGain[k]
                real[k] *= g
                imag[k] *= g
                real[STFT_SIZE - k] *= g
                imag[STFT_SIZE - k] *= g
            }
            real[STFT_SIZE / 2] *= binGain[STFT_SIZE / 2]
            imag[STFT_SIZE / 2] *= binGain[STFT_SIZE / 2]

            Fft.ifft(real, imag)

            for (i in 0 until STFT_SIZE) {
                val w = hann[i]
                output[start + i] += real[i] * w
                winSum[start + i] += w * w
            }

            start += STFT_HOP
        }

        for (i in output.indices) {
            val w = winSum[i]
            output[i] = if (w > 1e-4f) {
                (output[i] / w).coerceIn(-1f, 1f)
            } else {
                samples[i]
            }
        }
        return output
    }

    private fun buildSmoothSpectralGain(
        numBins: Int,
        sampleRate: Int,
        sourceEnvelope: FloatArray,
        targetEnvelope: FloatArray,
        sourceCentroid: Float,
        targetCentroid: Float
    ): FloatArray {
        val rawGain = FloatArray(numBins) { 1.0f }
        val nyquist = sampleRate / 2.0f
        val hasEnvelopes = sourceEnvelope.isNotEmpty() &&
            targetEnvelope.isNotEmpty() &&
            sourceEnvelope.size == targetEnvelope.size

        val centroidRatio = if (sourceCentroid > 100f && targetCentroid > 100f) {
            (targetCentroid / sourceCentroid).coerceIn(0.6f, 1.65f)
        } else {
            1.0f
        }

        val minMel = hzToMel(50.0f)
        val maxMel = hzToMel(nyquist)

        for (k in 0 until numBins) {
            val freq = (k.toFloat() / (numBins - 1)) * nyquist
            var envRatio = 1.0f

            if (hasEnvelopes && freq >= 60f) {
                val mel = hzToMel(freq)
                val bandFloat = ((mel - minMel) / (maxMel - minMel).coerceAtLeast(1f)) * (targetEnvelope.size - 1)
                val idx0 = bandFloat.toInt().coerceIn(0, targetEnvelope.size - 1)
                val idx1 = (idx0 + 1).coerceIn(0, targetEnvelope.size - 1)
                val frac = (bandFloat - idx0).coerceIn(0f, 1f)

                val tVal = targetEnvelope[idx0] * (1f - frac) + targetEnvelope[idx1] * frac
                val sVal = sourceEnvelope[idx0] * (1f - frac) + sourceEnvelope[idx1] * frac
                envRatio = ((tVal + 0.12f) / (sVal + 0.12f)).coerceIn(0.45f, 2.2f)
            }

            val normFreq = (freq / nyquist).coerceIn(0f, 1f)
            val tiltGain = (1.0f + (centroidRatio - 1.0f) * 0.45f * (normFreq - 0.25f)).coerceIn(0.65f, 1.55f)

            val combined = envRatio * tiltGain
            rawGain[k] = (0.68f * combined + 0.32f).coerceIn(0.45f, 2.15f)
        }

        val smoothed = FloatArray(numBins)
        for (k in 0 until numBins) {
            var sum = 0f
            var count = 0
            for (d in -3..3) {
                val idx = k + d
                if (idx in 0 until numBins) {
                    sum += rawGain[idx]
                    count++
                }
            }
            smoothed[k] = sum / count
        }
        return smoothed
    }

    private fun hzToMel(hz: Float): Float = 2595.0f * log10(1.0f + hz / 700.0f)
}
