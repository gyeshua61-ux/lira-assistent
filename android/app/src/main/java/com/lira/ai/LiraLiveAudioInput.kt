package com.lira.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Entrada de audio en tiempo real para LIRA LIVE.
 *
 * No almacena audio ni crea archivos.
 * Emite fragmentos PCM mono de 16 kHz para el reconocedor streaming.
 */
class LiraLiveAudioInput(
    context: Context,
    private val onAudioFrame: (FloatArray) -> Unit,
    private val onError: (String) -> Unit
) {

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNEL_COUNT = 1
        const val FRAME_SAMPLES = 320

        private const val FRAME_DURATION_MS = 20
        private const val BYTES_PER_SAMPLE = 2
    }

    private val appContext = context.applicationContext

    private val running = AtomicBoolean(false)
    private val recorderReference = AtomicReference<AudioRecord?>(null)

    @Volatile
    private var captureThread: Thread? = null

    /**
     * Inicia la escucha continua.
     *
     * Devuelve true cuando AudioRecord ha iniciado correctamente.
     * Devuelve false si no puede iniciar la captura.
     */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(): Boolean {
        if (running.get()) {
            return true
        }

        if (
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            reportError("LIRA LIVE necesita permiso para utilizar el micrófono.")
            return false
        }

        val minimumBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minimumBufferSize <= 0) {
            reportError("El dispositivo no admite la configuración de audio de LIRA LIVE.")
            return false
        }

        val frameBytes = FRAME_SAMPLES * BYTES_PER_SAMPLE
        val bufferSize = maxOf(
            minimumBufferSize,
            frameBytes * 8
        )

        var recorder: AudioRecord? = null

        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                reportError("No se pudo inicializar el micrófono.")
                return false
            }

            recorder.startRecording()

            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release()
                reportError("El micrófono no pudo iniciar la escucha.")
                return false
            }

            recorderReference.set(recorder)
            running.set(true)

            val activeRecorder = recorder

            captureThread = Thread(
                {
                    captureLoop(activeRecorder)
                },
                "LIRA-LIVE-AUDIO"
            ).apply {
                start()
            }

            return true

        } catch (error: SecurityException) {
            running.set(false)
            recorderReference.set(null)
            safelyRelease(recorder)
            reportError("Android no autorizó el acceso al micrófono.")
            return false

        } catch (error: Exception) {
            running.set(false)
            recorderReference.set(null)
            safelyRelease(recorder)
            reportError(
                error.message ?: "No se pudo iniciar el audio de LIRA LIVE."
            )
            return false
        }
    }

    /**
     * Detiene la escucha sin guardar ni procesar una grabación.
     */
    @Synchronized
    fun stop() {
        running.set(false)

        val recorder = recorderReference.get()

        try {
            if (
                recorder != null &&
                recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
            ) {
                recorder.stop()
            }
        } catch (_: IllegalStateException) {
            // El hilo de captura puede haber detenido el dispositivo.
        } catch (_: SecurityException) {
            // El permiso pudo revocarse durante la sesión.
        }

        val worker = captureThread

        if (
            worker != null &&
            worker !== Thread.currentThread()
        ) {
            try {
                worker.join(1_500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        captureThread = null

        // Si el hilo terminó, su bloque finally ya liberó el dispositivo.
        // Si continúa activo, no se libera desde otro hilo.
        if (worker == null || !worker.isAlive) {
            recorderReference.set(null)
        }
    }

    /**
     * Indica si la entrada de audio permanece activa.
     */
    fun isRunning(): Boolean {
        return running.get()
    }

    private fun captureLoop(recorder: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)

        val pcmBuffer = ShortArray(FRAME_SAMPLES)

        try {
            while (running.get()) {
                val samplesRead = recorder.read(
                    pcmBuffer,
                    0,
                    pcmBuffer.size,
                    AudioRecord.READ_BLOCKING
                )

                when {
                    samplesRead > 0 -> {
                        val frame = FloatArray(samplesRead)

                        for (index in 0 until samplesRead) {
                            frame[index] = (
                                pcmBuffer[index].toFloat() / 32768.0f
                            ).coerceIn(-1.0f, 1.0f)
                        }

                        try {
                            onAudioFrame(frame)
                        } catch (error: Exception) {
                            reportError(
                                error.message
                                    ?: "Error procesando un fragmento de audio."
                            )
                            running.set(false)
                        }
                    }

                    samplesRead == AudioRecord.ERROR_DEAD_OBJECT -> {
                        reportError("Android cerró inesperadamente el dispositivo de audio.")
                        running.set(false)
                    }

                    samplesRead == AudioRecord.ERROR_INVALID_OPERATION -> {
                        if (running.get()) {
                            reportError("La operación de captura de audio dejó de ser válida.")
                        }
                        running.set(false)
                    }

                    samplesRead == AudioRecord.ERROR_BAD_VALUE -> {
                        reportError("Android rechazó el bloque de audio solicitado.")
                        running.set(false)
                    }

                    samplesRead < 0 -> {
                        reportError("Error de lectura del micrófono: $samplesRead")
                        running.set(false)
                    }

                    else -> {
                        // Una lectura vacía no finaliza la sesión.
                        Thread.yield()
                    }
                }
            }

        } catch (error: Exception) {
            if (running.get()) {
                reportError(
                    error.message ?: "Se interrumpió la captura de LIRA LIVE."
                )
            }

        } finally {
            running.set(false)
            recorderReference.compareAndSet(recorder, null)
            safelyRelease(recorder)
        }
    }

    private fun safelyRelease(recorder: AudioRecord?) {
        if (recorder == null) {
            return
        }

        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Exception) {
            // Liberación defensiva.
        }

        try {
            recorder.release()
        } catch (_: Exception) {
            // El recurso pudo haber sido liberado anteriormente.
        }
    }

    private fun reportError(message: String) {
        try {
            onError(message)
        } catch (_: Exception) {
            // Los errores del observador no deben bloquear el motor de audio.
        }
    }
}
