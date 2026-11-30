package com.example.deepfake.ui.state

import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.model.PlaybackState
import com.example.deepfake.data.model.RecordingState
import com.example.deepfake.data.model.SynthesisResult
import com.example.deepfake.data.model.VoiceAnalysisResult
import com.example.deepfake.data.model.VoiceProfile
import com.example.deepfake.domain.engine.PocketModelState

data class AudioUiState(
    val recordingState: RecordingState = RecordingState.Idle,
    val importedAudioFile: AudioFileModel? = null,
    val recordedAudioFile: AudioFileModel? = null,
    val activeAudioFile: AudioFileModel? = null,
    val audioHistory: List<AudioFileModel> = emptyList(),
    val playbackState: PlaybackState = PlaybackState.Idle,
    val hasMicPermission: Boolean = false,
    val hasStoragePermission: Boolean = false,
    val preferredRecordingFormat: AudioFormatType = AudioFormatType.WAV,
    val voiceProfile: VoiceProfile? = null,
    val isAnalyzingVoice: Boolean = false,
    val voiceAnalysisResult: VoiceAnalysisResult? = null,
    val ttsText: String = "Hello, this is a cloned voice generated from your reference audio.",
    val ttsSpeechRate: Float = 1.0f,
    val ttsPitchModifier: Float = 1.0f,
    val isSynthesizingVoice: Boolean = false,
    val synthesizedAudioFile: AudioFileModel? = null,
    val synthesisResult: SynthesisResult? = null,
    val pocketModelState: PocketModelState = PocketModelState.NotDownloaded,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)
