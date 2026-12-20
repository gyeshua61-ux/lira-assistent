package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

object LiraGroupAssistantApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun fail(
        callback: (Result<LiraGroupsResponse>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun encode(
        value: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ): String? {
        val clean = value.trim()

        if (clean.isBlank()) {
            fail(
                callback,
                IllegalArgumentException(
                    "El identificador de la comunidad no es válido."
                )
            )
            return null
        }

        return URLEncoder.encode(clean, "UTF-8")
    }

    fun initialize(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        request(
            "POST",
            "/api/groups/$id/lira/initialize",
            callback = callback
        )
    }

    fun getSettings(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        request(
            "GET",
            "/api/groups/$id/lira/settings",
            callback = callback
        )
    }

    fun updateSettings(
        groupId: String,
        enabled: Boolean? = null,
        instructions: String? = null,
        keepConversationContext: Boolean? = null,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return

        if (
            instructions != null &&
            instructions.length > 8000
        ) {
            fail(
                callback,
                IllegalArgumentException(
                    "Las instrucciones no pueden superar 8000 caracteres."
                )
            )
            return
        }

        val body = JSONObject().apply {
            enabled?.let { put("enabled", it) }
            instructions?.let { put("instructions", it) }
            keepConversationContext?.let {
                put("keepConversationContext", it)
            }
        }

        if (body.length() == 0) {
            fail(
                callback,
                IllegalArgumentException(
                    "No hay cambios de configuración."
                )
            )
            return
        }

        request(
            "PATCH",
            "/api/groups/$id/lira/settings",
            body,
            callback
        )
    }

    fun sendMessage(
        groupId: String,
        message: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        val cleanMessage = message.trim()

        if (
            cleanMessage.isBlank() ||
            cleanMessage.length > 10000
        ) {
            fail(
                callback,
                IllegalArgumentException(
                    "El mensaje debe tener entre 1 y 10000 caracteres."
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("message", cleanMessage)
        }

        request(
            "POST",
            "/api/groups/$id/lira/messages",
            body,
            callback
        )
    }

    fun getWorkspace(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        request(
            "GET",
            "/api/groups/$id/lira/workspace",
            callback = callback
        )
    }

    fun createTask(
        groupId: String,
        title: String,
        description: String = "",
        projectId: String? = null,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()

        if (cleanTitle.isBlank() || cleanTitle.length > 200) {
            fail(
                callback,
                IllegalArgumentException(
                    "El título debe tener entre 1 y 200 caracteres."
                )
            )
            return
        }

        if (cleanDescription.length > 5000) {
            fail(
                callback,
                IllegalArgumentException(
                    "La descripción no puede superar 5000 caracteres."
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("title", cleanTitle)
            put("description", cleanDescription)
            if (projectId != null) put("projectId", projectId)
        }

        request(
            "POST",
            "/api/groups/$id/lira/tasks",
            body,
            callback
        )
    }

    fun completeTask(
        groupId: String,
        taskId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        val task = encode(taskId, callback) ?: return

        request(
            "PATCH",
            "/api/groups/$id/lira/tasks/$task/complete",
            callback = callback
        )
    }

    fun createProject(
        groupId: String,
        name: String,
        description: String = "",
        repository: String? = null,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val id = encode(groupId, callback) ?: return
        val cleanName = name.trim()
        val cleanDescription = description.trim()

        if (cleanName.isBlank() || cleanName.length > 200) {
            fail(
                callback,
                IllegalArgumentException(
                    "El nombre debe tener entre 1 y 200 caracteres."
                )
            )
            return
        }

        if (cleanDescription.length > 5000) {
            fail(
                callback,
                IllegalArgumentException(
                    "La descripción no puede superar 5000 caracteres."
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("name", cleanName)
            put("description", cleanDescription)
            if (repository != null) put("repository", repository)
        }

        request(
            "POST",
            "/api/groups/$id/lira/projects",
            body,
            callback
        )
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                fail(callback, error)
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
                    fail(callback, error)
                }
            }
        }
    }

    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): LiraGroupsResponse {
        val connection = (
            URL("$BASE_URL$path").openConnection()
                as HttpURLConnection
        )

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
                    "Error HTTP $statusCode: " +
                        responseJson.optString(
                            "error",
                            "No se pudo conectar con LIRA."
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

            return LiraGroupsResponse(
                success = true,
                result = responseJson.opt("result")
            )
        } finally {
            connection.disconnect()
        }
    }
}
