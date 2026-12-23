
package com.lira.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.GenerationConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class LiraSherpaTts(context: Context) {

    companion object {
        private const val MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-es_MX-claude-high.tar.bz2"

        private const val MODEL_NAME =
            "es_MX-claude-high.onnx"

        private const val TOKENS_NAME = "tokens.txt"
        private const val DATA_DIRECTORY = "espeak-ng-data"

        private const val MAX_ARCHIVE_BYTES =
            150L * 1024L * 1024L

        private const val MAX_EXTRACTED_BYTES =
            200L * 1024L * 1024L

        private const val MIN_MODEL_BYTES =
            1024L * 1024L
    }

    private val appContext = context.applicationContext

    private val mainHandler = Handler(
        Looper.getMainLooper()
    )

    private val executor = Executors.newSingleThreadExecutor()

    private val modelDirectory = File(
        appContext.filesDir,
        "lira/voice/tts/es-mx-claude-high"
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

        executor.execute {
            stopRequested = false

            try {
                val engine = getOrCreateEngine()

                if (stopRequested) return@execute

                val generated = engine.generateWithConfig(
                    text = cleanText,
                    config = GenerationConfig(
                        sid = 0,
                        speed = 1.0f,
                        silenceScale = 0.2f
                    )
                )

                if (generated.samples.isEmpty()) {
                    throw IllegalStateException(
                        "El motor no generó audio."
                    )
                }

                if (stopRequested) return@execute

                playAudio(
                    samples = generated.samples,
                    sampleRate = generated.sampleRate,
                    onStarted = onStarted,
                    onCompleted = onCompleted
                )

            } catch (error: Exception) {
                if (!stopRequested) {
                    mainHandler.post {
                        onError(
                            error.localizedMessage
                                ?: "No se pudo generar la voz de LIRA."
                        )
                    }
                }
            }
        }
    }

    private fun getOrCreateEngine(): OfflineTts {
        tts?.let { return it }

        if (!isModelInstalled()) {
            installModel()
        }

        val files = findModelFiles(modelDirectory)
            ?: throw IllegalStateException(
                "El modelo TTS no está instalado correctamente."
            )

        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = files.model.absolutePath,
                    tokens = files.tokens.absolutePath,
                    dataDir = files.dataDirectory.absolutePath
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu"
            ),
            maxNumSentences = 1
        )

        val engine = OfflineTts(config = config)

        tts = engine

        return engine
    }

    private data class ModelFiles(
        val model: File,
        val tokens: File,
        val dataDirectory: File
    )

    private fun findModelFiles(
        root: File
    ): ModelFiles? {

        if (!root.isDirectory) return null

        val model = findFile(root, MODEL_NAME)
            ?: return null

        val tokens = findFile(root, TOKENS_NAME)
            ?: return null

        val data = findDirectory(root, DATA_DIRECTORY)
            ?: return null

        if (model.length() < MIN_MODEL_BYTES) {
            return null
        }

        if (tokens.length() == 0L) {
            return null
        }

        return ModelFiles(
            model = model,
            tokens = tokens,
            dataDirectory = data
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

                if (result != null) return result
            }
        }

        return null
    }

    private fun findDirectory(
        root: File,
        name: String
    ): File? {

        val entries = root.listFiles() ?: return null

        for (entry in entries) {
            if (entry.isDirectory && entry.name == name) {
                return entry
            }

            if (entry.isDirectory) {
                val result = findDirectory(entry, name)

                if (result != null) return result
            }
        }

        return null
    }

    private fun installModel() {
        val parent = modelDirectory.parentFile
            ?: throw IllegalStateException(
                "No se pudo determinar la carpeta del modelo."
            )

        if (!parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException(
                "No se pudo crear la carpeta TTS."
            )
        }

        val temporaryDirectory = File(
            parent,
            "es-mx-claude-high-installing"
        )

        val backupDirectory = File(
            parent,
            "es-mx-claude-high-backup"
        )

        val archive = File(
            appContext.cacheDir,
            "lira-spanish-tts.tar.bz2"
        )

        temporaryDirectory.deleteRecursively()
        archive.delete()

        if (backupDirectory.exists() &&
            !backupDirectory.deleteRecursively()
        ) {
            throw IllegalStateException(
                "No se pudo limpiar la copia anterior."
            )
        }

        if (!temporaryDirectory.mkdirs()) {
            throw IllegalStateException(
                "No se pudo preparar la instalación TTS."
            )
        }

        var previousMoved = false
        var newInstalled = false

        try {
            downloadModel(archive)

            extractArchive(
                archive,
                temporaryDirectory
            )

            if (findModelFiles(temporaryDirectory) == null) {
                throw IllegalStateException(
                    "El paquete TTS no contiene todos los archivos necesarios."
                )
            }

            if (modelDirectory.exists()) {
                if (!modelDirectory.renameTo(backupDirectory)) {
                    throw IllegalStateException(
                        "No se pudo proteger el modelo anterior."
                    )
                }

                previousMoved = true
            }

            if (!temporaryDirectory.renameTo(modelDirectory)) {
                throw IllegalStateException(
                    "No se pudo finalizar la instalación TTS."
                )
            }

            newInstalled = true

            if (findModelFiles(modelDirectory) == null) {
                throw IllegalStateException(
                    "La instalación TTS no superó la validación."
                )
            }

            backupDirectory.deleteRecursively()

        } catch (error: Exception) {

            if (newInstalled) {
                modelDirectory.deleteRecursively()
            }

            if (previousMoved && backupDirectory.exists()) {
                backupDirectory.renameTo(modelDirectory)
            }

            throw error

        } finally {
            archive.delete()
            temporaryDirectory.deleteRecursively()
        }
    }

    private fun downloadModel(destination: File) {
        val connection = URL(MODEL_URL)
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 30000
            connection.readTimeout = 120000
            connection.instanceFollowRedirects = true

            connection.setRequestProperty(
                "User-Agent",
                "LIRA-Android"
            )

            connection.connect()

            val status = connection.responseCode

            if (status !in 200..299) {
                throw IllegalStateException(
                    "Error descargando el modelo TTS. HTTP $status."
                )
            }

            if (connection.contentLengthLong > MAX_ARCHIVE_BYTES) {
                throw IllegalStateException(
                    "El paquete TTS supera el tamaño permitido."
                )
            }

            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->

                    val buffer = ByteArray(64 * 1024)
                    var total = 0L

                    while (true) {
                        val count = input.read(buffer)

                        if (count == -1) break

                        total += count

                        if (total > MAX_ARCHIVE_BYTES) {
                            throw IllegalStateException(
                                "La descarga TTS superó el límite permitido."
                            )
                        }

                        output.write(buffer, 0, count)
                    }

                    output.flush()
                }
            }

            if (!destination.isFile ||
                destination.length() == 0L
            ) {
                throw IllegalStateException(
                    "El paquete TTS descargado está vacío."
                )
            }

        } finally {
            connection.disconnect()
        }
    }

    private fun extractArchive(
        archive: File,
        outputDirectory: File
    ) {
        var totalExtracted = 0L

        val canonicalRoot =
            outputDirectory.canonicalPath +
                File.separator

        archive.inputStream().buffered().use { input ->

            BZip2CompressorInputStream(
                input,
                true
            ).use { bzipInput ->

                TarArchiveInputStream(
                    bzipInput
                ).use { tarInput ->

                    while (true) {
                        val entry = tarInput.nextEntry
                            ?: break

                        val name = entry.name
                            .replace('\\', '/')

                        if (
                            name.startsWith("/") ||
                            name.split("/").any {
                                it == ".."
                            } ||
                            entry.isSymbolicLink ||
                            entry.isLink
                        ) {
                            throw IllegalStateException(
                                "El paquete TTS contiene una ruta no permitida."
                            )
                        }

                        val target = File(
                            outputDirectory,
                            name
                        )

                        if (!target.canonicalPath.startsWith(canonicalRoot)) {
                            throw IllegalStateException(
                                "Se detectó una ruta fuera del directorio TTS."
                            )
                        }

                        if (entry.isDirectory) {
                            if (!target.exists() && !target.mkdirs()) {
                                throw IllegalStateException(
                                    "No se pudo crear una carpeta del modelo."
                                )
                            }

                            continue
                        }

                        if (!entry.isFile) continue

                        val targetParent = target.parentFile

                        if (
                            targetParent != null &&
                            !targetParent.exists() &&
                            !targetParent.mkdirs()
                        ) {
                            throw IllegalStateException(
                                "No se pudo crear una carpeta del modelo."
                            )
                        }

                        FileOutputStream(target).use { output ->

                            val buffer = ByteArray(64 * 1024)

                            while (true) {
                                val count = tarInput.read(buffer)

                                if (count == -1) break

                                totalExtracted += count

                                if (
                                    totalExtracted >
                                    MAX_EXTRACTED_BYTES
                                ) {
                                    throw IllegalStateException(
                                        "El modelo TTS extraído supera el límite permitido."
                                    )
                                }

                                output.write(buffer, 0, count)
                            }

                            output.flush()
                        }
                    }
                }
            }
        }
    }

    private fun playAudio(
        samples: FloatArray,
        sampleRate: Int,
        onStarted: () -> Unit,
        onCompleted: () -> Unit
    ) {
        require(sampleRate > 0) {
            "La frecuencia de audio no es válida."
        }

        val minimumBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minimumBuffer <= 0) {
            throw IllegalStateException(
                "Android no admite la configuración de audio solicitada."
            )
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(
                        AudioAttributes.USAGE_MEDIA
                    )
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
                        AudioFormat.ENCODING_PCM_16BIT
                    )
                    .build()
            )
            .setBufferSizeInBytes(
                maxOf(
                    minimumBuffer,
                    sampleRate / 5 * 2
                )
            )
            .setTransferMode(
                AudioTrack.MODE_STREAM
            )
            .build()

        activeTrack = track

        try {
            track.play()

            mainHandler.post {
                onStarted()
            }

            val chunkSize = 4096
            val pcmBuffer = ShortArray(chunkSize)

            var offset = 0

            while (
                offset < samples.size &&
                !stopRequested
            ) {
                val count = minOf(
                    chunkSize,
                    samples.size - offset
                )

                for (index in 0 until count) {
                    val value = samples[offset + index]
                        .coerceIn(-1.0f, 1.0f)

                    pcmBuffer[index] = (
                        value * 32767.0f
                    ).toInt().toShort()
                }

                val written = track.write(
                    pcmBuffer,
                    0,
                    count,
                    AudioTrack.WRITE_BLOCKING
                )

                if (written < 0) {
                    throw IllegalStateException(
                        "Error reproduciendo el audio TTS: $written"
                    )
                }

                offset += written

                if (written == 0) break
            }

            if (!stopRequested) {
                while (
                    track.playbackHeadPosition.toLong() <
                    samples.size.toLong()
                ) {
                    Thread.sleep(20)

                    if (stopRequested) break
                }
            }

        } finally {
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            } catch (_: Exception) {
            }

            track.release()

            if (activeTrack === track) {
                activeTrack = null
            }
        }

        if (!stopRequested) {
            mainHandler.post {
                onCompleted()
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

        executor.execute {
            try {
                tts?.release()
            } catch (_: Exception) {
            }

            tts = null
        }

        executor.shutdown()
    }
}
