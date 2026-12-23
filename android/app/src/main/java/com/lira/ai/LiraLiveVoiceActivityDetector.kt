
package com.lira.ai

import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Detecta automáticamente los turnos de voz de LIRA LIVE.
 *
 * Recibe audio PCM de 16 kHz en bloques pequeños.
 * Conserva unos milisegundos previos al inicio de voz.
 * Finaliza el turno cuando detecta silencio suficiente.
 *
 * No crea archivos ni utiliza una grabadora.
 * El audio temporal permanece únicamente en memoria.
 */
class LiraLiveVoiceActivityDetector(
    private val onSpeechStarted: () -> Unit,
    private val onSpeechEnded: (FloatArray) -> Unit
) : AutoCloseable {

    companion object {
        private const val SAMPLE_RATE = 16_000

        private const val PRE_ROLL_MS = 200
        private const val START_CONFIRM_MS = 60
        private const val END_SILENCE_MS = 700
        private const val MAX_SPEECH_MS = 25_000

        private const val MIN_START_RMS = 0.010f
        private const val MIN_END_RMS = 0.006f
        private const val MIN_PEAK = 0.012f

        private const val NOISE_FLOOR_MIN = 0.0005f
        private const val NOISE_FLOOR_MAX = 0.025f

        private const val NOISE_ADAPTATION = 0.05f
    }

    private val callbackExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "LIRA-LIVE-VAD-CALLBACK").apply {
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
     * Entrega un bloque PCM mono normalizado entre -1 y 1.
     *
     * Este método debe recibir los bloques directamente
     * desde LiraLiveAudioInput.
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
            val absolute = kotlin.math.abs(value)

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

    private fun processWaitingSpeech(
        frame: FloatArray,
        rms: Float,
        peak: Float
    ) {
        val startThreshold = maxOf(
            MIN_START_RMS,
            noiseFloorRms * 3.0f
        )

        val voiceDetected =
            rms >= startThreshold && peak >= MIN_PEAK

        if (voiceDetected) {
            candidateFrames.add(frame)
            candidateSamples += frame.size

            if (candidateSamples >= startConfirmSamples) {
                beginSpeech()
            }

            return
        }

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

    private fun beginSpeech() {
        if (speaking || closed.get()) {
            return
        }

        speaking = true
        speechSamples = 0
        silenceSamples = 0

        for (previousFrame in preRoll) {
            addSpeechFrame(previousFrame)
        }

        preRoll.clear()
        preRollSamples = 0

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

    private fun processActiveSpeech(
        frame: FloatArray,
        rms: Float
    ) {
        addSpeechFrame(frame)

        val endThreshold = maxOf(
            MIN_END_RMS,
            noiseFloorRms * 1.8f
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

    private fun addSpeechFrame(frame: FloatArray) {
        speechFrames.add(frame)
        speechSamples += frame.size
    }

    private fun updateNoiseFloor(rms: Float) {
        noiseFloorRms = (
            noiseFloorRms * (1.0f - NOISE_ADAPTATION) +
                rms * NOISE_ADAPTATION
            ).coerceIn(
                NOISE_FLOOR_MIN,
                NOISE_FLOOR_MAX
            )
    }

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

    private fun safelyNotifySpeechStarted() {
        try {
            onSpeechStarted()
        } catch (_: Exception) {
            // Un observador no debe interrumpir el audio.
        }
    }

    private fun safelyNotifySpeechEnded(samples: FloatArray) {
        try {
            onSpeechEnded(samples)
        } catch (_: Exception) {
            // Un observador no debe interrumpir el motor.
        }
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }

        resetSpeechState()
        callbackExecutor.shutdown()
    }
}
