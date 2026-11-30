package com.example.deepfake

import android.app.Application
import android.content.Context
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.model.SynthesisResult
import com.example.deepfake.data.model.TimbreFeatures
import com.example.deepfake.data.model.VoiceAnalysisResult
import com.example.deepfake.data.model.VoiceProfile
import com.example.deepfake.domain.repository.VoiceRepository
import com.example.deepfake.ui.viewmodel.AudioViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AudioViewModelVoiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()
    private val fakeApplication = Application()

    private val stubProfile = VoiceProfile(
        pitchHz = 175.0f,
        pitchMinHz = 130.0f,
        pitchMaxHz = 230.0f,
        pitchVariance = 14.0f,
        timbreFeatures = TimbreFeatures(1800f, 0.1f, 3500f, FloatArray(13)),
        spectrogramEmbedding = FloatArray(64),
        sampleRate = 44100,
        durationMs = 1500L,
        referenceFileName = "sample.wav"
    )

    private val fakeVoiceRepository = object : VoiceRepository {
        override suspend fun analyzeVoice(
            context: Context,
            audioFile: AudioFileModel
        ): VoiceAnalysisResult {
            return VoiceAnalysisResult(
                profile = stubProfile,
                analysisTimeMs = 50L,
                totalFramesAnalyzed = 100,
                voicedFramesCount = 80
            )
        }

        override suspend fun analyzeVoiceFromPcm(
            pcmSamples: FloatArray,
            sampleRate: Int,
            referenceFileName: String?
        ): VoiceAnalysisResult {
            return VoiceAnalysisResult(
                profile = stubProfile,
                analysisTimeMs = 50L,
                totalFramesAnalyzed = 100,
                voicedFramesCount = 80
            )
        }

        override suspend fun synthesizeVoice(
            outputDir: File,
            request: SynthesisRequest
        ): SynthesisResult {
            val outputFile = File(outputDir, "synthesized_test.wav")
            outputFile.writeBytes(ByteArray(100))
            val model = AudioFileModel(
                uri = null,
                fileName = outputFile.name,
                format = AudioFormatType.WAV,
                sizeBytes = 100L,
                durationMs = 1000L,
                sampleRate = 44100,
                channels = 1
            )
            return SynthesisResult(
                outputFile = outputFile,
                audioFileModel = model,
                synthesisDurationMs = 30L,
                generatedAudioDurationMs = 1000L
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun analyzeVoiceProfile_withoutActiveFile_setsErrorMessage() {
        val viewModel = AudioViewModel(fakeApplication, fakeVoiceRepository)

        viewModel.analyzeVoiceProfile(fakeApplication)

        val state = viewModel.uiState.value
        assertFalse(state.isAnalyzingVoice)
        assertNotNull(state.errorMessage)
        assertTrue(state.errorMessage!!.contains("No active audio file"))
    }

    @Test
    fun updateTtsState_updatesUiStateValues() {
        val viewModel = AudioViewModel(fakeApplication, fakeVoiceRepository)

        viewModel.updateTtsText("New test string")
        viewModel.updateTtsSpeechRate(1.25f)
        viewModel.updateTtsPitchModifier(0.9f)

        val state = viewModel.uiState.value
        assertEquals("New test string", state.ttsText)
        assertEquals(1.25f, state.ttsSpeechRate, 0.01f)
        assertEquals(0.9f, state.ttsPitchModifier, 0.01f)
    }

    @Test
    fun synthesizeVoice_withoutProfile_setsErrorMessage() {
        val viewModel = AudioViewModel(fakeApplication, fakeVoiceRepository)

        viewModel.synthesizeVoice(fakeApplication)

        val state = viewModel.uiState.value
        assertFalse(state.isSynthesizingVoice)
        assertNotNull(state.errorMessage)
        assertTrue(state.errorMessage!!.contains("analyze a reference audio file"))
    }

    @Test
    fun analyzeVoiceProfile_withActiveFile_extractsProfileAsynchronously() = runTest {
        val viewModel = AudioViewModel(fakeApplication, fakeVoiceRepository)

        val testFile = AudioFileModel(
            uri = null,
            fileName = "reference.wav",
            format = AudioFormatType.WAV,
            sizeBytes = 1000L,
            durationMs = 2000L
        )

        viewModel.selectActiveFile(testFile)
        viewModel.analyzeVoiceProfile(fakeApplication, testFile)

        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isAnalyzingVoice)
        assertNotNull(state.voiceProfile)
        assertEquals(175.0f, state.voiceProfile?.pitchHz ?: 0f, 0.01f)
        assertNotNull(state.infoMessage)
        assertNull(state.errorMessage)
    }
}
