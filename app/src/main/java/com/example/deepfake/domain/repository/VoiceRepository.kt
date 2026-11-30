package com.example.deepfake.domain.repository

import android.content.Context
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.model.SynthesisResult
import com.example.deepfake.data.model.VoiceAnalysisResult
import java.io.File

interface VoiceRepository {
    suspend fun analyzeVoice(
        context: Context,
        audioFile: AudioFileModel
    ): VoiceAnalysisResult

    suspend fun analyzeVoiceFromPcm(
        pcmSamples: FloatArray,
        sampleRate: Int = 44100,
        referenceFileName: String? = null
    ): VoiceAnalysisResult

    suspend fun synthesizeVoice(
        outputDir: File,
        request: SynthesisRequest
    ): SynthesisResult
}
