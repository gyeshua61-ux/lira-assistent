
package com.lira.ai

import android.content.Context
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Procesador de voz de LIRA LIVE.
 *
 * Coordina:
 * - Preparación del modelo Sherpa local.
 * - Detección automática de turnos de voz.
 * - Transcripción local fuera del hilo de captura.
 *
 * No utiliza la grabadora tradicional ni crea archivos de audio.
 */
class LiraLiveSpeechProcessor(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onSpeechStarted: () -> Unit,
    private val onTranscript: (String) -> Unit,
    private val onError: (String) -> Unit
) : AutoCloseable {

    private val appContext = context.applicationContext

    private val closed = AtomicBoolean(false)
    private val ready = AtomicBoolean(false)
    private val initializing = AtomicBoolean(false)

    private val recognizerReference =
        AtomicReference<LiraSherpaRecognizer?>(null)

    private val processingExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "LIRA-LIVE-SHERPA").apply {
                isDaemon = true
            }
        }

    private val vad = LiraLiveVoiceActivityDetector(
        onSpeechStarted = {
            if (!closed.get()) {
                safelyNotify {
                    onSpeechStarted()
                }
            }
        },
        onSpeechEnded = { samples ->
            processSpeech(samples)
        }
    )

    /**
     * Prepara el modelo local sin bloquear la interfaz.
     *
     * Evita iniciar varias inicializaciones simultáneas.
     */
    fun initialize() {
        if (
            closed.get() ||
            ready.get() ||
            !initializing.compareAndSet(false, true)
        ) {
            return
        }

        safelyNotify {
            onStatus("Preparando reconocimiento local...")
        }

        try {
            LiraSherpaModelManager.ensureModel(
                context = appContext,
                onProgress = { phase, downloaded, total ->
                    if (!closed.get()) {
                        val progress = formatProgress(
                            downloaded,
                            total
                        )

                        safelyNotify {
                            onStatus(
                                if (progress.isBlank()) {
                                    phase
                                } else {
                                    "$phase · $progress"
                                }
                            )
                        }
                    }
                },
                callback = { result ->
                    if (closed.get()) {
                        return@ensureModel
                    }

                    result.fold(
                        onSuccess = { modelDirectory ->
                            initializeRecognizer(modelDirectory)
                        },
                        onFailure = { error ->
                            initializing.set(false)

                            reportError(
                                error.message
                                    ?: "No se pudo preparar el modelo de voz."
                            )
                        }
                    )
                }
            )
        } catch (error: Exception) {
            initializing.set(false)

            reportError(
                error.message
                    ?: "No se pudo iniciar la preparación del modelo."
            )
        }
    }

    /**
     * Convierte los bytes recibidos en un progreso legible.
     */
    private fun formatProgress(
        downloaded: Long,
        total: Long
    ): String {
        if (downloaded <= 0L) {
            return ""
        }

        val downloadedText = formatBytes(downloaded)

        if (total <= 0L) {
            return downloadedText
        }

        val safeDownloaded = downloaded.coerceAtMost(total)
        val percentage = (
            safeDownloaded.toDouble() /
                total.toDouble() * 100.0
            ).toInt()

        return "$percentage% ($downloadedText / ${formatBytes(total)})"
    }

    /**
     * Formatea tamaños de descarga.
     */
    private fun formatBytes(bytes: Long): String {
        val megabytes = bytes / (1024.0 * 1024.0)

        return String.format(
            Locale.US,
            "%.1f MB",
            megabytes
        )
    }

    /**
     * Recibe los bloques PCM enviados por LiraLiveAudioInput.
     *
     * Este método debe ejecutarse desde el hilo de captura.
     * El detector realiza únicamente operaciones ligeras.
     */
    fun acceptAudioFrame(samples: FloatArray) {
        if (closed.get() || !ready.get()) {
            return
        }

        vad.accept(samples)
    }

    /**
     * Informa si el reconocimiento local está preparado.
     */
    fun isReady(): Boolean {
        return ready.get() && !closed.get()
    }

    /**
     * Indica si el usuario está hablando actualmente.
     */
    fun isSpeechActive(): Boolean {
        return vad.isSpeechActive()
    }

    private fun initializeRecognizer(modelDirectory: File) {
        if (closed.get()) {
            return
        }

        try {
            processingExecutor.execute {
                if (closed.get()) {
                    return@execute
                }

                var newRecognizer: LiraSherpaRecognizer? = null

                try {
                    newRecognizer = LiraSherpaRecognizer(
                        modelDirectory = modelDirectory,
                        sampleRate = LiraLiveAudioInput.SAMPLE_RATE,
                        numThreads = 2
                    )

                    if (closed.get()) {
                        newRecognizer.release()
                        return@execute
                    }

                    recognizerReference.set(newRecognizer)
                    newRecognizer = null

                    ready.set(true)

                    safelyNotify {
                        onStatus("Reconocimiento local preparado.")
                    }

                } catch (error: Exception) {
                    newRecognizer?.release()
                    initializing.set(false)

                    reportError(
                        error.message
                            ?: "No se pudo inicializar Sherpa."
                    )
                }
            }
        } catch (error: Exception) {
            initializing.set(false)

            reportError(
                error.message
                    ?: "No se pudo iniciar el procesador de voz."
            )
        }
    }

    /**
     * Procesa cada turno terminado por el detector VAD.
     *
     * La transcripción se ejecuta fuera del hilo de captura.
     */
    private fun processSpeech(samples: FloatArray) {
        if (closed.get() || !ready.get()) {
            return
        }

        try {
            processingExecutor.execute {
                if (closed.get()) {
                    return@execute
                }

                val recognizer = recognizerReference.get()

                if (recognizer == null) {
                    reportError(
                        "El reconocedor local todavía no está disponible."
                    )
                    return@execute
                }

                try {
                    val transcript = recognizer
                        .transcribe(samples)
                        .trim()

                    if (
                        !closed.get() &&
                        transcript.isNotBlank()
                    ) {
                        safelyNotify {
                            onTranscript(transcript)
                        }
                    }
                } catch (error: Exception) {
                    if (!closed.get()) {
                        reportError(
                            error.message
                                ?: "No se pudo reconocer esta frase."
                        )
                    }
                }
            }
        } catch (error: Exception) {
            reportError(
                error.message
                    ?: "No se pudo procesar el turno de voz."
            )
        }
    }

    /**
     * Descarta cualquier frase incompleta.
     */
    fun reset() {
        if (closed.get()) {
            return
        }

        vad.reset()
    }

    private fun reportError(message: String) {
        if (closed.get()) {
            return
        }

        safelyNotify {
            onError(message)
        }
    }

    private fun safelyNotify(callback: () -> Unit) {
        try {
            callback()
        } catch (_: Exception) {
            // Los observadores no deben detener el procesamiento.
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        ready.set(false)
        initializing.set(false)

        vad.close()

        val recognizer = recognizerReference.getAndSet(null)

        try {
            processingExecutor.execute {
                try {
                    recognizer?.release()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
            try {
                recognizer?.release()
            } catch (_: Exception) {
            }
        }

        processingExecutor.shutdown()
    }
}
