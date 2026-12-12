package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object LiraVoiceNotesApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_AUDIO_BYTES = 10 * 1024 * 1024
    private const val MAX_DURATION_MS = 5 * 60 * 1000L
    private const val MIN_DURATION_MS = 1000L
    private const val AUDIO_CONTENT_TYPE = "audio/mp4"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun sendVoiceNote(
        conversationId: String,
        audioBytes: ByteArray,
        durationMs: Long,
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

        if (durationMs !in MIN_DURATION_MS..MAX_DURATION_MS) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "La nota de voz debe durar entre 1 segundo y 5 minutos."
                    )
                )
            )
            return
        }

        if (audioBytes.isEmpty() || audioBytes.size > MAX_AUDIO_BYTES) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El archivo de audio supera el tamaño permitido."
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
                    val message = uploadVoiceNote(
                        conversationId = conversationId,
                        audioBytes = audioBytes,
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

    private fun uploadVoiceNote(
        conversationId: String,
        audioBytes: ByteArray,
        token: String
    ): LiraPrivateMessage {
        val connection = URL(
            "$BASE_URL/api/private-chat/conversations/" +
                "$conversationId/voice-notes"
        ).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000
            connection.readTimeout = 120000
            connection.doOutput = true

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )
            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )
            connection.setRequestProperty(
                "Content-Type",
                AUDIO_CONTENT_TYPE
            )
            connection.setFixedLengthStreamingMode(audioBytes.size)

            connection.outputStream.use { output ->
                output.write(audioBytes)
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

            if (
                statusCode !in 200..299 ||
                !response.optBoolean("success", false)
            ) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo enviar la nota de voz."
                    )
                )
            }

            val item = response.getJSONObject("result")
            val mediaUrl = item.optString("mediaUrl", "")

            if (mediaUrl.isBlank()) {
                throw Exception(
                    "El servidor no devolvió el audio de la nota de voz."
                )
            }

            return LiraPrivateMessage(
                messageId = item.getString("messageId"),
                senderUid = item.getString("senderUid"),
                text = item.optString("text", ""),
                createdAt = item.optString("createdAt").takeIf {
                    it.isNotBlank() && it != "null"
                },
                messageType = item.optString("messageType", "voice"),
                mediaUrl = mediaUrl,
                durationMs = item.optLong("durationMs"),
                contentType = item.optString(
                    "contentType",
                    AUDIO_CONTENT_TYPE
                )
            )
        } finally {
            connection.disconnect()
        }
    }
}
