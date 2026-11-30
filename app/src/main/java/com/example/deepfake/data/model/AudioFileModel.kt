package com.example.deepfake.data.model

import android.net.Uri
import java.util.Locale

data class AudioFileModel(
    val uri: Uri?,
    val fileName: String,
    val format: AudioFormatType,
    val sizeBytes: Long,
    val durationMs: Long,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val bitrate: Int? = null,
    val isRecorded: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedDuration: String
        get() {
            if (durationMs <= 0) return "00:00"
            val totalSeconds = durationMs / 1000
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            val millis = (durationMs % 1000) / 100
            return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, millis)
        }

    val formattedSize: String
        get() {
            if (sizeBytes <= 0) return "0 KB"
            val kb = sizeBytes / 1024.0
            val mb = kb / 1024.0
            return if (mb >= 1.0) {
                String.format(Locale.US, "%.2f MB", mb)
            } else {
                String.format(Locale.US, "%.1f KB", kb)
            }
        }

    val formattedSampleRate: String
        get() = sampleRate?.let { "${it / 1000.0} kHz" } ?: "N/A"

    val formattedChannels: String
        get() = when (channels) {
            1 -> "Mono"
            2 -> "Stereo"
            in 3..8 -> "$channels Channels"
            else -> "N/A"
        }
}
