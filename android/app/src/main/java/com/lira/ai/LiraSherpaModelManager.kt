package com.lira.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object LiraSherpaModelManager {

    private const val MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-fast-conformer-ctc-es-1424-int8.tar.bz2"

    private const val MODEL_FILE = "model.int8.onnx"
    private const val TOKENS_FILE = "tokens.txt"

    private const val MAX_ARCHIVE_BYTES =
        300L * 1024L * 1024L

    private const val MAX_MODEL_BYTES =
        500L * 1024L * 1024L

    private const val MIN_MODEL_BYTES =
        1024L * 1024L

    private const val MIN_TOKENS_BYTES = 1024L

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getModelDirectory(context: Context): File {
        return File(
            context.filesDir,
            "lira/voice/asr/es-fastconformer-ctc-int8"
        )
    }

    fun isModelInstalled(context: Context): Boolean {
        val directory = getModelDirectory(context)
        val model = File(directory, MODEL_FILE)
        val tokens = File(directory, TOKENS_FILE)

        return directory.isDirectory &&
            model.isFile &&
            model.length() in MIN_MODEL_BYTES..MAX_MODEL_BYTES &&
            tokens.isFile &&
            tokens.length() >= MIN_TOKENS_BYTES
    }

    fun ensureModel(
        context: Context,
        callback: (Result<File>) -> Unit
    ) {
        val appContext = context.applicationContext

        executor.execute {
            val result = try {
                if (isModelInstalled(appContext)) {
                    Result.success(getModelDirectory(appContext))
                } else {
                    installModel(appContext)
                    Result.success(getModelDirectory(appContext))
                }
            } catch (error: Exception) {
                Result.failure(error)
            }

            mainHandler.post {
                callback(result)
            }
        }
    }

    @Synchronized
    private fun installModel(context: Context) {
        val parent = File(
            context.filesDir,
            "lira/voice/asr"
        )

        if (!parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException(
                "No se pudo crear el directorio del modelo."
            )
        }

        if (!parent.isDirectory) {
            throw IllegalStateException(
                "La ruta de instalación no es un directorio válido."
            )
        }

        val destination = getModelDirectory(context)

        val temporaryDirectory = File(
            parent,
            "es-fastconformer-ctc-int8-installing"
        )

        val backupDirectory = File(
            parent,
            "es-fastconformer-ctc-int8-backup"
        )

        val archive = File(
            context.cacheDir,
            "lira-spanish-asr-model.tar.bz2"
        )

        temporaryDirectory.deleteRecursively()
        archive.delete()

        if (backupDirectory.exists()) {
            if (!backupDirectory.deleteRecursively()) {
                throw IllegalStateException(
                    "No se pudo limpiar la copia anterior del modelo."
                )
            }
        }

        if (!temporaryDirectory.mkdirs()) {
            throw IllegalStateException(
                "No se pudo preparar la instalación del modelo."
            )
        }

        var previousModelMoved = false
        var newModelInstalled = false

        try {
            downloadArchive(archive)

            extractRequiredFiles(
                archive = archive,
                outputDirectory = temporaryDirectory
            )

            validateModel(temporaryDirectory)

            if (destination.exists()) {
                if (!destination.renameTo(backupDirectory)) {
                    throw IllegalStateException(
                        "No se pudo proteger la instalación anterior."
                    )
                }

                previousModelMoved = true
            }

            if (!temporaryDirectory.renameTo(destination)) {
                throw IllegalStateException(
                    "No se pudo finalizar la instalación del modelo."
                )
            }

            newModelInstalled = true

            if (!isModelInstalled(context)) {
                throw IllegalStateException(
                    "La instalación no superó la validación final."
                )
            }

            if (backupDirectory.exists()) {
                backupDirectory.deleteRecursively()
            }
        } catch (error: Exception) {
            if (newModelInstalled && destination.exists()) {
                destination.deleteRecursively()
            }

            if (
                previousModelMoved &&
                backupDirectory.exists()
            ) {
                backupDirectory.renameTo(destination)
            }

            throw error
        } finally {
            archive.delete()

            if (temporaryDirectory.exists()) {
                temporaryDirectory.deleteRecursively()
            }
        }
    }

    private fun downloadArchive(destination: File) {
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
                    "No se pudo descargar el modelo. HTTP $status."
                )
            }

            val contentLength = connection.contentLengthLong

            if (contentLength > MAX_ARCHIVE_BYTES) {
                throw IllegalStateException(
                    "El paquete supera el tamaño permitido."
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
                                "La descarga superó el límite permitido."
                            )
                        }

                        output.write(buffer, 0, count)
                    }

                    output.flush()
                }
            }

            if (
                !destination.isFile ||
                destination.length() == 0L
            ) {
                throw IllegalStateException(
                    "El paquete descargado está vacío."
                )
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun extractRequiredFiles(
        archive: File,
        outputDirectory: File
    ) {
        var modelExtracted = false
        var tokensExtracted = false
        var totalExtracted = 0L

        FileInputStream(archive).use { fileInput ->
            BufferedInputStream(
                fileInput,
                64 * 1024
            ).use { bufferedInput ->

                BZip2CompressorInputStream(
                    bufferedInput,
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
                                }
                            ) {
                                throw IllegalStateException(
                                    "El paquete contiene una ruta no permitida."
                                )
                            }

                            if (!entry.isFile) {
                                continue
                            }

                            val targetName = when {
                                name.substringAfterLast("/") == MODEL_FILE ->
                                    MODEL_FILE

                                name.substringAfterLast("/") == TOKENS_FILE ->
                                    TOKENS_FILE

                                else -> null
                            }

                            if (targetName == null) {
                                continue
                            }

                            if (
                                targetName == MODEL_FILE &&
                                modelExtracted
                            ) {
                                throw IllegalStateException(
                                    "El paquete contiene modelos duplicados."
                                )
                            }

                            if (
                                targetName == TOKENS_FILE &&
                                tokensExtracted
                            ) {
                                throw IllegalStateException(
                                    "El paquete contiene vocabularios duplicados."
                                )
                            }

                            val target = File(
                                outputDirectory,
                                targetName
                            )

                            FileOutputStream(target).use { output ->
                                val buffer = ByteArray(64 * 1024)

                                while (true) {
                                    val count = tarInput.read(buffer)

                                    if (count == -1) break

                                    totalExtracted += count

                                    if (
                                        totalExtracted >
                                        MAX_MODEL_BYTES
                                    ) {
                                        throw IllegalStateException(
                                            "Los archivos extraídos superan el límite permitido."
                                        )
                                    }

                                    output.write(buffer, 0, count)
                                }

                                output.flush()
                            }

                            if (targetName == MODEL_FILE) {
                                modelExtracted = true
                            } else {
                                tokensExtracted = true
                            }
                        }
                    }
                }
            }
        }

        if (!modelExtracted || !tokensExtracted) {
            throw IllegalStateException(
                "El paquete no contiene todos los archivos necesarios."
            )
        }
    }

    private fun validateModel(directory: File) {
        val model = File(directory, MODEL_FILE)
        val tokens = File(directory, TOKENS_FILE)

        if (
            !model.isFile ||
            model.length() !in MIN_MODEL_BYTES..MAX_MODEL_BYTES
        ) {
            throw IllegalStateException(
                "El archivo del modelo no superó la validación."
            )
        }

        if (
            !tokens.isFile ||
            tokens.length() < MIN_TOKENS_BYTES
        ) {
            throw IllegalStateException(
                "El vocabulario del modelo no es válido."
            )
        }
    }
}
