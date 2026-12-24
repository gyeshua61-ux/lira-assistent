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
import java.io.IOException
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

    private const val MAX_DOWNLOAD_ATTEMPTS = 4
    private const val CONNECT_TIMEOUT_MS = 30000
    private const val READ_TIMEOUT_MS = 120000
    private const val PROGRESS_INTERVAL_BYTES = 256L * 1024L

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getModelDirectory(context: Context): File {
        return File(
            context.filesDir,
            "lira/voice/asr/es-fastconformer-ctc-int8"
        )
    }

    private fun getStorageDirectory(context: Context): File {
        return File(
            context.filesDir,
            "lira/voice/asr"
        )
    }

    private fun getArchiveFile(context: Context): File {
        return File(
            getStorageDirectory(context),
            "spanish-asr-model.tar.bz2"
        )
    }

    private fun getPartialArchiveFile(context: Context): File {
        return File(
            getStorageDirectory(context),
            "spanish-asr-model.tar.bz2.part"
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
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> },
        callback: (Result<File>) -> Unit
    ) {
        val appContext = context.applicationContext

        executor.execute {
            val result = try {
                if (isModelInstalled(appContext)) {
                    reportProgress(
                        onProgress,
                        "El reconocimiento local ya está preparado.",
                        1L,
                        1L
                    )

                    Result.success(getModelDirectory(appContext))
                } else {
                    installModel(appContext, onProgress)

                    if (!isModelInstalled(appContext)) {
                        throw IOException(
                            "El modelo no quedó instalado correctamente."
                        )
                    }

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

    private fun reportProgress(
        callback: (String, Long, Long) -> Unit,
        phase: String,
        downloaded: Long,
        total: Long
    ) {
        mainHandler.post {
            callback(
                phase,
                downloaded.coerceAtLeast(0L),
                total.coerceAtLeast(0L)
            )
        }
    }

    @Synchronized
    private fun installModel(
        context: Context,
        onProgress: (String, Long, Long) -> Unit
    ) {
        val parent = getStorageDirectory(context)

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

        val archive = getArchiveFile(context)
        val partialArchive = getPartialArchiveFile(context)

        temporaryDirectory.deleteRecursively()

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
        var installationCompleted = false

        try {
            if (!isValidArchive(archive)) {
                if (archive.exists() && !archive.delete()) {
                    throw IOException(
                        "No se pudo eliminar el paquete incompleto."
                    )
                }

                downloadArchive(
                    destination = archive,
                    partialFile = partialArchive,
                    onProgress = onProgress
                )
            } else {
                reportProgress(
                    onProgress,
                    "Paquete del modelo recuperado. Preparando instalación...",
                    archive.length(),
                    archive.length()
                )
            }

            reportProgress(
                onProgress,
                "Descarga completada. Extrayendo el modelo...",
                0L,
                0L
            )

            extractRequiredFiles(
                archive = archive,
                outputDirectory = temporaryDirectory,
                onProgress = onProgress
            )

            reportProgress(
                onProgress,
                "Verificando los archivos del reconocimiento...",
                0L,
                0L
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

            installationCompleted = true

            if (backupDirectory.exists()) {
                backupDirectory.deleteRecursively()
            }

            reportProgress(
                onProgress,
                "Reconocimiento local preparado.",
                1L,
                1L
            )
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

            // Un paquete que no pudo extraerse o instalarse
            // no debe reutilizarse en la siguiente llamada.
            if (archive.exists()) {
                archive.delete()
            }

            throw error
        } finally {
            if (installationCompleted) {
                archive.delete()
                partialArchive.delete()
            }

            if (temporaryDirectory.exists()) {
                temporaryDirectory.deleteRecursively()
            }
        }
    }

    private fun isValidArchive(archive: File): Boolean {
        if (
            !archive.isFile ||
            archive.length() !in 4L..MAX_ARCHIVE_BYTES
        ) {
            return false
        }

        return try {
            FileInputStream(archive).use { input ->
                val header = ByteArray(4)
                val count = input.read(header)

                count == 4 &&
                    header[0] == 'B'.code.toByte() &&
                    header[1] == 'Z'.code.toByte() &&
                    header[2] == 'h'.code.toByte() &&
                    header[3] in '1'.code.toByte()..'9'.code.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadArchive(
        destination: File,
        partialFile: File,
        onProgress: (String, Long, Long) -> Unit
    ) {
        var lastError: Exception? = null

        for (attempt in 1..MAX_DOWNLOAD_ATTEMPTS) {
            try {
                reportProgress(
                    onProgress,
                    if (attempt == 1) {
                        "Conectando con el servidor del modelo..."
                    } else {
                        "Reintentando descarga ($attempt/$MAX_DOWNLOAD_ATTEMPTS)..."
                    },
                    if (partialFile.exists()) partialFile.length() else 0L,
                    0L
                )

                downloadAttempt(
                    partialFile = partialFile,
                    onProgress = onProgress
                )

                if (
                    !partialFile.isFile ||
                    partialFile.length() == 0L
                ) {
                    throw IOException(
                        "La descarga terminó sin datos."
                    )
                }

                if (partialFile.length() > MAX_ARCHIVE_BYTES) {
                    throw IOException(
                        "El paquete supera el tamaño permitido."
                    )
                }

                if (destination.exists() && !destination.delete()) {
                    throw IOException(
                        "No se pudo reemplazar el paquete anterior."
                    )
                }

                if (!partialFile.renameTo(destination)) {
                    throw IOException(
                        "No se pudo guardar el paquete descargado."
                    )
                }

                if (!isValidArchive(destination)) {
                    destination.delete()

                    throw IOException(
                        "El paquete descargado no tiene un encabezado BZip2 válido."
                    )
                }

                return
            } catch (error: Exception) {
                lastError = error

                if (attempt >= MAX_DOWNLOAD_ATTEMPTS) {
                    break
                }

                reportProgress(
                    onProgress,
                    "La descarga se interrumpió. Preparando otro intento...",
                    if (partialFile.exists()) partialFile.length() else 0L,
                    0L
                )

                try {
                    Thread.sleep(1500L * attempt)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()

                    throw IOException(
                        "La descarga fue interrumpida.",
                        error
                    )
                }
            }
        }

        throw IOException(
            "No se pudo completar la descarga después de " +
                "$MAX_DOWNLOAD_ATTEMPTS intentos. " +
                (lastError?.localizedMessage ?: "Error desconocido."),
            lastError
        )
    }
        private fun downloadAttempt(
        partialFile: File,
        onProgress: (String, Long, Long) -> Unit
    ) {
        val existingBytes = if (partialFile.isFile) {
            partialFile.length()
        } else {
            0L
        }

        if (existingBytes > MAX_ARCHIVE_BYTES) {
            partialFile.delete()

            throw IOException(
                "La descarga parcial supera el tamaño permitido."
            )
        }

        val connection = URL(MODEL_URL)
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true

            connection.setRequestProperty(
                "User-Agent",
                "LIRA-Android"
            )

            connection.setRequestProperty(
                "Accept-Encoding",
                "identity"
            )

            if (existingBytes > 0L) {
                connection.setRequestProperty(
                    "Range",
                    "bytes=$existingBytes-"
                )
            }

            connection.connect()

            val status = connection.responseCode

            if (status == 416) {
                partialFile.delete()

                throw IOException(
                    "El servidor rechazó continuar la descarga. " +
                        "Se reiniciará desde cero."
                )
            }

            if (
                status != HttpURLConnection.HTTP_OK &&
                status != HttpURLConnection.HTTP_PARTIAL
            ) {
                throw IOException(
                    "Error HTTP durante la descarga: $status."
                )
            }

            val append = status == HttpURLConnection.HTTP_PARTIAL
            var totalBytes = 0L

            if (append) {
                val contentRange =
                    connection.getHeaderField("Content-Range")
                        ?: throw IOException(
                            "El servidor no confirmó el rango de descarga."
                        )

                val match = Regex(
                    "^bytes (\\d+)-(\\d+)/(\\d+|\\*)$"
                ).matchEntire(contentRange.trim())
                    ?: throw IOException(
                        "El servidor devolvió un rango inválido."
                    )

                val rangeStart = match.groupValues[1].toLong()
                val rangeEnd = match.groupValues[2].toLong()
                val totalText = match.groupValues[3]

                if (
                    rangeStart != existingBytes ||
                    rangeEnd < rangeStart
                ) {
                    throw IOException(
                        "El rango recibido no coincide con la descarga anterior."
                    )
                }

                if (totalText != "*") {
                    totalBytes = totalText.toLong()

                    if (totalBytes > MAX_ARCHIVE_BYTES) {
                        throw IOException(
                            "El paquete supera el tamaño permitido."
                        )
                    }
                }
            } else if (existingBytes > 0L) {
                if (!partialFile.delete()) {
                    throw IOException(
                        "No se pudo reiniciar la descarga incompleta."
                    )
                }
            }

            val contentLength = connection.contentLengthLong

            if (contentLength > MAX_ARCHIVE_BYTES) {
                throw IOException(
                    "El paquete supera el tamaño permitido."
                )
            }

            val initialSize = if (append) {
                existingBytes
            } else {
                0L
            }

            if (totalBytes <= 0L && contentLength > 0L) {
                totalBytes = initialSize + contentLength
            }

            if (
                contentLength > 0L &&
                initialSize + contentLength > MAX_ARCHIVE_BYTES
            ) {
                throw IOException(
                    "La descarga superaría el límite permitido."
                )
            }

            var receivedBytes = 0L
            var lastReportedBytes = 0L

            reportProgress(
                onProgress,
                "Descargando modelo de reconocimiento...",
                initialSize,
                totalBytes
            )

            connection.inputStream.use { input ->
                FileOutputStream(
                    partialFile,
                    append
                ).use { output ->
                    val buffer = ByteArray(64 * 1024)

                    while (true) {
                        val count = input.read(buffer)

                        if (count == -1) break

                        receivedBytes += count

                        if (
                            initialSize + receivedBytes >
                            MAX_ARCHIVE_BYTES
                        ) {
                            throw IOException(
                                "La descarga superó el límite permitido."
                            )
                        }

                        output.write(buffer, 0, count)

                        if (
                            receivedBytes - lastReportedBytes >=
                            PROGRESS_INTERVAL_BYTES
                        ) {
                            lastReportedBytes = receivedBytes

                            reportProgress(
                                onProgress,
                                "Descargando modelo de reconocimiento...",
                                initialSize + receivedBytes,
                                totalBytes
                            )
                        }
                    }

                    output.flush()
                    output.fd.sync()
                }
            }

            if (
                contentLength > 0L &&
                receivedBytes != contentLength
            ) {
                throw IOException(
                    "La descarga quedó incompleta. " +
                        "Recibidos $receivedBytes de $contentLength bytes."
                )
            }

            val contentRange =
                connection.getHeaderField("Content-Range")

            if (append && contentRange != null) {
                val match = Regex(
                    "^bytes (\\d+)-(\\d+)/(\\d+|\\*)$"
                ).matchEntire(contentRange.trim())

                if (match != null) {
                    val expectedEnd =
                        match.groupValues[2].toLong()

                    val expectedReceived =
                        expectedEnd - existingBytes + 1L

                    if (receivedBytes != expectedReceived) {
                        throw IOException(
                            "El servidor interrumpió el envío del rango solicitado."
                        )
                    }
                }
            }

            reportProgress(
                onProgress,
                "Descarga del modelo completada.",
                initialSize + receivedBytes,
                totalBytes
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun extractRequiredFiles(
        archive: File,
        outputDirectory: File,
        onProgress: (String, Long, Long) -> Unit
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

                            reportProgress(
                                onProgress,
                                if (targetName == MODEL_FILE) {
                                    "Extrayendo el modelo de reconocimiento..."
                                } else {
                                    "Extrayendo el vocabulario..."
                                },
                                0L,
                                0L
                            )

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
                                output.fd.sync()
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
    
