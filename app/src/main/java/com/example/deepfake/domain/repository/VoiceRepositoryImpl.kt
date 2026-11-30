package com.example.deepfake.domain.repository

import android.content.Context
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.model.SynthesisResult
import com.example.deepfake.data.model.VoiceAnalysisResult
import com.example.deepfake.domain.engine.PocketTtsModelManager
import com.example.deepfake.domain.engine.VoiceAnalysisEngine
import com.example.deepfake.domain.engine.VoiceSynthesisEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class VoiceRepositoryImpl(
    context: Context? = null,
    val modelManager: PocketTtsModelManager? = context?.let { PocketTtsModelManager(it) },
    private val analysisEngine: VoiceAnalysisEngine = VoiceAnalysisEngine(),
    private val synthesisEngine: VoiceSynthesisEngine = VoiceSynthesisEngine(context, modelManager)
) : VoiceRepository {

    override suspend fun analyzeVoice(
        context: Context,
        audioFile: AudioFileModel
    ): VoiceAnalysisResult = withContext(Dispatchers.IO) {
        val uri = audioFile.uri
            ?: throw IllegalStateException("Audio file URI is missing for '${audioFile.fileName}'.")

        val decoded = analysisEngine.extractDecodedPcmFromUri(context, uri)
            ?: throw IllegalStateException(
                "Could not decode audio stream from '${audioFile.fileName}'. Ensure the file is valid audio."
            )

        withContext(Dispatchers.Default) {
            analysisEngine.analyzePcm(
                pcmSamples = decoded.samples,
                sampleRate = decoded.sampleRate,
                referenceFileName = audioFile.fileName,
                referenceAudioUri = uri.toString()
            )
        }
    }

    override suspend fun analyzeVoiceFromPcm(
        pcmSamples: FloatArray,
        sampleRate: Int,
        referenceFileName: String?
    ): VoiceAnalysisResult = withContext(Dispatchers.Default) {
        analysisEngine.analyzePcm(
            pcmSamples = pcmSamples,
            sampleRate = sampleRate,
            referenceFileName = referenceFileName
        )
    }

    override suspend fun synthesizeVoice(
        outputDir: File,
        request: SynthesisRequest
    ): SynthesisResult = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }

        val fileName = "cloned_voice_${System.currentTimeMillis()}.wav"
        val outputFile = File(outputDir, fileName)

        withContext(Dispatchers.Default) {
            synthesisEngine.synthesizeToFileAsync(request, outputFile)
        }
    }
}
