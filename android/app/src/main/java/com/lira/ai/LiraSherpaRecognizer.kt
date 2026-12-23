
package com.lira.ai

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import java.io.File

/**
 * Reconocimiento de voz local de LIRA mediante Sherpa-ONNX.
 *
 * Modelo previsto:
 * sherpa-onnx-nemo-fast-conformer-ctc-es-1424
 *
 * El audio debe llegar como muestras PCM FloatArray
 * normalizadas entre -1.0 y 1.0, a 16000 Hz.
 */
class LiraSherpaRecognizer(
    modelDirectory: File,
    private val sampleRate: Int = 16000,
    numThreads: Int = 2
) {

    companion object {
        private const val MODEL_FILE = "model.onnx"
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
            "No se encontró el modelo de reconocimiento."
        }

        require(tokensFile.isFile && tokensFile.length() > 0L) {
            "No se encontró el archivo de tokens."
        }

        val modelConfig = OfflineModelConfig(
            nemo = OfflineNemoEncDecCtcModelConfig(
                model = modelFile.absolutePath
            ),
            tokens = tokensFile.absolutePath,
            numThreads = numThreads.coerceIn(1, 4),
            provider = "cpu"
        )

        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(
                sampleRate = sampleRate,
                featureDim = 80
            ),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search"
        )

        recognizer = OfflineRecognizer(
            config = config
        )
    }

    /**
     * Convierte muestras PCM en texto.
     */
    @Synchronized
    fun transcribe(samples: FloatArray): String {
        require(samples.isNotEmpty()) {
            "No se recibió audio para reconocer."
        }

        val activeRecognizer = recognizer
            ?: throw IllegalStateException(
                "El reconocedor local de LIRA no está inicializado."
            )

        val cleanSamples = FloatArray(samples.size) { index ->
            samples[index].coerceIn(-1.0f, 1.0f)
        }

        val stream: OfflineStream =
            activeRecognizer.createStream()

        return try {
            stream.acceptWaveform(
                samples = cleanSamples,
                sampleRate = sampleRate
            )

            activeRecognizer.decode(stream)

            activeRecognizer.getResult(stream)
                .text
                .trim()
        } finally {
            stream.release()
        }
    }

    /**
     * Libera los recursos nativos del reconocedor.
     */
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
