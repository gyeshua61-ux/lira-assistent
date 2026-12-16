package com.lira.ai

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors

/** Datos de un borrador privado de sticker. */
data class LiraStickerJob(
    val id: String,
    val state: String,
    val sha256: String?,
    val sizeBytes: Long,
    val contentType: String?,
    val createdAt: String?,
    val updatedAt: String?,
    val expiresAt: String?,
    val error: String?,
    val published: Boolean = false
)

/** Página del listado privado de stickers. */
data class LiraStickerDraftPage(
    val items: List<LiraStickerJob>,
    val total: Int,
    val limit: Int,
    val offset: Int,
    val hasMore: Boolean
)

object LiraStickerApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val DRAFTS_PATH = "/api/stickers/drafts"
    private const val JOBS_PATH = "/api/stickers/jobs"

    private const val MAX_UPLOAD_BYTES = 100L * 1024L * 1024L
    private const val BUFFER_SIZE = 64 * 1024
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 180_000

    private const val PREVIEW_DIRECTORY = "lira-sticker-previews"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val allowedVideoTypes = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/3gpp",
        "video/x-matroska"
    )

    private val jobIdPattern = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$"
    )

    private val sha256Pattern = Regex("^[0-9a-fA-F]{64}$")

    private fun <T> deliver(
        callback: (Result<T>) -> Unit,
        result: Result<T>
    ) {
        mainHandler.post {
            callback(result)
        }
    }

    /** Obtiene el token Firebase y ejecuta la operación fuera del hilo UI. */
    private fun <T> withAuthentication(
        callback: (Result<T>) -> Unit,
        operation: (String) -> T
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrNull()

            if (token.isNullOrBlank()) {
                val error = tokenResult.exceptionOrNull()
                    ?: IllegalStateException(
                        "Firebase no devolvió un token válido."
                    )

                deliver(callback, Result.failure(error))
                return@getToken
            }

            executor.execute {
                val result = runCatching {
                    operation(token)
                }

                deliver(callback, result)
            }
        }
    }

    private fun resolveVideoContentType(
        contentResolver: ContentResolver,
        uri: Uri
    ): String? {
        val resolverType = runCatching {
            contentResolver.getType(uri)
        }.getOrNull()

        val resolvedType = resolverType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)

        if (resolvedType != null && resolvedType in allowedVideoTypes) {
            return resolvedType
        }

        val extension = uri.lastPathSegment
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.ROOT)
            .orEmpty()

        val extensionType = when (extension) {
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "3gp", "3gpp" -> "video/3gpp"
            "mkv" -> "video/x-matroska"
            else -> null
        }

        return extensionType?.takeIf {
            it in allowedVideoTypes
        }
    }

    private fun openVideoInputStream(
        contentResolver: ContentResolver,
        uri: Uri
    ): InputStream {
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "file" -> {
                val filePath = uri.path
                    ?: throw IllegalArgumentException(
                        "La ruta del vídeo no es válida."
                    )

                val file = File(filePath)

                if (!file.exists() || !file.isFile || !file.canRead()) {
                    throw IllegalArgumentException(
                        "No se puede leer el vídeo exportado."
                    )
                }

                if (file.length() <= 0L) {
                    throw IllegalArgumentException(
                        "El vídeo exportado está vacío."
                    )
                }

                if (file.length() > MAX_UPLOAD_BYTES) {
                    throw IllegalArgumentException(
                        "El vídeo no puede superar los 100 MB."
                    )
                }

                file.inputStream()
            }

            "content" -> {
                contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException(
                        "No se pudo abrir el vídeo seleccionado."
                    )
            }

            else -> throw IllegalArgumentException(
                "El tipo de dirección del vídeo no está permitido."
            )
        }
    }

    /** Guarda el vídeo exportado como borrador privado. */
    fun uploadDraft(
        contentResolver: ContentResolver,
        uri: Uri,
        callback: (Result<LiraStickerJob>) -> Unit
    ) {
        val contentType = resolveVideoContentType(contentResolver, uri)

        if (contentType == null) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El formato del vídeo no está permitido."
                    )
                )
            )
            return
        }

        withAuthentication(callback) { token ->
            executeUpload(
                contentResolver = contentResolver,
                uri = uri,
                contentType = contentType,
                token = token
            )
        }
    }

    /** Lista los borradores privados del usuario autenticado. */
    fun listDrafts(
        limit: Int = 50,
        offset: Int = 0,
        callback: (Result<LiraStickerDraftPage>) -> Unit
    ) {
        if (limit !in 1..100 || offset < 0) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "Los parámetros del listado no son válidos."
                    )
                )
            )
            return
        }

        withAuthentication(callback) { token ->
            executeListDrafts(limit, offset, token)
        }
    }

    /** Consulta el estado de un borrador propio. */
    fun getJob(
        jobId: String,
        callback: (Result<LiraStickerJob>) -> Unit
    ) {
        if (!isValidJobId(jobId)) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del trabajo no es válido."
                    )
                )
            )
            return
        }

        withAuthentication(callback) { token ->
            executeGetJob(jobId, token)
        }
    }

    /** Elimina un borrador propio. */
    fun deleteJob(
        jobId: String,
        callback: (Result<LiraStickerJob>) -> Unit
    ) {
        if (!isValidJobId(jobId)) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del trabajo no es válido."
                    )
                )
            )
            return
        }

        withAuthentication(callback) { token ->
            executeDeleteJob(jobId, token)
        }
    }

    /**
     * Descarga el vídeo original de un borrador propio.
     *
     * El archivo se guarda en la caché privada de la aplicación.
     * Se puede comprobar su SHA-256 y tamaño esperado.
     */
    fun downloadOriginalMedia(
        context: Context,
        jobId: String,
        expectedSha256: String? = null,
        expectedSizeBytes: Long? = null,
        callback: (Result<File>) -> Unit
    ) {
        if (!isValidJobId(jobId)) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del trabajo no es válido."
                    )
                )
            )
            return
        }

        if (
            expectedSha256 != null &&
            !sha256Pattern.matches(expectedSha256)
        ) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El SHA-256 esperado no tiene un formato válido."
                    )
                )
            )
            return
        }

        if (
            expectedSizeBytes != null &&
            (expectedSizeBytes <= 0L ||
                expectedSizeBytes > MAX_UPLOAD_BYTES)
        ) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El tamaño esperado del vídeo no es válido."
                    )
                )
            )
            return
        }

        val appContext = context.applicationContext

        withAuthentication(callback) { token ->
            executeDownloadOriginalMedia(
                context = appContext,
                jobId = jobId,
                expectedSha256 = expectedSha256,
                expectedSizeBytes = expectedSizeBytes,
                token = token
            )
        }
    }

    private fun executeUpload(
        contentResolver: ContentResolver,
        uri: Uri,
        contentType: String,
        token: String
    ): LiraStickerJob {
        openVideoInputStream(contentResolver, uri).use { input ->
            val connection = openConnection(
                path = DRAFTS_PATH,
                method = "POST",
                token = token
            )

            try {
                connection.doOutput = true
                connection.setRequestProperty(
                    "Content-Type",
                    contentType
                )
                connection.setChunkedStreamingMode(BUFFER_SIZE)

                var totalBytes = 0L

                connection.outputStream.use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)

                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue

                        totalBytes += count

                        if (totalBytes > MAX_UPLOAD_BYTES) {
                            throw IllegalArgumentException(
                                "El vídeo no puede superar los 100 MB."
                            )
                        }

                        output.write(buffer, 0, count)
                    }

                    output.flush()
                }

                if (totalBytes == 0L) {
                    throw IllegalArgumentException(
                        "El vídeo seleccionado está vacío."
                    )
                }

                val response = readJsonResponse(connection)

                val jobJson = response.optJSONObject("job")
                    ?: throw IOException(
                        "El servidor no devolvió el borrador guardado."
                    )

                return parseJob(
                    jobJson,
                    response.optBoolean("published", false)
                )
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun executeListDrafts(
        limit: Int,
        offset: Int,
        token: String
    ): LiraStickerDraftPage {
        val response = executeJsonRequest(
            method = "GET",
            path = "$DRAFTS_PATH?limit=$limit&offset=$offset",
            token = token
        )

        val array = response.optJSONArray("items")
            ?: throw IOException(
                "El servidor no devolvió la lista de stickers."
            )

        val items = ArrayList<LiraStickerJob>(array.length())

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: throw IOException(
                    "La lista contiene un elemento no válido."
                )

            items.add(parseJob(item, false))
        }

        return LiraStickerDraftPage(
            items = items,
            total = response.optInt("total", items.size),
            limit = response.optInt("limit", limit),
            offset = response.optInt("offset", offset),
            hasMore = response.optBoolean("hasMore", false)
        )
    }

    private fun executeGetJob(
        jobId: String,
        token: String
    ): LiraStickerJob {
        val response = executeJsonRequest(
            method = "GET",
            path = "$JOBS_PATH/$jobId",
            token = token
        )

        val jobJson = response.optJSONObject("job")
            ?: throw IOException(
                "El servidor no devolvió el borrador solicitado."
            )

        return parseJob(
            jobJson,
            response.optBoolean("published", false)
        )
    }

    private fun executeDeleteJob(
        jobId: String,
        token: String
    ): LiraStickerJob {
        val response = executeJsonRequest(
            method = "DELETE",
            path = "$JOBS_PATH/$jobId",
            token = token
        )

        val jobJson = response.optJSONObject("job")
            ?: throw IOException(
                "El servidor no confirmó la eliminación del borrador."
            )

        return parseJob(
            jobJson,
            response.optBoolean("published", false)
        )
    }
        /**
     * Descarga el archivo original desde el endpoint privado.
     *
     * No publica el archivo ni modifica el borrador.
     */
    private fun executeDownloadOriginalMedia(
        context: Context,
        jobId: String,
        expectedSha256: String?,
        expectedSizeBytes: Long?,
        token: String
    ): File {
        val previewDirectory = File(
            context.cacheDir,
            PREVIEW_DIRECTORY
        )

        if (!previewDirectory.exists() && !previewDirectory.mkdirs()) {
            throw IOException(
                "No se pudo preparar la carpeta privada de previsualizaciones."
            )
        }

        if (!previewDirectory.isDirectory) {
            throw IOException(
                "La ubicación privada de previsualizaciones no es válida."
            )
        }

        val temporaryFile = File.createTempFile(
            "${jobId.take(8)}-",
            ".part",
            previewDirectory
        )

        var keepTemporaryFile = false
        var connection: HttpURLConnection? = null

        try {
            connection = openConnection(
                path = "$JOBS_PATH/$jobId/media",
                method = "GET",
                token = token
            )

            connection.setRequestProperty(
                "Accept",
                "video/*, application/octet-stream"
            )

            connection.setRequestProperty(
                "Accept-Encoding",
                "identity"
            )

            val statusCode = connection.responseCode

            if (statusCode !in 200..299) {
                val responseText = readResponseBody(
                    connection,
                    statusCode
                )

                val response = parseResponse(
                    responseText,
                    statusCode
                )

                throwHttpError(
                    statusCode,
                    response,
                    "No se pudo descargar el vídeo original."
                )
            }

            val contentType = connection.contentType
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase(Locale.ROOT)

            if (
                contentType == null ||
                contentType !in allowedVideoTypes
            ) {
                throw IOException(
                    "El servidor devolvió un formato de vídeo no permitido."
                )
            }

            val declaredLength = connection.getHeaderFieldLong(
                "Content-Length",
                -1L
            )

            if (declaredLength == 0L || declaredLength > MAX_UPLOAD_BYTES) {
                throw IOException(
                    "El tamaño del vídeo descargado no es válido."
                )
            }

            if (
                expectedSizeBytes != null &&
                declaredLength > 0L &&
                declaredLength != expectedSizeBytes
            ) {
                throw IOException(
                    "El tamaño anunciado por el servidor no coincide."
                )
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            connection.inputStream.use { input ->
                temporaryFile.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)

                    while (true) {
                        val count = input.read(buffer)

                        if (count < 0) break
                        if (count == 0) continue

                        totalBytes += count

                        if (totalBytes > MAX_UPLOAD_BYTES) {
                            throw IOException(
                                "El vídeo descargado supera los 100 MB."
                            )
                        }

                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }

                    output.flush()
                }
            }

            if (totalBytes <= 0L) {
                throw IOException(
                    "El servidor devolvió un vídeo vacío."
                )
            }

            if (
                declaredLength > 0L &&
                totalBytes != declaredLength
            ) {
                throw IOException(
                    "La descarga quedó incompleta."
                )
            }

            if (
                expectedSizeBytes != null &&
                totalBytes != expectedSizeBytes
            ) {
                throw IOException(
                    "El tamaño del vídeo no coincide con el borrador."
                )
            }

            val actualSha256 = bytesToHex(digest.digest())

            if (
                expectedSha256 != null &&
                !actualSha256.equals(
                    expectedSha256,
                    ignoreCase = true
                )
            ) {
                throw IOException(
                    "La verificación SHA-256 del vídeo no coincide."
                )
            }

            val extension = extensionForVideoType(contentType)

            val finalFile = File(
                previewDirectory,
                "$jobId-${actualSha256.take(12)}-${System.nanoTime()}.$extension"
            )

            if (!temporaryFile.renameTo(finalFile)) {
                throw IOException(
                    "No se pudo guardar el vídeo descargado en la caché privada."
                )
            }

            keepTemporaryFile = true
            return finalFile
        } finally {
            connection?.disconnect()

            if (!keepTemporaryFile) {
                temporaryFile.delete()
            }
        }
    }

    private fun extensionForVideoType(contentType: String): String {
        return when (contentType.lowercase(Locale.ROOT)) {
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            "video/x-matroska" -> "mkv"
            else -> throw IOException(
                "No existe una extensión permitida para este vídeo."
            )
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val result = StringBuilder(bytes.size * 2)

        for (byte in bytes) {
            val value = byte.toInt() and 0xff

            result.append(digits[value ushr 4])
            result.append(digits[value and 0x0f])
        }

        return result.toString()
    }

    private fun executeJsonRequest(
        method: String,
        path: String,
        token: String
    ): JSONObject {
        val connection = openConnection(
            path = path,
            method = method,
            token = token
        )

        try {
            return readJsonResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun readJsonResponse(
        connection: HttpURLConnection
    ): JSONObject {
        val statusCode = connection.responseCode

        val responseText = readResponseBody(
            connection,
            statusCode
        )

        val response = parseResponse(
            responseText,
            statusCode
        )

        if (statusCode !in 200..299) {
            throwHttpError(
                statusCode,
                response,
                "No se pudo completar la operación de stickers."
            )
        }

        return response
    }

    private fun openConnection(
        path: String,
        method: String,
        token: String
    ): HttpURLConnection {
        val connection = (
            URL("$BASE_URL$path").openConnection() as HttpURLConnection
        )

        connection.requestMethod = method
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.useCaches = false

        connection.setRequestProperty(
            "Authorization",
            "Bearer $token"
        )

        connection.setRequestProperty(
            "Accept",
            "application/json"
        )

        return connection
    }

    private fun readResponseBody(
        connection: HttpURLConnection,
        statusCode: Int
    ): String {
        val stream = if (statusCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        } ?: return ""

        return stream.use { input ->
            BufferedReader(
                InputStreamReader(
                    input,
                    Charsets.UTF_8
                )
            ).use { reader ->
                reader.readText()
            }
        }
    }

    private fun parseResponse(
        responseText: String,
        statusCode: Int
    ): JSONObject {
        return try {
            JSONObject(responseText)
        } catch (error: Exception) {
            val message = if (statusCode !in 200..299) {
                "Error HTTP $statusCode: respuesta JSON no válida."
            } else {
                "El servidor devolvió una respuesta no válida."
            }

            throw IOException(message, error)
        }
    }

    private fun throwHttpError(
        statusCode: Int,
        response: JSONObject,
        fallback: String
    ): Nothing {
        val serverMessage = response.optString("error")
            .takeIf { it.isNotBlank() }
            ?: fallback

        throw IOException(
            "Error HTTP $statusCode: $serverMessage"
        )
    }

    private fun parseJob(
        jobJson: JSONObject,
        published: Boolean
    ): LiraStickerJob {
        val jobId = jobJson.optString("id")

        if (!isValidJobId(jobId)) {
            throw IOException(
                "El servidor devolvió un identificador de sticker no válido."
            )
        }

        return LiraStickerJob(
            id = jobId,
            state = jobJson.optString("state", "UNKNOWN"),
            sha256 = nullableString(jobJson, "sha256"),
            sizeBytes = jobJson.optLong("sizeBytes", 0L),
            contentType = nullableString(jobJson, "contentType"),
            createdAt = nullableString(jobJson, "createdAt"),
            updatedAt = nullableString(jobJson, "updatedAt"),
            expiresAt = nullableString(jobJson, "expiresAt"),
            error = nullableString(jobJson, "error"),
            published = published
        )
    }

    private fun nullableString(
        json: JSONObject,
        key: String
    ): String? {
        val value = json.opt(key)

        return if (
            value == null ||
            value == JSONObject.NULL ||
            value.toString().isBlank()
        ) {
            null
        } else {
            value.toString()
        }
    }

    private fun isValidJobId(jobId: String): Boolean {
        return jobIdPattern.matches(jobId)
    }
}
