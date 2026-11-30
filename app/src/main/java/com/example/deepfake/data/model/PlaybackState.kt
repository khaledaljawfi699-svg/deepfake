package com.example.deepfake.data.model

sealed interface PlaybackState {
    data object Idle : PlaybackState
    data class Playing(val currentPositionMs: Long, val totalDurationMs: Long) : PlaybackState
    data class Paused(val currentPositionMs: Long, val totalDurationMs: Long) : PlaybackState
    data class Error(val message: String) : PlaybackState
}
