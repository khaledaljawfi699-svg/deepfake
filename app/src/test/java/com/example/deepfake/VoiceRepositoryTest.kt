import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.domain.repository.VoiceRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.sin

class VoiceRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val repository = VoiceRepositoryImpl()

    @Test
    fun analyzeVoiceFromPcm_executesAsynchronouslyAndReturnsResult() = runBlocking {
        val sampleRate = 44100
        val pcm = FloatArray(sampleRate) { i ->
            0.5f * sin(2.0 * PI * 180.0 * (i.toDouble() / sampleRate)).toFloat()
        }

        val result = repository.analyzeVoiceFromPcm(pcm, sampleRate, "reference_180hz.wav")

        assertNotNull(result)
        assertNotNull(result.profile)
        assertTrue("Pitch F0 should be around 180 Hz", result.profile.pitchHz in 150.0f..210.0f)
        assertEquals(64, result.profile.spectrogramEmbedding.size)
    }

    @Test
    fun synthesizeVoice_executesAndWritesFile() = runBlocking {
        val sampleRate = 44100
        val pcm = FloatArray(sampleRate) { i ->
            0.5f * sin(2.0 * PI * 180.0 * (i.toDouble() / sampleRate)).toFloat()
        }
        val analysisResult = repository.analyzeVoiceFromPcm(pcm, 44100, "sample.wav")

        val request = SynthesisRequest(
            text = "Testing voice synthesis repository integration.",
            voiceProfile = analysisResult.profile
        )

        val outputDir = tempFolder.newFolder("synthesis_output")
        val result = repository.synthesizeVoice(outputDir, request)

        assertNotNull(result)
        assertTrue("Output file must exist", result.outputFile.exists())
        assertTrue("Output file size > 44 bytes", result.outputFile.length() > 44)
        assertEquals("WAV format expected", AudioFormatType.WAV, result.audioFileModel.format)
    }
}
