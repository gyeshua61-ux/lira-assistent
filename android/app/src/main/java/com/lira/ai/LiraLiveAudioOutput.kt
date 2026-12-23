package com.lira.ai

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Salida de audio progresiva para LIRA LIVE.
 *
 * Reproduce fragmentos PCM sin esperar a recibir
 * la respuesta de voz completa.
 *
 * Formato predeterminado:
 * - PCM signed 16-bit little-endian.
 * - 24 kHz.
 * - Mono.
 *
 * No crea archivos temporales ni utiliza reproductores
 * de audio basados en archivos.
 */
class LiraLiveAudioOutput(
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE
) : AutoCloseable {

    companion object {
        const val DEFAULT_SAMPLE_RATE = 24_000

        private const val CHANNEL_COUNT = 1
        private const val BYTES_PER_SAMPLE = 2

        private const val BUFFER_MULTIPLIER = 2
    }

    private val closed = AtomicBoolean(false)

    private val trackReference =
        AtomicReference<AudioTrack?>(null)

    private val startLock = Any()

    /**
     * Inicia una nueva reproducción progresiva.
     *
     * Si ya existe una salida activa, la conserva.
     *
     * Devuelve false si Android no puede inicializar
     * el dispositivo de salida.
     */
    fun start(): Boolean {
        if (closed.get()) {
            return false
        }

        synchronized(startLock) {
            if (closed.get()) {
                return false
            }

            if (trackReference.get() != null) {
                return true
            }

            if (
                sampleRate < 8_000 ||
                sampleRate > 192_000
            ) {
                return false
            }

            val minimumBufferSize = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minimumBufferSize <= 0) {
                return false
            }

            val bufferSize = maxOf(
                minimumBufferSize * BUFFER_MULTIPLIER,
                sampleRate * CHANNEL_COUNT *
                    BYTES_PER_SAMPLE / 5
            )

            var track: AudioTrack? = null

            try {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val format = AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()

                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    safelyRelease(track)
                    return false
                }

                track.play()

                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    safelyRelease(track)
                    return false
                }

                trackReference.set(track)
                track = null

                return true

            } catch (_: Exception) {
                safelyRelease(track)
                return false
            }
        }
    }

    /**
     * Escribe un fragmento PCM en la salida activa.
     *
     * Puede llamarse repetidamente mientras llegan
     * fragmentos de audio desde Railway.
     *
     * Los fragmentos deben contener muestras PCM16
     * little-endian y tener una longitud par.
     *
     * La escritura continúa hasta completar el bloque
     * o hasta que la reproducción sea interrumpida.
     *
     * Devuelve la cantidad de bytes escritos.
     */
    fun writePcm16(
        audio: ByteArray,
        offset: Int = 0,
        length: Int = audio.size
    ): Int {
        if (closed.get()) {
            return 0
        }

        if (
            offset < 0 ||
            length < 0 ||
            offset > audio.size ||
            length > audio.size - offset ||
            length % BYTES_PER_SAMPLE != 0
        ) {
            return 0
        }

        if (length == 0) {
            return 0
        }

        val track = trackReference.get() ?: return 0

        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            return 0
        }

        var totalWritten = 0

        while (
            totalWritten < length &&
            !closed.get() &&
            trackReference.get() === track
        ) {
            val written = try {
                track.write(
                    audio,
                    offset + totalWritten,
                    length - totalWritten,
                    AudioTrack.WRITE_BLOCKING
                )
            } catch (_: Exception) {
                break
            }

            if (written <= 0) {
                break
            }

            totalWritten += written
        }

        return totalWritten
    }

    /**
     * Indica si existe una salida de audio activa.
     */
    fun isPlaying(): Boolean {
        val track = trackReference.get() ?: return false

        return !closed.get() &&
            track.playState == AudioTrack.PLAYSTATE_PLAYING
    }

    /**
     * Interrumpe inmediatamente la reproducción actual.
     *
     * Descarta los fragmentos que permanezcan
     * pendientes en el búfer y libera AudioTrack.
     *
     * El componente puede iniciarse nuevamente
     * mientras no se haya llamado a close().
     */
    fun stop() {
        val track = trackReference.getAndSet(null)
            ?: return

        safelyRelease(track)
    }

    /**
     * Libera definitivamente el componente.
     *
     * Después de close(), no se puede iniciar
     * otra reproducción con esta instancia.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        val track = trackReference.getAndSet(null)

        safelyRelease(track)
    }

    /**
     * Detiene y libera AudioTrack de forma defensiva.
     */
    private fun safelyRelease(track: AudioTrack?) {
        if (track == null) {
            return
        }

        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
            }
        } catch (_: Exception) {
            // El dispositivo puede haberse detenido.
        }

        try {
            track.flush()
        } catch (_: Exception) {
            // El búfer puede no estar disponible.
        }

        try {
            track.stop()
        } catch (_: Exception) {
            // Puede haberse detenido anteriormente.
        }

        try {
            track.release()
        } catch (_: Exception) {
            // Liberación defensiva.
        }
    }
}
