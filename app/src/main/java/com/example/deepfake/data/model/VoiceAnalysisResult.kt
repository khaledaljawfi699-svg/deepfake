package com.example.deepfake.data.model

data class VoiceAnalysisResult(
    val profile: VoiceProfile,
    val analysisTimeMs: Long,
    val totalFramesAnalyzed: Int,
    val voicedFramesCount: Int
)
