package com.example.deepfake.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.deepfake.data.model.AudioFileModel
import com.example.deepfake.data.model.SynthesisResult
import com.example.deepfake.data.model.VoiceProfile
import com.example.deepfake.domain.engine.PocketModelState
import java.util.Locale

@Composable
fun VoiceSynthesisCard(
    voiceProfile: VoiceProfile?,
    ttsText: String,
    speechRate: Float,
    pitchModifier: Float,
    isSynthesizing: Boolean,
    synthesizedAudioFile: AudioFileModel?,
    synthesisResult: SynthesisResult?,
    pocketModelState: PocketModelState,
    onTextChange: (String) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
    onPitchModifierChange: (Float) -> Unit,
    onSynthesize: () -> Unit,
    onPlaySynthesizedAudio: () -> Unit,
    onDownloadNeuralModel: () -> Unit,
    onDeleteNeuralModel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.RecordVoiceOver,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Voice Cloning & Synthesis Engine",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Neural Zero-Shot (PocketTTS) + Human TTS Voice Conversion",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }

            // Neural Voice Cloning Model Status Card
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (pocketModelState) {
                        is PocketModelState.Ready -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Verified,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column {
                                        Text(
                                            text = "Neural Voice Cloning Active (PocketTTS)",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "English uses ONNX zero-shot cloning; Arabic uses TTS + DSP cloning.",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(onClick = onDeleteNeuralModel, enabled = !isSynthesizing) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete Neural Model"
                                    )
                                }
                            }
                        }
                        is PocketModelState.Downloading -> {
                            Text(
                                text = "Downloading Neural Cloning Model: ${pocketModelState.progressPercent}% (${String.format(Locale.US, "%.1f", pocketModelState.downloadedMb)} / ${String.format(Locale.US, "%.1f", pocketModelState.totalMb)} MB)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            LinearProgressIndicator(
                                progress = { (pocketModelState.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        is PocketModelState.Extracting -> {
                            Text(
                                text = "Extracting ONNX neural model weights...",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        is PocketModelState.Error -> {
                            Text(
                                text = "Model download error: ${pocketModelState.message}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(
                                onClick = onDownloadNeuralModel,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry Neural Model Download (~98.5 MB)")
                            }
                        }
                        is PocketModelState.NotDownloaded -> {
                            Text(
                                text = "Instant Mode Active: Human TTS + Pitch & Spectral Voice Cloning (Arabic & English). For full ONNX neural zero-shot cloning (English), download PocketTTS (~98.5 MB):",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onDownloadNeuralModel,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Neural Voice Cloning Model (~98.5 MB)")
                            }
                        }
                    }
                }
            }

            // Voice Profile Status
            if (voiceProfile != null) {
                Text(
                    text = "Profile Active (${voiceProfile.referenceFileName ?: "Reference"}): F0 = ${voiceProfile.formattedPitch} | Centroid = ${voiceProfile.timbreFeatures.formattedCentroid}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Text(
                    text = "No Voice Profile active. Please analyze an audio file above before synthesizing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Text Input Field
            OutlinedTextField(
                value = ttsText,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Input Text to Synthesize (Arabic or English)") },
                placeholder = { Text("Enter text to speak in the cloned voice...") },
                enabled = !isSynthesizing,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp)
            )

            // Speech Rate & Pitch Controls
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Speech Rate: ${String.format(Locale.US, "%.2fx", speechRate)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Slider(
                    value = speechRate,
                    onValueChange = onSpeechRateChange,
                    valueRange = 0.5f..2.0f,
                    enabled = !isSynthesizing
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Pitch Modifier: ${String.format(Locale.US, "%.2fx", pitchModifier)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Slider(
                    value = pitchModifier,
                    onValueChange = onPitchModifierChange,
                    valueRange = 0.5f..1.5f,
                    enabled = !isSynthesizing
                )
            }

            // Synthesize Action Button
            Button(
                onClick = onSynthesize,
                enabled = voiceProfile != null && ttsText.isNotBlank() && !isSynthesizing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isSynthesizing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Cloning & Synthesizing Voice...")
                } else {
                    Icon(
                        imageVector = Icons.Default.AudioFile,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Synthesize Cloned Voice Output")
                }
            }

            // Synthesized Output Audio File Card
            synthesizedAudioFile?.let { audioFile ->
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AudioFile,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Cloned Voice Audio Ready",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Text(
                            text = "File: ${audioFile.fileName}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        Text(
                            text = "Duration: ${audioFile.formattedDuration} | Size: ${audioFile.formattedSize} | Rate: ${audioFile.formattedSampleRate}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )

                        synthesisResult?.let { res ->
                            Text(
                                text = "Engine: ${res.engineUsed} (${res.synthesisDurationMs} ms)",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }

                        OutlinedButton(
                            onClick = onPlaySynthesizedAudio,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Play Synthesized Cloned Voice")
                        }
                    }
                }
            }
        }
    }
}
