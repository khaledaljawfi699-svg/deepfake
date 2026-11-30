package com.example.deepfake

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.deepfake.ui.screens.AudioCaptureScreen
import com.example.deepfake.ui.theme.DeepfakeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DeepfakeTheme {
                AudioCaptureScreen()
            }
        }
    }
}
