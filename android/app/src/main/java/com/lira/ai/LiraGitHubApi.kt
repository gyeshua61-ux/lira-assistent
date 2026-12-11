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

data class LiraGitHubStatus(
    val connected: Boolean,
    val account: String?,
    val connectedAt: String?
)

object LiraGitHubApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // Solicitar al backend la dirección oficial de autorización.
    fun startConnection(
        callback: (Result<String>) -> Unit
    ) {
        request(
            method = "POST",
            path = "/api/github/connect/start",
            body = JSONObject()
        ) { result ->

            result.fold(
                onSuccess = { response ->
                    val installUrl = response.optString("installUrl")

                    if (
                        installUrl.isBlank() ||
                        !installUrl.startsWith(
                            "https://github.com/apps/"
                        )
                    ) {
                        callback(
                            Result.failure(
                                Exception(
                                    "El servidor devolvió una dirección de GitHub no válida."
                                )
                            )
                        )
                    } else {
                        callback(Result.success(installUrl))
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Consultar si la cuenta GitHub está conectada.
    fun getStatus(
        callback: (Result<LiraGitHubStatus>) -> Unit
    ) {
        request(
            method = "GET",
            path = "/api/github/status"
        ) { result ->

            result.fold(
                onSuccess = { response ->
                    callback(
                        Result.success(
                            LiraGitHubStatus(
                                connected = response.optBoolean(
                                    "connected",
                                    false
                                ),
                                account = response.optString(
                                    "account"
                                ).takeIf {
                                    it.isNotBlank() &&
                                        it != "null"
                                },
                                connectedAt = response.optString(
                                    "connectedAt"
                                ).takeIf {
                                    it.isNotBlank() &&
                                        it != "null"
                                }
                            )
                        )
                    )
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Desconectar la cuenta GitHub del usuario.
    fun disconnect(
        callback: (Result<Boolean>) -> Unit
    ) {
        request(
            method = "POST",
            path = "/api/github/disconnect",
            body = JSONObject()
        ) { result ->

            result.fold(
                onSuccess = {
                    callback(Result.success(true))
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Ejecutar una petición autenticada.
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

    // Comunicación HTTPS autenticada con Railway.
    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): JSONObject {

        val connection = (
            URL("$BASE_URL$path").openConnection()
                as HttpURLConnection
            )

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
                    InputStreamReader(it, Charsets.UTF_8)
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
                throw Exception(
                    responseJson.optString(
                        "error",
                        "Error de conexión con LIRA."
                    )
                )
            }

            if (!responseJson.optBoolean("success", false)) {
                throw Exception(
                    responseJson.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
                )
            }

            return responseJson

        } finally {
            connection.disconnect()
        }
    }
}
