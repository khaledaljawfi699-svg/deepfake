package com.example.deepfake.data.model

import java.util.Locale

data class VoiceProfile(
    val pitchHz: Float,
    val pitchMinHz: Float,
    val pitchMaxHz: Float,
    val pitchVariance: Float,
    val timbreFeatures: TimbreFeatures,
    val spectrogramEmbedding: FloatArray,
    val sampleRate: Int = 44100,
    val durationMs: Long = 0L,
    val referenceFileName: String? = null,
    val referenceAudioUri: String? = null,
    val spectralEnvelope: FloatArray = FloatArray(0)
) {
    val formattedPitch: String
        get() = String.format(Locale.US, "%.1f Hz", pitchHz)

    val formattedPitchRange: String
        get() = String.format(Locale.US, "%.1f - %.1f Hz", pitchMinHz, pitchMaxHz)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as VoiceProfile
        if (pitchHz != other.pitchHz) return false
        if (pitchMinHz != other.pitchMinHz) return false
        if (pitchMaxHz != other.pitchMaxHz) return false
        if (pitchVariance != other.pitchVariance) return false
        if (timbreFeatures != other.timbreFeatures) return false
        if (!spectrogramEmbedding.contentEquals(other.spectrogramEmbedding)) return false
        if (sampleRate != other.sampleRate) return false
        if (durationMs != other.durationMs) return false
        if (referenceFileName != other.referenceFileName) return false
        if (referenceAudioUri != other.referenceAudioUri) return false
        if (!spectralEnvelope.contentEquals(other.spectralEnvelope)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = pitchHz.hashCode()
        result = 31 * result + pitchMinHz.hashCode()
        result = 31 * result + pitchMaxHz.hashCode()
        result = 31 * result + pitchVariance.hashCode()
        result = 31 * result + timbreFeatures.hashCode()
        result = 31 * result + spectrogramEmbedding.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + (referenceFileName?.hashCode() ?: 0)
        result = 31 * result + (referenceAudioUri?.hashCode() ?: 0)
        result = 31 * result + spectralEnvelope.contentHashCode()
        return result
    }
}
