package com.lira.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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

private val VoicePanel = Color(0xFF17191D)
private val VoiceButton = Color(0xFF34373D)
private val VoiceText = Color(0xFFF0F1F3)
private val VoiceMuted = Color(0xFFAEB3BC)
private val VoiceError = Color(0xFFFF7777)

private const val MAX_VOICE_DURATION_MS = 5 * 60 * 1000L
private const val MAX_VOICE_FILE_BYTES = 10 * 1024 * 1024

@Composable
fun LiraVoiceNoteRecorder(
    isSending: Boolean,
    onCancel: () -> Unit,
    onSend: (audioBytes: ByteArray, durationMs: Long) -> Unit
) {
    val context = LocalContext.current
    val outputFile = remember {
        File(
            context.cacheDir,
            "lira_voice_${System.currentTimeMillis()}.m4a"
        )
    }

    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var isRecorded by remember { mutableStateOf(false) }
    var recordingStartedAt by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPreviewReady by remember { mutableStateOf(false) }
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var isPreviewLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }

    fun releasePreview() {
        try {
            previewPlayer?.release()
        } catch (_: Exception) {
        }
        previewPlayer = null
        isPreviewReady = false
        isPreviewPlaying = false
        isPreviewLoading = false
    }

    fun startRecording() {
        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            errorMessage = "LIRA necesita permiso para usar el micrófono."
            return
        }

        releasePreview()
        outputFile.delete()
        errorMessage = ""

        try {
            val newRecorder = createVoiceRecorder(context, outputFile)
            recorder = newRecorder
            newRecorder.prepare()
            newRecorder.start()

            recordingStartedAt = SystemClock.elapsedRealtime()
            durationMs = 0L
            isRecorded = false
            isRecording = true
        } catch (error: Exception) {
            try {
                recorder?.release()
            } catch (_: Exception) {
            }
            recorder = null
            isRecording = false
            outputFile.delete()
            errorMessage = error.localizedMessage
                ?: "No se pudo iniciar la grabación."
        }
    }

    fun stopRecording() {
        val activeRecorder = recorder
        recorder = null

        var stoppedSuccessfully = false
        if (activeRecorder != null) {
            try {
                activeRecorder.stop()
                stoppedSuccessfully = true
            } catch (_: Exception) {
                stoppedSuccessfully = false
            } finally {
                try {
                    activeRecorder.reset()
                    activeRecorder.release()
                } catch (_: Exception) {
                }
            }
        }

        val elapsed = (
            SystemClock.elapsedRealtime() - recordingStartedAt
        ).coerceIn(0L, MAX_VOICE_DURATION_MS)

        durationMs = elapsed
        isRecording = false
        isRecorded = stoppedSuccessfully &&
            elapsed >= 1000L &&
            outputFile.exists() &&
            outputFile.length() > 0L

        if (!isRecorded) {
            outputFile.delete()
            errorMessage = "Graba al menos un segundo de audio e inténtalo de nuevo."
        } else {
            errorMessage = ""
        }
    }

    fun startPreview() {
        if (isPreviewLoading || isSending || !outputFile.exists()) {
            return
        }

        if (previewPlayer != null && isPreviewReady) {
            try {
                if (isPreviewPlaying) {
                    previewPlayer?.pause()
                    isPreviewPlaying = false
                } else {
                    previewPlayer?.start()
                    isPreviewPlaying = true
                }
            } catch (_: Exception) {
                releasePreview()
                errorMessage = "No se pudo reproducir la vista previa."
            }
            return
        }

        releasePreview()

        try {
            val newPlayer = MediaPlayer()
            previewPlayer = newPlayer
            newPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            newPlayer.setDataSource(outputFile.absolutePath)
            newPlayer.setOnPreparedListener { prepared ->
                isPreviewReady = true
                isPreviewLoading = false
                prepared.start()
                                isPreviewPlaying = true
            }
            newPlayer.setOnCompletionListener {
                releasePreview()
            }
            newPlayer.setOnErrorListener { _, _, _ ->
                releasePreview()
                errorMessage = "No se pudo reproducir la vista previa."
                true
            }

            isPreviewLoading = true
            newPlayer.prepareAsync()
        } catch (error: Exception) {
            releasePreview()
            errorMessage = error.localizedMessage
                ?: "No se pudo abrir la vista previa."
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startRecording()
        } else {
            errorMessage = "Debes permitir el micrófono para grabar una nota de voz."
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (isRecording) {
                val elapsed = (
                    SystemClock.elapsedRealtime() - recordingStartedAt
                ).coerceAtMost(MAX_VOICE_DURATION_MS)

                durationMs = elapsed

                if (elapsed >= MAX_VOICE_DURATION_MS) {
                    stopRecording()
                    break
                }

                delay(200)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                recorder?.stop()
            } catch (_: Exception) {
            }
            try {
                recorder?.release()
            } catch (_: Exception) {
            }
            recorder = null

            try {
                previewPlayer?.release()
            } catch (_: Exception) {
            }
            previewPlayer = null
            outputFile.delete()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(VoicePanel, RoundedCornerShape(18.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when {
            isSending -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = VoiceText,
                    strokeWidth = 2.dp
                )
                Text(
                    "Enviando nota de voz...",
                    color = VoiceText,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
            }

            isRecording -> {
                Text(
                    "●",
                    color = VoiceError,
                    fontSize = 18.sp
                )
                Text(
                    formatVoiceDuration(durationMs),
                    color = VoiceText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "Detener",
                    color = VoiceText,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .background(VoiceButton, RoundedCornerShape(18.dp))
                        .clickable { stopRecording() }
                        .padding(horizontal = 13.dp, vertical = 9.dp)
                )
            }

            isRecorded -> {
                Text(
                    if (isPreviewPlaying) "Ⅱ" else "▶",
                    color = VoiceText,
                    fontSize = 19.sp,
                    modifier = Modifier
                        .clickable { startPreview() }
                        .padding(5.dp)
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        "Vista previa",
                        color = VoiceText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        formatVoiceDuration(durationMs),
                        color = VoiceMuted,
                        fontSize = 10.sp
                    )
                }
                if (isPreviewLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        color = VoiceText,
                        strokeWidth = 2.dp
                    )
                }
                Text(
                    "Enviar",
                    color = VoiceText,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .background(VoiceButton, RoundedCornerShape(18.dp))
                        .clickable {
                            if (!isSending) {
                                try {
                                    val bytes = outputFile.readBytes()
                                    if (
                                        bytes.isEmpty() ||
                                        bytes.size > MAX_VOICE_FILE_BYTES
                                    ) {
                                        errorMessage =
                                            "El audio supera el tamaño permitido."
                                    } else {
                                        releasePreview()
                                        onSend(bytes, durationMs)
                                    }
                                } catch (error: Exception) {
                                    errorMessage = error.localizedMessage
                                        ?: "No se pudo leer el audio grabado."
                                }
                            }
                        }
                        .padding(horizontal = 13.dp, vertical = 9.dp)
                )
            }

            else -> {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Nota de voz",
                        color = VoiceText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Duración máxima: 5:00",
                        color = VoiceMuted,
                        fontSize = 10.sp
                    )
                }
                Text(
                    "Grabar",
                    color = VoiceText,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .background(VoiceButton, RoundedCornerShape(18.dp))
                        .clickable {
                            val permitted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED

                            if (permitted) {
                                startRecording()
                            } else {
                                permissionLauncher.launch(
                                    Manifest.permission.RECORD_AUDIO
                                )
                            }
                        }
                        .padding(horizontal = 13.dp, vertical = 9.dp)
                )
            }
        }

        if (!isSending && !isRecording) {
            Text(
                "Cancelar",
                color = VoiceMuted,
                fontSize = 11.sp,
                modifier = Modifier
                    .clickable {
                        releasePreview()
                        outputFile.delete()
                        onCancel()
                    }
                    .padding(vertical = 8.dp)
            )
        }
    }

    if (errorMessage.isNotBlank()) {
        Text(
            errorMessage,
            color = VoiceError,
            fontSize = 11.sp,
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = 5.dp
            )
        )
    }
}

@Composable
fun LiraVoiceNotePlayer(
    mediaUrl: String,
    durationMs: Long
) {
    var player by remember(mediaUrl) { mutableStateOf<MediaPlayer?>(null) }
    var isLoading by remember(mediaUrl) { mutableStateOf(false) }
    var isPlaying by remember(mediaUrl) { mutableStateOf(false) }
    var errorMessage by remember(mediaUrl) { mutableStateOf("") }

    fun releasePlayer() {
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null
        isLoading = false
        isPlaying = false
    }

    fun togglePlayback() {
        if (isLoading) return

        val activePlayer = player
        if (activePlayer != null) {
            try {
                if (isPlaying) {
                    activePlayer.pause()
                    isPlaying = false
                } else {
                    activePlayer.start()
                    isPlaying = true
                }
            } catch (error: Exception) {
                releasePlayer()
                errorMessage = error.localizedMessage
                    ?: "No se pudo reproducir el audio."
            }
            return
        }

        try {
            val newPlayer = MediaPlayer()
            player = newPlayer
                      newPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            newPlayer.setDataSource(mediaUrl)
            newPlayer.setOnPreparedListener { prepared ->
                isLoading = false
                isPlaying = true
                prepared.start()
            }
            newPlayer.setOnCompletionListener {
                releasePlayer()
            }
            newPlayer.setOnErrorListener { _, _, _ ->
                releasePlayer()
                errorMessage = "No se pudo reproducir esta nota de voz."
                true
            }

            isLoading = true
            errorMessage = ""
            newPlayer.prepareAsync()
        } catch (error: Exception) {
            releasePlayer()
            errorMessage = error.localizedMessage
                ?: "No se pudo abrir la nota de voz."
        }
    }

    DisposableEffect(mediaUrl) {
        onDispose {
            try {
                player?.release()
            } catch (_: Exception) {
            }
            player = null
        }
    }

    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                if (isLoading) "…" else if (isPlaying) "Ⅱ" else "▶",
                color = VoiceText,
                fontSize = 19.sp,
                modifier = Modifier
                    .size(30.dp)
                    .clickable { togglePlayback() }
            )
            Column {
                Text(
                    "Nota de voz",
                    color = VoiceText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    formatVoiceDuration(durationMs),
                    color = VoiceMuted,
                    fontSize = 10.sp
                )
            }
        }

        if (errorMessage.isNotBlank()) {
            Text(
                errorMessage,
                color = VoiceError,
                fontSize = 10.sp
            )
        }
    }
}

@Suppress("DEPRECATION")
private fun createVoiceRecorder(
    context: Context,
    outputFile: File
): MediaRecorder {
    val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MediaRecorder(context)
    } else {
        MediaRecorder()
    }

    recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
    recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
    recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
    recorder.setAudioSamplingRate(44100)
    recorder.setAudioEncodingBitRate(96000)
    recorder.setOutputFile(outputFile.absolutePath)

    return recorder
}

private fun formatVoiceDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
