package com.lira.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class LiraSherpaTts(context: Context) {

    companion object {
        private const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"

        private const val MODEL_DIRECTORY_NAME =
            "sherpa-onnx-supertonic-3-tts-int8"

        private const val DURATION_PREDICTOR =
            "duration_predictor.int8.onnx"

        private const val TEXT_ENCODER =
            "text_encoder.int8.onnx"

        private const val VECTOR_ESTIMATOR =
            "vector_estimator.int8.onnx"

        private const val VOCODER =
            "vocoder.int8.onnx"

        private const val TTS_JSON = "tts.json"
        private const val UNICODE_INDEXER = "unicode_indexer.bin"
        private const val VOICE_STYLE = "voice.bin"

        private const val MAX_ARCHIVE_BYTES =
            512L * 1024L * 1024L

        private const val MAX_EXTRACTED_BYTES =
            768L * 1024L * 1024L

        private const val MIN_MODEL_FILE_BYTES = 1024L
        private const val MIN_ARCHIVE_BYTES = 1024L

        private const val NUM_THREADS = 2
        private const val NUM_STEPS = 8
        private const val SPEAKER_ID = 0
        private const val SPEECH_SPEED = 1.0f
    }

    private val appContext = context.applicationContext

    private val mainHandler =
        Handler(Looper.getMainLooper())

    private val executor =
        Executors.newSingleThreadExecutor()

    private val modelDirectory = File(
        appContext.filesDir,
        "lira/voice/tts/$MODEL_DIRECTORY_NAME"
    )

    @Volatile
    private var tts: OfflineTts? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var released = false

    fun isModelInstalled(): Boolean {
        return try {
            findModelFiles(modelDirectory) != null
        } catch (_: Exception) {
            false
        }
    }

    fun speak(
        text: String,
        onStarted: () -> Unit = {},
        onCompleted: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val cleanText = text.trim()

        if (cleanText.isBlank()) {
            mainHandler.post {
                onError("No hay texto para convertir en voz.")
            }
            return
        }

        if (cleanText.length > 10000) {
            mainHandler.post {
                onError("El texto supera el límite permitido.")
            }
            return
        }

        if (released) {
            mainHandler.post {
                onError("El motor de voz ya fue cerrado.")
            }
            return
        }

        try {
            executor.execute {
                stopRequested = false

                try {
                    val engine = getOrCreateEngine()

                    if (stopRequested || released) {
                        return@execute
                    }

                    val generationConfig = GenerationConfig().apply {
                        setSid(SPEAKER_ID)
                        setSpeed(SPEECH_SPEED)
                        setNumSteps(NUM_STEPS)
                        setExtra(mapOf("lang" to "es"))
                    }

                    val generated = engine.generateWithConfig(
                        cleanText,
                        generationConfig
                    )

                    if (generated.samples.isEmpty()) {
                        throw IllegalStateException(
                            "Supertonic no generó audio."
                        )
                    }

                    if (generated.sampleRate <= 0) {
                        throw IllegalStateException(
                            "La frecuencia de audio no es válida."
                        )
                    }

                    if (stopRequested || released) {
                        return@execute
                    }

                    playAudio(
                        samples = generated.samples,
                        sampleRate = generated.sampleRate,
                        onStarted = onStarted,
                        onCompleted = onCompleted,
                        onError = onError
                    )
                } catch (error: Exception) {
                    if (!stopRequested && !released) {
                        mainHandler.post {
                            onError(
                                error.localizedMessage
                                    ?: "No se pudo generar la voz de LIRA."
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
            mainHandler.post {
                onError("No se pudo iniciar el motor de voz.")
            }
        }
    }

    private data class ModelFiles(
        val durationPredictor: File,
        val textEncoder: File,
        val vectorEstimator: File,
        val vocoder: File,
        val ttsJson: File,
        val unicodeIndexer: File,
        val voiceStyle: File
    )

    private fun findModelFiles(root: File): ModelFiles? {
        if (!root.isDirectory) return null

        val durationPredictor =
            findFile(root, DURATION_PREDICTOR) ?: return null

        val textEncoder =
            findFile(root, TEXT_ENCODER) ?: return null

        val vectorEstimator =
            findFile(root, VECTOR_ESTIMATOR) ?: return null

        val vocoder =
            findFile(root, VOCODER) ?: return null

        val ttsJson =
            findFile(root, TTS_JSON) ?: return null

        val unicodeIndexer =
            findFile(root, UNICODE_INDEXER) ?: return null

        val voiceStyle =
            findFile(root, VOICE_STYLE) ?: return null

        val requiredFiles = listOf(
            durationPredictor,
            textEncoder,
            vectorEstimator,
            vocoder,
            ttsJson,
            unicodeIndexer,
            voiceStyle
        )

        if (requiredFiles.any {
                !it.isFile || it.length() < MIN_MODEL_FILE_BYTES
            }
        ) {
            return null
        }

        return ModelFiles(
            durationPredictor = durationPredictor,
            textEncoder = textEncoder,
            vectorEstimator = vectorEstimator,
            vocoder = vocoder,
            ttsJson = ttsJson,
            unicodeIndexer = unicodeIndexer,
            voiceStyle = voiceStyle
        )
    }

    private fun findFile(
        root: File,
        name: String
    ): File? {
        val entries = root.listFiles() ?: return null

        for (entry in entries) {
            if (entry.isFile && entry.name == name) {
                return entry
            }

            if (entry.isDirectory) {
                val result = findFile(entry, name)

                if (result != null) {
                    return result
                }
            }
        }

        return null
    }

    private fun getOrCreateEngine(): OfflineTts {
        tts?.let { return it }

        if (!isModelInstalled()) {
            installModel()
        }

        val files = findModelFiles(modelDirectory)
            ?: throw IllegalStateException(
                "El modelo Supertonic 3 no está instalado correctamente."
            )

        val supertonicConfig =
            OfflineTtsSupertonicModelConfig.builder()
                .setDurationPredictor(
                    files.durationPredictor.absolutePath
                )
                .setTextEncoder(
                    files.textEncoder.absolutePath
                )
                .setVectorEstimator(
                    files.vectorEstimator.absolutePath
                )
                .setVocoder(
                    files.vocoder.absolutePath
                )
                .setTtsJson(
                    files.ttsJson.absolutePath
                )
                .setUnicodeIndexer(
                    files.unicodeIndexer.absolutePath
                )
                .setVoiceStyle(
                    files.voiceStyle.absolutePath
                )
                .build()

        val modelConfig =
            OfflineTtsModelConfig.builder()
                .setSupertonic(supertonicConfig)
                .setNumThreads(NUM_THREADS)
                .setDebug(false)
                .setProvider("cpu")
                .build()

        val config =
            OfflineTtsConfig.builder()
                .setModel(modelConfig)
                .setMaxNumSentences(1)
                .build()

        val engine = OfflineTts(config)

        tts = engine

        return engine
    }
        private fun installModel() {
        if (isModelInstalled()) return

        val archive = File(
            appContext.cacheDir,
            "$MODEL_DIRECTORY_NAME.tar.bz2"
        )

        val temporaryDirectory = File(
            appContext.filesDir,
            "lira/voice/tts/$MODEL_DIRECTORY_NAME.tmp"
        )

        val backupDirectory = File(
            appContext.filesDir,
            "lira/voice/tts/$MODEL_DIRECTORY_NAME.backup"
        )

        try {
            if (
                !archive.exists() ||
                archive.length() < MIN_ARCHIVE_BYTES
            ) {
                downloadModel(archive)
            }

            if (temporaryDirectory.exists()) {
                temporaryDirectory.deleteRecursively()
            }

            if (
                !temporaryDirectory.mkdirs() &&
                !temporaryDirectory.isDirectory
            ) {
                throw IOException(
                    "No se pudo crear el directorio temporal del modelo."
                )
            }

            extractArchive(archive, temporaryDirectory)

            if (findModelFiles(temporaryDirectory) == null) {
                throw IOException(
                    "El paquete descargado no contiene todos los archivos del modelo."
                )
            }

            if (backupDirectory.exists()) {
                backupDirectory.deleteRecursively()
            }

            if (
                modelDirectory.exists() &&
                !modelDirectory.renameTo(backupDirectory)
            ) {
                throw IOException(
                    "No se pudo respaldar el modelo anterior."
                )
            }

            if (!temporaryDirectory.renameTo(modelDirectory)) {
                if (backupDirectory.exists()) {
                    backupDirectory.renameTo(modelDirectory)
                }

                throw IOException("No se pudo instalar el modelo.")
            }

            if (!isModelInstalled()) {
                modelDirectory.deleteRecursively()

                if (backupDirectory.exists()) {
                    backupDirectory.renameTo(modelDirectory)
                }

                throw IOException(
                    "La verificación del modelo instalado falló."
                )
            }

            backupDirectory.deleteRecursively()
            archive.delete()
        } catch (error: Exception) {
            temporaryDirectory.deleteRecursively()

            if (
                !modelDirectory.exists() &&
                backupDirectory.exists()
            ) {
                backupDirectory.renameTo(modelDirectory)
            }

            throw error
        }
    }

    private fun downloadModel(destination: File) {
        val connection =
            URL(MODEL_URL).openConnection() as HttpURLConnection

        connection.connectTimeout = 30000
        connection.readTimeout = 60000
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = true

        try {
            connection.connect()

            if (connection.responseCode !in 200..299) {
                throw IOException(
                    "Error descargando el modelo: HTTP ${connection.responseCode}"
                )
            }

            val contentLength = connection.contentLengthLong

            if (contentLength > MAX_ARCHIVE_BYTES) {
                throw IOException(
                    "El paquete del modelo supera el límite permitido."
                )
            }

            destination.parentFile?.mkdirs()

            var totalBytes = 0L

            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)

                    while (true) {
                        val count = input.read(buffer)

                        if (count == -1) break

                        totalBytes += count

                        if (totalBytes > MAX_ARCHIVE_BYTES) {
                            throw IOException(
                                "La descarga supera el tamaño permitido."
                            )
                        }

                        output.write(buffer, 0, count)
                    }

                    output.fd.sync()
                }
            }

            if (totalBytes < MIN_ARCHIVE_BYTES) {
                throw IOException(
                    "La descarga del modelo está incompleta."
                )
            }
        } catch (error: Exception) {
            destination.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun extractArchive(
        archive: File,
        destination: File
    ) {
        var extractedBytes = 0L
        val canonicalDestination = destination.canonicalFile

        BZip2CompressorInputStream(
            archive.inputStream().buffered(),
            true
        ).use { compressedInput ->

            TarArchiveInputStream(compressedInput).use { tarInput ->

                while (true) {
                    val entry = tarInput.nextEntry ?: break

                    if (entry.isSymbolicLink || entry.isLink) {
                        throw IOException(
                            "El paquete contiene enlaces no permitidos."
                        )
                    }

                    val outputFile =
                        File(destination, entry.name).canonicalFile

                    if (
                        outputFile.path != canonicalDestination.path &&
                        !outputFile.path.startsWith(
                            canonicalDestination.path + File.separator
                        )
                    ) {
                        throw IOException(
                            "Ruta no permitida dentro del paquete."
                        )
                    }

                    if (entry.isDirectory) {
                        if (
                            !outputFile.mkdirs() &&
                            !outputFile.isDirectory
                        ) {
                            throw IOException(
                                "No se pudo crear un directorio del modelo."
                            )
                        }

                        continue
                    }

                    if (!entry.isFile) continue

                    if (
                        entry.size < 0 ||
                        entry.size > MAX_EXTRACTED_BYTES
                    ) {
                        throw IOException(
                            "Tamaño de archivo no permitido."
                        )
                    }

                    extractedBytes += entry.size

                    if (extractedBytes > MAX_EXTRACTED_BYTES) {
                        throw IOException(
                            "El modelo extraído supera el tamaño permitido."
                        )
                    }

                    outputFile.parentFile?.mkdirs()

                    FileOutputStream(outputFile).use { output ->
                        val buffer = ByteArray(64 * 1024)

                        while (true) {
                            val count = tarInput.read(buffer)

                            if (count == -1) break

                            output.write(buffer, 0, count)
                        }

                        output.fd.sync()
                    }
                }
            }
        }
    }

    private fun playAudio(
        samples: FloatArray,
        sampleRate: Int,
        onStarted: () -> Unit,
        onCompleted: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (samples.isEmpty() || sampleRate <= 0) {
            onError("La voz generada no contiene audio válido.")
            return
        }

        var track: AudioTrack? = null

        try {
            val minimumBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT
            )

            if (minimumBuffer <= 0) {
                throw IOException(
                    "No se pudo preparar la salida de audio."
                )
            }

            val audioDataSize = Math.multiplyExact(
                samples.size,
                Float.SIZE_BYTES
            )

            val bufferSize = maxOf(
                minimumBuffer,
                audioDataSize
            )

            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(
                            AudioAttributes.CONTENT_TYPE_SPEECH
                        )
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(
                            AudioFormat.CHANNEL_OUT_MONO
                        )
                        .setEncoding(
                            AudioFormat.ENCODING_PCM_FLOAT
                        )
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            track = audioTrack
            activeTrack = audioTrack

            if (audioTrack.state != AudioTrack.STATE_INITIALIZED) {
                throw IOException(
                    "No se pudo inicializar el reproductor."
                )
            }

            if (stopRequested || released) return

            audioTrack.play()

            mainHandler.post {
                onStarted()
            }

            var offset = 0

            while (
                offset < samples.size &&
                !stopRequested &&
                !released
            ) {
                val written = audioTrack.write(
                    samples,
                    offset,
                    samples.size - offset,
                    AudioTrack.WRITE_BLOCKING
                )

                if (written < 0) {
                    throw IOException(
                        "Error reproduciendo el audio: $written"
                    )
                }

                if (written == 0) continue

                offset += written
            }

            if (!stopRequested && !released) {
                val expectedFrames = samples.size
                var waitedMs = 0L

                while (
                    audioTrack.playbackHeadPosition < expectedFrames &&
                    !stopRequested &&
                    !released &&
                    waitedMs < 120000L
                ) {
                    Thread.sleep(20)
                    waitedMs += 20
                }

                if (
                    !stopRequested &&
                    !released &&
                    audioTrack.playbackHeadPosition >= expectedFrames
                ) {
                    mainHandler.post {
                        onCompleted()
                    }
                }
            }
        } catch (error: Exception) {
            if (!stopRequested && !released) {
                mainHandler.post {
                    onError(
                        error.localizedMessage
                            ?: "Error reproduciendo el audio."
                    )
                }
            }
        } finally {
            try {
                track?.stop()
            } catch (_: Exception) {
            }

            try {
                track?.release()
            } catch (_: Exception) {
            }

            if (activeTrack === track) {
                activeTrack = null
            }
        }
    }

    fun stop() {
        stopRequested = true

        try {
            activeTrack?.pause()
            activeTrack?.flush()
        } catch (_: Exception) {
        }
    }

    fun release() {
        if (released) return

        released = true
        stop()

        try {
            executor.execute {
                try {
                    tts?.release()
                } catch (_: Exception) {
                }

                tts = null
            }

            executor.shutdown()
        } catch (_: Exception) {
            executor.shutdownNow()
        }
    }
}
