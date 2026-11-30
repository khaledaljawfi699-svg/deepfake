package com.example.deepfake.data.recorder

import java.io.File

interface AudioRecorder {
    fun start(outputFile: File)
    fun stop(): File?
    fun getMaxAmplitude(): Int
    fun isRecording(): Boolean
    fun release()
}
