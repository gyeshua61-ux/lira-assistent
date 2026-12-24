
package com.lira.ai

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random

/**
 * Motor local OpenVoice V2 INT8.
 *
 * Modelos:
 * assets/lira/voice/clone/openvoice-v2-int8/ref_encoder.onnx
 * assets/lira/voice/clone/openvoice-v2-int8/converter.onnx
 *
 * No utiliza Railway ni servicios TTS externos.
 */
internal class LiraOpenVoiceOnnx(
    context: Context
) : AutoCloseable {

    companion object {
        const val SAMPLE_RATE = 22050
        const val EMBEDDING_SIZE = 256
        const val ENGINE_ID = "lira-openvoice-v2-onnx"

        private const val MODEL_DIRECTORY =
            "lira/voice/clone/openvoice-v2-int8"

        private const val REF_MODEL = "ref_encoder.onnx"
        private const val CONVERTER_MODEL = "converter.onnx"

        private const val NOISE_CHANNELS = 192
        private const val NOISE_SCALE = 0.3
    }

    data class ConversionResult(
        val samples: FloatArray,
        val sampleRate: Int
    )

    private val appContext = context.applicationContext
    private val environment = OrtEnvironment.getEnvironment()

    private val lock = Any()

    private var referenceSession: OrtSession? = null
    private var converterSession: OrtSession? = null

    @Volatile
    private var initialized = false

    /**
     * Copia los modelos desde assets al almacenamiento privado.
     * ONNX Runtime necesita rutas de archivo para crear las sesiones.
     */
    fun initialize() {
        synchronized(lock) {
            if (initialized) return

            val directory = File(
                appContext.filesDir,
                "lira/voice/clone/openvoice-v2-int8"
            )

            if (!directory.exists() && !directory.mkdirs()) {
                error("No se pudo crear el directorio de modelos OpenVoice.")
            }

            val referenceFile = copyAssetIfNeeded(
                "$MODEL_DIRECTORY/$REF_MODEL",
                File(directory, REF_MODEL)
            )

            val converterFile = copyAssetIfNeeded(
                "$MODEL_DIRECTORY/$CONVERTER_MODEL",
                File(directory, CONVERTER_MODEL)
            )

            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setInterOpNumThreads(1)
                setOptimizationLevel(
                    OrtSession.SessionOptions.OptLevel.ALL_OPT
                )
            }

            try {
                referenceSession = environment.createSession(
                    referenceFile.absolutePath,
                    options
                )

                converterSession = environment.createSession(
                    converterFile.absolutePath,
                    options
                )

                validateModelInterfaces()

                initialized = true
            } catch (error: Exception) {
                referenceSession?.close()
                converterSession?.close()

                referenceSession = null
                converterSession = null

                throw IllegalStateException(
                    "No se pudieron inicializar los modelos OpenVoice.",
                    error
                )
            } finally {
                options.close()
            }
        }
    }

    /**
     * Extrae el embedding vocal de una grabación WAV.
     *
     * Resultado: 256 valores Float.
     * Este embedding es el contenido que se guarda como voice.bin.
     */
    fun extractVoiceEmbedding(wavFile: File): FloatArray {
        initialize()

        val spectrogram =
            LiraVoiceAudioProcessor.prepareReference(wavFile)

        return extractEmbedding(
            spectrogram.timeMajor,
            spectrogram.frames
        )
    }

    /**
     * Extrae el embedding de un audio generado por Supertonic.
     * Se utiliza como identidad de origen durante la conversión.
     */
    private fun extractSourceEmbedding(
        spectrogram: LiraVoiceAudioProcessor.Spectrogram
    ): FloatArray {
        return extractEmbedding(
            spectrogram.timeMajor,
            spectrogram.frames
        )
    }

    private fun extractEmbedding(
        timeMajor: FloatArray,
        frames: Int
    ): FloatArray {
        require(frames > 0)
        require(timeMajor.size == frames * 513)

        val session = referenceSession
            ?: error("El codificador OpenVoice no está inicializado.")

        val input = createTensor(
            timeMajor,
            longArrayOf(1, frames.toLong(), 513)
        )

        try {
            val result = session.run(
                mapOf("spec" to input)
            )

            try {
                val output = result[0] as OnnxTensor
                val embedding = readFloatTensor(output)

                require(embedding.size == EMBEDDING_SIZE) {
                    "El codificador devolvió un embedding inválido."
                }

                return embedding
            } finally {
                result.close()
            }
        } finally {
            input.close()
        }
    }

    /**
     * Convierte el audio de Supertonic al timbre seleccionado.
     *
     * sourceSamples:
     * Audio FloatArray producido por Supertonic.
     *
     * sourceSampleRate:
     * Frecuencia real del audio producido por Supertonic.
     *
     * targetEmbedding:
     * Embedding de 256 valores extraído de la voz personalizada.
     */
    fun convert(
        sourceSamples: FloatArray,
        sourceSampleRate: Int,
        targetEmbedding: FloatArray,
        seed: Long = 0L
    ): ConversionResult {
        initialize()

        require(targetEmbedding.size == EMBEDDING_SIZE) {
            "El perfil vocal seleccionado no contiene 256 valores."
        }

        val prepared = LiraVoiceAudioProcessor.prepareSource(
            sourceSamples,
            sourceSampleRate
        )

        val sourceEmbedding = extractSourceEmbedding(prepared)

        return convertPrepared(
            spectrogram = prepared,
            sourceEmbedding = sourceEmbedding,
            targetEmbedding = targetEmbedding,
            seed = seed
        )
    }

    private fun convertPrepared(
        spectrogram: LiraVoiceAudioProcessor.Spectrogram,
        sourceEmbedding: FloatArray,
        targetEmbedding: FloatArray,
        seed: Long
    ): ConversionResult {
        val session = converterSession
            ?: error("El conversor OpenVoice no está inicializado.")

        val frames = spectrogram.frames

        require(frames > 0)
        require(spectrogram.channelMajor.size == 513 * frames)

        val noise = createNoise(
            channels = NOISE_CHANNELS,
            frames = frames,
            seed = seed
        )

        val specTensor = createTensor(
            spectrogram.channelMajor,
            longArrayOf(1, 513, frames.toLong())
        )

        val noiseTensor = createTensor(
            noise,
            longArrayOf(1, NOISE_CHANNELS.toLong(), frames.toLong())
        )

        val sourceTensor = createTensor(
            sourceEmbedding,
            longArrayOf(1, EMBEDDING_SIZE.toLong(), 1)
        )

        val targetTensor = createTensor(
            targetEmbedding,
            longArrayOf(1, EMBEDDING_SIZE.toLong(), 1)
        )

        try {
            val inputs = mapOf(
                "spec" to specTensor,
                "noise" to noiseTensor,
                "src_se" to sourceTensor,
                "tgt_se" to targetTensor
            )

            val result = synchronized(lock) {
                session.run(inputs)
            }

            try {
                val output = result[0] as OnnxTensor
                val samples = readFloatTensor(output)

                require(samples.isNotEmpty()) {
                    "OpenVoice no produjo audio."
                }

                for (i in samples.indices) {
                    require(samples[i].isFinite()) {
                        "El audio convertido contiene valores inválidos."
                    }
                    samples[i] = samples[i].coerceIn(-1f, 1f)
                }

                return ConversionResult(
                    samples = samples,
                    sampleRate = SAMPLE_RATE
                )
            } finally {
                result.close()
            }
        } finally {
            specTensor.close()
            noiseTensor.close()
            sourceTensor.close()
            targetTensor.close()
        }
    }

    /**
     * Ruido gaussiano reproducible.
     * Forma del modelo: [1, 192, T].
     * Escala de ruido tau = 0.3.
     */
    private fun createNoise(
        channels: Int,
        frames: Int,
        seed: Long
    ): FloatArray {
        val random = Random(seed)
        val output = FloatArray(channels * frames)

        var index = 0

        while (index < output.size) {
            var u1 = random.nextDouble()
            val u2 = random.nextDouble()

            if (u1 < 1e-12) u1 = 1e-12

            val magnitude = kotlin.math.sqrt(
                -2.0 * kotlin.math.ln(u1)
            )

            val angle = 2.0 * Math.PI * u2

            output[index++] =
                (NOISE_SCALE * magnitude * kotlin.math.cos(angle)).toFloat()

            if (index < output.size) {
                output[index++] =
                    (NOISE_SCALE * magnitude * kotlin.math.sin(angle)).toFloat()
            }
        }

        return output
    }

    private fun createTensor(
        values: FloatArray,
        shape: LongArray
    ): OnnxTensor {
        val byteBuffer = ByteBuffer
            .allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())

        val floatBuffer = byteBuffer.asFloatBuffer()
        floatBuffer.put(values)
        floatBuffer.rewind()

        return OnnxTensor.createTensor(
            environment,
            floatBuffer,
            shape
        )
    }

    private fun readFloatTensor(
        tensor: OnnxTensor
    ): FloatArray {
        val buffer: FloatBuffer = tensor.floatBuffer

        val output = FloatArray(buffer.remaining())
        buffer.get(output)

        return output
    }

    /**
     * Comprueba los nombres de entrada antes de aceptar el motor.
     * Evita ejecutar modelos incompatibles silenciosamente.
     */
    private fun validateModelInterfaces() {
        val reference = referenceSession
            ?: error("Falta la sesión del codificador.")

        val converter = converterSession
            ?: error("Falta la sesión del conversor.")

        require("spec" in reference.inputNames) {
            "El codificador no tiene la entrada spec esperada."
        }

        require(
            setOf("spec", "noise", "src_se", "tgt_se")
                .all { it in converter.inputNames }
        ) {
            "Las entradas del conversor no coinciden con OpenVoice V2."
        }
    }

    private fun copyAssetIfNeeded(
        assetPath: String,
        destination: File
    ): File {
        if (destination.exists() && destination.length() > 0L) {
            return destination
        }

        destination.parentFile?.mkdirs()

        val temporary = File(
            destination.parentFile,
            "${destination.name}.tmp"
        )

        try {
            appContext.assets.open(assetPath).use { input ->
                temporary.outputStream().use { output ->
                    input.copyTo(output)
                }
            }

            require(temporary.exists() && temporary.length() > 0L) {
                "El modelo está vacío: $assetPath"
            }

            if (destination.exists()) {
                destination.delete()
            }

            check(temporary.renameTo(destination)) {
                "No se pudo instalar el modelo $assetPath."
            }

            return destination
        } catch (error: Exception) {
            temporary.delete()
            throw IllegalStateException(
                "No se pudo copiar el modelo $assetPath.",
                error
            )
        }
    }

    override fun close() {
        synchronized(lock) {
            referenceSession?.close()
            converterSession?.close()

            referenceSession = null
            converterSession = null
            initialized = false
        }
    }
}
