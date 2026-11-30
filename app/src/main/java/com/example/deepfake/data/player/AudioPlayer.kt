package com.example.deepfake.data.player

import android.net.Uri

interface AudioPlayer {
    fun play(uri: Uri, onCompletion: () -> Unit = {})
    fun pause()
    fun resume()
    fun stop()
    fun seekTo(positionMs: Long)
    fun getCurrentPosition(): Long
    fun getDuration(): Long
    fun isPlaying(): Boolean
    fun release()
}
