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

data class LiraGroupsResponse(
    val success: Boolean,
    val result: Any?
)

object LiraGroupsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun deliverFailure(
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
        val cleanValue = value.trim()

        if (cleanValue.isBlank()) {
            deliverFailure(
                callback,
                IllegalArgumentException("El identificador no es válido.")
            )
            return null
        }

        return URLEncoder.encode(cleanValue, "UTF-8")
    }

    // Crear una comunidad.
    fun createGroup(
        name: String,
        description: String,
        isPublic: Boolean,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val cleanName = name.trim()
        val cleanDescription = description.trim()

        if (cleanName.isBlank()) {
            deliverFailure(
                callback,
                IllegalArgumentException("El nombre de la comunidad es obligatorio.")
            )
            return
        }

        val body = JSONObject().apply {
            put("name", cleanName)
            put("description", cleanDescription)
            put("visibility", if (isPublic) "public" else "private")
        }

        request("POST", "/api/groups", body, callback)
    }

    // Consultar mis comunidades.
    fun getMyGroups(
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        request("GET", "/api/groups/mine", callback = callback)
    }

    // Explorar comunidades públicas.
    fun getPublicGroups(
        limit: Int = 50,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        if (limit !in 1..100) {
            deliverFailure(
                callback,
                IllegalArgumentException("El límite debe estar entre 1 y 100.")
            )
            return
        }

        request(
            "GET",
            "/api/groups/public?limit=$limit",
            callback = callback
        )
    }

    // Consultar una comunidad.
    fun getGroup(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        request("GET", "/api/groups/$encodedGroupId", callback = callback)
    }

    // Solicitar ingreso a una comunidad.
    fun requestJoin(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        request(
            "POST",
            "/api/groups/$encodedGroupId/join-requests",
            callback = callback
        )
    }

    // Consultar solicitudes pendientes.
    fun getJoinRequests(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        request(
            "GET",
            "/api/groups/$encodedGroupId/join-requests",
            callback = callback
        )
    }

    // Aprobar o rechazar una solicitud.
    fun reviewJoinRequest(
        groupId: String,
        requestId: String,
        approved: Boolean,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        val encodedRequestId = encode(requestId, callback) ?: return
        val body = JSONObject().apply {
            put("decision", if (approved) "approved" else "rejected")
        }

        request(
            "POST",
            "/api/groups/$encodedGroupId/join-requests/" +
                "$encodedRequestId/review",
            body,
            callback
        )
    }

    // Consultar invitaciones recibidas.
    fun getMyInvitations(
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        request(
            "GET",
            "/api/groups/invitations/mine",
            callback = callback
        )
    }

    // Aceptar o rechazar una invitación.
    fun respondToInvitation(
        groupId: String,
        invitationId: String,
        accepted: Boolean,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        val encodedInvitationId = encode(invitationId, callback) ?: return
        val body = JSONObject().apply {
            put("decision", if (accepted) "accepted" else "declined")
        }

        request(
            "POST",
            "/api/groups/$encodedGroupId/invitations/" +
                "$encodedInvitationId/respond",
            body,
            callback
        )
    }

    // Enviar una invitación a un usuario. targetUserId es el UID de Firebase.
    fun inviteUser(
        groupId: String,
        targetUserId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        val cleanTargetUserId = targetUserId.trim()

        if (cleanTargetUserId.isBlank()) {
            deliverFailure(
                callback,
                IllegalArgumentException("Debes indicar el usuario que quieres invitar.")
            )
            return
        }

        val body = JSONObject().apply {
            put("targetUserId", cleanTargetUserId)
        }

        request(
            "POST",
            "/api/groups/$encodedGroupId/invitations",
            body,
            callback
        )
    }

    // Consultar miembros de una comunidad.
    fun getMembers(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        request(
            "GET",
            "/api/groups/$encodedGroupId/members",
            callback = callback
        )
    }

    // Obtener el historial persistente de un canal.
    fun getMessages(
        groupId: String,
        channelId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        val encodedChannelId = encode(channelId, callback) ?: return

        request(
            "GET",
            "/api/groups/$encodedGroupId/messages" +
                "?channel=$encodedChannelId&limit=100",
            callback = callback
        )
    }

    // Enviar un mensaje al canal seleccionado.
    fun sendGroupMessage(
        groupId: String,
        channelId: String,
        message: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        val cleanChannelId = channelId.trim()
        val cleanMessage = message.trim()

        if (cleanChannelId.isBlank()) {
            deliverFailure(
                callback,
                IllegalArgumentException("El canal de la comunidad no es válido.")
            )
            return
        }

        if (cleanMessage.isBlank() || cleanMessage.length > 4000) {
            deliverFailure(
                callback,
                IllegalArgumentException("El mensaje debe tener entre 1 y 4000 caracteres.")
            )
            return
        }

        val body = JSONObject().apply {
            put("channelId", cleanChannelId)
            put("message", cleanMessage)
        }

        request(
            "POST",
            "/api/groups/$encodedGroupId/messages",
            body,
            callback
        )
    }

    // Consultar los proyectos compartidos de una comunidad.
    fun getCommunityProjects(
        groupId: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        request(
            "GET",
            "/api/groups/$encodedGroupId/community-projects",
            callback = callback
        )
    }

    // Crear un proyecto dentro de la comunidad (permisos OWNER/ADMIN).
    fun createCommunityProject(
        groupId: String,
        title: String,
        description: String,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        val encodedGroupId = encode(groupId, callback) ?: return
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()

        if (cleanTitle.isBlank() || cleanTitle.length > 100) {
            deliverFailure(
                callback,
                IllegalArgumentException("El título debe tener entre 1 y 100 caracteres.")
            )
            return
        }

        if (cleanDescription.length > 3000) {
            deliverFailure(
                callback,
                IllegalArgumentException("La descripción no puede superar 3000 caracteres.")
            )
            return
        }

        val body = JSONObject().apply {
            put("title", cleanTitle)
            put("description", cleanDescription)
        }

        request(
            "POST",
            "/api/groups/$encodedGroupId/community-projects",
            body,
            callback
        )
    }

    // Ejecutar solicitudes autenticadas.
    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<LiraGroupsResponse>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                deliverFailure(callback, error)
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
                    deliverFailure(callback, error)
                }
            }
        }
    }

    // Comunicación HTTPS con Railway.
    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): LiraGroupsResponse {
        val connection = (
            URL("$BASE_URL$path").openConnection() as HttpURLConnection
        )

        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $token")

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
                ).use { reader -> reader.readText() }
            } ?: ""

            val responseJson = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception("El servidor devolvió una respuesta no válida.")
            }

            if (statusCode !in 200..299) {
                val message = responseJson.optString(
                    "error",
                    "Error de conexión con LIRA."
                )
                throw Exception("Error HTTP $statusCode: $message")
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
