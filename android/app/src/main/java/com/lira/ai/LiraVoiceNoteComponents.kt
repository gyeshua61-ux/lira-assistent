package com.lira.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.max

private val VoicePanel = Color(0xFF17191D)
private val VoiceButton = Color(0xFF34373D)
private val VoiceText = Color(0xFFF0F1F3)
private val VoiceMuted = Color(0xFFAEB3BC)
private val VoiceError = Color(0xFFFF7777)
private val VoiceWaveActive = Color(0xFFF0F1F3)
private val VoiceWaveInactive = Color(0xFF62666E)

private const val MAX_VOICE_DURATION_MS = 5 * 60 * 1000L
private const val MAX_VOICE_FILE_BYTES = 10 * 1024 * 1024
private const val WAVEFORM_BAR_COUNT = 42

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

    var recorder by remember {
        mutableStateOf<MediaRecorder?>(null)
    }
    var isRecording by remember { mutableStateOf(false) }
    var isRecorded by remember { mutableStateOf(false) }
    var recordingStartedAt by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }

    var previewPlayer by remember {
        mutableStateOf<MediaPlayer?>(null)
    }
    var isPreviewReady by remember { mutableStateOf(false) }
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var isPreviewLoading by remember { mutableStateOf(false) }
    var previewPositionMs by remember { mutableStateOf(0L) }

    var errorMessage by remember { mutableStateOf("") }

    val waveform = remember {
        mutableStateListOf<Float>()
    }

    fun releasePreview() {
        try {
            previewPlayer?.release()
        } catch (_: Exception) {
        }

        previewPlayer = null
        isPreviewReady = false
        isPreviewPlaying = false
        isPreviewLoading = false
        previewPositionMs = 0L
    }

    fun startRecording() {
        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            errorMessage =
                "LIRA necesita permiso para usar el micrófono."
            return
        }

        releasePreview()
        outputFile.delete()
        waveform.clear()
        errorMessage = ""

        try {
            val newRecorder = createVoiceRecorder(
                context,
                outputFile
            )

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
            errorMessage =
                "Graba al menos un segundo de audio e inténtalo de nuevo."
        } else {
            errorMessage = ""
        }
    }

    fun startPreview() {
        if (
            isPreviewLoading ||
            isSending ||
            !outputFile.exists()
        ) {
            return
        }

        val existingPlayer = previewPlayer

        if (existingPlayer != null && isPreviewReady) {
            try {
                if (isPreviewPlaying) {
                    existingPlayer.pause()
                    previewPositionMs =
                        existingPlayer.currentPosition.toLong()
                    isPreviewPlaying = false
                } else {
                    if (
                        existingPlayer.currentPosition >=
                        existingPlayer.duration
                    ) {
                        existingPlayer.seekTo(0)
                        previewPositionMs = 0L
                    }

                    existingPlayer.start()
                    isPreviewPlaying = true
                }
            } catch (_: Exception) {
                releasePreview()
                errorMessage =
                    "No se pudo reproducir la vista previa."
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
                    .setContentType(
                        AudioAttributes.CONTENT_TYPE_SPEECH
                    )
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
                isPreviewPlaying = false
                previewPositionMs = 0L
                try {
                    it.seekTo(0)
                } catch (_: Exception) {
                }
            }

            newPlayer.setOnErrorListener { _, _, _ ->
                releasePreview()
                errorMessage =
                    "No se pudo reproducir la vista previa."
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

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                startRecording()
            } else {
                errorMessage =
                    "Debes permitir el acceso al micrófono."
            }
        }
            LaunchedEffect(isRecording) {
        while (isRecording) {
            val elapsed = (
                SystemClock.elapsedRealtime() - recordingStartedAt
            ).coerceAtMost(MAX_VOICE_DURATION_MS)

            durationMs = elapsed

            val amplitude = try {
                recorder?.maxAmplitude ?: 0
            } catch (_: Exception) {
                0
            }

            val normalized = (
                amplitude.toFloat() / 32767f
            ).coerceIn(0.08f, 1f)

            waveform.add(normalized)

            if (waveform.size > WAVEFORM_BAR_COUNT) {
                waveform.removeAt(0)
            }

            if (elapsed >= MAX_VOICE_DURATION_MS) {
                stopRecording()
                break
            }

            delay(100)
        }
    }

    LaunchedEffect(isPreviewPlaying) {
        while (isPreviewPlaying) {
            val current = previewPlayer ?: break

            try {
                previewPositionMs =
                    current.currentPosition.toLong()

                if (!current.isPlaying) {
                    isPreviewPlaying = false
                    break
                }
            } catch (_: Exception) {
                isPreviewPlaying = false
                break
            }

            delay(100)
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                VoicePanel,
                RoundedCornerShape(24.dp)
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .background(
                            if (isRecording) VoiceError else VoiceMuted,
                            CircleShape
                        )
                )

                Text(
                    text = when {
                        isRecording -> "Grabando"
                        isRecorded -> "Vista previa"
                        else -> "Nota de voz"
                    },
                    color = VoiceText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = formatVoiceDuration(
                    if (isPreviewReady && isPreviewPlaying) {
                        previewPositionMs
                    } else {
                        durationMs
                    }
                ),
                color = VoiceMuted,
                fontSize = 13.sp
            )
        }

        if (isRecording || isRecorded) {
            VoiceWaveform(
                values = waveform,
                progress = if (isPreviewReady && durationMs > 0L) {
                    previewPositionMs.toFloat() / durationMs.toFloat()
                } else {
                    if (isRecording) 1f else 0f
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
            )
        } else {
            Text(
                text = "Graba una nota de voz de hasta cinco minutos.",
                color = VoiceMuted,
                fontSize = 12.sp
            )
        }

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = VoiceError,
                fontSize = 12.sp
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (isRecording) {
                VoiceActionButton(
                    label = "Cancelar",
                    enabled = !isSending,
                    onClick = {
                        try {
                            recorder?.stop()
                        } catch (_: Exception) {
                        }

                        try {
                            recorder?.release()
                        } catch (_: Exception) {
                        }

                        recorder = null
                        isRecording = false
                        isRecorded = false
                        outputFile.delete()
                        waveform.clear()
                        durationMs = 0L
                        onCancel()
                    }
                )

                Spacer(modifier = Modifier.weight(1f))

                VoiceActionButton(
                    label = "Detener",
                    enabled = !isSending,
                    onClick = { stopRecording() }
                )
            } else if (isRecorded) {
                VoiceActionButton(
                    label = "Cancelar",
                    enabled = !isSending,
                    onClick = {
                        releasePreview()
                        outputFile.delete()
                        waveform.clear()
                        isRecorded = false
                        durationMs = 0L
                        errorMessage = ""
                        onCancel()
                    }
                )

                VoiceActionButton(
                    label = if (isPreviewPlaying) "Pausar" else "Escuchar",
                    enabled = !isSending,
                    onClick = { startPreview() }
                )

                Spacer(modifier = Modifier.weight(1f))

                VoiceActionButton(
                    label = "Enviar",
                    enabled = !isSending,
                    onClick = {
                        try {
                            releasePreview()

                            if (
                                !outputFile.exists() ||
                                outputFile.length() <= 0L
                            ) {
                                errorMessage =
                                    "El archivo de audio no está disponible."
                                return@VoiceActionButton
                            }

                            if (
                                outputFile.length() >
                                MAX_VOICE_FILE_BYTES
                            ) {
                                errorMessage =
                                    "La nota de voz supera el tamaño permitido."
                                return@VoiceActionButton
                            }

                            val audioBytes = outputFile.readBytes()

                            if (audioBytes.isEmpty()) {
                                errorMessage =
                                    "No se pudo leer el audio."
                                return@VoiceActionButton
                            }

                            onSend(audioBytes, durationMs)
                        } catch (error: Exception) {
                            errorMessage = error.localizedMessage
                                ?: "No se pudo enviar la nota."
                        }
                    }
                )
            } else {
                VoiceActionButton(
                    label = "Cancelar",
                    enabled = !isSending,
                    onClick = onCancel
                )

                Spacer(modifier = Modifier.weight(1f))

                VoiceActionButton(
                    label = "Grabar",
                    enabled = !isSending,
                    onClick = {
                        if (
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            startRecording()
                        } else {
                            permissionLauncher.launch(
                                Manifest.permission.RECORD_AUDIO
                            )
                        }
                    }
                )
            }
        }

        if (isSending) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = VoiceText,
                    strokeWidth = 2.dp
                )

                Text(
                    text = "Enviando nota de voz...",
                    modifier = Modifier.padding(start = 8.dp),
                    color = VoiceMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun LiraVoiceNotePlayer(
    mediaUrl: String,
    durationMs: Long,
    isOutgoing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var player by remember {
        mutableStateOf<MediaPlayer?>(null)
    }
    var isReady by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var positionMs by remember { mutableStateOf(0L) }
    var errorMessage by remember { mutableStateOf("") }

    val waveform = remember(mediaUrl) {
        List(WAVEFORM_BAR_COUNT) { index ->
            val value = (index * 17 + 13) % 37
            (0.18f + value / 45f).coerceIn(0.12f, 0.95f)
        }
    }

    fun releasePlayer() {
        try {
            player?.release()
        } catch (_: Exception) {
        }

        player = null
        isReady = false
        isPlaying = false
        isLoading = false
        positionMs = 0L
    }

    fun togglePlayback() {
        if (isLoading || mediaUrl.isBlank()) return

        val current = player

        if (current != null && isReady) {
            try {
                if (isPlaying) {
                    current.pause()
                    positionMs = current.currentPosition.toLong()
                    isPlaying = false
                } else {
                    if (current.currentPosition >= current.duration) {
                        current.seekTo(0)
                        positionMs = 0L
                    }

                    current.start()
                    isPlaying = true
                }
            } catch (_: Exception) {
                errorMessage = "No se pudo reproducir el audio."
                releasePlayer()
            }
            return
        }

        releasePlayer()
        errorMessage = ""

        try {
            val newPlayer = MediaPlayer()
            player = newPlayer

            newPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(
                        AudioAttributes.CONTENT_TYPE_SPEECH
                    )
                    .build()
            )

            newPlayer.setDataSource(
                context,
                Uri.parse(mediaUrl)
            )

            newPlayer.setOnPreparedListener { prepared ->
                isReady = true
                isLoading = false
                prepared.start()
                isPlaying = true
            }

            newPlayer.setOnCompletionListener {
                isPlaying = false
                positionMs = 0L
                try {
                    it.seekTo(0)
                } catch (_: Exception) {
                }
            }

            newPlayer.setOnErrorListener { _, _, _ ->
                errorMessage = "No se pudo reproducir el audio."
                releasePlayer()
                true
            }

            isLoading = true
            newPlayer.prepareAsync()
        } catch (error: Exception) {
            errorMessage = error.localizedMessage
                ?: "No se pudo abrir el audio."
            releasePlayer()
        }
    }
       fun seekPlayback(fraction: Float) {
        val current = player ?: return
        if (!isReady || durationMs <= 0L) return

        val target = (
            durationMs * fraction.coerceIn(0f, 1f)
        ).toInt()

        try {
            current.seekTo(target)
            positionMs = target.toLong()
        } catch (_: Exception) {
            errorMessage = "No se pudo cambiar la posición del audio."
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            val current = player ?: break

            try {
                positionMs = current.currentPosition.toLong()

                if (!current.isPlaying) {
                    isPlaying = false
                    break
                }
            } catch (_: Exception) {
                isPlaying = false
                break
            }

            delay(100)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                player?.release()
            } catch (_: Exception) {
            }

            player = null
        }
    }

    Row(
        modifier = modifier
            .background(
                if (isOutgoing) {
                    Color(0xFF303943)
                } else {
                    VoicePanel
                },
                RoundedCornerShape(20.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        VoiceActionButton(
            label = when {
                isLoading -> "..."
                isPlaying -> "Ⅱ"
                else -> "▶"
            },
            enabled = !isLoading && mediaUrl.isNotBlank(),
            onClick = { togglePlayback() }
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            VoiceWaveform(
                values = waveform,
                progress = if (durationMs > 0L) {
                    positionMs.toFloat() / durationMs.toFloat()
                } else {
                    0f
                },
                onSeek = { fraction ->
                    seekPlayback(fraction)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatVoiceDuration(positionMs),
                    color = VoiceMuted,
                    fontSize = 11.sp
                )

                Text(
                    text = formatVoiceDuration(durationMs),
                    color = VoiceMuted,
                    fontSize = 11.sp
                )
            }
        }
    }

    if (errorMessage.isNotBlank()) {
        Text(
            text = errorMessage,
            color = VoiceError,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun VoiceActionButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .background(
                if (enabled) VoiceButton
                else VoiceButton.copy(alpha = 0.4f),
                CircleShape
            )
            .clickable(
                enabled = enabled,
                onClick = onClick
            )
            .padding(
                horizontal = 14.dp,
                vertical = 10.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (enabled) VoiceText else VoiceMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun VoiceWaveform(
    values: List<Float>,
    progress: Float,
    modifier: Modifier = Modifier,
    onSeek: ((Float) -> Unit)? = null
) {
    val safeProgress = progress.coerceIn(0f, 1f)

    Canvas(
        modifier = modifier.pointerInput(onSeek) {
            if (onSeek != null) {
                detectTapGestures { offset ->
                    val fraction = (
                        offset.x / size.width
                    ).coerceIn(0f, 1f)

                    onSeek(fraction)
                }
            }
        }
    ) {
        if (values.isEmpty()) return@Canvas

        val count = values.size
        val gap = 3.dp.toPx()
        val barWidth = (
            size.width - gap * (count - 1)
        ) / count

        values.forEachIndexed { index, value ->
            val normalized = value.coerceIn(0.08f, 1f)
            val barHeight = max(
                4.dp.toPx(),
                size.height * normalized
            )

            val x = index * (barWidth + gap)
            val y = (size.height - barHeight) / 2f
            val barProgress = index.toFloat() / count

            val color = if (barProgress <= safeProgress) {
                VoiceWaveActive
            } else {
                VoiceWaveInactive
            }

            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(
                    barWidth / 2f,
                    barWidth / 2f
                )
            )
        }
    }
}

private fun createVoiceRecorder(
    context: Context,
    outputFile: File
): MediaRecorder {
    val mediaRecorder = if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        MediaRecorder(context)
    } else {
        @Suppress("DEPRECATION")
        MediaRecorder()
    }

    mediaRecorder.setAudioSource(
        MediaRecorder.AudioSource.MIC
    )

    mediaRecorder.setOutputFormat(
        MediaRecorder.OutputFormat.MPEG_4
    )

    mediaRecorder.setAudioEncoder(
        MediaRecorder.AudioEncoder.AAC
    )

    mediaRecorder.setAudioEncodingBitRate(64000)
    mediaRecorder.setAudioSamplingRate(44100)
    mediaRecorder.setOutputFile(outputFile.absolutePath)

    return mediaRecorder
}

private fun formatVoiceDuration(durationMs: Long): String {
    val totalSeconds = max(0L, durationMs) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L

    return "%d:%02d".format(minutes, seconds)
} 
