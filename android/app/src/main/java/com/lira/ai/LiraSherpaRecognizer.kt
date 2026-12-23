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
    }

    private var recognizer: OfflineRecognizer? = null

    init {
        require(sampleRate == 16000) {
            "El reconocimiento requiere audio a 16000 Hz."
        }

        require(modelDirectory.exists() && modelDirectory.isDirectory) {
            "No se encontró el directorio del modelo de voz."
        }

        val modelFile = File(modelDirectory, MODEL_FILE)
        val tokensFile = File(modelDirectory, TOKENS_FILE)

        require(modelFile.isFile && modelFile.length() > 0L) {
            "No se encontró model.int8.onnx."
        }

        require(tokensFile.isFile && tokensFile.length() > 0L) {
            "No se encontró tokens.txt."
        }

        val nemoConfig =
            OfflineNemoEncDecCtcModelConfig.builder()
                .setModel(modelFile.absolutePath)
                .build()

        val modelConfig =
            OfflineModelConfig.builder()
                .setNemo(nemoConfig)
                .setTokens(tokensFile.absolutePath)
                .setNumThreads(numThreads.coerceIn(1, 4))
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

        val activeRecognizer = recognizer
            ?: throw IllegalStateException(
                "El reconocedor local no está inicializado."
            )

        val cleanSamples = FloatArray(samples.size) { index ->
            samples[index].coerceIn(-1.0f, 1.0f)
        }

        val stream: OfflineStream =
            activeRecognizer.createStream()

        return try {
            stream.acceptWaveform(
                cleanSamples,
                sampleRate
            )

            activeRecognizer.decode(stream)

            activeRecognizer.getResult(stream)
                .text
                .trim()
        } finally {
            stream.release()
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
