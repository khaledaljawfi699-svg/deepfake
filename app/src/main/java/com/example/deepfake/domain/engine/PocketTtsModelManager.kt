package com.example.deepfake.domain.engine

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

sealed interface PocketModelState {
    data object NotDownloaded : PocketModelState
    data class Downloading(
        val progressPercent: Int,
        val downloadedMb: Float,
        val totalMb: Float
    ) : PocketModelState
    data object Extracting : PocketModelState
    data object Ready : PocketModelState
    data class Error(val message: String) : PocketModelState
}

class PocketTtsModelManager(private val context: Context) {

    companion object {
        private const val TAG = "PocketTtsModelManager"
        const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-pocket-tts-int8-2026-01-26.tar.bz2"
        private const val MODEL_DIR_NAME = "models/pocket_tts"

        private val REQUIRED_FILES = listOf(
            "lm_flow.int8.onnx",
            "lm_main.int8.onnx",
            "encoder.onnx",
            "decoder.int8.onnx",
            "text_conditioner.onnx",
            "vocab.json",
            "token_scores.json"
        )
    }

    private val modelDir = File(context.filesDir, MODEL_DIR_NAME)
    private val ttsMutex = Mutex()
    private var offlineTts: OfflineTts? = null

    private val _modelState = MutableStateFlow<PocketModelState>(
        if (areAllFilesPresent()) PocketModelState.Ready else PocketModelState.NotDownloaded
    )
    val modelState: StateFlow<PocketModelState> = _modelState.asStateFlow()

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun isModelReady(): Boolean {
        val ready = areAllFilesPresent()
        if (ready && _modelState.value !is PocketModelState.Ready && _modelState.value !is PocketModelState.Downloading && _modelState.value !is PocketModelState.Extracting) {
            _modelState.value = PocketModelState.Ready
        }
        return ready
    }

    private fun areAllFilesPresent(): Boolean {
        if (!modelDir.exists() || !modelDir.isDirectory) return false
        return REQUIRED_FILES.all { name ->
            val file = File(modelDir, name)
            file.exists() && file.length() > 0L
        }
    }

    suspend fun downloadAndInstallModel(): Result<Unit> = withContext(Dispatchers.IO) {
        if (areAllFilesPresent()) {
            _modelState.value = PocketModelState.Ready
            return@withContext Result.success(Unit)
        }

        val archiveFile = File(context.cacheDir, "pocket_tts_model.tar.bz2")
        val tempExtractDir = File(context.filesDir, "${MODEL_DIR_NAME}_tmp")

        try {
            if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            tempExtractDir.mkdirs()

            _modelState.value = PocketModelState.Downloading(0, 0f, 98.5f)

            val request = Request.Builder().url(MODEL_URL).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed with HTTP ${response.code}")
                }
                val body = response.body
                val totalBytes = body.contentLength()
                val totalMb = if (totalBytes > 0) totalBytes / (1024f * 1024f) else 98.5f

                body.byteStream().use { input ->
                    FileOutputStream(archiveFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var bytesCopied = 0L
                        var lastEmitTime = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesCopied += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime > 150L) {
                                lastEmitTime = now
                                val downloadedMb = bytesCopied / (1024f * 1024f)
                                val percent = if (totalBytes > 0) {
                                    ((bytesCopied * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                } else {
                                    ((downloadedMb / 98.5f) * 100f).toInt().coerceIn(0, 99)
                                }
                                _modelState.value = PocketModelState.Downloading(percent, downloadedMb, totalMb)
                            }
                        }
                    }
                }
            }

            _modelState.value = PocketModelState.Extracting

            BufferedInputStream(FileInputStream(archiveFile)).use { bufferedIn ->
                BZip2CompressorInputStream(bufferedIn).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        val copyBuf = ByteArray(16 * 1024)
                        while (true) {
                            val entry = tarIn.nextEntry ?: break
                            if (entry.isDirectory) continue
                            val entryName = entry.name.substringAfterLast('/')
                            if (entryName.isBlank() || entryName.contains("..")) continue
                            if (entryName in REQUIRED_FILES) {
                                val outFile = File(tempExtractDir, entryName)
                                FileOutputStream(outFile).use { out ->
                                    while (true) {
                                        val read = tarIn.read(copyBuf)
                                        if (read == -1) break
                                        out.write(copyBuf, 0, read)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val missing = REQUIRED_FILES.filter { !File(tempExtractDir, it).exists() }
            if (missing.isNotEmpty()) {
                throw IllegalStateException("Archive missing required model files: ${missing.joinToString()}")
            }

            ttsMutex.withLock {
                offlineTts?.free()
                offlineTts = null
                if (modelDir.exists()) modelDir.deleteRecursively()
                modelDir.parentFile?.mkdirs()
                if (!tempExtractDir.renameTo(modelDir)) {
                    tempExtractDir.copyRecursively(modelDir, overwrite = true)
                    tempExtractDir.deleteRecursively()
                }
            }

            _modelState.value = PocketModelState.Ready
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed downloading/installing PocketTTS model", e)
            tempExtractDir.deleteRecursively()
            _modelState.value = PocketModelState.Error(e.message ?: "Model download failed")
            Result.failure(e)
        } finally {
            archiveFile.delete()
        }
    }

    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        ttsMutex.withLock {
            offlineTts?.free()
            offlineTts = null
            if (modelDir.exists()) {
                modelDir.deleteRecursively()
            }
        }
        _modelState.value = PocketModelState.NotDownloaded
    }

    suspend fun generateClonedSpeech(
        text: String,
        referenceAudio: FloatArray,
        referenceSampleRate: Int,
        speed: Float = 1.0f
    ): DecodedPcm = withContext(Dispatchers.IO) {
        ttsMutex.withLock {
            if (!areAllFilesPresent()) {
                throw IllegalStateException("PocketTTS neural model files are not installed.")
            }

            val engine = offlineTts ?: createOfflineTts().also { offlineTts = it }

            val genConfig = GenerationConfig(
                silenceScale = 0.2f,
                speed = speed.coerceIn(0.5f, 2.0f),
                referenceAudio = referenceAudio,
                referenceSampleRate = referenceSampleRate,
                numSteps = 5,
                extra = mapOf(
                    "max_reference_audio_len" to "10.0"
                )
            )

            val generated = engine.generateWithConfig(
                text = text,
                config = genConfig
            )

            if (generated.samples.isEmpty()) {
                throw IllegalStateException("Neural TTS returned empty audio.")
            }

            DecodedPcm(
                samples = generated.samples,
                sampleRate = generated.sampleRate.coerceAtLeast(8000)
            )
        }
    }

    private fun createOfflineTts(): OfflineTts {
        val pocketConfig = OfflineTtsPocketModelConfig(
            lmFlow = File(modelDir, "lm_flow.int8.onnx").absolutePath,
            lmMain = File(modelDir, "lm_main.int8.onnx").absolutePath,
            encoder = File(modelDir, "encoder.onnx").absolutePath,
            decoder = File(modelDir, "decoder.int8.onnx").absolutePath,
            textConditioner = File(modelDir, "text_conditioner.onnx").absolutePath,
            vocabJson = File(modelDir, "vocab.json").absolutePath,
            tokenScoresJson = File(modelDir, "token_scores.json").absolutePath,
            voiceEmbeddingCacheCapacity = 50
        )

        val modelConfig = OfflineTtsModelConfig(
            pocket = pocketConfig,
            numThreads = 2,
            debug = false,
            provider = "cpu"
        )

        val ttsConfig = OfflineTtsConfig(
            model = modelConfig,
            maxNumSentences = 1,
            silenceScale = 0.2f
        )

        return OfflineTts(assetManager = null, config = ttsConfig)
    }

    fun release() {
        try {
            offlineTts?.free()
        } catch (_: Exception) {
        }
        offlineTts = null
    }
}
