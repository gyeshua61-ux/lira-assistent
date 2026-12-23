package com.lira.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Controlador principal de sesión para LIRA LIVE.
 *
 * Coordina:
 * - Preparación del reconocimiento local Sherpa.
 * - Captura continua del micrófono.
 * - Detección automática de voz y silencio.
 * - Entrega de transcripciones a la capa de conversación.
 *
 * No utiliza la grabadora tradicional ni almacena archivos de audio.
 */
class LiraLiveSessionController(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onSpeechStarted: () -> Unit,
    private val onTranscript: (String) -> Unit,
    private val onError: (String) -> Unit
) : AutoCloseable {

    private val appContext = context.applicationContext

    private val mainHandler = Handler(Looper.getMainLooper())

    private val closed = AtomicBoolean(false)
    private val startRequested = AtomicBoolean(false)
    private val initializationRequested = AtomicBoolean(false)

    private val sessionLock = Any()

    private var audioInput: LiraLiveAudioInput? = null

    private val speechProcessor = LiraLiveSpeechProcessor(
        context = appContext,
        onStatus = { message ->
            if (closed.get()) {
                return@LiraLiveSpeechProcessor
            }

            if (speechProcessorIsReady()) {
                startAudioIfPossible()
            }

            notifyMain {
                onStatus(message)
            }
        },
        onSpeechStarted = {
            notifyMain {
                onSpeechStarted()
            }
        },
        onTranscript = { transcript ->
            notifyMain {
                onTranscript(transcript)
            }
        },
        onError = { message ->
            notifyMain {
                onError(message)
            }
        }
    )

    /**
     * Solicita iniciar una sesión LIVE.
     *
     * La captura comienza automáticamente cuando Sherpa
     * termina de preparar el modelo local.
     */
    fun startListening() {
        if (closed.get()) {
            return
        }

        startRequested.set(true)

        if (speechProcessor.isReady()) {
            startAudioIfPossible()
            return
        }

        if (initializationRequested.compareAndSet(false, true)) {
            speechProcessor.initialize()
        }
    }

    /**
     * Detiene la escucha continua y descarta
     * cualquier frase que todavía no haya terminado.
     *
     * El modelo permanece preparado para poder
     * iniciar otra sesión sin descargarlo nuevamente.
     */
    fun stopListening() {
        startRequested.set(false)

        val input = synchronized(sessionLock) {
            val current = audioInput
            audioInput = null
            current
        }

        input?.stop()

        speechProcessor.reset()

        if (!closed.get()) {
            notifyMain {
                onStatus("Escucha detenida.")
            }
        }
    }

    /**
     * Informa si el reconocimiento local está preparado.
     */
    fun isReady(): Boolean {
        return !closed.get() && speechProcessor.isReady()
    }

    /**
     * Informa si el micrófono está capturando audio.
     */
    fun isListening(): Boolean {
        return synchronized(sessionLock) {
            audioInput?.isRunning() == true
        }
    }

    /**
     * Informa si el usuario está hablando actualmente.
     */
    fun isSpeechActive(): Boolean {
        return !closed.get() && speechProcessor.isSpeechActive()
    }

    /**
     * Inicia la captura únicamente cuando:
     * - La sesión sigue abierta.
     * - El usuario solicitó escuchar.
     * - Sherpa está preparado.
     * - No existe otra captura activa.
     */
    private fun startAudioIfPossible() {
        if (
            closed.get() ||
            !startRequested.get() ||
            !speechProcessor.isReady()
        ) {
            return
        }

        synchronized(sessionLock) {
            if (
                closed.get() ||
                !startRequested.get() ||
                !speechProcessor.isReady()
            ) {
                return
            }

            if (audioInput?.isRunning() == true) {
                return
            }

            val input = LiraLiveAudioInput(
                context = appContext,
                onAudioFrame = { samples ->
                    if (
                        !closed.get() &&
                        startRequested.get()
                    ) {
                        speechProcessor.acceptAudioFrame(samples)
                    }
                },
                onError = { message ->
                    handleAudioError(message)
                }
            )

            audioInput = input

            val started = input.start()

            if (!started) {
                audioInput = null
                startRequested.set(false)

                notifyMain {
                    onStatus("No se pudo iniciar la escucha de LIRA LIVE.")
                }
            } else {
                notifyMain {
                    onStatus("LIRA LIVE está escuchando.")
                }
            }
        }
    }

    /**
     * Comprueba la preparación del reconocedor.
     */
    private fun speechProcessorIsReady(): Boolean {
        return !closed.get() && speechProcessor.isReady()
    }

    /**
     * Gestiona errores de captura sin bloquear
     * el hilo de audio.
     */
    private fun handleAudioError(message: String) {
        if (closed.get()) {
            return
        }

        startRequested.set(false)

        notifyMain {
            onError(message)
        }

        val input = synchronized(sessionLock) {
            val current = audioInput
            audioInput = null
            current
        }

        input?.stop()
    }

    /**
     * Entrega las notificaciones en el hilo principal.
     */
    private fun notifyMain(callback: () -> Unit) {
        if (closed.get()) {
            return
        }

        mainHandler.post {
            if (!closed.get()) {
                try {
                    callback()
                } catch (_: Exception) {
                    // Un observador no debe detener LIRA LIVE.
                }
            }
        }
    }

    /**
     * Libera todos los recursos de la sesión.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        startRequested.set(false)

        val input = synchronized(sessionLock) {
            val current = audioInput
            audioInput = null
            current
        }

        try {
            input?.stop()
        } catch (_: Exception) {
            // Liberación defensiva del micrófono.
        }

        speechProcessor.close()
    }
}
