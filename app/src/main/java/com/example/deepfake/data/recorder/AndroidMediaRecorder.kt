package com.example.deepfake.data.recorder

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import java.io.File

class AndroidMediaRecorder(private val context: Context) : AudioRecorder {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var isRecording = false

    companion object {
        private const val TAG = "AndroidMediaRecorder"
    }

    private fun createRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    override fun start(outputFile: File) {
        if (isRecording) return
        this.outputFile = outputFile

        try {
            createRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(128000)
                setOutputFile(outputFile.absolutePath)
                prepare()
                start()
                recorder = this
                isRecording = true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error starting MediaRecorder", e)
            isRecording = false
            release()
        }
    }

    override fun stop(): File? {
        if (!isRecording) return outputFile
        try {
            recorder?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping MediaRecorder", e)
        } finally {
            isRecording = false
            release()
        }
        return outputFile
    }

    override fun getMaxAmplitude(): Int {
        return try {
            if (isRecording) recorder?.maxAmplitude ?: 0 else 0
        } catch (e: Exception) {
            0
        }
    }

    override fun isRecording(): Boolean = isRecording

    override fun release() {
        isRecording = false
        try {
            recorder?.reset()
            recorder?.release()
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing MediaRecorder", e)
        }
        recorder = null
    }
}
