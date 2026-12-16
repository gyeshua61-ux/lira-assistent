package com.lira.ai

import android.content.ContentResolver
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
import java.util.Locale
import java.util.concurrent.Executors

/** Estado devuelto por la API de borradores y moderación de stickers. */
data class LiraStickerJob(
    val id: String,
    val state: String,
    val sha256: String?,
    val sizeBytes: Long,
    val createdAt: String?,
    val updatedAt: String?,
    val expiresAt: String?,
    val moderation: String?,
    val error: String?,
    val published: Boolean = false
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

        if (resolvedType in allowedVideoTypes) {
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

        return extensionType?.takeIf { it in allowedVideoTypes }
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

    /** Guarda el vídeo como borrador privado; todavía no lo modera. */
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

    /** Inicia la inspección y moderación de un borrador guardado. */
    fun startModeration(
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
            executeStartModeration(jobId, token)
        }
    }

    /** Consulta el estado actual del trabajo del usuario autenticado. */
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

    /** Elimina el borrador o trabajo del usuario autenticado. */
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

    private fun executeUpload(
        contentResolver: ContentResolver,
        uri: Uri,
        contentType: String,
        token: String
    ): LiraStickerJob {
        openVideoInputStream(contentResolver, uri).use { input ->
            val connection = openConnection(DRAFTS_PATH, "POST", token)

            try {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType)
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

                val statusCode = connection.responseCode
                val response = parseResponse(
                    readResponseBody(connection, statusCode),
                    statusCode
                )

                if (statusCode !in 200..299) {
                    throwHttpError(
                        statusCode,
                        response,
                        "No se pudo guardar el vídeo."
                    )
                }

                val jobJson = response.optJSONObject("job")
                    ?: throw IOException(
                        "El servidor no devolvió el trabajo de stickers."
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

    private fun executeStartModeration(
        jobId: String,
        token: String
    ): LiraStickerJob {
        val response = executeJsonRequest(
            method = "POST",
            path = "$DRAFTS_PATH/$jobId/moderate",
            token = token,
            allowConflictJob = true,
            allowUnprocessableJob = true
        )

        val jobJson = response.body.optJSONObject("job")
            ?: throw IOException(
                response.body.optString(
                    "error",
                    "El servidor no devolvió el resultado de moderación."
                )
            )

        return parseJob(
            jobJson,
            response.body.optBoolean("published", false)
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

        val jobJson = response.body.optJSONObject("job")
            ?: throw IOException(
                "El servidor no devolvió el trabajo solicitado."
            )

        return parseJob(
            jobJson,
            response.body.optBoolean("published", false)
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

        val jobJson = response.body.optJSONObject("job")
            ?: throw IOException(
                "El servidor no confirmó la eliminación del trabajo."
            )
                    return parseJob(
            jobJson,
            response.body.optBoolean("published", false)
        )
    }

    private data class JsonHttpResponse(
        val statusCode: Int,
        val body: JSONObject
    )

    private fun executeJsonRequest(
        method: String,
        path: String,
        token: String,
        allowConflictJob: Boolean = false,
        allowUnprocessableJob: Boolean = false
    ): JsonHttpResponse {
        val connection = openConnection(path, method, token)

        try {
            if (method == "POST") {
                connection.doOutput = true
                connection.outputStream.use { output ->
                    output.flush()
                }
            }

            val statusCode = connection.responseCode
            val body = parseResponse(
                readResponseBody(connection, statusCode),
                statusCode
            )

            val acceptedErrorStatus =
                (allowConflictJob && statusCode == HttpURLConnection.HTTP_CONFLICT) ||
                    (allowUnprocessableJob && statusCode == 422)

            if (statusCode !in 200..299 && !acceptedErrorStatus) {
                throwHttpError(
                    statusCode,
                    body,
                    "No se pudo completar la operación de stickers."
                )
            }

            return JsonHttpResponse(statusCode, body)
        } finally {
            connection.disconnect()
        }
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
                InputStreamReader(input, Charsets.UTF_8)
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
                "Error HTTP $statusCode: el servidor devolvió una respuesta sin formato JSON."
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

        throw IOException("Error HTTP $statusCode: $serverMessage")
    }

    private fun parseJob(
        jobJson: JSONObject,
        published: Boolean
    ): LiraStickerJob {
        val jobId = jobJson.optString("id")
        if (!isValidJobId(jobId)) {
            throw IOException(
                "El servidor devolvió un identificador de trabajo no válido."
            )
        }

        return LiraStickerJob(
            id = jobId,
            state = jobJson.optString("state", "UNKNOWN"),
            sha256 = nullableString(jobJson, "sha256"),
            sizeBytes = jobJson.optLong("sizeBytes", 0L),
            createdAt = nullableString(jobJson, "createdAt"),
            updatedAt = nullableString(jobJson, "updatedAt"),
            expiresAt = nullableString(jobJson, "expiresAt"),
            moderation = nullableJsonString(jobJson, "moderation"),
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

    private fun nullableJsonString(
        json: JSONObject,
        key: String
    ): String? {
        val value = json.opt(key)

        return if (value == null || value == JSONObject.NULL) {
            null
        } else {
            value.toString()
        }
    }

    private fun isValidJobId(jobId: String): Boolean {
        return jobIdPattern.matches(jobId)
    }
}
