package com.lira.ai

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val LiraVoiceBackground = Color(0xFF17191D)
private val LiraVoiceForeground = Color(0xFFF0F1F3)
private val LiraVoiceSecondary = Color(0xFFAEB3BC)
private val LiraVoiceAccent = Color(0xFF777F8C)
private val LiraVoiceRecording = Color(0xFFE45D65)

private const val LIRA_SAMPLE_RATE = 16000
private const val LIRA_MAX_RECORDING_MS = 5 * 60 * 1000L
private const val LIRA_MAX_PCM_BYTES = 16 * 1024 * 1024

private val liraVoiceExecutor = Executors.newSingleThreadExecutor()
private val liraVoiceMainHandler = Handler(Looper.getMainLooper())

@Composable
fun LiraVoiceCapture(
    modifier: Modifier = Modifier,
    onTranscription: (String) -> Unit,
    onError: (String) -> Unit = {}
) {
    val context = LocalContext.current

    var audioRecorder by remember {
        mutableStateOf<AudioRecord?>(null)
    }

    var recordingThread by remember {
        mutableStateOf<Thread?>(null)
    }

    var recordingActive by remember {
        mutableStateOf<AtomicBoolean?>(null)
    }

    var audioBuffer by remember {
        mutableStateOf<ByteArrayOutputStream?>(null)
    }

    var isRecording by remember {
        mutableStateOf(false)
    }

    var isTranscribing by remember {
        mutableStateOf(false)
    }

    var modelProgressPhase by remember {
        mutableStateOf("Preparando el reconocimiento local...")
    }

    var modelDownloadedBytes by remember {
        mutableStateOf(0L)
    }

    var modelTotalBytes by remember {
        mutableStateOf(0L)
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
        val activeRecorder = audioRecorder
        audioRecorder = null

        recordingActive?.set(false)
        recordingActive = null

        if (activeRecorder != null) {
            try {
                if (
                    activeRecorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    activeRecorder.stop()
                }
            } catch (_: Exception) {
            }

            try {
                activeRecorder.release()
            } catch (_: Exception) {
            }
        }

        recordingThread = null
        audioBuffer = null
        isRecording = false
    }

    fun transcribeLocally(pcmBytes: ByteArray, elapsed: Long) {
        isTranscribing = true
        errorMessage = ""
        modelProgressPhase = "Reconociendo tu voz..."
        modelDownloadedBytes = 0L
        modelTotalBytes = 0L

        liraVoiceExecutor.execute {
            val result = try {
                if (pcmBytes.size < LIRA_SAMPLE_RATE * 2) {
                    throw IllegalStateException(
                        "Habla durante al menos un segundo."
                    )
                }

                val sampleCount = pcmBytes.size / 2
                val samples = FloatArray(sampleCount)

                var byteIndex = 0

                for (index in samples.indices) {
                    val low = pcmBytes[byteIndex].toInt() and 0xFF
                    val high = pcmBytes[byteIndex + 1].toInt()

                    val sample = (high shl 8) or low

                    samples[index] =
                        sample.toShort().toFloat() / 32768.0f

                    byteIndex += 2
                }

                val modelDirectory =
                    LiraSherpaModelManager.getModelDirectory(context)

                val recognizer = LiraSherpaRecognizer(
                    modelDirectory = modelDirectory,
                    sampleRate = LIRA_SAMPLE_RATE,
                    numThreads = 2
                )

                try {
                    val transcription = recognizer.transcribe(samples)

                    if (transcription.isBlank()) {
                        throw IllegalStateException(
                            "No pude reconocer palabras. Inténtalo otra vez."
                        )
                    }

                    Result.success(transcription)
                } finally {
                    recognizer.release()
                }
            } catch (error: Exception) {
                Result.failure(error)
            }

            liraVoiceMainHandler.post {
                isTranscribing = false
                modelProgressPhase = ""

                result.fold(
                    onSuccess = { transcription ->
                        errorMessage = ""
                        onTranscription(transcription)
                    },
                    onFailure = { error ->
                        errorMessage = error.localizedMessage
                            ?: "LIRA no pudo reconocer tu voz."

                        onError(errorMessage)
                    }
                )
            }
        }
    }

    fun stopAndTranscribe() {
        if (!isRecording) return

        val elapsed = (
            SystemClock.elapsedRealtime() - recordingStartedAt
        ).coerceAtMost(LIRA_MAX_RECORDING_MS)

        durationMs = elapsed

        val activeRecorder = audioRecorder
        val activeThread = recordingThread
        val activeBuffer = audioBuffer

        recordingActive?.set(false)

        audioRecorder = null
        recordingThread = null
        recordingActive = null
        audioBuffer = null
        isRecording = false

        if (activeRecorder != null) {
            try {
                if (
                    activeRecorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    activeRecorder.stop()
                }
            } catch (_: Exception) {
            }
        }

        try {
            activeThread?.join(2000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        try {
            activeRecorder?.release()
        } catch (_: Exception) {
        }

        if (elapsed < 1000L) {
            errorMessage = "Habla durante al menos un segundo."
            onError(errorMessage)
            return
        }

        val pcmBytes = try {
            activeBuffer?.toByteArray() ?: ByteArray(0)
        } catch (error: Exception) {
            errorMessage = "No se pudo procesar la grabación."
            onError(errorMessage)
            return
        }

        if (pcmBytes.isEmpty()) {
            errorMessage = "La grabación está vacía."
            onError(errorMessage)
            return
        }

        transcribeLocally(pcmBytes, elapsed)
    }

    fun startAudioRecording() {
        if (isRecording || isTranscribing) return

        try {
            val minimumBufferSize = AudioRecord.getMinBufferSize(
                LIRA_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minimumBufferSize <= 0) {
                throw IllegalStateException(
                    "El dispositivo no admite la configuración de audio requerida."
                )
            }

            val bufferSize = maxOf(
                minimumBufferSize * 2,
                8192
            )

            val newRecorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                LIRA_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )

            if (
                newRecorder.state != AudioRecord.STATE_INITIALIZED
            ) {
                newRecorder.release()

                throw IllegalStateException(
                    "No se pudo inicializar el micrófono."
                )
            }

            val buffer = ByteArrayOutputStream()
            val active = AtomicBoolean(true)

            newRecorder.startRecording()

            if (
                newRecorder.recordingState !=
                AudioRecord.RECORDSTATE_RECORDING
            ) {
                newRecorder.release()

                throw IllegalStateException(
                    "El micrófono no comenzó a grabar."
                )
            }

            audioRecorder = newRecorder
            audioBuffer = buffer
            recordingActive = active

            recordingStartedAt = SystemClock.elapsedRealtime()
            durationMs = 0L
            isRecording = true
            errorMessage = ""
            modelProgressPhase = ""

            val thread = Thread({
                val samples = ShortArray(4096)
                val bytes = ByteArray(samples.size * 2)

                try {
                    while (active.get()) {
                        val count = newRecorder.read(
                            samples,
                            0,
                            samples.size
                        )

                        if (count < 0) {
                            if (active.get()) {
                                throw IllegalStateException(
                                    "Se interrumpió la lectura del micrófono."
                                )
                            }
                            break
                        }

                        if (count == 0) continue

                        var byteIndex = 0

                        for (index in 0 until count) {
                            val value = samples[index].toInt()

                            bytes[byteIndex++] =
                                (value and 0xFF).toByte()

                            bytes[byteIndex++] =
                                ((value shr 8) and 0xFF).toByte()
                        }

                        synchronized(buffer) {
                            if (
                                buffer.size() + byteIndex >
                                LIRA_MAX_PCM_BYTES
                            ) {
                                active.set(false)
                            } else {
                                buffer.write(bytes, 0, byteIndex)
                            }
                        }
                    }
                } catch (error: Exception) {
                    if (active.get()) {
                        liraVoiceMainHandler.post {
                            errorMessage = error.localizedMessage
                                ?: "Error durante la grabación."

                            onError(errorMessage)

                            if (isRecording) {
                                stopAndTranscribe()
                            }
                        }
                    }
                }
            }, "LIRA-AudioCapture")

            recordingThread = thread
            thread.start()
        } catch (error: Exception) {
            releaseRecorder()

            errorMessage = error.localizedMessage
                ?: "No se pudo iniciar el micrófono."

            onError(errorMessage)
        }
    }
        fun prepareModelAndStart() {
        if (isRecording || isTranscribing) return

        errorMessage = ""
        isTranscribing = true
        modelProgressPhase = "Iniciando preparación del modelo..."
        modelDownloadedBytes = 0L
        modelTotalBytes = 0L

        LiraSherpaModelManager.ensureModel(
            context = context,
            onProgress = { phase, downloaded, total ->
                modelProgressPhase = phase
                modelDownloadedBytes = downloaded.coerceAtLeast(0L)
                modelTotalBytes = total.coerceAtLeast(0L)
            }
        ) { result ->
            isTranscribing = false

            result.fold(
                onSuccess = {
                    modelProgressPhase = ""
                    modelDownloadedBytes = 0L
                    modelTotalBytes = 0L
                    startAudioRecording()
                },
                onFailure = { error ->
                    modelProgressPhase = ""
                    errorMessage = error.localizedMessage
                        ?: "No se pudo preparar el reconocimiento local."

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
                prepareModelAndStart()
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

            if (
                elapsed >= LIRA_MAX_RECORDING_MS ||
                (recordingActive?.get() == false)
            ) {
                stopAndTranscribe()
                break
            }

            delay(200)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            releaseRecorder()
        }
    }

    val preparationDetail = when {
        modelDownloadedBytes > 0L &&
            modelTotalBytes > 0L -> {
            val percentage = (
                modelDownloadedBytes.toDouble() /
                    modelTotalBytes.toDouble() * 100.0
                ).toInt().coerceIn(0, 100)

            "${formatLiraVoiceBytes(modelDownloadedBytes)} de " +
                "${formatLiraVoiceBytes(modelTotalBytes)} · $percentage%"
        }

        modelDownloadedBytes > 0L -> {
            "${formatLiraVoiceBytes(modelDownloadedBytes)} descargados"
        }

        modelProgressPhase.isNotBlank() -> modelProgressPhase
        else -> "Procesando en este dispositivo..."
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
                isTranscribing -> {
                    if (
                        modelProgressPhase.contains(
                            "reconoc",
                            ignoreCase = true
                        )
                    ) {
                        "Reconociendo tu voz"
                    } else {
                        "Estoy preparando mi reconocimiento local"
                    }
                }
                else -> "Habla con LIRA"
            },
            color = LiraVoiceForeground,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = when {
                isRecording -> formatLiraVoiceTime(durationMs)
                isTranscribing -> preparationDetail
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
                            prepareModelAndStart()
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
                "Pulsa para terminar y reconocer"
            } else {
                "El reconocimiento de voz se realiza en tu teléfono."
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
                text = "LIRA · Reconocimiento local",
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

private fun formatLiraVoiceBytes(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L)
    val megabytes = safeBytes / (1024.0 * 1024.0)

    return if (megabytes >= 1.0) {
        "%.1f MB".format(megabytes)
    } else {
        "%.0f KB".format(safeBytes / 1024.0)
    }
}
