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

    val disposed = remember {
        AtomicBoolean(false)
    }

    val finishingCapture = remember {
        AtomicBoolean(false)
    }

    fun reportError(message: String) {
        if (disposed.get()) return

        errorMessage = message
        onError(message)
    }

    fun transcribeLocally(pcmBytes: ByteArray) {
        if (disposed.get()) return

        isTranscribing = true
        errorMessage = ""
        modelProgressPhase = "Reconociendo tu voz..."
        modelDownloadedBytes = 0L
        modelTotalBytes = 0L

        try {
            liraVoiceExecutor.execute {
                val result = try {
                    if (pcmBytes.size < LIRA_SAMPLE_RATE * 2) {
                        throw IllegalStateException(
                            "La grabación es demasiado corta. Inténtalo otra vez."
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
                        val transcription =
                            recognizer.transcribe(samples)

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
                    if (disposed.get()) return@post

                    isTranscribing = false
                    modelProgressPhase = ""

                    result.fold(
                        onSuccess = { transcription ->
                            errorMessage = ""
                            onTranscription(transcription)
                        },
                        onFailure = { error ->
                            reportError(
                                error.localizedMessage
                                    ?: "LIRA no pudo reconocer tu voz."
                            )
                        }
                    )
                }
            }
        } catch (error: Exception) {
            isTranscribing = false
            modelProgressPhase = ""

            reportError(
                error.localizedMessage
                    ?: "No se pudo iniciar el reconocimiento local."
            )
        }
    }

    fun stopAndTranscribe() {
        if (!isRecording) return

        if (!finishingCapture.compareAndSet(false, true)) return

        val elapsed = (
            SystemClock.elapsedRealtime() - recordingStartedAt
        ).coerceAtLeast(0L).coerceAtMost(LIRA_MAX_RECORDING_MS)

        durationMs = elapsed

        val activeRecorder = audioRecorder
        val activeThread = recordingThread
        val activeBuffer = audioBuffer
        val activeFlag = recordingActive

        isRecording = false

        audioRecorder = null
        recordingThread = null
        recordingActive = null
        audioBuffer = null

        activeFlag?.set(false)

        try {
            if (
                activeRecorder != null &&
                activeRecorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
            ) {
                activeRecorder.stop()
            }
        } catch (_: Exception) {
            // El hilo de captura liberará el recurso al terminar.
        }

        Thread({
            try {
                activeThread?.join()

                try {
                    activeRecorder?.release()
                } catch (_: Exception) {
                }

                val pcmBytes = synchronized(activeBuffer ?: Any()) {
                    activeBuffer?.toByteArray() ?: ByteArray(0)
                }

                liraVoiceMainHandler.post {
                    finishingCapture.set(false)

                    if (disposed.get()) return@post

                    if (elapsed < 1000L) {
                        reportError(
                            "Habla durante al menos un segundo."
                        )
                        return@post
                    }

                    if (pcmBytes.isEmpty()) {
                        reportError("La grabación está vacía.")
                        return@post
                    }

                    transcribeLocally(pcmBytes)
                }
            } catch (error: Exception) {
                try {
                    activeRecorder?.release()
                } catch (_: Exception) {
                }

                liraVoiceMainHandler.post {
                    finishingCapture.set(false)

                    if (!disposed.get()) {
                        reportError(
                            error.localizedMessage
                                ?: "No se pudo finalizar la grabación."
                        )
                    }
                }
            }
        }, "LIRA-AudioFinalize").apply {
            isDaemon = true
            start()
        }
    }
        fun startAudioRecording() {
        if (
            isRecording ||
            isTranscribing ||
            finishingCapture.get() ||
            disposed.get()
        ) return

        var newRecorder: AudioRecord? = null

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

            newRecorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                LIRA_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )

            if (newRecorder.state != AudioRecord.STATE_INITIALIZED) {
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
                throw IllegalStateException(
                    "El micrófono no comenzó a grabar."
                )
            }

            val recorderForThread = newRecorder

            audioRecorder = recorderForThread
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
                        val count = recorderForThread.read(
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
                            if (!active.get()) {
                                return@synchronized
                            }

                            if (
                                buffer.size() + byteIndex >
                                LIRA_MAX_PCM_BYTES
                            ) {
                                active.set(false)

                                liraVoiceMainHandler.post {
                                    if (!disposed.get()) {
                                        reportError(
                                            "La grabación alcanzó el límite permitido."
                                        )

                                        if (isRecording) {
                                            stopAndTranscribe()
                                        }
                                    }
                                }
                            } else {
                                buffer.write(bytes, 0, byteIndex)
                            }
                        }
                    }
                } catch (error: Exception) {
                    if (active.get()) {
                        liraVoiceMainHandler.post {
                            if (disposed.get()) return@post

                            reportError(
                                error.localizedMessage
                                    ?: "Error durante la grabación."
                            )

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
            try {
                newRecorder?.let { recorder ->
                    if (
                        recorder.recordingState ==
                        AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        recorder.stop()
                    }
                }
            } catch (_: Exception) {
            }

            try {
                newRecorder?.release()
            } catch (_: Exception) {
            }

            audioRecorder = null
            recordingThread = null
            recordingActive = null
            audioBuffer = null
            isRecording = false

            reportError(
                error.localizedMessage
                    ?: "No se pudo iniciar el micrófono."
            )
        }
    }

    fun prepareModelAndStart() {
        if (
            isRecording ||
            isTranscribing ||
            finishingCapture.get() ||
            disposed.get()
        ) return

        errorMessage = ""
        isTranscribing = true
        modelProgressPhase = "Iniciando preparación del modelo..."
        modelDownloadedBytes = 0L
        modelTotalBytes = 0L

        LiraSherpaModelManager.ensureModel(
            context = context,
            onProgress = { phase, downloaded, total ->
                if (disposed.get()) return@ensureModel

                modelProgressPhase = phase
                modelDownloadedBytes = downloaded.coerceAtLeast(0L)
                modelTotalBytes = total.coerceAtLeast(0L)
            }
        ) { result ->
            if (disposed.get()) return@ensureModel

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

                    reportError(
                        error.localizedMessage
                            ?: "No se pudo preparar el reconocimiento local."
                    )
                }
            )
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (disposed.get()) return@rememberLauncherForActivityResult

            if (granted) {
                prepareModelAndStart()
            } else {
                reportError(
                    "Debes permitir el acceso al micrófono."
                )
            }
        }

    LaunchedEffect(isRecording) {
        while (isRecording) {
            val elapsed = (
                SystemClock.elapsedRealtime() - recordingStartedAt
            ).coerceAtLeast(0L).coerceAtMost(LIRA_MAX_RECORDING_MS)

            durationMs = elapsed

            if (
                elapsed >= LIRA_MAX_RECORDING_MS ||
                recordingActive?.get() == false
            ) {
                stopAndTranscribe()
                break
            }

            delay(200)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)

            val activeRecorder = audioRecorder
            val activeFlag = recordingActive

            isRecording = false
            audioRecorder = null
            recordingThread = null
            recordingActive = null
            audioBuffer = null

            activeFlag?.set(false)

            try {
                if (
                    activeRecorder != null &&
                    activeRecorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    activeRecorder.stop()
                }
            } catch (_: Exception) {
            }

            Thread({
                try {
                    activeRecorder?.release()
                } catch (_: Exception) {
                }
            }, "LIRA-AudioDispose").apply {
                isDaemon = true
                start()
            }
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
                    enabled = !isTranscribing && !finishingCapture.get()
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
            if (isTranscribing || finishingCapture.get()) {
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
