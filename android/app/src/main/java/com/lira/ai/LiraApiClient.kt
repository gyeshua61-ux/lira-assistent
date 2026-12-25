package com.lira.ai

import android.os.Handler
import android.os.Looper
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class LiraChatMessage(
    val role: String,
    val content: String
)

object LiraApiClient {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val CHAT_ENDPOINT = "$BASE_URL/api/chat"

    private val executor = Executors.newSingleThreadExecutor()

    private val mainHandler = Handler(Looper.getMainLooper())

    private val firebaseAuth: FirebaseAuth
        get() = FirebaseAuth.getInstance()

    fun sendMessage(
        message: String,
        history: List<LiraChatMessage> = emptyList(),
        area: String = "general",
        callback: (Result<String>) -> Unit
    ) {
        val cleanMessage = message.trim()

        if (area !in setOf("general", "informatica")) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El área de LIRA no es válida."
                    )
                )
            )
            return
        }

        if (cleanMessage.isEmpty()) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Escribe un mensaje antes de enviarlo."
                    )
                )
            )
            return
        }

        if (cleanMessage.length > 10000) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El mensaje es demasiado largo."
                    )
                )
            )
            return
        }

        if (history.size > 30) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El historial contiene demasiados mensajes."
                    )
                )
            )
            return
        }

        val invalidHistory = history.any {
            (it.role != "user" && it.role != "assistant") ||
                it.content.isBlank() ||
                it.content.length > 10000
        }

        if (invalidHistory) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El historial de conversación no es válido."
                    )
                )
            )
            return
        }

        val currentUser = firebaseAuth.currentUser

        if (currentUser == null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Debes iniciar sesión en LIRA."
                    )
                )
            )
            return
        }

        currentUser.getIdToken(false)
            .addOnCompleteListener { task ->

                if (!task.isSuccessful) {
                    callback(
                        Result.failure(
                            task.exception
                                ?: Exception(
                                    "No se pudo obtener el token de Firebase."
                                )
                        )
                    )
                    return@addOnCompleteListener
                }

                val token = task.result?.token

                if (token.isNullOrBlank()) {
                    callback(
                        Result.failure(
                            Exception(
                                "Firebase no proporcionó un token válido."
                            )
                        )
                    )
                    return@addOnCompleteListener
                }

                executor.execute {
                    try {
                        val result = executeChatRequest(
                            message = cleanMessage,
                            history = history,
                            area = area,
                            token = token
                        )

                        mainHandler.post {
                            callback(Result.success(result))
                        }

                    } catch (error: Exception) {
                        mainHandler.post {
                            callback(Result.failure(error))
                        }
                    }
                }
            }
    }

    private fun executeChatRequest(
        message: String,
        history: List<LiraChatMessage>,
        area: String,
        token: String
    ): String {

        val historyJson = JSONArray()

        history.forEach { item ->
            val messageObject = JSONObject().apply {
                put("role", item.role)
                put("content", item.content)
            }

            historyJson.put(messageObject)
        }

        val requestBody = JSONObject().apply {
            put("message", message)
            put("history", historyJson)
            put("area", area)
        }

        val connection = (
            URL(CHAT_ENDPOINT).openConnection()
            as HttpURLConnection
        )

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
            connection.doOutput = true

            connection.setRequestProperty(
                "Content-Type",
                "application/json; charset=utf-8"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            OutputStreamWriter(
                connection.outputStream,
                Charsets.UTF_8
            ).use { writer ->
                writer.write(requestBody.toString())
                writer.flush()
            }

            val statusCode = connection.responseCode

            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = responseStream?.use { stream ->
                BufferedReader(
                    InputStreamReader(
                        stream,
                        Charsets.UTF_8
                    )
                ).use { reader ->
                    reader.readText()
                }
            } ?: ""

            val responseJson = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida."
                )
            }

            if (statusCode !in 200..299) {
                val serverError = responseJson.optString(
                    "error",
                    "Error de conexión con LIRA."
                )

                throw Exception(
                    "Error HTTP $statusCode: $serverError"
                )
            }

            val reply = responseJson.optString("reply", "")

            if (reply.isBlank()) {
                throw Exception(
                    "El servidor no devolvió una respuesta."
                )
            }

            return reply

        } finally {
            connection.disconnect()
        }
    }
}
