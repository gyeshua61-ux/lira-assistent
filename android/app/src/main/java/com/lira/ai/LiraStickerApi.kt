
package com.lira.ai

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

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

    private const val MODERATE_PATH =
        "/api/stickers/moderate"

    private const val MAX_UPLOAD_BYTES =
        100L * 1024L * 1024L

    private const val BUFFER_SIZE = 64 * 1024

    private const val CONNECT_TIMEOUT = 30_000
    private const val READ_TIMEOUT = 180_000

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val allowedVideoTypes = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/3gpp",
        "video/x-matroska"
    )

    fun uploadVideo(
        contentResolver: ContentResolver,
        uri: Uri,
        callback: (Result<LiraStickerJob>) -> Unit
    ) {
        val contentType = contentResolver
            .getType(uri)
            ?.substringBefore(";")
            ?.trim()
            ?.lowercase()
            .orEmpty()

        if (contentType !in allowedVideoTypes) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El formato del vídeo no está permitido."
                    )
                )
            )
            return
        }

        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val job = executeUpload(
                        contentResolver = contentResolver,
                        uri = uri,
                        contentType = contentType,
                        token = token
                    )

                    mainHandler.post {
                        callback(Result.success(job))
                    }

                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }

    fun getJob(
        jobId: String,
        callback: (Result<LiraStickerJob>) -> Unit
    ) {
        if (!isValidJobId(jobId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del trabajo no es válido."
                    )
                )
            )
            return
        }

        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val job = executeGetJob(jobId, token)

                    mainHandler.post {
                        callback(Result.success(job))
                    }

                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }

    fun deleteJob(
        jobId: String,
        callback: (Result<LiraStickerJob>) -> Unit
    ) {
        if (!isValidJobId(jobId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del trabajo no es válido."
                    )
                )
            )
            return
        }

        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val job = executeDeleteJob(jobId, token)

                    mainHandler.post {
                        callback(Result.success(job))
                    }

                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }

    private fun executeUpload(
        contentResolver: ContentResolver,
        uri: Uri,
        contentType: String,
        token: String
    ): LiraStickerJob {

        val connection = URL(
            "$BASE_URL$MODERATE_PATH"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT
            connection.doOutput = true
            connection.useCaches = false

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Content-Type",
                contentType
            )

            val assetDescriptor =
                contentResolver.openAssetFileDescriptor(uri, "r")

            val declaredLength = assetDescriptor?.length ?: -1L

            if (declaredLength > MAX_UPLOAD_BYTES) {
                assetDescriptor?.close()
                throw IllegalArgumentException(
                    "El vídeo no puede superar los 100 MB."
                )
            }

            if (declaredLength >= 0L) {
                connection.setFixedLengthStreamingMode(
                    declaredLength
                )
            } else {
                connection.setChunkedStreamingMode(
                    BUFFER_SIZE
                )
            }

            var totalBytes = 0L

            val inputStream: InputStream =
                assetDescriptor?.createInputStream()
                    ?: contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException(
                        "No se pudo abrir el vídeo seleccionado."
                    )

            inputStream.use { input ->
                connection.outputStream.use { output ->

                    val buffer = ByteArray(BUFFER_SIZE)

                    while (true) {
                        val count = input.read(buffer)

                        if (count == -1) {
                            break
                        }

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
            }

            if (totalBytes == 0L) {
                throw IllegalArgumentException(
                    "El vídeo seleccionado está vacío."
                )
            }

            if (
                declaredLength >= 0L &&
                totalBytes != declaredLength
            ) {
                throw IllegalStateException(
                    "El tamaño del vídeo cambió durante la lectura."
                )
            }

            val statusCode = connection.responseCode

            val responseText = readResponse(connection)

            val response = parseResponse(responseText)

            val jobJson = response.optJSONObject("job")

            if (jobJson == null) {
                throw Exception(
                    response.optString(
                        "error",
                        "El servidor no devolvió el trabajo de stickers."
                    )
                )
            }

            if (statusCode !in 200..299 && statusCode != 422) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo procesar el vídeo."
                    )
                )
            }

            return parseJob(
                jobJson = jobJson,
                published = response.optBoolean(
                    "published",
                    false
                )
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun executeGetJob(
        jobId: String,
        token: String
    ): LiraStickerJob {

        val connection = URL(
            "$BASE_URL/api/stickers/jobs/$jobId"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT

            setAuthHeaders(connection, token)

            val statusCode = connection.responseCode
            val responseText = readResponse(connection)
            val response = parseResponse(responseText)

            if (statusCode !in 200..299) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo consultar el trabajo."
                    )
                )
            }

            val jobJson = response.optJSONObject("job")
                ?: throw Exception(
                    "El servidor no devolvió el trabajo solicitado."
                )

            return parseJob(
                jobJson = jobJson,
                published = false
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun executeDeleteJob(
        jobId: String,
        token: String
    ): LiraStickerJob {

        val connection = URL(
            "$BASE_URL/api/stickers/jobs/$jobId"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "DELETE"
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT

            setAuthHeaders(connection, token)

            val statusCode = connection.responseCode
            val responseText = readResponse(connection)
            val response = parseResponse(responseText)

            if (statusCode !in 200..299) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo eliminar el trabajo."
                    )
                )
            }

            val jobJson = response.optJSONObject("job")
                ?: throw Exception(
                    "El servidor no confirmó la eliminación."
                )

            return parseJob(
                jobJson = jobJson,
                published = false
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun setAuthHeaders(
        connection: HttpURLConnection,
        token: String
    ) {
        connection.setRequestProperty(
            "Authorization",
            "Bearer $token"
        )

        connection.setRequestProperty(
            "Accept",
            "application/json"
        )
    }

    private fun readResponse(
        connection: HttpURLConnection
    ): String {
        val statusCode = connection.responseCode

        val stream = if (statusCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        }

        return stream?.use {
            BufferedReader(
                InputStreamReader(it, Charsets.UTF_8)
            ).use { reader ->
                reader.readText()
            }
        }.orEmpty()
    }

    private fun parseResponse(
        responseText: String
    ): JSONObject {
        return try {
            JSONObject(responseText)
        } catch (error: Exception) {
            throw Exception(
                "El servidor devolvió una respuesta no válida.",
                error
            )
        }
    }

    private fun parseJob(
        jobJson: JSONObject,
        published: Boolean
    ): LiraStickerJob {

        val jobId = jobJson.optString("id")

        if (jobId.isBlank()) {
            throw Exception(
                "El servidor devolvió un trabajo sin identificador."
            )
        }

        return LiraStickerJob(
            id = jobId,
            state = jobJson.optString(
                "state",
                "UNKNOWN"
            ),
            sha256 = nullableString(
                jobJson,
                "sha256"
            ),
            sizeBytes = jobJson.optLong(
                "sizeBytes",
                0L
            ),
            createdAt = nullableString(
                jobJson,
                "createdAt"
            ),
            updatedAt = nullableString(
                jobJson,
                "updatedAt"
            ),
            expiresAt = nullableString(
                jobJson,
                "expiresAt"
            ),
            moderation = nullableJsonString(
                jobJson,
                "moderation"
            ),
            error = nullableString(
                jobJson,
                "error"
            ),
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

        return if (
            value == null ||
            value == JSONObject.NULL
        ) {
            null
        } else {
            value.toString()
        }
    }

    private fun isValidJobId(
        jobId: String
    ): Boolean {
        return jobId.isNotBlank() &&
            jobId.length <= 128 &&
            jobId.matches(
                Regex("^[a-zA-Z0-9_-]+$")
            )
    }
}
