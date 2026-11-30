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
                val header = ByteArray(12)
                if (stream.read(header, 0, 12) < 12) return null

                val riff = String(header, 0, 4)
                val wave = String(header, 8, 4)
                if (riff != "RIFF" || wave != "WAVE") return null

                var numChannels = 0
                var sampleRate = 0
                var bitsPerSample = 0
                var dataSize = -1L

                val chunkHeader = ByteArray(8)
                while (stream.read(chunkHeader, 0, 8) == 8) {
                    val chunkId = String(chunkHeader, 0, 4)
                    val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

                    when (chunkId) {
                        "fmt " -> {
                            val readSize = chunkSize.toInt().coerceAtMost(64)
                            if (readSize < 16) return null
                            val fmtData = ByteArray(readSize)
                            if (stream.read(fmtData, 0, readSize) < 16) return null
                            val bb = ByteBuffer.wrap(fmtData).order(ByteOrder.LITTLE_ENDIAN)
                            numChannels = bb.getShort(2).toInt()
                            sampleRate = bb.getInt(4)
                            bitsPerSample = bb.getShort(14).toInt()
                            val remaining = chunkSize - readSize
                            if (remaining > 0) skipFully(stream, remaining)
                        }
                        "data" -> {
                            dataSize = chunkSize
                            break
                        }
                        else -> {
                            val paddedSize = if (chunkSize % 2L == 1L) chunkSize + 1L else chunkSize
                            skipFully(stream, paddedSize)
                        }
                    }
                }

                if (sampleRate <= 0 || numChannels <= 0 || bitsPerSample <= 0) return null

                val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
                val durationMs = if (dataSize > 0) {
                    (dataSize * 1000L) / (sampleRate.toLong() * numChannels * bytesPerSample)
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

        private fun skipFully(stream: InputStream, bytesToSkip: Long) {
            var remaining = bytesToSkip
            while (remaining > 0) {
                val skipped = stream.skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                } else {
                    if (stream.read() == -1) break
                    remaining--
                }
            }
        }
    }

    fun parseAudioUri(uri: Uri, isRecorded: Boolean = false): AudioFileModel {
        val resolver = context.contentResolver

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
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) fileSize = afd.length
                }
            } catch (_: Exception) {
            }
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

        var durationMs = 0L
        var bitrate: Int? = null
        var mimeType: String? = try {
            resolver.getType(uri)
        } catch (_: Exception) {
            null
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
            mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: mimeType
        } catch (e: Exception) {
            Log.w(TAG, "MediaMetadataRetriever failed for $uri", e)
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        var sampleRate: Int? = null
        var channels: Int? = null
        var hasAudioTrack = false

        try {
            val extractor = MediaExtractor()
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME)
                if (trackMime?.startsWith("audio/") == true) {
                    hasAudioTrack = true
                    if (mimeType == null) mimeType = trackMime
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

        var format = AudioFormatType.fromFileNameOrMime(fileName, mimeType)

        if (format == AudioFormatType.WAV || fileName.endsWith(".wav", ignoreCase = true)) {
            format = AudioFormatType.WAV
            val wavInfo = parseWavHeaderFromUri(uri)
            if (wavInfo != null) {
                hasAudioTrack = true
                if (durationMs <= 0) durationMs = wavInfo.durationMs
                if (sampleRate == null || sampleRate == 0) sampleRate = wavInfo.sampleRate
                if (channels == null || channels == 0) channels = wavInfo.channels
            }
        }

        if (!isRecorded) {
            val isSupported = format != AudioFormatType.UNKNOWN ||
                hasAudioTrack ||
                mimeType?.startsWith("audio/") == true

            if (!isSupported) {
                throw AudioParseException("Unsupported file format: '$fileName'. Please select an audio file (.wav, .mp3, .m4a, .aac, .ogg, .flac).")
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
