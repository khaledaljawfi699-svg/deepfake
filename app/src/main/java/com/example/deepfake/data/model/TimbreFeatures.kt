package com.example.deepfake.data.model

import java.util.Locale

data class TimbreFeatures(
    val spectralCentroid: Float,
    val spectralFlatness: Float,
    val spectralRolloff: Float,
    val mfccCoefficients: FloatArray
) {
    val formattedCentroid: String
        get() = String.format(Locale.US, "%.1f Hz", spectralCentroid)

    val formattedFlatness: String
        get() = String.format(Locale.US, "%.3f", spectralFlatness)

    val formattedRolloff: String
        get() = String.format(Locale.US, "%.1f Hz", spectralRolloff)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as TimbreFeatures
        if (spectralCentroid != other.spectralCentroid) return false
        if (spectralFlatness != other.spectralFlatness) return false
        if (spectralRolloff != other.spectralRolloff) return false
        if (!mfccCoefficients.contentEquals(other.mfccCoefficients)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = spectralCentroid.hashCode()
        result = 31 * result + spectralFlatness.hashCode()
        result = 31 * result + spectralRolloff.hashCode()
        result = 31 * result + mfccCoefficients.contentHashCode()
        return result
    }
}
