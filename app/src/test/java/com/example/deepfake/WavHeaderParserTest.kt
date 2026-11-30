package com.example.deepfake

import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.AudioFormatType
import com.example.deepfake.data.parser.AudioFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WavHeaderParserTest {

    @Test
    fun parseWavHeaderFromStream_validWavHeader_returnsCorrectMetadata() {
        val sampleRate = 44100
        val channels = 1
        val bitsPerSample = 16
        val bytesPerSample = bitsPerSample / 8
        val durationMs = 2000L
        val dataSize = (sampleRate * channels * bytesPerSample * (durationMs / 1000L)).toInt()

        val wavBytes = createSyntheticWavHeader(sampleRate, channels, bitsPerSample, dataSize)
        val inputStream = ByteArrayInputStream(wavBytes)

        val wavInfo = AudioFileParser.parseWavHeaderFromStream(inputStream)

        assertNotNull(wavInfo)
        assertEquals(sampleRate, wavInfo?.sampleRate)
        assertEquals(channels, wavInfo?.channels)
        assertEquals(bitsPerSample, wavInfo?.bitsPerSample)
        assertEquals(durationMs, wavInfo?.durationMs)
    }

    @Test
    fun parseWavHeaderFromStream_invalidHeader_returnsNull() {
        val invalidBytes = "NOT_A_WAV_HEADER_CONTAINING_RANDOM_DATA_FOR_TESTING".toByteArray()
        val inputStream = ByteArrayInputStream(invalidBytes)

        val wavInfo = AudioFileParser.parseWavHeaderFromStream(inputStream)

        assertNull(wavInfo)
    }

    @Test
    fun audioFormatType_fromFileNameOrMime_detectsCorrectTypes() {
        assertEquals(AudioFormatType.WAV, AudioFormatType.fromFileNameOrMime("sample.wav", null))
        assertEquals(AudioFormatType.WAV, AudioFormatType.fromFileNameOrMime("recording", "audio/wav"))
        assertEquals(AudioFormatType.WAV, AudioFormatType.fromFileNameOrMime("recording", "audio/x-wav"))

        assertEquals(AudioFormatType.MP3, AudioFormatType.fromFileNameOrMime("song.mp3", null))
        assertEquals(AudioFormatType.MP3, AudioFormatType.fromFileNameOrMime("track", "audio/mpeg"))
        assertEquals(AudioFormatType.MP3, AudioFormatType.fromFileNameOrMime("track", "audio/mp3"))

        assertEquals(AudioFormatType.AAC, AudioFormatType.fromFileNameOrMime("voice.m4a", null))
        assertEquals(AudioFormatType.AAC, AudioFormatType.fromFileNameOrMime("voice.aac", null))

        assertEquals(AudioFormatType.UNKNOWN, AudioFormatType.fromFileNameOrMime("file.xyz", "application/octet-stream"))
    }

    @Test
    fun audioFileModel_formattedDurationAndSize_returnsCorrectString() {
        val model = AudioFileModel(
            uri = null,
            fileName = "test_audio.wav",
            format = AudioFormatType.WAV,
            sizeBytes = 1572864L, // ~1.5 MB
            durationMs = 65400L, // 1 min 5 sec 400ms
            sampleRate = 44100,
            channels = 2,
            bitrate = 1411000,
            isRecorded = true
        )

        assertEquals("01:05.4", model.formattedDuration)
        assertEquals("1.50 MB", model.formattedSize)
        assertEquals("44.1 kHz", model.formattedSampleRate)
        assertEquals("Stereo", model.formattedChannels)
    }

    private fun createSyntheticWavHeader(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        dataSize: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val totalDataLen = dataSize + 36
        val byteRate = sampleRate * channels * (bitsPerSample / 8)

        out.write("RIFF".toByteArray())
        out.write(intToLittleEndian(totalDataLen))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(intToLittleEndian(16)) // SubChunk1Size
        out.write(shortToLittleEndian(1.toShort())) // AudioFormat = 1 (PCM)
        out.write(shortToLittleEndian(channels.toShort()))
        out.write(intToLittleEndian(sampleRate))
        out.write(intToLittleEndian(byteRate))
        out.write(shortToLittleEndian((channels * bitsPerSample / 8).toShort()))
        out.write(shortToLittleEndian(bitsPerSample.toShort()))
        out.write("data".toByteArray())
        out.write(intToLittleEndian(dataSize))
        return out.toByteArray()
    }

    private fun intToLittleEndian(value: Int): ByteArray {
        return byteArrayOf(
            (value and 0xFF).toByte(),
            ((value shr 8) and 0xFF).toByte(),
            ((value shr 16) and 0xFF).toByte(),
            ((value shr 24) and 0xFF).toByte()
        )
    }

    private fun shortToLittleEndian(value: Short): ByteArray {
        return byteArrayOf(
            (value.toInt() and 0xFF).toByte(),
            ((value.toInt() shr 8) and 0xFF).toByte()
        )
    }
}
