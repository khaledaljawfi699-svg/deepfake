package com.example.deepfake.data.model

enum class AudioFormatType(
    val extension: String,
    val displayName: String,
    val mimeType: String
) {
    WAV("wav", "WAV (PCM Audio)", "audio/wav"),
    MP3("mp3", "MP3 (MPEG Audio)", "audio/mpeg"),
    AAC("m4a", "AAC / M4A", "audio/mp4"),
    OGG("ogg", "OGG / Opus Audio", "audio/ogg"),
    FLAC("flac", "FLAC Lossless", "audio/flac"),
    UNKNOWN("", "Audio File", "audio/*");

    companion object {
        fun fromFileNameOrMime(fileName: String?, mimeType: String?): AudioFormatType {
            val ext = fileName?.substringAfterLast('.', "")?.lowercase() ?: ""
            val mime = mimeType?.lowercase() ?: ""
            return when {
                ext == "wav" || mime.contains("wav") || mime.contains("x-wav") -> WAV
                ext == "mp3" || mime.contains("mp3") || mime.contains("mpeg") -> MP3
                ext == "m4a" || ext == "aac" || ext == "3gp" || mime.contains("aac") || mime.contains("mp4") || mime.contains("3gpp") -> AAC
                ext == "ogg" || ext == "opus" || mime.contains("ogg") || mime.contains("opus") -> OGG
                ext == "flac" || mime.contains("flac") -> FLAC
                else -> UNKNOWN
            }
        }
    }
}
