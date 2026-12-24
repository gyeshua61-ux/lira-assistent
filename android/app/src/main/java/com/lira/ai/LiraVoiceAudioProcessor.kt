
package com.lira.ai

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Preparación de audio para los modelos OpenVoice V2 ONNX.
 *
 * Entrada:
 * - WAV PCM o WAV Float.
 * - Audio FloatArray generado por Supertonic.
 *
 * Salida:
 * - Audio mono a 22050 Hz.
 * - Espectrograma lineal de 513 bandas.
 *
 * No ejecuta modelos ONNX. Esa responsabilidad corresponde
 * a LiraOpenVoiceOnnx.kt.
 */
internal object LiraVoiceAudioProcessor {

    const val TARGET_SAMPLE_RATE = 22050
    const val FFT_SIZE = 1024
    const val HOP_LENGTH = 256
    const val SPECTRUM_BINS = FFT_SIZE / 2 + 1

    private const val MIN_AUDIO_SECONDS = 1.0
    private const val MAX_AUDIO_SECONDS = 60.0
    private const val RESAMPLE_RADIUS = 24

    data class Audio(
        val samples: FloatArray,
        val sampleRate: Int
    ) {
        val durationSeconds: Double
            get() = samples.size.toDouble() / sampleRate
    }

    data class Spectrogram(
        val frames: Int,
        val bins: Int,
        /**
         * Forma lógica [1, T, 513].
         * Adecuado para ref_encoder.onnx.
         */
        val timeMajor: FloatArray,
        /**
         * Forma lógica [1, 513, T].
         * Adecuado para converter.onnx.
         */
        val channelMajor: FloatArray
    )

    /**
     * Lee WAV PCM de 16, 24 o 32 bits y WAV Float de 32 bits.
     * Convierte canales estéreo a mono.
     */
    fun loadWav(file: File): Audio {
        require(file.exists() && file.isFile) {
            "No se encontró el archivo WAV."
        }

        val bytes = file.readBytes()

        require(bytes.size >= 44) {
            "El archivo WAV está incompleto."
        }

        val buffer = ByteBuffer.wrap(bytes)
            .order(ByteOrder.LITTLE_ENDIAN)

        require(readAscii(buffer, 0, 4) == "RIFF") {
            "El archivo no tiene cabecera RIFF."
        }

        require(readAscii(buffer, 8, 4) == "WAVE") {
            "El archivo no es WAV."
        }

        var offset = 12
        var audioFormat = -1
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = readAscii(buffer, offset, 4)
            val chunkSize = buffer.getInt(offset + 4)
                .toLong() and 0xffffffffL

            val contentOffset = offset + 8

            require(chunkSize <= Int.MAX_VALUE) {
                "El archivo WAV es demasiado grande."
            }

            val size = chunkSize.toInt()

            require(contentOffset.toLong() + size <= bytes.size) {
                "El archivo WAV contiene un bloque incompleto."
            }

            when (chunkId) {
                "fmt " -> {
                    require(size >= 16) {
                        "Formato WAV inválido."
                    }

                    audioFormat = buffer.getShort(contentOffset)
                        .toInt() and 0xffff

                    channels = buffer.getShort(contentOffset + 2)
                        .toInt() and 0xffff

                    sampleRate = buffer.getInt(contentOffset + 4)

                    bitsPerSample = buffer.getShort(contentOffset + 14)
                        .toInt() and 0xffff

                    // WAV extensible: tomar el subformato real.
                    if (audioFormat == 0xfffe && size >= 40) {
                        audioFormat = buffer.getShort(contentOffset + 24)
                            .toInt() and 0xffff
                    }
                }

                "data" -> {
                    dataOffset = contentOffset
                    dataSize = size
                }
            }

            offset = contentOffset + size + (size and 1)
        }

        require(channels in 1..2) {
            "El WAV debe tener uno o dos canales."
        }

        require(sampleRate in 8000..192000) {
            "Frecuencia de muestreo WAV no compatible."
        }

        require(dataOffset >= 0 && dataSize > 0) {
            "El WAV no contiene audio."
        }

        require(
            (audioFormat == 1 && bitsPerSample in listOf(16, 24, 32)) ||
                (audioFormat == 3 && bitsPerSample == 32)
        ) {
            "Formato WAV no compatible. Se admite PCM 16/24/32 o Float32."
        }

        val bytesPerSample = bitsPerSample / 8
        val frameSize = bytesPerSample * channels

        require(frameSize > 0 && dataSize >= frameSize) {
            "El bloque de audio WAV está vacío."
        }

        val frameCount = dataSize / frameSize
        val mono = FloatArray(frameCount)

        var position = dataOffset

        for (frame in 0 until frameCount) {
            var sum = 0f

            for (channel in 0 until channels) {
                val sample = when {
                    audioFormat == 3 -> {
                        buffer.getFloat(position)
                    }

                    bitsPerSample == 16 -> {
                        buffer.getShort(position).toFloat() / 32768f
                    }

                    bitsPerSample == 24 -> {
                        readPcm24(buffer, position)
                    }

                    else -> {
                        buffer.getInt(position).toDouble()
                            .div(2147483648.0).toFloat()
                    }
                }

                sum += sample.coerceIn(-1f, 1f)
                position += bytesPerSample
            }

            mono[frame] = sum / channels
        }

        return validateAndPrepare(
            samples = mono,
            sampleRate = sampleRate,
            enforceDuration = true
        )
    }

    /**
     * Prepara una grabación de referencia para extraer el embedding.
     */
    fun prepareReference(file: File): Spectrogram {
        val audio = loadWav(file)
        return createSpectrogram(audio.samples)
    }

    /**
     * Prepara el audio producido por Supertonic para convertir su timbre.
     */
    fun prepareSource(
        samples: FloatArray,
        sampleRate: Int
    ): Spectrogram {
        val audio = validateAndPrepare(
            samples = samples,
            sampleRate = sampleRate,
            enforceDuration = false
        )

        return createSpectrogram(audio.samples)
    }

    /**
     * Devuelve audio mono a 22050 Hz.
     */
    fun prepareAudio(
        samples: FloatArray,
        sampleRate: Int
    ): Audio {
        return validateAndPrepare(
            samples = samples,
            sampleRate = sampleRate,
            enforceDuration = false
        )
    }

    private fun validateAndPrepare(
        samples: FloatArray,
        sampleRate: Int,
        enforceDuration: Boolean
    ): Audio {
        require(sampleRate in 8000..192000) {
            "Frecuencia de audio no compatible."
        }

        require(samples.isNotEmpty()) {
            "No hay muestras de audio."
        }

        val duration = samples.size.toDouble() / sampleRate

        if (enforceDuration) {
            require(duration >= MIN_AUDIO_SECONDS) {
                "La grabación debe durar al menos un segundo."
            }

            require(duration <= MAX_AUDIO_SECONDS) {
                "La grabación supera el máximo de 60 segundos."
            }
        }

        val clean = FloatArray(samples.size)

        var energy = 0.0

        for (i in samples.indices) {
            val value = samples[i]

            require(value.isFinite()) {
                "El audio contiene valores inválidos."
            }

            val safe = value.coerceIn(-1f, 1f)
            clean[i] = safe
            energy += safe.toDouble() * safe
        }

        val rms = sqrt(energy / clean.size)

        require(rms >= 0.0005) {
            "El audio está vacío o tiene demasiado silencio."
        }

        val resampled = if (sampleRate == TARGET_SAMPLE_RATE) {
            clean
        } else {
            resample(
                input = clean,
                inputRate = sampleRate,
                outputRate = TARGET_SAMPLE_RATE
            )
        }

        return Audio(
            samples = resampled,
            sampleRate = TARGET_SAMPLE_RATE
        )
    }

    /**
     * Remuestreo mediante interpolación sinc con ventana Hann.
     * Evita depender de bibliotecas externas.
     */
    private fun resample(
        input: FloatArray,
        inputRate: Int,
        outputRate: Int
    ): FloatArray {
        require(input.isNotEmpty())

        val outputLength = (
            input.size.toDouble() * outputRate / inputRate
        ).toInt().coerceAtLeast(1)

        val output = FloatArray(outputLength)
        val ratio = inputRate.toDouble() / outputRate
        val cutoff = min(1.0, outputRate.toDouble() / inputRate)

        for (outIndex in output.indices) {
            val center = outIndex * ratio
            val first = floor(center).toInt() - RESAMPLE_RADIUS + 1
            val last = floor(center).toInt() + RESAMPLE_RADIUS

            var weightedSum = 0.0
            var weightSum = 0.0

            for (sourceIndex in first..last) {
                if (sourceIndex !in input.indices) continue

                val distance = sourceIndex - center
                val scaledDistance = distance * cutoff

                if (abs(scaledDistance) >= RESAMPLE_RADIUS) continue

                val sinc = if (abs(scaledDistance) < 1e-9) {
                    1.0
                } else {
                    sinPi(scaledDistance) /
                        (PI * scaledDistance)
                }

                val windowPosition =
                    (scaledDistance / RESAMPLE_RADIUS).coerceIn(-1.0, 1.0)

                val window = 0.5 *
                    (1.0 + cos(PI * windowPosition))

                val weight = sinc * window * cutoff

                weightedSum += input[sourceIndex] * weight
                weightSum += weight
            }

            output[outIndex] = if (abs(weightSum) > 1e-12) {
                (weightedSum / weightSum).toFloat()
            } else {
                0f
            }
        }

        return output
    }

    /**
     * STFT compatible con la configuración OpenVoice:
     * FFT 1024, hop 256, ventana Hann periódica,
     * reflect padding de 384 muestras a cada lado.
     *
     * La magnitud es sqrt(real² + imag² + 1e-6).
     */
    private fun createSpectrogram(
        samples: FloatArray
    ): Spectrogram {
        require(samples.size >= FFT_SIZE / 2) {
            "El audio es demasiado corto para analizarlo."
        }

        val padding = (FFT_SIZE - HOP_LENGTH) / 2

        val padded = reflectPad(samples, padding)

        val frames = 1 +
            (padded.size - FFT_SIZE) / HOP_LENGTH

        require(frames > 0) {
            "No se pudo calcular el espectrograma."
        }

        val timeMajor = FloatArray(frames * SPECTRUM_BINS)
        val real = DoubleArray(FFT_SIZE)
        val imaginary = DoubleArray(FFT_SIZE)
        val window = periodicHannWindow()

        for (frame in 0 until frames) {
            val start = frame * HOP_LENGTH

            for (i in 0 until FFT_SIZE) {
                real[i] = padded[start + i] * window[i]
                imaginary[i] = 0.0
            }

            fft(real, imaginary)

            val destination = frame * SPECTRUM_BINS

            for (bin in 0 until SPECTRUM_BINS) {
                val magnitude = sqrt(
                    real[bin] * real[bin] +
                        imaginary[bin] * imaginary[bin] +
                        1e-6
                )

                timeMajor[destination + bin] = magnitude.toFloat()
            }
        }

        // Convertir [T, 513] a [513, T].
        val channelMajor = FloatArray(timeMajor.size)

        for (frame in 0 until frames) {
            for (bin in 0 until SPECTRUM_BINS) {
                channelMajor[bin * frames + frame] =
                    timeMajor[frame * SPECTRUM_BINS + bin]
            }
        }

        return Spectrogram(
            frames = frames,
            bins = SPECTRUM_BINS,
            timeMajor = timeMajor,
            channelMajor = channelMajor
        )
    }

    private fun reflectPad(
        input: FloatArray,
        padding: Int
    ): FloatArray {
        val output = FloatArray(input.size + padding * 2)

        for (i in output.indices) {
            val sourceIndex = reflectIndex(
                index = i - padding,
                size = input.size
            )

            output[i] = input[sourceIndex]
        }

        return output
    }

    private fun reflectIndex(
        index: Int,
        size: Int
    ): Int {
        if (size <= 1) return 0

        var value = index

        while (value < 0 || value >= size) {
            value = if (value < 0) {
                -value
            } else {
                2 * size - 2 - value
            }
        }

        return value
    }

    private fun periodicHannWindow(): DoubleArray {
        return DoubleArray(FFT_SIZE) { index ->
            0.5 * (
                1.0 - cos(2.0 * PI * index / FFT_SIZE)
            )
        }
    }

    /**
     * FFT radix-2 iterativa.
     */
    private fun fft(
        real: DoubleArray,
        imaginary: DoubleArray
    ) {
        val n = real.size
        require(n == FFT_SIZE)

        var j = 0

        for (i in 1 until n) {
            var bit = n shr 1

            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }

            j = j xor bit

            if (i < j) {
                val tempReal = real[i]
                real[i] = real[j]
                real[j] = tempReal

                val tempImaginary = imaginary[i]
                imaginary[i] = imaginary[j]
                imaginary[j] = tempImaginary
            }
        }

        var length = 2

        while (length <= n) {
            val angle = -2.0 * PI / length
            val rootReal = cos(angle)
            val rootImaginary = kotlin.math.sin(angle)

            val half = length / 2

            var start = 0

            while (start < n) {
                var currentReal = 1.0
                var currentImaginary = 0.0

                for (k in 0 until half) {
                    val even = start + k
                    val odd = even + half

                    val oddReal =
                        real[odd] * currentReal -
                            imaginary[odd] * currentImaginary

                    val oddImaginary =
                        real[odd] * currentImaginary +
                            imaginary[odd] * currentReal

                    val evenReal = real[even]
                    val evenImaginary = imaginary[even]

                    real[even] = evenReal + oddReal
                    imaginary[even] = evenImaginary + oddImaginary

                    real[odd] = evenReal - oddReal
                    imaginary[odd] = evenImaginary - oddImaginary

                    val nextReal =
                        currentReal * rootReal -
                            currentImaginary * rootImaginary

                    currentImaginary =
                        currentReal * rootImaginary +
                            currentImaginary * rootReal

                    currentReal = nextReal
                }

                start += length
            }

            length = length shl 1
        }
    }

    private fun readPcm24(
        buffer: ByteBuffer,
        offset: Int
    ): Float {
        var value =
            (buffer.get(offset).toInt() and 0xff) or
                ((buffer.get(offset + 1).toInt() and 0xff) shl 8) or
                ((buffer.get(offset + 2).toInt() and 0xff) shl 16)

        if ((value and 0x800000) != 0) {
            value = value or -0x1000000
        }

        return value / 8388608f
    }

    private fun readAscii(
        buffer: ByteBuffer,
        offset: Int,
        length: Int
    ): String {
        val chars = CharArray(length)

        for (i in 0 until length) {
            chars[i] = buffer.get(offset + i).toInt().toChar()
        }

        return String(chars)
    }

    private fun sinPi(value: Double): Double {
        return kotlin.math.sin(PI * value)
    }
}
