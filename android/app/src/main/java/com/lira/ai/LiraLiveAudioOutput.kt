package com.lira.ai

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Salida de audio progresiva para LIRA LIVE.
 *
 * Reproduce fragmentos PCM sin esperar a recibir
 * la respuesta de voz completa.
 *
 * Formato:
 * - PCM signed 16-bit little-endian.
 * - 24 kHz.
 * - Mono.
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

    private val framesWritten = AtomicLong(0L)

    private val startLock = Any()

    /**
     * Inicia una nueva reproducción progresiva.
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

                framesWritten.set(0L)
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

            framesWritten.addAndGet(
                written.toLong() / BYTES_PER_SAMPLE
            )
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
     * Finaliza una respuesta sin descartar el audio pendiente.
     *
     * Espera en segundo plano hasta que AudioTrack
     * haya reproducido los fotogramas escritos.
     *
     * Si ocurre una interrupción mientras espera,
     * stop() toma el control y cancela este drenaje.
     */
    fun finish() {
        if (closed.get()) {
            return
        }

        val track = trackReference.get() ?: return
        val targetFrames = framesWritten.get()

        Thread({
            try {
                while (
                    !closed.get() &&
                    trackReference.get() === track &&
                    track.playState == AudioTrack.PLAYSTATE_PLAYING
                ) {
                    val playedFrames = Integer.toUnsignedLong(
                        track.playbackHeadPosition
                    )

                    if (playedFrames >= targetFrames) {
                        break
                    }

                    Thread.sleep(10L)
                }

                if (
                    trackReference.compareAndSet(track, null)
                ) {
                    safelyReleaseAfterDrain(track)
                }

            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                if (trackReference.compareAndSet(track, null)) {
                    safelyReleaseAfterDrain(track)
                }
            }
        }, "LIRA-LIVE-AUDIO-DRAIN").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Interrumpe inmediatamente la reproducción.
     *
     * Descarta el audio pendiente y libera AudioTrack.
     */
    fun stop() {
        val track = trackReference.getAndSet(null)
            ?: return

        safelyRelease(track)
    }

    /**
     * Libera definitivamente el componente.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        val track = trackReference.getAndSet(null)

        safelyRelease(track)
    }

    /**
     * Libera AudioTrack después de terminar la reproducción.
     *
     * No ejecuta flush ni pause: el audio ya fue drenado.
     */
    private fun safelyReleaseAfterDrain(track: AudioTrack?) {
        if (track == null) {
            return
        }

        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop()
            }
        } catch (_: Exception) {
            // El dispositivo puede haberse detenido.
        }

        try {
            track.release()
        } catch (_: Exception) {
            // Liberación defensiva.
        }
    }

    /**
     * Detiene y libera AudioTrack descartando el búfer.
     *
     * Se reserva para interrupciones y cierre inmediato.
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
