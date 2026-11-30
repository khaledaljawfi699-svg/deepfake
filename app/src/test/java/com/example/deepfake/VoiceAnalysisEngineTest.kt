package com.example.deepfake

import com.example.deepfake.domain.engine.VoiceAnalysisEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class VoiceAnalysisEngineTest {

    private val analysisEngine = VoiceAnalysisEngine()

    @Test
    fun analyzePcm_withSyntheticSineWave_calculatesPitchAndFeatures() {
        val sampleRate = 44100
        val frequency = 220.0f // A3 note
        val durationSeconds = 1.0f
        val numSamples = (sampleRate * durationSeconds).toInt()

        val pcmSamples = FloatArray(numSamples) { i ->
            val t = i.toFloat() / sampleRate
            0.6f * sin(2.0 * PI * frequency * t).toFloat()
        }

        val result = analysisEngine.analyzePcm(pcmSamples, sampleRate, "synthetic_220hz.wav")

        assertNotNull(result)
        val profile = result.profile
        assertNotNull(profile)

        // Verify fundamental pitch F0 is close to 220 Hz
        assertTrue("Expected pitch near 220 Hz, got: ${profile.pitchHz}", profile.pitchHz in 190.0f..250.0f)
        assertTrue("Min pitch <= pitchHz", profile.pitchMinHz <= profile.pitchHz)
        assertTrue("Max pitch >= pitchHz", profile.pitchMaxHz >= profile.pitchHz)

        // Verify Timbre features
        val timbre = profile.timbreFeatures
        assertTrue("Spectral centroid > 0", timbre.spectralCentroid > 0f)
        assertTrue("Spectral flatness in valid range", timbre.spectralFlatness in 0.0f..1.0f)
        assertTrue("Spectral rolloff > 0", timbre.spectralRolloff > 0f)
        assertEquals("13 MFCC coefficients expected", 13, timbre.mfccCoefficients.size)

        // Verify Spectrogram Embedding (64-dim L2 normalized)
        assertEquals("64-dim embedding expected", 64, profile.spectrogramEmbedding.size)
        var l2NormSq = 0.0
        for (v in profile.spectrogramEmbedding) {
            l2NormSq += v * v
        }
        val l2Norm = sqrt(l2NormSq)
        assertEquals("Embedding must be L2 normalized to 1.0", 1.0, l2Norm, 0.01)

        assertTrue("Voiced frames count > 0", result.voicedFramesCount > 0)
        assertTrue("Total frames analyzed > 0", result.totalFramesAnalyzed > 0)
    }

    @Test
    fun analyzePcm_emptySamples_returnsFallbackProfileWithoutCrashing() {
        val emptyPcm = FloatArray(0)
        val result = analysisEngine.analyzePcm(emptyPcm)

        assertNotNull(result)
        assertNotNull(result.profile)
        assertTrue("Fallback pitch > 0", result.profile.pitchHz > 0f)
        assertEquals(64, result.profile.spectrogramEmbedding.size)
    }

    @Test
    fun extractPcmFromStream_validWavStream_parsesCorrectSamples() {
        val sampleRate = 44100
        val durationMs = 500L
        val dataSize = (sampleRate * 2 * (durationMs / 1000.0)).toInt()

        val wavBytes = createSyntheticWavBytes(sampleRate, 440.0f, dataSize)
        val inputStream = ByteArrayInputStream(wavBytes)

        val pcmSamples = analysisEngine.extractPcmFromStream(inputStream)

        assertNotNull(pcmSamples)
        assertTrue("Extracted PCM samples count > 0", pcmSamples.isNotEmpty())
    }

    private fun createSyntheticWavBytes(sampleRate: Int, freqHz: Float, dataSize: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val totalDataLen = dataSize + 36
        val byteRate = sampleRate * 2

        out.write("RIFF".toByteArray())
        out.write(intToLittleEndian(totalDataLen))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(intToLittleEndian(16)) // SubChunk1Size (16 for PCM)
        out.write(shortToLittleEndian(1.toShort())) // AudioFormat = 1 (PCM)
        out.write(shortToLittleEndian(1.toShort())) // NumChannels = 1
        out.write(intToLittleEndian(sampleRate))
        out.write(intToLittleEndian(byteRate))
        out.write(shortToLittleEndian(2.toShort())) // BlockAlign = 2
        out.write(shortToLittleEndian(16.toShort())) // BitsPerSample = 16
        out.write("data".toByteArray())
        out.write(intToLittleEndian(dataSize))

        val numSamples = dataSize / 2
        val pcmBuffer = ByteArray(dataSize)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            val sampleVal = (0.5 * sin(2.0 * PI * freqHz * t) * 32767.0).toInt().toShort()
            pcmBuffer[i * 2] = (sampleVal.toInt() and 0xFF).toByte()
            pcmBuffer[i * 2 + 1] = ((sampleVal.toInt() shr 8) and 0xFF).toByte()
        }
        out.write(pcmBuffer)

        return out.toByteArray()
    }

    private fun intToLittleEndian(value: Int): ByteArray {
        return byteArrayOf(
            (value and 0xFF).toByte(),
            ((value shr 8) and 0xFF).toByte(),
            ((value shr 16) and 0xFF).toByte(),
            ((value shr 24) and 0xFF).toByte()
        )
    }

    private fun shortToLittleEndian(value: Short): ByteArray {
        return byteArrayOf(
            (value.toInt() and 0xFF).toByte(),
            ((value.toInt() shr 8) and 0xFF).toByte()
        )
    }
}
