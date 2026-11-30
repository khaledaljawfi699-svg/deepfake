package com.example.deepfake.domain.engine

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Locale
import java.util.UUID

class AndroidTtsSynthesizer(private val context: Context) {

    companion object {
        private const val TAG = "AndroidTtsSynthesizer"
        private const val INIT_TIMEOUT_MS = 10_000L
        private const val SYNTHESIS_TIMEOUT_MS = 35_000L

        fun containsArabic(text: String): Boolean {
            return text.any { ch -> ch in '\u0600'..'\u06FF' || ch in '\u0750'..'\u077F' || ch in '\u08A0'..'\u08FF' }
        }
    }

    /**
     * Synthesizes natural human speech using Android's TextToSpeech engine directly to [outputWavFile].
     * Automatically selects Arabic or English locale based on text script.
     */
    suspend fun synthesizeToWavFile(
        text: String,
        speechRate: Float,
        outputWavFile: File
    ) {
        var tts: TextToSpeech? = null
        try {
            val initDeferred = CompletableDeferred<Int>()
            tts = TextToSpeech(context.applicationContext) { status ->
                if (!initDeferred.isCompleted) {
                    initDeferred.complete(status)
                }
            }

            val initStatus = withTimeout(INIT_TIMEOUT_MS) { initDeferred.await() }
            if (initStatus != TextToSpeech.SUCCESS) {
                throw IllegalStateException("Android TextToSpeech initialization failed (status=$initStatus)")
            }

            val targetLocale = if (containsArabic(text)) {
                Locale.forLanguageTag("ar")
            } else {
                Locale.US
            }

            val langResult = tts.setLanguage(targetLocale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w(TAG, "Locale $targetLocale not available ($langResult), falling back to default")
                tts.language = Locale.getDefault()
            }

            tts.setSpeechRate(speechRate.coerceIn(0.5f, 2.0f))
            // Keep baseline neutral pitch; VoiceConversionProcessor shifts F0 precisely to target speaker
            tts.setPitch(1.0f)

            val utteranceId = "clone_tts_${UUID.randomUUID()}"
            val synthDeferred = CompletableDeferred<Unit>()

            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}

                override fun onDone(id: String?) {
                    if (id == utteranceId && !synthDeferred.isCompleted) {
                        synthDeferred.complete(Unit)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId && !synthDeferred.isCompleted) {
                        synthDeferred.completeExceptionally(
                            IllegalStateException("TextToSpeech synthesis error")
                        )
                    }
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId && !synthDeferred.isCompleted) {
                        synthDeferred.completeExceptionally(
                            IllegalStateException("TextToSpeech synthesis error (code=$errorCode)")
                        )
                    }
                }
            })

            outputWavFile.parentFile?.mkdirs()
            val params = Bundle()
            val enqueueStatus = tts.synthesizeToFile(text, params, outputWavFile, utteranceId)
            if (enqueueStatus != TextToSpeech.SUCCESS) {
                throw IllegalStateException("TextToSpeech synthesizeToFile failed (code=$enqueueStatus)")
            }

            withTimeout(SYNTHESIS_TIMEOUT_MS) { synthDeferred.await() }

            if (!outputWavFile.exists() || outputWavFile.length() <= 44L) {
                throw IllegalStateException("TextToSpeech produced an empty audio file")
            }
        } finally {
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
        }
    }
}
