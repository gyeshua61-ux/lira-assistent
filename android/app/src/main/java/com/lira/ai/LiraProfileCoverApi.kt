package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class LiraProfileCover(
    val coverUrl: String?,
    val coverType: String?,
    val duration: Double?
)

object LiraProfileCoverApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_UPLOAD_SIZE =
        30 * 1024 * 1024

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCover(
        callback: (Result<LiraProfileCover>) -> Unit
    ) {
        authenticatedRequest(
            method = "GET",
            contentType = null,
            bytes = null,
            callback = callback
        )
    }

    fun uploadCover(
        fileBytes: ByteArray,
        contentType: String,
        callback: (Result<LiraProfileCover>) -> Unit
    ) {
        val cleanType = contentType
            .substringBefore(';')
            .trim()
            .lowercase()

        val allowedTypes = setOf(
            "image/jpeg",
            "image/png",
            "image/webp",
            "video/mp4",
            "video/quicktime",
            "video/webm"
        )

        if (fileBytes.isEmpty()) {
            callback(Result.failure(
                IllegalArgumentException("El archivo está vacío.")
            ))
            return
        }

        if (fileBytes.size > MAX_UPLOAD_SIZE) {
            callback(Result.failure(
                IllegalArgumentException(
                    "La portada no puede superar los 30 MB."
                )
            ))
            return
        }

        if (cleanType !in allowedTypes) {
            callback(Result.failure(
                IllegalArgumentException(
                    "Formato de portada no permitido."
                )
            ))
            return
        }

        authenticatedRequest(
            method = "PUT",
            contentType = cleanType,
            bytes = fileBytes,
            callback = callback
        )
    }
        private fun authenticatedRequest(
        method: String,
        contentType: String?,
        bytes: ByteArray?,
        callback: (Result<LiraProfileCover>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val connection = URL(
                        "$BASE_URL/api/accounts/profile/cover"
                    ).openConnection() as HttpURLConnection

                    try {
                        connection.requestMethod = method
                        connection.connectTimeout = 20000
                        connection.readTimeout = 60000

                        connection.setRequestProperty(
                            "Accept",
                            "application/json"
                        )
                        connection.setRequestProperty(
                            "Authorization",
                            "Bearer $token"
                        )

                        if (bytes != null && contentType != null) {
                            connection.doOutput = true
                            connection.setRequestProperty(
                                "Content-Type",
                                contentType
                            )
                            connection.setFixedLengthStreamingMode(
                                bytes.size
                            )

                            connection.outputStream.use {
                                it.write(bytes)
                            }
                        }

                        val status = connection.responseCode
                        val stream = if (status in 200..299) {
                            connection.inputStream
                        } else {
                            connection.errorStream
                        }

                        val response = stream?.use {
                            BufferedReader(InputStreamReader(it)).readText()
                        } ?: ""

                        val json = JSONObject(response)

                        if (status !in 200..299 ||
                            !json.optBoolean("success", false)
                        ) {
                            throw Exception(
                                json.optString(
                                    "error",
                                    "No se pudo procesar la portada."
                                )
                            )
                        }

                        val data = json.getJSONObject("result")
                        val url = data.optString("coverUrl", "")
                            .takeIf { it.isNotBlank() }

                        val type = data.optString("coverType", "")
                            .takeIf { it.isNotBlank() }

                        val durationValue = data.opt("duration")
                        val duration = if (
                            durationValue == null ||
                            durationValue == JSONObject.NULL
                        ) null else durationValue.toString().toDoubleOrNull()

                        val cover = LiraProfileCover(
                            coverUrl = url,
                            coverType = type,
                            duration = duration
                        )

                        mainHandler.post {
                            callback(Result.success(cover))
                        }
                    } finally {
                        connection.disconnect()
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }
}
