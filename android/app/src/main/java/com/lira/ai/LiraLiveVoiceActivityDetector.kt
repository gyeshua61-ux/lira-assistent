package com.lira.ai

import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Detecta automáticamente los turnos de voz de LIRA LIVE.
 *
 * Recibe audio PCM de 16 kHz en bloques pequeños.
 * Conserva audio previo al inicio de voz.
 * Utiliza umbrales adaptativos para reducir falsos positivos
 * provocados por ruido ambiental.
 *
 * El audio temporal permanece únicamente en memoria.
 */
class LiraLiveVoiceActivityDetector(
    private val onSpeechStarted: () -> Unit,
    private val onSpeechEnded: (FloatArray) -> Unit
) : AutoCloseable {

    companion object {
        private const val SAMPLE_RATE = 16_000

        // Conserva el inicio de las palabras.
        private const val PRE_ROLL_MS = 200

        // Exige voz sostenida antes de abrir un turno.
        private const val START_CONFIRM_MS = 100

        // Reduce la espera después de terminar de hablar.
        private const val END_SILENCE_MS = 480

        private const val MAX_SPEECH_MS = 25_000

        // Umbrales mínimos de detección.
        private const val MIN_START_RMS = 0.013f
        private const val MIN_END_RMS = 0.007f
        private const val MIN_PEAK = 0.018f

        // Adaptación al ruido ambiental.
        private const val NOISE_FLOOR_MIN = 0.0005f
        private const val NOISE_FLOOR_MAX = 0.050f
        private const val NOISE_ADAPTATION = 0.08f

        // Multiplicadores para diferenciar voz de ambiente.
        private const val START_NOISE_MULTIPLIER = 3.0f
        private const val END_NOISE_MULTIPLIER = 1.7f
        private const val PEAK_NOISE_MULTIPLIER = 4.0f
    }

    private val callbackExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(
                runnable,
                "LIRA-LIVE-VAD-CALLBACK"
            ).apply {
                isDaemon = true
            }
        }

    private val closed = AtomicBoolean(false)

    private val preRoll = ArrayDeque<FloatArray>()
    private val candidateFrames = mutableListOf<FloatArray>()
    private val speechFrames = mutableListOf<FloatArray>()

    private var preRollSamples = 0
    private var candidateSamples = 0
    private var speechSamples = 0
    private var silenceSamples = 0

    private var speaking = false

    // Estimación dinámica del ruido ambiental.
    private var noiseFloorRms = 0.003f

    private val startConfirmSamples =
        SAMPLE_RATE * START_CONFIRM_MS / 1000

    private val endSilenceSamples =
        SAMPLE_RATE * END_SILENCE_MS / 1000

    private val maximumSpeechSamples =
        SAMPLE_RATE * MAX_SPEECH_MS / 1000

    private val preRollLimitSamples =
        SAMPLE_RATE * PRE_ROLL_MS / 1000

    /**
     * Recibe un bloque PCM mono normalizado entre -1 y 1.
     *
     * Se ejecuta desde el hilo de captura.
     * El procesamiento se mantiene ligero para no bloquear
     * la entrada del micrófono.
     */
    @Synchronized
    fun accept(samples: FloatArray) {
        if (closed.get() || samples.isEmpty()) {
            return
        }

        val frame = samples.copyOf()

        var energy = 0.0
        var peak = 0.0f

        for (sample in frame) {
            if (!sample.isFinite()) {
                return
            }

            val value = sample.coerceIn(-1.0f, 1.0f)
            val absolute = abs(value)

            energy += value.toDouble() * value.toDouble()

            if (absolute > peak) {
                peak = absolute
            }
        }

        val rms = sqrt(
            energy / frame.size.toDouble()
        ).toFloat()

        if (speaking) {
            processActiveSpeech(frame, rms)
        } else {
            processWaitingSpeech(frame, rms, peak)
        }
    }

    /**
     * Detecta el comienzo de voz.
     *
     * Exige:
     * - Energía superior al ruido ambiental.
     * - Pico de señal suficiente.
     * - Persistencia durante varios bloques.
     *
     * Esto reduce activaciones por golpes, clics y ruido breve.
     */
    private fun processWaitingSpeech(
        frame: FloatArray,
        rms: Float,
        peak: Float
    ) {
        val startThreshold = maxOf(
            MIN_START_RMS,
            noiseFloorRms * START_NOISE_MULTIPLIER
        )

        val peakThreshold = maxOf(
            MIN_PEAK,
            noiseFloorRms * PEAK_NOISE_MULTIPLIER
        )

        val voiceDetected =
            rms >= startThreshold &&
                peak >= peakThreshold

        if (voiceDetected) {
            candidateFrames.add(frame)
            candidateSamples += frame.size

            if (candidateSamples >= startConfirmSamples) {
                beginSpeech()
            }

            return
        }

        /*
         * Si la señal no mantiene los requisitos,
         * se considera ruido candidato y se incorpora
         * gradualmente a la estimación ambiental.
         */
        if (candidateFrames.isNotEmpty()) {
            for (candidate in candidateFrames) {
                addPreRoll(candidate)
            }

            candidateFrames.clear()
            candidateSamples = 0
        }

        addPreRoll(frame)
        updateNoiseFloor(rms)
    }

    /**
     * Abre un nuevo turno de voz.
     */
    private fun beginSpeech() {
        if (speaking || closed.get()) {
            return
        }

        speaking = true
        speechSamples = 0
        silenceSamples = 0

        // Recupera el audio inmediatamente anterior a la voz.
        for (previousFrame in preRoll) {
            addSpeechFrame(previousFrame)
        }

        preRoll.clear()
        preRollSamples = 0

        // Incorpora los bloques que confirmaron la voz.
        for (candidate in candidateFrames) {
            addSpeechFrame(candidate)
        }

        candidateFrames.clear()
        candidateSamples = 0

        callbackExecutor.execute {
            if (!closed.get()) {
                safelyNotifySpeechStarted()
            }
        }
    }

    /**
     * Procesa el audio mientras existe un turno activo.
     */
    private fun processActiveSpeech(
        frame: FloatArray,
        rms: Float
    ) {
        addSpeechFrame(frame)

        val endThreshold = maxOf(
            MIN_END_RMS,
            noiseFloorRms * END_NOISE_MULTIPLIER
        )

        if (rms < endThreshold) {
            silenceSamples += frame.size
        } else {
            silenceSamples = 0
        }

        val silenceReached =
            silenceSamples >= endSilenceSamples

        val maximumReached =
            speechSamples >= maximumSpeechSamples

        if (silenceReached || maximumReached) {
            finishSpeech()
        }
    }

    /**
     * Conserva una pequeña ventana de audio previo.
     */
    private fun addPreRoll(frame: FloatArray) {
        preRoll.addLast(frame)
        preRollSamples += frame.size

        while (
            preRoll.isNotEmpty() &&
            preRollSamples > preRollLimitSamples
        ) {
            val removed = preRoll.removeFirst()
            preRollSamples -= removed.size
        }
    }

    /**
     * Agrega audio al turno actual.
     */
    private fun addSpeechFrame(frame: FloatArray) {
        speechFrames.add(frame)
        speechSamples += frame.size
    }

    /**
     * Actualiza la estimación del ruido ambiental.
     *
     * La adaptación evita que un umbral fijo funcione
     * mal cuando cambia el ambiente del micrófono.
     */
    private fun updateNoiseFloor(rms: Float) {
        if (!rms.isFinite() || rms < 0f) {
            return
        }

        noiseFloorRms = (
            noiseFloorRms * (1.0f - NOISE_ADAPTATION) +
                rms * NOISE_ADAPTATION
            ).coerceIn(
                NOISE_FLOOR_MIN,
                NOISE_FLOOR_MAX
            )
    }

    /**
     * Cierra el turno y entrega el audio al reconocedor.
     */
    private fun finishSpeech() {
        if (!speaking || speechFrames.isEmpty()) {
            resetSpeechState()
            return
        }

        val totalSamples = speechFrames.sumOf {
            it.size
        }

        val utterance = FloatArray(totalSamples)

        var offset = 0

        for (frame in speechFrames) {
            frame.copyInto(
                destination = utterance,
                destinationOffset = offset
            )

            offset += frame.size
        }

        resetSpeechState()

        if (closed.get() || utterance.isEmpty()) {
            return
        }

        callbackExecutor.execute {
            if (!closed.get()) {
                safelyNotifySpeechEnded(utterance)
            }
        }
    }

    /**
     * Reinicia el estado del turno.
     *
     * La estimación del ruido se conserva entre turnos
     * para evitar recalibrar desde cero continuamente.
     */
    private fun resetSpeechState() {
        speaking = false
        silenceSamples = 0
        speechSamples = 0

        speechFrames.clear()

        candidateFrames.clear()
        candidateSamples = 0

        preRoll.clear()
        preRollSamples = 0
    }

    /**
     * Descarta el turno incompleto y reinicia la detección.
     */
    @Synchronized
    fun reset() {
        if (closed.get()) {
            return
        }

        resetSpeechState()
    }

    /**
     * Indica si actualmente existe un turno de voz activo.
     */
    @Synchronized
    fun isSpeechActive(): Boolean {
        return speaking
    }

    /**
     * Notifica el inicio sin permitir que un callback
     * interrumpa el procesamiento de audio.
     */
    private fun safelyNotifySpeechStarted() {
        try {
            onSpeechStarted()
        } catch (_: Exception) {
            // Un observador no debe interrumpir el audio.
        }
    }

    /**
     * Entrega el turno completo al procesador de voz.
     */
    private fun safelyNotifySpeechEnded(samples: FloatArray) {
        try {
            onSpeechEnded(samples)
        } catch (_: Exception) {
            // Un observador no debe interrumpir el motor.
        }
    }

    /**
     * Libera el detector y su hilo de callbacks.
     */
    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        resetSpeechState()
        callbackExecutor.shutdown()
    }
}
