package com.example.deepfake.data.model

import java.io.File

data class SynthesisResult(
    val outputFile: File,
    val audioFileModel: AudioFileModel,
    val synthesisDurationMs: Long,
    val generatedAudioDurationMs: Long,
    val engineUsed: String = "Voice Cloning Engine"
)
