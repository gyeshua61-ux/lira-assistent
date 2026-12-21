package com.lira.ai

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File

private val LiraVoiceBackground = Color(0xFF17191D)
private val LiraVoiceForeground = Color(0xFFF0F1F3)
private val LiraVoiceSecondary = Color(0xFFAEB3BC)
private val LiraVoiceAccent = Color(0xFF777F8C)
private val LiraVoiceRecording = Color(0xFFE45D65)

private const val LIRA_MAX_RECORDING_MS = 5 * 60 * 1000L
private const val LIRA_MAX_RECORDING_BYTES = 20 * 1024 * 1024L

@Composable
fun LiraVoiceCapture(
    modifier: Modifier = Modifier,
    onTranscription: (String) -> Unit,
    onError: (String) -> Unit = {}
) {
    val context = LocalContext.current

    val audioFile = remember {
        File(
            context.cacheDir,
            "lira_conversation_${System.currentTimeMillis()}.m4a"
        )
    }

    var recorder by remember {
        mutableStateOf<MediaRecorder?>(null)
    }

    var isRecording by remember {
        mutableStateOf(false)
    }

    var isTranscribing by remember {
        mutableStateOf(false)
    }

    var recordingStartedAt by remember {
        mutableStateOf(0L)
    }

    var durationMs by remember {
        mutableStateOf(0L)
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    fun releaseRecorder() {
        val activeRecorder = recorder
        recorder = null

        if (activeRecorder != null) {
            try {
                activeRecorder.reset()
            } catch (_: Exception) {
            }

            try {
                activeRecorder.release()
            } catch (_: Exception) {
            }
        }

        isRecording = false
    }

    fun startRecording() {
        if (isRecording || isTranscribing) return

        errorMessage = ""
        audioFile.delete()

        try {
            val newRecorder = if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            ) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            newRecorder.setAudioSource(
                MediaRecorder.AudioSource.MIC
            )

            newRecorder.setOutputFormat(
                MediaRecorder.OutputFormat.MPEG_4
            )

            newRecorder.setAudioEncoder(
                MediaRecorder.AudioEncoder.AAC
            )

            newRecorder.setAudioEncodingBitRate(64000)
            newRecorder.setAudioSamplingRate(44100)
            newRecorder.setOutputFile(audioFile.absolutePath)

            newRecorder.prepare()
            newRecorder.start()

            recorder = newRecorder
            recordingStartedAt = SystemClock.elapsedRealtime()
            durationMs = 0L
            isRecording = true
        } catch (error: Exception) {
            releaseRecorder()
            audioFile.delete()

            errorMessage = error.localizedMessage
                ?: "No se pudo iniciar el micrófono."

            onError(errorMessage)
        }
    }

    fun stopAndTranscribe() {
        if (!isRecording) return

        val elapsed = (
            SystemClock.elapsedRealtime() - recordingStartedAt
        ).coerceAtMost(LIRA_MAX_RECORDING_MS)

        durationMs = elapsed

        val activeRecorder = recorder
        recorder = null

        var stoppedSuccessfully = false

        try {
            activeRecorder?.stop()
            stoppedSuccessfully = true
        } catch (_: Exception) {
            stoppedSuccessfully = false
        } finally {
            try {
                activeRecorder?.reset()
            } catch (_: Exception) {
            }

            try {
                activeRecorder?.release()
            } catch (_: Exception) {
            }
        }

        isRecording = false

        if (!stoppedSuccessfully || elapsed < 1000L) {
            audioFile.delete()
            errorMessage = "Habla durante al menos un segundo."
            onError(errorMessage)
            return
        }

        if (
            !audioFile.exists() ||
            audioFile.length() <= 0L ||
            audioFile.length() > LIRA_MAX_RECORDING_BYTES
        ) {
            audioFile.delete()
            errorMessage = "El archivo de audio no es válido."
            onError(errorMessage)
            return
        }

        val audioBytes = try {
            audioFile.readBytes()
        } catch (error: Exception) {
            audioFile.delete()
            errorMessage = "No se pudo leer la grabación."
            onError(errorMessage)
            return
        }

        audioFile.delete()

        if (audioBytes.isEmpty()) {
            errorMessage = "La grabación está vacía."
            onError(errorMessage)
            return
        }

        isTranscribing = true
        errorMessage = ""

        LiraVoiceApi.transcribe(
            audioBytes = audioBytes,
            durationMs = elapsed
        ) { result ->
            isTranscribing = false

            result.fold(
                onSuccess = { transcription ->
                    errorMessage = ""
                    onTranscription(transcription.text)
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "LIRA no pudo reconocer tu voz."

                    onError(errorMessage)
                }
            )
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                startRecording()
            } else {
                errorMessage =
                    "Debes permitir el acceso al micrófono."
                onError(errorMessage)
            }
        }

    LaunchedEffect(isRecording) {
        while (isRecording) {
            val elapsed = (
                SystemClock.elapsedRealtime() - recordingStartedAt
            ).coerceAtMost(LIRA_MAX_RECORDING_MS)

            durationMs = elapsed

            if (elapsed >= LIRA_MAX_RECORDING_MS) {
                stopAndTranscribe()
                break
            }

            delay(200)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            releaseRecorder()
            audioFile.delete()
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                LiraVoiceBackground,
                RoundedCornerShape(24.dp)
            )
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = when {
                isRecording -> "Te estoy escuchando"
                isTranscribing -> "Estoy entendiendo lo que dices"
                else -> "Habla con LIRA"
            },
            color = LiraVoiceForeground,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = when {
                isRecording -> formatLiraVoiceTime(durationMs)
                isTranscribing -> "Procesando tu voz..."
                else -> "Pulsa el micrófono para comenzar"
            },
            color = LiraVoiceSecondary,
            fontSize = 13.sp
        )

        Box(
            modifier = Modifier
                .size(84.dp)
                .background(
                    when {
                        isRecording -> LiraVoiceRecording
                        isTranscribing -> LiraVoiceAccent
                        else -> Color(0xFF34373D)
                    },
                    CircleShape
                )
                .clickable(
                    enabled = !isTranscribing
                ) {
                    if (isRecording) {
                        stopAndTranscribe()
                    } else {
                        val permissionGranted =
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED

                        if (permissionGranted) {
                            startRecording()
                        } else {
                            permissionLauncher.launch(
                                Manifest.permission.RECORD_AUDIO
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (isTranscribing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(34.dp),
                    color = LiraVoiceForeground,
                    strokeWidth = 3.dp
                )
            } else {
                Text(
                    text = if (isRecording) "■" else "●",
                    color = LiraVoiceForeground,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Text(
            text = if (isRecording) {
                "Pulsa para terminar y enviar"
            } else {
                "Tu voz se procesa para que LIRA pueda responder."
            },
            color = LiraVoiceSecondary,
            fontSize = 12.sp
        )

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = LiraVoiceRecording,
                fontSize = 12.sp
            )
        }

        Spacer(modifier = Modifier.size(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LIRA · Conversación por voz",
                color = LiraVoiceSecondary,
                fontSize = 11.sp
            )
        }
    }
}

private fun formatLiraVoiceTime(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0L) / 1000L
    val minutes = seconds / 60L
    val remainingSeconds = seconds % 60L

    return "%d:%02d".format(minutes, remainingSeconds)
}
