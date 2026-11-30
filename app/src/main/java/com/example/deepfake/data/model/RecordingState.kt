package com.example.deepfake.data.model

sealed interface RecordingState {
    data object Idle : RecordingState
    data class Recording(
        val durationMs: Long = 0L,
        val amplitude: Int = 0
    ) : RecordingState
    data class Paused(val durationMs: Long) : RecordingState
    data class Stopped(val audioFile: AudioFileModel) : RecordingState
    data class Error(val message: String) : RecordingState
}
