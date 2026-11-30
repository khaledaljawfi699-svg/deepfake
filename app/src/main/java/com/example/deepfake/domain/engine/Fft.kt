package com.example.deepfake.domain.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Fft {

    /**
     * Computes the power spectrum for a given frame of audio samples.
     * Applies a Hann window to reduce spectral leakage.
     */
    fun powerSpectrum(samples: FloatArray): FloatArray {
        val n = nextPowerOfTwo(samples.size)
        val real = FloatArray(n)
        val imag = FloatArray(n)

        for (i in 0 until n) {
            val sample = if (i < samples.size) samples[i] else 0f
            val hann = 0.5f * (1f - cos(2f * PI.toFloat() * i / (n - 1)))
            real[i] = sample * hann
            imag[i] = 0f
        }

        fft(real, imag)

        val spectrumSize = n / 2 + 1
        val power = FloatArray(spectrumSize)
        for (k in 0 until spectrumSize) {
            power[k] = real[k] * real[k] + imag[k] * imag[k]
        }
        return power
    }

    /**
     * In-place Radix-2 Cooley-Tukey Fast Fourier Transform (FFT).
     */
    fun fft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        if (n <= 1) return

        var j = 0
        for (i in 0 until n - 1) {
            if (i < j) {
                val tempR = real[i]
                real[i] = real[j]
                real[j] = tempR
                val tempI = imag[i]
                imag[i] = imag[j]
                imag[j] = tempI
            }
            var k = n shr 1
            while (k in 1..j) {
                j -= k
                k = k shr 1
            }
            j += k
        }

        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val angle = -2.0 * PI / len
            val wStepR = cos(angle).toFloat()
            val wStepI = sin(angle).toFloat()

            var i = 0
            while (i < n) {
                var wR = 1.0f
                var wI = 0.0f
                for (m in 0 until halfLen) {
                    val uR = real[i + m]
                    val uI = imag[i + m]
                    val vR = real[i + m + halfLen] * wR - imag[i + m + halfLen] * wI
                    val vI = real[i + m + halfLen] * wI + imag[i + m + halfLen] * wR

                    real[i + m] = uR + vR
                    imag[i + m] = uI + vI
                    real[i + m + halfLen] = uR - vR
                    imag[i + m + halfLen] = uI - vI

                    val nextWR = wR * wStepR - wI * wStepI
                    val nextWI = wR * wStepI + wI * wStepR
                    wR = nextWR
                    wI = nextWI
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * In-place Inverse Fast Fourier Transform (IFFT).
     */
    fun ifft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        if (n <= 1) return

        for (i in 0 until n) {
            imag[i] = -imag[i]
        }

        fft(real, imag)

        val invN = 1.0f / n
        for (i in 0 until n) {
            real[i] *= invN
            imag[i] = -imag[i] * invN
        }
    }

    /**
     * Type-II Discrete Cosine Transform (DCT-II) used for MFCC calculation.
     */
    fun dctType2(input: FloatArray, numCoeffs: Int): FloatArray {
        val n = input.size
        val result = FloatArray(numCoeffs)
        val factor = sqrt(2.0 / n).toFloat()

        for (k in 0 until numCoeffs) {
            var sum = 0.0
            for (i in 0 until n) {
                sum += input[i] * cos(PI * k * (2 * i + 1) / (2.0 * n))
            }
            result[k] = (sum * factor).toFloat()
        }
        return result
    }

    fun nextPowerOfTwo(n: Int): Int {
        var v = n
        v--
        v = v or (v shr 1)
        v = v or (v shr 2)
        v = v or (v shr 4)
        v = v or (v shr 8)
        v = v or (v shr 16)
        v++
        return v.coerceAtLeast(16)
    }
}
