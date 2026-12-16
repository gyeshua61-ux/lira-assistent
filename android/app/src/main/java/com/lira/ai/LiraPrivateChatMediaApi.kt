package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object LiraPrivateChatMediaApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    private const val MAX_VIDEO_BYTES = 100 * 1024 * 1024

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val allowedImageTypes = setOf(
        "image/jpeg",
        "image/png",
        "image/webp",
        "image/gif"
    )

    private val allowedVideoTypes = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/3gpp"
    )

    fun uploadMedia(
        conversationId: String,
        fileBytes: ByteArray,
        contentType: String,
        messageType: String = "auto",
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        if (!Regex("^[a-f0-9]{64}$").matches(conversationId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de conversación no es válido."
                    )
                )
            )
            return
        }

        val cleanType = contentType
            .substringBefore(";")
            .trim()
            .lowercase()

        val isImage = cleanType in allowedImageTypes
        val isVideo = cleanType in allowedVideoTypes

        if (!isImage && !isVideo) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Este formato multimedia no está permitido."
                    )
                )
            )
            return
        }

        val cleanMessageType = messageType
            .trim()
            .lowercase()

        if (
            cleanMessageType !in setOf("auto", "sticker") ||
            (cleanMessageType == "sticker" && !isVideo)
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El tipo de sticker o archivo no es válido."
                    )
                )
            )
            return
        }

        val maxBytes = if (isImage) {
            MAX_IMAGE_BYTES
        } else {
            MAX_VIDEO_BYTES
        }

        if (fileBytes.isEmpty() || fileBytes.size > maxBytes) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        if (isImage) {
                            "La imagen no puede superar los 20 MB."
                        } else {
                            "El vídeo no puede superar los 100 MB."
                        }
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
                    val message = executeUpload(
                        conversationId = conversationId,
                        fileBytes = fileBytes,
                        contentType = cleanType,
                        messageType = cleanMessageType,
                        token = token
                    )

                    mainHandler.post {
                        callback(Result.success(message))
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
        conversationId: String,
        fileBytes: ByteArray,
        contentType: String,
        messageType: String,
        token: String
    ): LiraPrivateMessage {

        val endpoint =
            "$BASE_URL/api/private-chat/conversations/" +
                "$conversationId/media"

        val connection = URL(endpoint)
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 30000
            connection.readTimeout = 180000
            connection.doOutput = true

            connection.setFixedLengthStreamingMode(fileBytes.size)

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

            if (messageType == "sticker") {
                connection.setRequestProperty(
                    "X-Lira-Message-Type",
                    "sticker"
                )
            }

            connection.outputStream.use { output ->
                output.write(fileBytes)
                output.flush()
            }

            val statusCode = connection.responseCode

            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = responseStream?.use { stream ->
                BufferedReader(
                    InputStreamReader(stream, Charsets.UTF_8)
                ).use { reader ->
                    reader.readText()
                }
            } ?: ""

            val response = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida.",
                    error
                )
            }

            if (statusCode !in 200..299) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo enviar el archivo multimedia."
                    )
                )
            }

            if (!response.optBoolean("success", false)) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo guardar el archivo multimedia."
                    )
                )
            }

            val result = response.getJSONObject("result")

            val messageId = result.getString("messageId")
            val senderUid = result.getString("senderUid")
            val mediaUrl = result.getString("mediaUrl")

            val durationValue = result.opt("durationMs")

            val durationMs = if (
                durationValue == null ||
                durationValue == JSONObject.NULL
            ) {
                null
            } else {
                durationValue.toString().toDoubleOrNull()?.toLong()
            }

            return LiraPrivateMessage(
                messageId = messageId,
                senderUid = senderUid,
                text = result.optString("text", ""),
                createdAt = nullableString(result, "createdAt"),
                messageType = result.optString(
                    "messageType",
                    if (messageType == "sticker") {
                        "sticker"
                    } else if (contentType.startsWith("image/")) {
                        "image"
                    } else {
                        "video"
                    }
                ),
                mediaUrl = mediaUrl,
                durationMs = durationMs,
                contentType = nullableString(result, "contentType")
            )

        } finally {
            connection.disconnect()
        }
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
}
