package com.example.deepfake

import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.model.TimbreFeatures
import com.example.deepfake.data.model.VoiceProfile
import com.example.deepfake.domain.engine.VoiceSynthesisEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceSynthesisEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val synthesisEngine = VoiceSynthesisEngine()

    private fun createTestVoiceProfile(): VoiceProfile {
        val mfccs = FloatArray(13) { i -> i * 0.1f }
        val embedding = FloatArray(64) { i -> (i + 1) / 64.0f }
        // L2 normalize embedding
        var l2NormSq = 0.0
        for (v in embedding) l2NormSq += v * v
        val norm = Math.sqrt(l2NormSq).toFloat()
        for (i in embedding.indices) embedding[i] /= norm

        val timbre = TimbreFeatures(
            spectralCentroid = 1750.0f,
            spectralFlatness = 0.12f,
            spectralRolloff = 3200.0f,
            mfccCoefficients = mfccs
        )

        return VoiceProfile(
            pitchHz = 165.0f,
            pitchMinHz = 120.0f,
            pitchMaxHz = 240.0f,
            pitchVariance = 18.0f,
            timbreFeatures = timbre,
            spectrogramEmbedding = embedding,
            sampleRate = 44100,
            durationMs = 2000L,
            referenceFileName = "test_reference.wav"
        )
    }

    @Test
    fun synthesizeToFile_generatesValidWavOutputFile() {
        val outputFile = File(tempFolder.root, "test_synthesized.wav")
        val profile = createTestVoiceProfile()
        val text = "Hello world! This is cloned voice audio synthesis testing."

        val request = SynthesisRequest(
            text = text,
            voiceProfile = profile,
            speechRate = 1.0f,
            pitchModifier = 1.0f
        )

        val result = synthesisEngine.synthesizeToFile(request, outputFile)

        assertNotNull(result)
        assertTrue("Output file must exist", result.outputFile.exists())
        assertTrue("Output file size must be > 44 bytes", result.outputFile.length() > 44)
        assertTrue("Generated audio duration must be > 0 ms", result.generatedAudioDurationMs > 0)

        // Verify AudioFileModel details
        val audioModel = result.audioFileModel
        assertNotNull(audioModel)
        assertEquals(AudioFormatType.WAV, audioModel.format)
        assertEquals(44100, audioModel.sampleRate)
        assertEquals(1, audioModel.channels)

        // Verify WAV Header on disk
        val headerBytes = ByteArray(44)
        FileInputStream(outputFile).use { it.read(headerBytes) }
        val riff = String(headerBytes, 0, 4)
        val wave = String(headerBytes, 8, 4)
        assertEquals("RIFF", riff)
        assertEquals("WAVE", wave)

        val bb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val sampleRate = bb.getInt(24)
        val channels = bb.getShort(22).toInt()
        val bitsPerSample = bb.getShort(34).toInt()

        assertEquals(44100, sampleRate)
        assertEquals(1, channels)
        assertEquals(16, bitsPerSample)
    }

    @Test
    fun synthesizeToFile_speechRateModifier_adjustsAudioDuration() {
        val profile = createTestVoiceProfile()
        val text = "Testing speech rate modulation in synthesized cloned voice."

        val fastFile = File(tempFolder.root, "fast_speech.wav")
        val slowFile = File(tempFolder.root, "slow_speech.wav")

        val fastRequest = SynthesisRequest(text, profile, speechRate = 2.0f)
        val slowRequest = SynthesisRequest(text, profile, speechRate = 0.5f)

        val fastResult = synthesisEngine.synthesizeToFile(fastRequest, fastFile)
        val slowResult = synthesisEngine.synthesizeToFile(slowRequest, slowFile)

        assertTrue(
            "Fast speech duration (${fastResult.generatedAudioDurationMs} ms) should be less than slow speech (${slowResult.generatedAudioDurationMs} ms)",
            fastResult.generatedAudioDurationMs < slowResult.generatedAudioDurationMs
        )
    }
}
