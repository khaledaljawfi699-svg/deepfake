package com.example.deepfake.data.parser

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class WavHeaderInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val durationMs: Long
)

class AudioFileParser(private val context: Context) {

    companion object {
        private const val TAG = "AudioFileParser"

        fun parseWavHeaderFromStream(stream: InputStream): WavHeaderInfo? {
            return try {
                val header = ByteArray(44)
                val bytesRead = stream.read(header, 0, 44)
                if (bytesRead < 44) return null

                val riff = String(header, 0, 4)
                val wave = String(header, 8, 4)
                if (riff != "RIFF" || wave != "WAVE") return null

                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)

                val numChannels = bb.getShort(22).toInt()
                val sampleRate = bb.getInt(24)
                val bitsPerSample = bb.getShort(34).toInt()

                val subChunk2Size = bb.getInt(40).toLong() and 0xFFFFFFFFL
                val bytesPerSample = bitsPerSample / 8
                val durationMs = if (sampleRate > 0 && numChannels > 0 && bytesPerSample > 0) {
                    (subChunk2Size * 1000L) / (sampleRate * numChannels * bytesPerSample)
                } else {
                    0L
                }

                WavHeaderInfo(
                    sampleRate = sampleRate,
                    channels = numChannels,
                    bitsPerSample = bitsPerSample,
                    durationMs = durationMs
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing WAV header stream", e)
                null
            }
        }
    }

    fun parseAudioUri(uri: Uri, isRecorded: Boolean = false): AudioFileModel {
        val resolver = context.contentResolver

        // 1. Get metadata from ContentResolver
        var fileName: String? = null
        var fileSize = 0L

        try {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        fileName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex != -1) {
                        fileSize = cursor.getLong(sizeIndex)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query ContentResolver for URI metadata: $uri", e)
        }

        if (fileName == null) {
            fileName = uri.lastPathSegment ?: "audio_file"
        }

        if (fileSize == 0L) {
            try {
                resolver.openInputStream(uri)?.use { stream ->
                    fileSize = stream.available().toLong()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to get available bytes for file size", e)
            }
        }

        // 2. Extract metadata using MediaMetadataRetriever
        var durationMs = 0L
        var bitrate: Int? = null
        var mimeType: String? = null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
            mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        } catch (e: Exception) {
            Log.w(TAG, "MediaMetadataRetriever failed for $uri", e)
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        // 3. Extract sample rate and channels using MediaExtractor
        var sampleRate: Int? = null
        var channels: Int? = null

        try {
            val extractor = MediaExtractor()
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME)
                if (trackMime?.startsWith("audio/") == true) {
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    if (durationMs <= 0 && format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    break
                }
            }
            extractor.release()
        } catch (e: Exception) {
            Log.w(TAG, "MediaExtractor failed for $uri", e)
        }

        // Determine format
        var format = AudioFormatType.fromFileNameOrMime(fileName, mimeType)

        // 4. Fallback: Parse WAV header manually if it's a WAV file or if metadata is incomplete
        if (format == AudioFormatType.WAV || fileName.endsWith(".wav", ignoreCase = true)) {
            format = AudioFormatType.WAV
            val wavInfo = parseWavHeaderFromUri(uri)
            if (wavInfo != null) {
                if (durationMs <= 0) durationMs = wavInfo.durationMs
                if (sampleRate == null || sampleRate == 0) sampleRate = wavInfo.sampleRate
                if (channels == null || channels == 0) channels = wavInfo.channels
            }
        }

        // Validation for import
        if (!isRecorded) {
            val isSupported = format == AudioFormatType.WAV ||
                    format == AudioFormatType.MP3 ||
                    fileName.endsWith(".wav", ignoreCase = true) ||
                    fileName.endsWith(".mp3", ignoreCase = true)

            if (!isSupported) {
                throw AudioParseException("Unsupported file format: '$fileName'. Please select a .wav or .mp3 audio file.")
            }
        }

        return AudioFileModel(
            uri = uri,
            fileName = fileName,
            format = format,
            sizeBytes = fileSize,
            durationMs = durationMs,
            sampleRate = sampleRate,
            channels = channels,
            bitrate = bitrate,
            isRecorded = isRecorded
        )
    }

    private fun parseWavHeaderFromUri(uri: Uri): WavHeaderInfo? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                parseWavHeaderFromStream(stream)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing WAV header from stream", e)
            null
        }
    }
}
