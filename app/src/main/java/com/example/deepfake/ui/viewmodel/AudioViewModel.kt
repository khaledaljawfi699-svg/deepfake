package com.example.deepfake.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.PlaybackState
import com.example.deepfake.data.model.RecordingState
import com.example.deepfake.data.model.SynthesisRequest
import com.example.deepfake.data.parser.AudioFileParser
import com.example.deepfake.data.parser.AudioParseException
import com.example.deepfake.data.player.AndroidAudioPlayer
import com.example.deepfake.data.player.AudioPlayer
import com.example.deepfake.data.recorder.AndroidMediaRecorder
import com.example.deepfake.data.recorder.AndroidWavAudioRecorder
import com.example.deepfake.data.recorder.AudioRecorder
import com.example.deepfake.domain.repository.VoiceRepository
import com.example.deepfake.domain.repository.VoiceRepositoryImpl
import com.example.deepfake.ui.state.AudioUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AudioViewModel(
    application: Application,
    private val voiceRepository: VoiceRepository
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        VoiceRepositoryImpl(context = application)
    )

    private val _uiState = MutableStateFlow(AudioUiState())
    val uiState: StateFlow<AudioUiState> = _uiState.asStateFlow()

    private val audioFileParser = AudioFileParser(application)
    private val audioPlayer: AudioPlayer = AndroidAudioPlayer(application)
    private val modelManager = (voiceRepository as? VoiceRepositoryImpl)?.modelManager

    private var currentRecorder: AudioRecorder? = null
    private var currentRecordingFile: File? = null
    private var recordingJob: Job? = null
    private var playbackJob: Job? = null
    private var recordingStartTime = 0L

    companion object {
        private const val TAG = "AudioViewModel"
    }

    init {
        modelManager?.let { manager ->
            viewModelScope.launch {
                manager.modelState.collect { modelState ->
                    _uiState.update { it.copy(pocketModelState = modelState) }
                }
            }
        }
    }

    fun onPermissionStatusChanged(hasMic: Boolean, hasStorage: Boolean) {
        _uiState.update {
            it.copy(
                hasMicPermission = hasMic,
                hasStoragePermission = hasStorage
            )
        }
    }

    fun setRecordingFormat(format: AudioFormatType) {
        if (_uiState.value.recordingState is RecordingState.Recording) return
        _uiState.update { it.copy(preferredRecordingFormat = format) }
    }

    fun startRecording(context: Context) {
        if (!_uiState.value.hasMicPermission) {
            _uiState.update {
                it.copy(errorMessage = "Microphone permission is required to record reference audio.")
            }
            return
        }

        stopPlayback()

        val format = _uiState.value.preferredRecordingFormat
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val extension = if (format == AudioFormatType.WAV) "wav" else "m4a"
        val fileName = "reference_audio_$timestamp.$extension"

        val outputDir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(outputDir, fileName)
        currentRecordingFile = file

        val recorder: AudioRecorder = if (format == AudioFormatType.WAV) {
            AndroidWavAudioRecorder()
        } else {
            AndroidMediaRecorder(context)
        }

        currentRecorder = recorder

        try {
            recorder.start(file)
            recordingStartTime = System.currentTimeMillis()

            _uiState.update {
                it.copy(
                    recordingState = RecordingState.Recording(durationMs = 0L, amplitude = 0),
                    errorMessage = null
                )
            }

            recordingJob?.cancel()
            recordingJob = viewModelScope.launch {
                while (isActive && recorder.isRecording()) {
                    val duration = System.currentTimeMillis() - recordingStartTime
                    val amp = recorder.getMaxAmplitude()
                    _uiState.update {
                        it.copy(
                            recordingState = RecordingState.Recording(
                                durationMs = duration,
                                amplitude = amp
                            )
                        )
                    }
                    delay(50)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording", e)
            _uiState.update {
                it.copy(
                    recordingState = RecordingState.Error(e.message ?: "Failed to start recording"),
                    errorMessage = "Recording error: ${e.message}"
                )
            }
            recorder.release()
            currentRecorder = null
        }
    }

    fun stopRecording() {
        val recorder = currentRecorder ?: return
        val recordingFile = currentRecordingFile

        recordingJob?.cancel()
        recordingJob = null

        try {
            val file = recorder.stop() ?: recordingFile
            currentRecorder = null
            currentRecordingFile = null

            if (file != null && file.exists() && file.length() > 0) {
                val uri = Uri.fromFile(file)
                val audioModel = audioFileParser.parseAudioUri(uri, isRecorded = true)

                _uiState.update { state ->
                    val updatedHistory = listOf(audioModel) + state.audioHistory
                    state.copy(
                        recordingState = RecordingState.Stopped(audioModel),
                        recordedAudioFile = audioModel,
                        activeAudioFile = audioModel,
                        audioHistory = updatedHistory,
                        infoMessage = "Captured reference audio: ${audioModel.fileName} (${audioModel.formattedDuration})"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        recordingState = RecordingState.Error("Recorded file was empty or missing"),
                        errorMessage = "Recorded file was empty or missing."
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping recording", e)
            _uiState.update {
                it.copy(
                    recordingState = RecordingState.Error(e.message ?: "Failed to save recording"),
                    errorMessage = "Failed to process recording: ${e.message}"
                )
            }
        } finally {
            recorder.release()
        }
    }

    fun importAudioFile(uri: Uri) {
        stopPlayback()
        viewModelScope.launch {
            try {
                val importedModel = withContext(Dispatchers.IO) {
                    audioFileParser.parseAudioUri(uri, isRecorded = false)
                }

                _uiState.update { state ->
                    val filteredHistory = state.audioHistory.filterNot { it.uri == uri }
                    val newHistory = listOf(importedModel) + filteredHistory

                    state.copy(
                        importedAudioFile = importedModel,
                        activeAudioFile = importedModel,
                        audioHistory = newHistory,
                        errorMessage = null,
                        infoMessage = "Imported '${importedModel.fileName}' (${importedModel.format.displayName})"
                    )
                }
            } catch (e: AudioParseException) {
                Log.e(TAG, "Invalid audio file imported", e)
                _uiState.update {
                    it.copy(errorMessage = e.message)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error importing audio file", e)
                _uiState.update {
                    it.copy(errorMessage = "Failed to import audio file: ${e.message ?: "Unknown error"}")
                }
            }
        }
    }

    fun selectActiveFile(file: AudioFileModel) {
        stopPlayback()
        _uiState.update { it.copy(activeAudioFile = file) }
    }

    fun downloadNeuralCloningModel() {
        val manager = modelManager ?: return
        viewModelScope.launch {
            val result = manager.downloadAndInstallModel()
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(infoMessage = "Neural Voice Cloning model (PocketTTS) is ready for offline use!")
                }
            } else {
                _uiState.update {
                    it.copy(errorMessage = "Model download failed: ${result.exceptionOrNull()?.message ?: "Network error"}")
                }
            }
        }
    }

    fun deleteNeuralCloningModel() {
        val manager = modelManager ?: return
        viewModelScope.launch {
            manager.deleteModel()
            _uiState.update {
                it.copy(infoMessage = "Neural cloning model deleted.")
            }
        }
    }

    /**
     * Executes voice feature extraction asynchronously using Kotlin Coroutines on Dispatchers.Default / IO.
     */
    fun analyzeVoiceProfile(context: Context, audioFile: AudioFileModel? = null) {
        val targetFile = audioFile ?: _uiState.value.activeAudioFile
        if (targetFile == null) {
            _uiState.update {
                it.copy(errorMessage = "No active audio file available to analyze voice profile.")
            }
            return
        }

        _uiState.update {
            it.copy(
                isAnalyzingVoice = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                val result = voiceRepository.analyzeVoice(context, targetFile)
                _uiState.update { state ->
                    state.copy(
                        isAnalyzingVoice = false,
                        voiceProfile = result.profile,
                        voiceAnalysisResult = result,
                        infoMessage = "Voice profile extracted successfully (F0: ${result.profile.formattedPitch})."
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Voice analysis failed", e)
                _uiState.update {
                    it.copy(
                        isAnalyzingVoice = false,
                        errorMessage = "Voice analysis failed: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun updateTtsText(text: String) {
        _uiState.update { it.copy(ttsText = text) }
    }

    fun updateTtsSpeechRate(rate: Float) {
        _uiState.update { it.copy(ttsSpeechRate = rate) }
    }

    fun updateTtsPitchModifier(modifier: Float) {
        _uiState.update { it.copy(ttsPitchModifier = modifier) }
    }

    /**
     * Executes voice cloning synthesis asynchronously using Kotlin Coroutines to generate output audio (.wav file).
     */
    fun synthesizeVoice(context: Context) {
        val profile = _uiState.value.voiceProfile
        if (profile == null) {
            _uiState.update {
                it.copy(errorMessage = "Please analyze a reference audio file to extract a voice profile first.")
            }
            return
        }

        val text = _uiState.value.ttsText
        if (text.isBlank()) {
            _uiState.update {
                it.copy(errorMessage = "Please enter text to synthesize cloned voice audio.")
            }
            return
        }

        _uiState.update {
            it.copy(
                isSynthesizingVoice = true,
                errorMessage = null
            )
        }

        stopPlayback()

        viewModelScope.launch {
            try {
                val outputDir = context.getExternalFilesDir(null) ?: context.filesDir
                val request = SynthesisRequest(
                    text = text,
                    voiceProfile = profile,
                    speechRate = _uiState.value.ttsSpeechRate,
                    pitchModifier = _uiState.value.ttsPitchModifier
                )

                val result = voiceRepository.synthesizeVoice(outputDir, request)

                _uiState.update { state ->
                    val filteredHistory = state.audioHistory.filterNot { it.uri == result.audioFileModel.uri }
                    val newHistory = listOf(result.audioFileModel) + filteredHistory

                    state.copy(
                        isSynthesizingVoice = false,
                        synthesizedAudioFile = result.audioFileModel,
                        synthesisResult = result,
                        activeAudioFile = result.audioFileModel,
                        audioHistory = newHistory,
                        infoMessage = "Synthesized cloned voice (${result.engineUsed}): '${result.audioFileModel.fileName}'"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Voice synthesis failed", e)
                _uiState.update {
                    it.copy(
                        isSynthesizingVoice = false,
                        errorMessage = "Voice synthesis failed: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun playActiveFile() {
        val activeFile = _uiState.value.activeAudioFile
        val activeUri = activeFile?.uri
        if (activeFile == null || activeUri == null) {
            _uiState.update { it.copy(errorMessage = "No active audio file selected to play.") }
            return
        }

        stopPlayback()

        try {
            audioPlayer.play(activeUri) {
                onPlaybackCompleted()
            }

            _uiState.update {
                it.copy(
                    playbackState = PlaybackState.Playing(
                        currentPositionMs = 0L,
                        totalDurationMs = activeFile.durationMs
                    )
                )
            }

            playbackJob?.cancel()
            playbackJob = viewModelScope.launch {
                while (isActive && audioPlayer.isPlaying()) {
                    val pos = audioPlayer.getCurrentPosition()
                    val dur = audioPlayer.getDuration().let { if (it > 0) it else activeFile.durationMs }
                    _uiState.update {
                        it.copy(playbackState = PlaybackState.Playing(pos, dur))
                    }
                    delay(100)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Playback failed", e)
            _uiState.update {
                it.copy(
                    playbackState = PlaybackState.Error(e.message ?: "Playback failed"),
                    errorMessage = "Failed to play audio: ${e.message}"
                )
            }
        }
    }

    fun pausePlayback() {
        if (_uiState.value.playbackState is PlaybackState.Playing) {
            audioPlayer.pause()
            val pos = audioPlayer.getCurrentPosition()
            val dur = audioPlayer.getDuration()
            playbackJob?.cancel()
            _uiState.update {
                it.copy(playbackState = PlaybackState.Paused(pos, dur))
            }
        }
    }

    fun resumePlayback() {
        if (_uiState.value.playbackState is PlaybackState.Paused) {
            audioPlayer.resume()
            val activeFile = _uiState.value.activeAudioFile
            playbackJob?.cancel()
            playbackJob = viewModelScope.launch {
                while (isActive && audioPlayer.isPlaying()) {
                    val pos = audioPlayer.getCurrentPosition()
                    val dur = audioPlayer.getDuration().let { if (it > 0) it else (activeFile?.durationMs ?: 0L) }
                    _uiState.update {
                        it.copy(playbackState = PlaybackState.Playing(pos, dur))
                    }
                    delay(100)
                }
            }
        }
    }

    fun seekPlaybackTo(positionMs: Long) {
        audioPlayer.seekTo(positionMs)
        val currentState = _uiState.value.playbackState
        if (currentState is PlaybackState.Playing) {
            _uiState.update {
                it.copy(playbackState = PlaybackState.Playing(positionMs, currentState.totalDurationMs))
            }
        } else if (currentState is PlaybackState.Paused) {
            _uiState.update {
                it.copy(playbackState = PlaybackState.Paused(positionMs, currentState.totalDurationMs))
            }
        }
    }

    fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        audioPlayer.stop()
        _uiState.update {
            it.copy(playbackState = PlaybackState.Idle)
        }
    }

    private fun onPlaybackCompleted() {
        playbackJob?.cancel()
        playbackJob = null
        _uiState.update {
            it.copy(playbackState = PlaybackState.Idle)
        }
    }

    fun deleteAudioFile(file: AudioFileModel) {
        if (_uiState.value.activeAudioFile == file) {
            stopPlayback()
        }
        _uiState.update { state ->
            val newHistory = state.audioHistory.filterNot { it.uri == file.uri }
            val newActive = if (state.activeAudioFile == file) newHistory.firstOrNull() else state.activeAudioFile
            state.copy(
                audioHistory = newHistory,
                activeAudioFile = newActive,
                importedAudioFile = if (state.importedAudioFile == file) null else state.importedAudioFile,
                recordedAudioFile = if (state.recordedAudioFile == file) null else state.recordedAudioFile
            )
        }
    }

    fun clearErrorMessage() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearInfoMessage() {
        _uiState.update { it.copy(infoMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        recordingJob?.cancel()
        playbackJob?.cancel()
        currentRecorder?.release()
        audioPlayer.release()
        modelManager?.release()
    }
}
