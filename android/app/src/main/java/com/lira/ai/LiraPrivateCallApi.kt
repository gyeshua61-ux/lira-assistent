package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class LiraPrivateCallSession(
    val callId: String,
    val status: String,
    val callType: String,
    val serverUrl: String? = null,
    val participantToken: String? = null,
    val notificationStatus: String? = null,
    val notificationSent: Boolean? = null,
    val registeredDevices: Int? = null
)

object LiraPrivateCallApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun registerDevice(
        fcmToken: String,
        callback: (Result<Unit>) -> Unit
    ) {
        if (fcmToken.isBlank() || fcmToken.length > 4096) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El token del dispositivo no es válido."
                    )
                )
            )
            return
        }

        val body = JSONObject().put("token", fcmToken)

        request(
            method = "POST",
            path = "/api/private-calls/devices",
            body = body
        ) { result ->
            callback(result.map { Unit })
        }
    }

    fun unregisterDevice(
        fcmToken: String,
        callback: (Result<Unit>) -> Unit
    ) {
        if (fcmToken.isBlank()) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Falta el token del dispositivo."
                    )
                )
            )
            return
        }

        val body = JSONObject().put("token", fcmToken)

        request(
            method = "DELETE",
            path = "/api/private-calls/devices",
            body = body
        ) { result ->
            callback(result.map { Unit })
        }
    }

    fun startCall(
        conversationId: String,
        callType: String,
        callback: (Result<LiraPrivateCallSession>) -> Unit
    ) {
        if (!isValidConversationId(conversationId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "La conversación no es válida."
                    )
                )
            )
            return
        }

        if (callType !in listOf("audio", "video")) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El tipo de llamada no es válido."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("conversationId", conversationId)
            put("callType", callType)
        }

        request(
            method = "POST",
            path = "/api/private-calls",
            body = body
        ) { result ->
            callback(
                result.mapCatching { json ->
                    val session = parseSession(
                        json.getJSONObject("result")
                    )

                    val notification = json.optJSONObject(
                        "notification"
                    )

                    session.copy(
                        notificationStatus = notification
                            ?.optString("status")
                            ?.takeIf { it.isNotBlank() },

                        notificationSent = notification
                            ?.optBoolean("sent"),

                        registeredDevices = notification
                            ?.optInt("registeredDevices")
                    )
                }
            )
        }
    }

    fun acceptCall(
        callId: String,
        callback: (Result<LiraPrivateCallSession>) -> Unit
    ) {
        if (!isValidCallId(callId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de llamada no es válido."
                    )
                )
            )
            return
        }

        request(
            method = "POST",
            path = "/api/private-calls/$callId/accept",
            body = JSONObject()
        ) { result ->
            callback(
                result.mapCatching { json ->
                    parseSession(
                        json.getJSONObject("result")
                    )
                }
            )
        }
    }

    fun getCall(
        callId: String,
        callback: (Result<LiraPrivateCallSession>) -> Unit
    ) {
        if (!isValidCallId(callId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de llamada no es válido."
                    )
                )
            )
            return
        }

        request(
            method = "GET",
            path = "/api/private-calls/$callId"
        ) { result ->
            callback(
                result.mapCatching { json ->
                    parseSession(
                        json.getJSONObject("result")
                    )
                }
            )
        }
    }

    fun endCall(
        callId: String,
        action: String,
        callback: (Result<Unit>) -> Unit
    ) {
        if (!isValidCallId(callId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de llamada no es válido."
                    )
                )
            )
            return
        }

        if (action !in listOf("reject", "cancel", "end")) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "La acción de llamada no es válida."
                    )
                )
            )
            return
        }

        val body = JSONObject().put("action", action)

        request(
            method = "POST",
            path = "/api/private-calls/$callId/end",
            body = body
        ) { result ->
            callback(result.map { Unit })
        }
    }

    private fun parseSession(
        item: JSONObject
    ): LiraPrivateCallSession {
        val callId = item.optString("callId", "")
        val status = item.optString("status", "")
        val callType = item.optString("callType", "")

        if (callId.isBlank() || status.isBlank()) {
            throw Exception(
                "La respuesta de llamada está incompleta."
            )
        }

        return LiraPrivateCallSession(
            callId = callId,
            status = status,
            callType = callType,
            serverUrl = item.optString("serverUrl")
                .takeIf {
                    it.isNotBlank() && it != "null"
                },
            participantToken = item.optString("participantToken")
                .takeIf {
                    it.isNotBlank() && it != "null"
                }
        )
    }

    private fun isValidConversationId(
        value: String
    ): Boolean {
        return Regex("^[a-f0-9]{64}$")
            .matches(value)
    }

    private fun isValidCallId(
        value: String
    ): Boolean {
        return Regex(
            "^[a-f0-9-]{36}$",
            RegexOption.IGNORE_CASE
        ).matches(value)
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<JSONObject>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val response = executeRequest(
                        method = method,
                        path = path,
                        body = body,
                        token = token
                    )

                    mainHandler.post {
                        callback(Result.success(response))
                    }

                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }

    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): JSONObject {
        val connection = URL("$BASE_URL$path")
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 30000

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            if (body != null) {
                connection.doOutput = true

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json; charset=utf-8"
                )

                OutputStreamWriter(
                    connection.outputStream,
                    Charsets.UTF_8
                ).use { writer ->
                    writer.write(body.toString())
                    writer.flush()
                }
            }

            val statusCode = connection.responseCode

            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = stream?.use {
                BufferedReader(
                    InputStreamReader(
                        it,
                        Charsets.UTF_8
                    )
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
                    "Error HTTP $statusCode: " +
                        response.optString(
                            "error",
                            "No se pudo completar la operación."
                        )
                )
            }

            if (!response.optBoolean("success", false)) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
                )
            }

            return response

        } finally {
            connection.disconnect()
        }
    }
}
