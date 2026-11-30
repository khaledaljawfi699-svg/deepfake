package com.example.deepfake.data.model

data class SynthesisRequest(
    val text: String,
    val voiceProfile: VoiceProfile,
    val speechRate: Float = 1.0f,
    val pitchModifier: Float = 1.0f
)
