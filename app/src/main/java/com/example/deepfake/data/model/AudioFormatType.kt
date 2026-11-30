package com.example.deepfake.data.model

enum class AudioFormatType(
    val extension: String,
    val displayName: String,
    val mimeType: String
) {
    WAV("wav", "WAV (PCM Audio)", "audio/wav"),
    MP3("mp3", "MP3 (MPEG Audio)", "audio/mpeg"),
    AAC("m4a", "AAC / M4A", "audio/mp4"),
    UNKNOWN("", "Unknown Audio", "audio/*");

    companion object {
        fun fromFileNameOrMime(fileName: String?, mimeType: String?): AudioFormatType {
            val ext = fileName?.substringAfterLast('.', "")?.lowercase() ?: ""
            val mime = mimeType?.lowercase() ?: ""
            return when {
                ext == "wav" || mime.contains("wav") || mime.contains("x-wav") -> WAV
                ext == "mp3" || mime.contains("mp3") || mime.contains("mpeg") -> MP3
                ext == "m4a" || ext == "aac" || mime.contains("aac") || mime.contains("mp4") -> AAC
                else -> UNKNOWN
            }
        }
    }
}
