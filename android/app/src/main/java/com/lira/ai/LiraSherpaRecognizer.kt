
package com.lira.ai

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import java.io.File

/**
 * Reconocimiento local de voz de LIRA.
 *
 * Modelo:
 * sherpa-onnx-nemo-fast-conformer-ctc-es-1424-int8
 *
 * Entrada:
 * PCM FloatArray normalizado entre -1.0 y 1.0.
 * Frecuencia: 16000 Hz.
 */
class LiraSherpaRecognizer(
    modelDirectory: File,
    private val sampleRate: Int = 16000,
    numThreads: Int = 2
) {

    companion object {
        private const val MODEL_FILE = "model.int8.onnx"
        private const val TOKENS_FILE = "tokens.txt"

        private const val MIN_MODEL_BYTES =
            1024L * 1024L

        private const val MAX_MODEL_BYTES =
            500L * 1024L * 1024L

        private const val MIN_TOKENS_BYTES = 1024L

        private const val MIN_AUDIO_SECONDS = 0.5f

        private const val MIN_SIGNAL_PEAK = 0.0005f
        private const val MIN_SIGNAL_RMS = 0.00015
    }

    private var recognizer: OfflineRecognizer? = null

    init {
        require(sampleRate == 16000) {
            "El reconocimiento requiere audio a 16000 Hz."
        }

        require(numThreads in 1..4) {
            "El número de hilos del reconocedor no es válido."
        }

        require(modelDirectory.isDirectory) {
            "No se encontró el directorio del modelo de voz."
        }

        val modelFile = File(modelDirectory, MODEL_FILE)
        val tokensFile = File(modelDirectory, TOKENS_FILE)

        require(
            modelFile.isFile &&
                modelFile.length() in MIN_MODEL_BYTES..MAX_MODEL_BYTES
        ) {
            "El archivo model.int8.onnx no es válido."
        }

        require(
            tokensFile.isFile &&
                tokensFile.length() >= MIN_TOKENS_BYTES
        ) {
            "El archivo tokens.txt no es válido."
        }

        val nemoConfig =
            OfflineNemoEncDecCtcModelConfig.builder()
                .setModel(modelFile.absolutePath)
                .build()

        val modelConfig =
            OfflineModelConfig.builder()
                .setNemo(nemoConfig)
                .setTokens(tokensFile.absolutePath)
                .setNumThreads(numThreads)
                .setProvider("cpu")
                .setDebug(false)
                .build()

        val featureConfig =
            FeatureConfig.builder()
                .setSampleRate(sampleRate)
                .setFeatureDim(80)
                .setDither(0.0f)
                .build()

        val config =
            OfflineRecognizerConfig.builder()
                .setFeatureConfig(featureConfig)
                .setOfflineModelConfig(modelConfig)
                .setDecodingMethod("greedy_search")
                .build()

        recognizer = OfflineRecognizer(config)
    }

    @Synchronized
    fun transcribe(samples: FloatArray): String {
        require(samples.isNotEmpty()) {
            "No se recibió audio para reconocer."
        }

        val minimumSamples =
            (sampleRate * MIN_AUDIO_SECONDS).toInt()

        require(samples.size >= minimumSamples) {
            "El audio es demasiado corto para reconocerlo."
        }

        val activeRecognizer = recognizer
            ?: throw IllegalStateException(
                "El reconocedor local no está inicializado."
            )

        var peak = 0.0f
        var energy = 0.0

        for (sample in samples) {
            require(sample.isFinite()) {
                "El audio contiene muestras no válidas."
            }

            val absoluteValue = kotlin.math.abs(sample)

            if (absoluteValue > peak) {
                peak = absoluteValue
            }

            val normalized = sample.coerceIn(-1.0f, 1.0f)
            energy += normalized.toDouble() * normalized.toDouble()
        }

        val rms = kotlin.math.sqrt(
            energy / samples.size.toDouble()
        )

        if (
            peak < MIN_SIGNAL_PEAK ||
            rms < MIN_SIGNAL_RMS
        ) {
            throw IllegalStateException(
                "No se detectó voz suficiente en la grabación."
            )
        }

        val cleanSamples = FloatArray(samples.size) { index ->
            samples[index].coerceIn(-1.0f, 1.0f)
        }

        var stream: OfflineStream? = null

        try {
            stream = activeRecognizer.createStream()

            stream.acceptWaveform(
                cleanSamples,
                sampleRate
            )

            activeRecognizer.decode(stream)

            return activeRecognizer
                .getResult(stream)
                .text
                .trim()
        } finally {
            try {
                stream?.release()
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun release() {
        val activeRecognizer = recognizer
        recognizer = null

        try {
            activeRecognizer?.release()
        } catch (_: Exception) {
        }
    }
}
