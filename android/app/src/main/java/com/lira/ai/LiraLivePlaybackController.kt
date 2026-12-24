package com.lira.ai

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Controla los turnos de reproducción de LIRA LIVE.
 *
 * Coordina la salida PCM progresiva y permite interrumpir
 * una respuesta sin permitir que fragmentos antiguos
 * contaminen una reproducción nueva.
 *
 * No utiliza archivos ni grabadoras.
 */
class LiraLivePlaybackController(
    sampleRate: Int = LiraLiveAudioOutput.DEFAULT_SAMPLE_RATE
) : AutoCloseable {

    private val output = LiraLiveAudioOutput(sampleRate)

    private val closed = AtomicBoolean(false)

    private val generation = AtomicLong(0L)

    private val playbackLock = Any()

    /**
     * Inicia un nuevo turno de reproducción.
     *
     * Cualquier turno anterior queda invalidado.
     *
     * Devuelve un identificador exclusivo del turno.
     * Devuelve null si no se pudo iniciar el audio.
     */
    fun beginPlayback(): Long? {
        if (closed.get()) {
            return null
        }

        synchronized(playbackLock) {
            if (closed.get()) {
                return null
            }

            // Descarta cualquier reproducción anterior.
            output.stop()

            val playbackId = generation.incrementAndGet()

            if (!output.start()) {
                generation.incrementAndGet()
                return null
            }

            return playbackId
        }
    }

    /**
     * Envía un fragmento PCM al turno correspondiente.
     *
     * Los fragmentos de turnos anteriores se descartan.
     *
     * Esta función puede ejecutarse desde el hilo
     * de red que recibe el audio progresivo.
     */
    fun writeAudioChunk(
        playbackId: Long,
        audio: ByteArray,
        offset: Int = 0,
        length: Int = audio.size
    ): Int {
        if (closed.get()) {
            return 0
        }

        if (playbackId != generation.get()) {
            return 0
        }

        if (!output.isPlaying()) {
            return 0
        }

        if (playbackId != generation.get()) {
            return 0
        }

        return output.writePcm16(
            audio = audio,
            offset = offset,
            length = length
        )
    }

    /**
     * Finaliza únicamente el turno indicado.
     *
     * Permite reproducir el audio que ya fue recibido
     * antes de liberar AudioTrack.
     *
     * Una respuesta antigua no puede detener
     * una reproducción que haya comenzado después.
     */
    fun finishPlayback(playbackId: Long) {
        if (closed.get()) {
            return
        }

        synchronized(playbackLock) {
            if (
                closed.get() ||
                playbackId != generation.get()
            ) {
                return
            }

            // Invalida nuevos fragmentos de este turno.
            generation.incrementAndGet()

            // Drena el audio pendiente sin vaciar el búfer.
            output.finish()
        }
    }

    /**
     * Interrumpe la voz actual de LIRA.
     *
     * Invalida inmediatamente el identificador
     * de reproducción y descarta el audio pendiente.
     *
     * Puede llamarse cuando el detector local
     * identifica que el usuario comenzó a hablar.
     */
    fun interruptForUserSpeech() {
        if (closed.get()) {
            return
        }

        synchronized(playbackLock) {
            if (closed.get()) {
                return
            }

            generation.incrementAndGet()

            // La interrupción sí debe ser inmediata.
            output.stop()
        }
    }

    /**
     * Detiene cualquier reproducción activa.
     */
    fun stopPlayback() {
        if (closed.get()) {
            return
        }

        synchronized(playbackLock) {
            if (closed.get()) {
                return
            }

            generation.incrementAndGet()
            output.stop()
        }
    }

    /**
     * Indica si LIRA tiene una salida de audio activa.
     */
    fun isPlaying(): Boolean {
        return !closed.get() && output.isPlaying()
    }

    /**
     * Devuelve el identificador del turno vigente.
     *
     * Permite comprobar si una operación asíncrona
     * todavía pertenece a la respuesta actual.
     */
    fun currentPlaybackId(): Long? {
        if (closed.get() || !output.isPlaying()) {
            return null
        }

        return generation.get()
    }

    /**
     * Libera definitivamente la salida de audio.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        synchronized(playbackLock) {
            generation.incrementAndGet()
            output.close()
        }
    }
}
