package com.example.deepfake

import com.example.deepfake.domain.engine.AudioDecoder
import com.example.deepfake.domain.engine.VoiceAnalysisEngine
import com.example.deepfake.domain.engine.VoiceConversionProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin

class VoiceConversionProcessorTest {

    private val analysisEngine = VoiceAnalysisEngine()

    private fun createHarmonicVoiceSignal(
        f0Hz: Float,
        sampleRate: Int,
        durationSec: Float
    ): FloatArray {
        val count = (sampleRate * durationSec).toInt()
        return FloatArray(count) { i ->
            val t = i.toDouble() / sampleRate
            (0.55 * sin(2.0 * PI * f0Hz * t) +
                0.28 * sin(2.0 * PI * (f0Hz * 2) * t) +
                0.12 * sin(2.0 * PI * (f0Hz * 3) * t)).toFloat() * 0.6f
        }
    }

    @Test
    fun shiftPitchPsola_shiftsFundamentalPitchWhilePreservingLength() {
        val sampleRate = 24000
        val sourceF0 = 130.0f
        val targetF0 = 210.0f
        val source = createHarmonicVoiceSignal(sourceF0, sampleRate, 0.8f)

        val shifted = VoiceConversionProcessor.shiftPitchPsola(
            samples = source,
            sampleRate = sampleRate,
            estimatedBaseF0 = sourceF0,
            pitchRatio = targetF0 / sourceF0
        )

        assertEquals("Duration/sample count must be preserved", source.size, shifted.size)

        val analyzed = analysisEngine.analyzePcm(shifted, sampleRate)
        assertTrue(
            "Shifted pitch (${analyzed.profile.pitchHz} Hz) should move near $targetF0 Hz",
            analyzed.profile.pitchHz in 180.0f..245.0f
        )
    }

    @Test
    fun convertVoice_transformsSourceSpeechTowardTargetProfile() {
        val sampleRate = 24000
        val targetReference = createHarmonicVoiceSignal(115.0f, sampleRate, 0.8f)
        val targetProfile = analysisEngine.analyzePcm(targetReference, sampleRate, "deep_voice.wav").profile

        val sourceTts = createHarmonicVoiceSignal(210.0f, sampleRate, 0.8f)
        val converted = VoiceConversionProcessor.convertVoice(
            sourceSamples = sourceTts,
            sampleRate = sampleRate,
            targetProfile = targetProfile,
            pitchModifier = 1.0f
        )

        assertEquals(sourceTts.size, converted.size)
        assertTrue("Converted samples must be finite", converted.all { it.isFinite() })

        val convertedAnalysis = analysisEngine.analyzePcm(converted, sampleRate)
        assertTrue(
            "Converted pitch (${convertedAnalysis.profile.pitchHz} Hz) should move close to target 115 Hz",
            convertedAnalysis.profile.pitchHz in 90.0f..145.0f
        )
    }

    @Test
    fun decodeWavStreamIfValid_stereo16BitWav_downmixesToMono() {
        val sampleRate = 22050
        val channels = 2
        val frames = 2205
        val dataSize = frames * channels * 2

        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray())
        out.write(intLe(dataSize + 36))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(intLe(16))
        out.write(shortLe(1))
        out.write(shortLe(channels.toShort()))
        out.write(intLe(sampleRate))
        out.write(intLe(sampleRate * channels * 2))
        out.write(shortLe((channels * 2).toShort()))
        out.write(shortLe(16))
        out.write("data".toByteArray())
        out.write(intLe(dataSize))

        for (i in 0 until frames) {
            val left = 16384.toShort()
            val right = 0.toShort()
            out.write(shortLe(left))
            out.write(shortLe(right))
        }

        val decoded = AudioDecoder.decodeWavStreamIfValid(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(decoded)
        assertEquals(sampleRate, decoded!!.sampleRate)
        assertEquals(frames, decoded.samples.size)
        assertEquals(0.25f, decoded.samples[0], 0.01f)
    }

    @Test
    fun resampleAndTrimReferenceAudio_worksCorrectly() {
        val sampleRate = 44100
        val signal = FloatArray(sampleRate * 2) { i ->
            if (i in (sampleRate / 2)..(sampleRate + sampleRate / 2)) {
                0.5f * sin(2.0 * PI * 180.0 * i / sampleRate).toFloat()
            } else {
                0f
            }
        }

        val trimmed = AudioDecoder.trimAndCapReferenceAudio(signal, sampleRate, maxSeconds = 5.0f)
        assertTrue("Leading/trailing silence should be trimmed", trimmed.size < signal.size)

        val resampled = AudioDecoder.resample(trimmed, sampleRate, 24000)
        val expectedLen = (trimmed.size * 24000.0 / sampleRate).toInt()
        assertTrue("Resampled length should match 24kHz ratio", kotlin.math.abs(resampled.size - expectedLen) <= 2)
    }

    private fun intLe(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(),
        ((v shr 24) and 0xFF).toByte()
    )

    private fun shortLe(v: Short) = byteArrayOf(
        (v.toInt() and 0xFF).toByte(),
        ((v.toInt() shr 8) and 0xFF).toByte()
    )
}
