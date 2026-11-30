package com.example.deepfake.domain.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.model.SynthesisResult
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VoiceSynthesisEngine(
    private val context: Context? = null,
    private val modelManager: PocketTtsModelManager? = null
) {

    companion object {
        private const val TAG = "VoiceSynthesisEngine"
        private const val FALLBACK_SAMPLE_RATE = 44100
        private const val POCKET_SAMPLE_RATE = 24000
        private const val NUM_CHANNELS: Short = 1
        private const val BITS_PER_SAMPLE: Short = 16
    }

    fun synthesizeToFile(request: SynthesisRequest, outputFile: File): SynthesisResult {
        return runBlocking {
            synthesizeToFileAsync(request, outputFile)
        }
    }

    suspend fun synthesizeToFileAsync(
        request: SynthesisRequest,
        outputFile: File
    ): SynthesisResult {
        val startTime = System.currentTimeMillis()
        val appContext = context

        val (samples, sampleRate, engineUsed) = if (appContext != null) {
            synthesizeOnAndroid(appContext, request, outputFile)
        } else {
            // Pure JVM unit-test fallback when no Android Context is available
            val testSamples = generateUnitTestWaveform(request)
            Triple(testSamples, FALLBACK_SAMPLE_RATE, "JVM Test Synthesizer")
        }

        val normalized = AudioDecoder.normalizePcm(samples, targetPeak = 0.88f)
        AudioDecoder.writeWavFile(normalized, outputFile, sampleRate)

        val endTime = System.currentTimeMillis()
        val synthesisTimeMs = (endTime - startTime).coerceAtLeast(1L)
        val audioDurationMs = (normalized.size * 1000L) / sampleRate.coerceAtLeast(1)

        val audioFileModel = AudioFileModel(
            uri = Uri.fromFile(outputFile),
            fileName = outputFile.name,
            format = AudioFormatType.WAV,
            sizeBytes = outputFile.length(),
            durationMs = audioDurationMs,
            sampleRate = sampleRate,
            channels = NUM_CHANNELS.toInt(),
            bitrate = sampleRate * NUM_CHANNELS * BITS_PER_SAMPLE,
            isRecorded = false
        )

        return SynthesisResult(
            outputFile = outputFile,
            audioFileModel = audioFileModel,
            synthesisDurationMs = synthesisTimeMs,
            generatedAudioDurationMs = audioDurationMs,
            engineUsed = engineUsed
        )
    }

    private suspend fun synthesizeOnAndroid(
        appContext: Context,
        request: SynthesisRequest,
        outputFile: File
    ): Triple<FloatArray, Int, String> {
        val profile = request.voiceProfile
        val hasArabic = AndroidTtsSynthesizer.containsArabic(request.text)
        val refUriString = profile.referenceAudioUri

        // 1. Primary Neural Zero-Shot Voice Cloning (Sherpa-ONNX PocketTTS) for English when installed
        if (modelManager != null && modelManager.isModelReady() && !hasArabic && refUriString != null) {
            try {
                val refDecoded = AudioDecoder.decodeUri(
                    context = appContext,
                    uri = Uri.parse(refUriString),
                    targetSampleRate = POCKET_SAMPLE_RATE
                )
                if (refDecoded != null && refDecoded.samples.isNotEmpty()) {
                    val cleanRef = AudioDecoder.trimAndCapReferenceAudio(
                        samples = refDecoded.samples,
                        sampleRate = POCKET_SAMPLE_RATE,
                        maxSeconds = 10.0f
                    )
                    val neuralOutput = modelManager.generateClonedSpeech(
                        text = request.text,
                        referenceAudio = cleanRef,
                        referenceSampleRate = POCKET_SAMPLE_RATE,
                        speed = request.speechRate
                    )
                    val adjusted = if (abs(request.pitchModifier - 1.0f) > 0.03f) {
                        VoiceConversionProcessor.shiftPitchPsola(
                            samples = neuralOutput.samples,
                            sampleRate = neuralOutput.sampleRate,
                            estimatedBaseF0 = profile.pitchHz,
                            pitchRatio = request.pitchModifier.coerceIn(0.55f, 1.85f)
                        )
                    } else {
                        neuralOutput.samples
                    }
                    return Triple(
                        adjusted,
                        neuralOutput.sampleRate,
                        "Sherpa-ONNX PocketTTS (Neural Voice Cloning)"
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Neural PocketTTS cloning failed, falling back to Human TTS + DSP cloning", e)
            }
        }

        // 2. Human Speech TTS (Arabic & English) + PSOLA Pitch & Spectral Envelope Voice Cloning DSP
        val tempTtsFile = File(
            outputFile.parentFile ?: appContext.cacheDir,
            "tts_raw_${System.currentTimeMillis()}.wav"
        )
        return try {
            val ttsSynthesizer = AndroidTtsSynthesizer(appContext)
            ttsSynthesizer.synthesizeToWavFile(
                text = request.text,
                speechRate = request.speechRate,
                outputWavFile = tempTtsFile
            )

            val decodedTts = AudioDecoder.decodeUri(appContext, Uri.fromFile(tempTtsFile))
                ?: throw IllegalStateException("Failed to decode synthesized human TTS audio")

            val converted = VoiceConversionProcessor.convertVoice(
                sourceSamples = decodedTts.samples,
                sampleRate = decodedTts.sampleRate,
                targetProfile = profile,
                pitchModifier = request.pitchModifier
            )

            Triple(
                converted,
                decodedTts.sampleRate,
                "Human TTS + Voice Cloning DSP (PSOLA & Spectral Transfer)"
            )
        } finally {
            tempTtsFile.delete()
        }
    }

    private fun generateUnitTestWaveform(request: SynthesisRequest): FloatArray {
        val speechRate = request.speechRate.coerceIn(0.5f, 2.5f)
        val f0 = (request.voiceProfile.pitchHz * request.pitchModifier).coerceIn(65.0f, 400.0f)
        val charCount = request.text.trim().length.coerceAtLeast(5)
        val durationSec = ((charCount * 0.07f) / speechRate).coerceIn(0.4f, 12.0f)
        val totalSamples = (durationSec * FALLBACK_SAMPLE_RATE).toInt()
        val samples = FloatArray(totalSamples)
        for (i in 0 until totalSamples) {
            val t = i.toFloat() / FALLBACK_SAMPLE_RATE
            samples[i] = 0.5f * sin(2.0 * PI * f0 * t).toFloat()
        }
        return samples
    }
}
