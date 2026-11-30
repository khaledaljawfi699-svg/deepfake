package com.example.deepfake.data.recorder

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.abs

class AndroidWavAudioRecorder : AudioRecorder {
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    @Volatile private var isRecording = false
    @Volatile private var currentMaxAmplitude = 0
    private var outputFile: File? = null

    companion object {
        private const val TAG = "AndroidWavAudioRecorder"
        const val SAMPLE_RATE = 44100
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val BITS_PER_SAMPLE: Short = 16
        private const val NUM_CHANNELS: Short = 1
    }

    @SuppressLint("MissingPermission")
    override fun start(outputFile: File) {
        if (isRecording) return
        this.outputFile = outputFile

        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT
        )
        val bufferSize = (minBufferSize * 2).coerceAtLeast(4096)

        try {
            var recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    CHANNEL_CONFIG,
                    AUDIO_FORMAT,
                    bufferSize
                )
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord state failed to initialize")
                recorder.release()
                return
            }

            audioRecord = recorder
            audioRecord?.startRecording()
            isRecording = true

            recordingThread = thread(start = true, name = "WavRecorderThread") {
                writeAudioDataToWavFile(outputFile, bufferSize)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error starting AudioRecord", e)
            isRecording = false
            release()
        }
    }

    private fun writeAudioDataToWavFile(file: File, bufferSize: Int) {
        val data = ByteArray(bufferSize)

        try {
            FileOutputStream(file).use { out ->
                // Write 44 dummy bytes for WAV header placeholder
                out.write(ByteArray(44))

                var totalAudioLen: Long = 0

                while (isRecording && !Thread.currentThread().isInterrupted) {
                    val read = audioRecord?.read(data, 0, bufferSize) ?: 0
                    if (read > 0) {
                        out.write(data, 0, read)
                        totalAudioLen += read

                        // Calculate max peak amplitude from 16-bit PCM samples
                        var maxAmp = 0
                        val shortsRead = read / 2
                        for (i in 0 until shortsRead) {
                            val sample = (data[i * 2].toInt() and 0xFF) or (data[i * 2 + 1].toInt() shl 8)
                            val absSample = abs(sample.toShort().toInt())
                            if (absSample > maxAmp) {
                                maxAmp = absSample
                            }
                        }
                        currentMaxAmplitude = maxAmp
                    }
                }

                // Write actual RIFF WAV header after recording stops
                writeWavHeader(file, totalAudioLen)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error writing WAV data to file", e)
        }
    }

    private fun writeWavHeader(file: File, totalAudioLen: Long) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = (SAMPLE_RATE * NUM_CHANNELS * BITS_PER_SAMPLE / 8).toLong()

        try {
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(0)
                raf.writeBytes("RIFF")
                raf.writeInt(Integer.reverseBytes(totalDataLen.toInt()))
                raf.writeBytes("WAVE")
                raf.writeBytes("fmt ")
                raf.writeInt(Integer.reverseBytes(16)) // SubChunk1Size (16 for PCM)
                raf.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt()) // AudioFormat (1 for PCM)
                raf.writeShort(java.lang.Short.reverseBytes(NUM_CHANNELS).toInt()) // NumChannels
                raf.writeInt(Integer.reverseBytes(SAMPLE_RATE)) // SampleRate
                raf.writeInt(Integer.reverseBytes(byteRate.toInt())) // ByteRate
                raf.writeShort(java.lang.Short.reverseBytes((NUM_CHANNELS * BITS_PER_SAMPLE / 8).toShort()).toInt()) // BlockAlign
                raf.writeShort(java.lang.Short.reverseBytes(BITS_PER_SAMPLE).toInt()) // BitsPerSample
                raf.writeBytes("data")
                raf.writeInt(Integer.reverseBytes(totalAudioLen.toInt())) // SubChunk2Size
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error writing WAV header", e)
        }
    }

    override fun stop(): File? {
        if (!isRecording) return outputFile
        isRecording = false
        try {
            audioRecord?.stop()
            recordingThread?.join(1000)
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping AudioRecord", e)
        } finally {
            release()
        }
        return outputFile
    }

    override fun getMaxAmplitude(): Int = currentMaxAmplitude

    override fun isRecording(): Boolean = isRecording

    override fun release() {
        isRecording = false
        currentMaxAmplitude = 0
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing AudioRecord", e)
        }
        audioRecord = null
        recordingThread = null
    }
}
