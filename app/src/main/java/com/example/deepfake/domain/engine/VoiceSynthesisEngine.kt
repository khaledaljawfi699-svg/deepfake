package com.example.deepfake.domain.engine

import android.net.Uri
import android.util.Log
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.model.SynthesisResult
import com.example.deepfake.data.model.VoiceProfile
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class VoiceSynthesisEngine {

    companion object {
        private const val TAG = "VoiceSynthesisEngine"
        private const val SAMPLE_RATE = 44100
        private const val NUM_CHANNELS: Short = 1
        private const val BITS_PER_SAMPLE: Short = 16
    }

    private data class PhonemeUnit(
        val symbol: String,
        val isVoiced: Boolean,
        val formants: FloatArray, // F1, F2, F3 in Hz
        val baseDurationMs: Long
    )

    fun synthesizeToFile(request: SynthesisRequest, outputFile: File): SynthesisResult {
        val startTime = System.currentTimeMillis()

        // 1. Parse text into phoneme timing units
        val phonemes = parseTextToPhonemes(request.text)

        // 2. Synthesize continuous PCM float samples
        val rawPcm = generateAudioWaveform(phonemes, request)

        // 3. Peak normalization to avoid clipping
        val normalizedPcm = normalizePcm(rawPcm, targetPeak = 0.85f)

        // 4. Convert to 16-bit PCM bytes & write WAV file
        val pcmByteCount = writePcmToWavFile(normalizedPcm, outputFile, SAMPLE_RATE)

        val endTime = System.currentTimeMillis()
        val synthesisTimeMs = (endTime - startTime).coerceAtLeast(1L)
        val audioDurationMs = (normalizedPcm.size * 1000L) / SAMPLE_RATE

        val audioFileModel = AudioFileModel(
            uri = Uri.fromFile(outputFile),
            fileName = outputFile.name,
            format = AudioFormatType.WAV,
            sizeBytes = outputFile.length(),
            durationMs = audioDurationMs,
            sampleRate = SAMPLE_RATE,
            channels = NUM_CHANNELS.toInt(),
            bitrate = SAMPLE_RATE * NUM_CHANNELS * BITS_PER_SAMPLE,
            isRecorded = false
        )

        return SynthesisResult(
            outputFile = outputFile,
            audioFileModel = audioFileModel,
            synthesisDurationMs = synthesisTimeMs,
            generatedAudioDurationMs = audioDurationMs
        )
    }

    private fun generateAudioWaveform(
        phonemes: List<PhonemeUnit>,
        request: SynthesisRequest
    ): FloatArray {
        val voiceProfile = request.voiceProfile
        val speechRate = request.speechRate.coerceIn(0.5f, 2.5f)
        val pitchModifier = request.pitchModifier.coerceIn(0.5f, 2.0f)

        // Base fundamental frequency (F0)
        val baseF0 = (voiceProfile.pitchHz * pitchModifier).coerceIn(60.0f, 450.0f)

        // Centroid ratio for formant scaling
        val targetCentroid = voiceProfile.timbreFeatures.spectralCentroid.coerceIn(500.0f, 4500.0f)
        val centroidRatio = (targetCentroid / 1500.0f).pow(0.35f)

        // Flatness factor for unvoiced noise blending
        val flatness = voiceProfile.timbreFeatures.spectralFlatness.coerceIn(0.01f, 0.95f)

        // 64-dim spectrogram embedding
        val embedding = voiceProfile.spectrogramEmbedding

        val totalPcmSamplesList = mutableListOf<Float>()
        var globalPhase = 0.0

        val totalPhonemes = phonemes.size
        for ((index, unit) in phonemes.withIndex()) {
            val adjustedDurationMs = (unit.baseDurationMs / speechRate).toLong().coerceAtLeast(20L)
            val numSamples = ((adjustedDurationMs * SAMPLE_RATE) / 1000L).toInt()

            // Intonation pitch contour calculation
            val progressInSentence = index.toFloat() / totalPhonemes.coerceAtLeast(1)
            val intonationFactor = when {
                unit.symbol == "?" -> 1.0f + 0.20f * (index.toFloat() / totalPhonemes)
                unit.symbol == "." -> 1.0f - 0.15f * progressInSentence
                unit.symbol == "!" -> 1.12f
                else -> 1.0f - 0.05f * progressInSentence
            }
            val currentF0 = (baseF0 * intonationFactor).coerceIn(50.0f, 500.0f)

            val unitSamples = FloatArray(numSamples)
            val attackSamples = (0.008f * SAMPLE_RATE).toInt().coerceAtMost(numSamples / 4)
            val releaseSamples = (0.008f * SAMPLE_RATE).toInt().coerceAtMost(numSamples / 4)

            for (i in 0 until numSamples) {
                val t = i.toFloat() / SAMPLE_RATE

                // ADSR Envelope
                val envelope = when {
                    i < attackSamples -> i.toFloat() / attackSamples.coerceAtLeast(1)
                    i > numSamples - releaseSamples -> (numSamples - i).toFloat() / releaseSamples.coerceAtLeast(1)
                    else -> 1.0f
                }

                val sampleVal: Float = if (unit.isVoiced) {
                    // --- Harmonic Glottal Waveform ---
                    globalPhase += (2.0 * PI * currentF0) / SAMPLE_RATE
                    if (globalPhase > 2.0 * PI) globalPhase -= 2.0 * PI

                    var glottalSource = 0.0
                    // Synthesize fundamental F0 + 6 harmonics
                    for (h in 1..7) {
                        val harmonicFreq = currentF0 * h
                        if (harmonicFreq < SAMPLE_RATE / 2.0f) {
                            val harmonicAmp = 1.0 / (h.toDouble().pow(1.1))
                            glottalSource += harmonicAmp * sin(h * globalPhase)
                        }
                    }

                    // Apply Formant Resonators (F1, F2, F3)
                    var formantResonance = 0.0
                    for (f in unit.formants) {
                        val scaledFormant = f * centroidRatio
                        if (scaledFormant > 0f && scaledFormant < SAMPLE_RATE / 2.0f) {
                            val resonator = sin(2.0 * PI * scaledFormant * t) * exp(-0.002 * scaledFormant * t)
                            formantResonance += resonator
                        }
                    }

                    // Apply 64-dim Spectrogram Embedding band shaping
                    val freqBin = ((currentF0 / (SAMPLE_RATE / 2.0f)) * embedding.size).toInt().coerceIn(0, embedding.size - 1)
                    val embeddingWeight = 0.7f + 0.6f * (embedding.getOrNull(freqBin) ?: 0f)

                    (0.4 * glottalSource + 0.6 * formantResonance).toFloat() * embeddingWeight
                } else if (unit.symbol == " ") {
                    0.0f // Silence
                } else {
                    // --- Unvoiced / Fricative / Plosive Noise ---
                    val noise = (Random.nextFloat() * 2.0f - 1.0f) * (0.3f + 0.7f * flatness)

                    // High-pass filtering for fricatives
                    val fricativeResonance = sin(2.0 * PI * 4000.0 * t).toFloat() * noise
                    fricativeResonance * 0.6f
                }

                unitSamples[i] = sampleVal * envelope
            }

            for (s in unitSamples) {
                totalPcmSamplesList.add(s)
            }
        }

        return totalPcmSamplesList.toFloatArray()
    }

    private fun parseTextToPhonemes(text: String): List<PhonemeUnit> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            return listOf(PhonemeUnit(" ", false, floatArrayOf(0f, 0f, 0f), 200L))
        }

        val list = mutableListOf<PhonemeUnit>()

        for (char in cleaned.lowercase()) {
            when (char) {
                'a' -> list.add(PhonemeUnit("a", true, floatArrayOf(800f, 1200f, 2500f), 130L))
                'e' -> list.add(PhonemeUnit("e", true, floatArrayOf(400f, 2000f, 2800f), 120L))
                'i' -> list.add(PhonemeUnit("i", true, floatArrayOf(300f, 2300f, 3000f), 110L))
                'o' -> list.add(PhonemeUnit("o", true, floatArrayOf(500f, 900f, 2400f), 130L))
                'u' -> list.add(PhonemeUnit("u", true, floatArrayOf(300f, 800f, 2200f), 120L))
                'y' -> list.add(PhonemeUnit("y", true, floatArrayOf(350f, 1900f, 2600f), 100L))

                'm', 'n' -> list.add(PhonemeUnit("nasal", true, floatArrayOf(250f, 1000f, 2200f), 90L))
                'l', 'r', 'w' -> list.add(PhonemeUnit("liquid", true, floatArrayOf(350f, 1300f, 2400f), 90L))

                's', 'z', 'f', 'v' -> list.add(PhonemeUnit("fricative", false, floatArrayOf(0f, 0f, 0f), 80L))
                't', 'd', 'k', 'g', 'p', 'b' -> list.add(PhonemeUnit("plosive", false, floatArrayOf(0f, 0f, 0f), 60L))

                ' ' -> list.add(PhonemeUnit(" ", false, floatArrayOf(0f, 0f, 0f), 120L))
                '.' -> list.add(PhonemeUnit(".", false, floatArrayOf(0f, 0f, 0f), 300L))
                '?' -> list.add(PhonemeUnit("?", false, floatArrayOf(0f, 0f, 0f), 300L))
                '!' -> list.add(PhonemeUnit("!", false, floatArrayOf(0f, 0f, 0f), 250L))
                ',' -> list.add(PhonemeUnit(",", false, floatArrayOf(0f, 0f, 0f), 180L))

                else -> {
                    if (char.isLetter()) {
                        list.add(PhonemeUnit(char.toString(), true, floatArrayOf(500f, 1500f, 2500f), 80L))
                    }
                }
            }
        }
        return list
    }

    private fun normalizePcm(samples: FloatArray, targetPeak: Float = 0.85f): FloatArray {
        if (samples.isEmpty()) return samples
        var maxAmp = 0.0f
        for (s in samples) {
            val absS = abs(s)
            if (absS > maxAmp) maxAmp = absS
        }

        if (maxAmp <= 1e-5f) return samples

        val scale = targetPeak / maxAmp
        val result = FloatArray(samples.size)
        for (i in samples.indices) {
            result[i] = (samples[i] * scale).coerceIn(-1.0f, 1.0f)
        }
        return result
    }

    private fun writePcmToWavFile(samples: FloatArray, file: File, sampleRate: Int): Long {
        val pcmByteCount = samples.size * 2
        val totalDataLen = pcmByteCount + 36
        val byteRate = sampleRate * NUM_CHANNELS * BITS_PER_SAMPLE / 8

        FileOutputStream(file).use { out ->
            // Header placeholder 44 bytes
            out.write(ByteArray(44))

            val buffer = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val shortVal = (samples[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                buffer[i * 2] = (shortVal.toInt() and 0xFF).toByte()
                buffer[i * 2 + 1] = ((shortVal.toInt() shr 8) and 0xFF).toByte()
            }
            out.write(buffer)
        }

        // Write actual RIFF header
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            raf.writeInt(Integer.reverseBytes(totalDataLen))
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            raf.writeInt(Integer.reverseBytes(16)) // SubChunk1Size (16 for PCM)
            raf.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt()) // AudioFormat (1 for PCM)
            raf.writeShort(java.lang.Short.reverseBytes(NUM_CHANNELS).toInt())
            raf.writeInt(Integer.reverseBytes(sampleRate))
            raf.writeInt(Integer.reverseBytes(byteRate))
            raf.writeShort(java.lang.Short.reverseBytes((NUM_CHANNELS * BITS_PER_SAMPLE / 8).toShort()).toInt())
            raf.writeShort(java.lang.Short.reverseBytes(BITS_PER_SAMPLE).toInt())
            raf.writeBytes("data")
            raf.writeInt(Integer.reverseBytes(pcmByteCount))
        }

        return pcmByteCount.toLong()
    }
}
