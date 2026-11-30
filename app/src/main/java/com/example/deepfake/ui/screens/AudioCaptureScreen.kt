package com.example.deepfake.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.deepfake.ui.components.AudioFileDetailsCard
import com.example.deepfake.ui.components.AudioHistoryList
import com.example.deepfake.ui.components.AudioImportCard
import com.example.deepfake.ui.components.AudioRecordingCard
import com.example.deepfake.ui.components.PermissionCard
import com.example.deepfake.ui.components.VoiceAnalysisCard
import com.example.deepfake.ui.components.VoiceSynthesisCard
import com.example.deepfake.ui.theme.DeepfakeTheme
import com.example.deepfake.ui.viewmodel.AudioViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioCaptureScreen(
    modifier: Modifier = Modifier,
    viewModel: AudioViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // Initial permission check
    LaunchedEffect(Unit) {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val hasStorage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            @Suppress("DEPRECATION")
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }

        viewModel.onPermissionStatusChanged(hasMic, hasStorage)
    }

    // Show Snackbars for error or info messages
    LaunchedEffect(uiState.errorMessage, uiState.infoMessage) {
        uiState.errorMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearErrorMessage()
        }
        uiState.infoMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearInfoMessage()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Voice Synthesis & Capture",
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 16.dp)
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Permission Card
            PermissionCard(
                hasMicPermission = uiState.hasMicPermission,
                hasStoragePermission = uiState.hasStoragePermission,
                onPermissionsUpdated = { mic, storage ->
                    viewModel.onPermissionStatusChanged(mic, storage)
                }
            )

            // Audio Recording Section
            AudioRecordingCard(
                recordingState = uiState.recordingState,
                preferredFormat = uiState.preferredRecordingFormat,
                hasPermission = uiState.hasMicPermission,
                onFormatSelected = { format ->
                    viewModel.setRecordingFormat(format)
                },
                onStartRecording = {
                    viewModel.startRecording(context)
                },
                onStopRecording = {
                    viewModel.stopRecording()
                }
            )

            // Audio File Import Section (.wav, .mp3)
            AudioImportCard(
                onFileSelected = { uri ->
                    viewModel.importAudioFile(uri)
                }
            )

            // Active Audio File Details & Player Card
            uiState.activeAudioFile?.let { activeFile ->
                AudioFileDetailsCard(
                    audioFile = activeFile,
                    playbackState = uiState.playbackState,
                    onPlay = { viewModel.playActiveFile() },
                    onPause = { viewModel.pausePlayback() },
                    onResume = { viewModel.resumePlayback() },
                    onStop = { viewModel.stopPlayback() },
                    onSeekTo = { pos -> viewModel.seekPlaybackTo(pos) }
                )
            }

            // Voice Feature Analysis Card
            VoiceAnalysisCard(
                activeAudioFile = uiState.activeAudioFile,
                isAnalyzing = uiState.isAnalyzingVoice,
                analysisResult = uiState.voiceAnalysisResult,
                voiceProfile = uiState.voiceProfile,
                onAnalyzeVoice = {
                    viewModel.analyzeVoiceProfile(context)
                }
            )

            // Text-to-Speech Voice Synthesis Card
            VoiceSynthesisCard(
                voiceProfile = uiState.voiceProfile,
                ttsText = uiState.ttsText,
                speechRate = uiState.ttsSpeechRate,
                pitchModifier = uiState.ttsPitchModifier,
                isSynthesizing = uiState.isSynthesizingVoice,
                synthesizedAudioFile = uiState.synthesizedAudioFile,
                synthesisResult = uiState.synthesisResult,
                pocketModelState = uiState.pocketModelState,
                onTextChange = { text -> viewModel.updateTtsText(text) },
                onSpeechRateChange = { rate -> viewModel.updateTtsSpeechRate(rate) },
                onPitchModifierChange = { modifier -> viewModel.updateTtsPitchModifier(modifier) },
                onSynthesize = { viewModel.synthesizeVoice(context) },
                onPlaySynthesizedAudio = {
                    uiState.synthesizedAudioFile?.let { file ->
                        viewModel.selectActiveFile(file)
                        viewModel.playActiveFile()
                    }
                },
                onDownloadNeuralModel = { viewModel.downloadNeuralCloningModel() },
                onDeleteNeuralModel = { viewModel.deleteNeuralCloningModel() }
            )

            // Library / History List
            AudioHistoryList(
                historyList = uiState.audioHistory,
                activeFile = uiState.activeAudioFile,
                onSelectFile = { file -> viewModel.selectActiveFile(file) },
                onDeleteFile = { file -> viewModel.deleteAudioFile(file) }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Preview(showBackground = true)
@Composable
fun AudioCaptureScreenPreview() {
    DeepfakeTheme {
        AudioCaptureScreen()
    }
}
