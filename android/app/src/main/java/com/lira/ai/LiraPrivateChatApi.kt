package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LiraPrivateConversation(
    val conversationId: String,
    val participantUid: String,
    val participantLiraId: String,
    val participantName: String,
    val participantPhotoUrl: String?,
    val lastMessage: String,
    val lastMessageSenderUid: String?,
    val lastMessageAt: String?,
    val createdAt: String?,
    val updatedAt: String?,
    val isFavorite: Boolean = false,
    val isArchived: Boolean = false,
    val isUnread: Boolean = false
)

data class LiraPrivateMessage(
    val messageId: String,
    val senderUid: String,
    val text: String,
    val createdAt: String?,
    val messageType: String = "text",
    val mediaUrl: String? = null,
    val durationMs: Long? = null,
    val contentType: String? = null,
    val editedAt: String? = null,
    val replyToMessageId: String? = null,
    val replyToText: String? = null,
    val replyToSenderUid: String? = null,
    val deletedForUids: List<String> = emptyList(),
    val deletedForEveryone: Boolean = false,
    val isPending: Boolean = false
)

data class LiraPrivateMessagesPage(
    val messages: List<LiraPrivateMessage>,
    val nextCursor: String?
)

object LiraPrivateChatApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_MESSAGE_LENGTH = 4000

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // Listar conversaciones de la cuenta autenticada.
    fun getConversations(
        callback: (Result<List<LiraPrivateConversation>>) -> Unit
    ) {
        request(
            method = "GET",
            path = "/api/private-chat/conversations"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val array = json
                            .getJSONObject("result")
                            .getJSONArray("conversations")

                        val conversations =
                            mutableListOf<LiraPrivateConversation>()

                        for (index in 0 until array.length()) {
                            conversations.add(
                                parseConversation(
                                    array.getJSONObject(index)
                                )
                            )
                        }

                        callback(Result.success(conversations))
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "No se pudieron interpretar las conversaciones.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Guardar preferencias individuales de una conversación.
    fun updateConversationPreferences(
        conversationId: String,
        isFavorite: Boolean? = null,
        isArchived: Boolean? = null,
        markRead: Boolean = false,
        callback: (Result<LiraPrivateConversation>) -> Unit
    ) {
        if (!isValidConversationId(conversationId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de conversación no es válido."
                    )
                )
            )
            return
        }

        if (isFavorite == null && isArchived == null && !markRead) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "No se indicó ninguna preferencia."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            isFavorite?.let { put("isFavorite", it) }
            isArchived?.let { put("isArchived", it) }
            if (markRead) put("markRead", true)
        }

        request(
            method = "POST",
            path = "/api/private-chat/conversations/$conversationId/preferences",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val item = json.getJSONObject("result")
                        callback(
                            Result.success(parseConversation(item))
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta de preferencias no es válida.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Crear o recuperar una conversación con una cuenta LIRA.
    fun createConversation(
        recipientLiraId: String,
        callback: (Result<LiraPrivateConversation>) -> Unit
    ) {
        val cleanId = recipientLiraId
            .trim()
            .removePrefix("@")
            .lowercase()

        if (!Regex("^[a-z0-9_]{3,20}$").matches(cleanId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "Escribe un identificador LIRA válido."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("recipientLiraId", cleanId)
        }

        request(
            method = "POST",
            path = "/api/private-chat/conversations",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        callback(
                            Result.success(
                                parseConversation(
                                    json.getJSONObject("result")
                                )
                            )
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta de la conversación no es válida.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Consultar mensajes de una conversación.
    fun getMessages(
        conversationId: String,
        limit: Int = 50,
        cursor: String? = null,
        callback: (Result<LiraPrivateMessagesPage>) -> Unit
    ) {
        if (!isValidConversationId(conversationId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de conversación no es válido."
                    )
                )
            )
            return
        }

        val safeLimit = limit.coerceIn(1, 100)

        val path = buildString {
            append("/api/private-chat/conversations/")
            append(conversationId)
            append("/messages?limit=")
            append(safeLimit)

            if (!cursor.isNullOrBlank()) {
                append("&cursor=")
                append(URLEncoder.encode(cursor, "UTF-8"))
            }
        }

        request(
            method = "GET",
            path = path
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")
                        val array = data.getJSONArray("messages")
                        val messages = mutableListOf<LiraPrivateMessage>()

                        for (index in 0 until array.length()) {
                            messages.add(
                                parseMessage(array.getJSONObject(index))
                            )
                        }

                        callback(
                            Result.success(
                                LiraPrivateMessagesPage(
                                    messages = messages,
                                    nextCursor = nullableString(
                                        data,
                                        "nextCursor"
                                    )
                                )
                            )
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "No se pudieron interpretar los mensajes.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Enviar texto manteniendo la firma anterior.
    fun sendMessage(
        conversationId: String,
        message: String,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        sendMessageInternal(
            conversationId = conversationId,
            message = message,
            replyToMessageId = null,
            callback = callback
        )
    }

    // Enviar texto en respuesta a otro mensaje.
    fun sendMessageWithReply(
        conversationId: String,
        message: String,
        replyToMessageId: String,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        sendMessageInternal(
            conversationId = conversationId,
            message = message,
            replyToMessageId = replyToMessageId,
            callback = callback
        )
    }
        // Implementación común para enviar mensajes con o sin respuesta.
    private fun sendMessageInternal(
        conversationId: String,
        message: String,
        replyToMessageId: String?,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        if (!isValidConversationId(conversationId)) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de conversación no es válido."
                    )
                )
            )
            return
        }

        val cleanMessage = message.trim()

        if (cleanMessage.isEmpty() ||
            cleanMessage.length > MAX_MESSAGE_LENGTH
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El mensaje debe tener entre 1 y 4000 caracteres."
                    )
                )
            )
            return
        }

        if (
            replyToMessageId != null &&
            !isValidMessageId(replyToMessageId)
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El mensaje seleccionado para responder no es válido."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("text", cleanMessage)
            replyToMessageId?.let {
                put("replyToMessageId", it)
            }
        }

        request(
            method = "POST",
            path = "/api/private-chat/conversations/$conversationId/messages",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        callback(
                            Result.success(
                                parseMessage(json.getJSONObject("result"))
                            )
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta del mensaje no es válida.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Editar un mensaje de texto propio.
    fun editMessage(
        conversationId: String,
        messageId: String,
        newText: String,
        callback: (Result<LiraPrivateMessage>) -> Unit
    ) {
        if (!isValidConversationId(conversationId) ||
            !isValidMessageId(messageId)
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del mensaje no es válido."
                    )
                )
            )
            return
        }

        val cleanText = newText.trim()

        if (cleanText.isEmpty() ||
            cleanText.length > MAX_MESSAGE_LENGTH
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El texto debe tener entre 1 y 4000 caracteres."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("text", cleanText)
        }

        request(
            method = "POST",
            path = "/api/private-chat/conversations/$conversationId/messages/$messageId/edit",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        callback(
                            Result.success(
                                parseMessage(json.getJSONObject("result"))
                            )
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta de edición no es válida.",
                                    error
                                )
                            )
                        )
                    }
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Eliminar un mensaje solo para la cuenta actual.
    fun deleteMessageForMe(
        conversationId: String,
        messageId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        deleteMessageInternal(
            conversationId = conversationId,
            messageId = messageId,
            deleteForEveryone = false,
            callback = callback
        )
    }

    // Eliminar un mensaje para todos los participantes.
    fun deleteMessageForEveryone(
        conversationId: String,
        messageId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        deleteMessageInternal(
            conversationId = conversationId,
            messageId = messageId,
            deleteForEveryone = true,
            callback = callback
        )
    }

    private fun deleteMessageInternal(
        conversationId: String,
        messageId: String,
        deleteForEveryone: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        if (!isValidConversationId(conversationId) ||
            !isValidMessageId(messageId)
        ) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del mensaje no es válido."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("deleteForEveryone", deleteForEveryone)
        }

        request(
            method = "POST",
            path = "/api/private-chat/conversations/$conversationId/messages/$messageId/delete",
            body = body
        ) { result ->
            result.fold(
                onSuccess = {
                    callback(Result.success(Unit))
                },
                onFailure = { error ->
                    callback(Result.failure(error))
                }
            )
        }
    }

    // Convertir la respuesta JSON en un mensaje de LIRA.
    private fun parseMessage(
        item: JSONObject
    ): LiraPrivateMessage {
        val deletedArray = item.optJSONArray("deletedForUids")
            ?: JSONArray()

        val deletedForUids = mutableListOf<String>()

        for (index in 0 until deletedArray.length()) {
            val uid = deletedArray.optString(index)
            if (uid.isNotBlank() && uid != "null") {
                deletedForUids.add(uid)
            }
        }

        val durationMs = if (
            item.has("durationMs") &&
            !item.isNull("durationMs")
        ) {
            item.optLong("durationMs")
        } else {
            null
        }

        return LiraPrivateMessage(
            messageId = item.getString("messageId"),
            senderUid = item.getString("senderUid"),
            text = item.optString("text", ""),
            createdAt = nullableString(item, "createdAt"),
            messageType = item.optString("messageType", "text"),
            mediaUrl = nullableString(item, "mediaUrl"),
            durationMs = durationMs,
            contentType = nullableString(item, "contentType"),
            editedAt = nullableString(item, "editedAt"),
            replyToMessageId = nullableString(
                item,
                "replyToMessageId"
            ),
            replyToText = nullableString(
                item,
                "replyToText"
            ),
            replyToSenderUid = nullableString(
                item,
                "replyToSenderUid"
            ),
            deletedForUids = deletedForUids,
            deletedForEveryone = item.optBoolean(
                "deletedForEveryone",
                false
            ),
            isPending = false
        )
    }

    private fun parseConversation(
        item: JSONObject
    ): LiraPrivateConversation {
        val participant = item.getJSONObject("participant")

        return LiraPrivateConversation(
            conversationId = item.getString("conversationId"),
            participantUid = participant.getString("uid"),
            participantLiraId = participant.optString("liraId", ""),
            participantName = participant.optString(
                "displayName",
                "Usuario LIRA"
            ),
            participantPhotoUrl = nullableString(
                participant,
                "photoUrl"
            ),
            lastMessage = item.optString("lastMessage", ""),
            lastMessageSenderUid = nullableString(
                item,
                "lastMessageSenderUid"
            ),
            lastMessageAt = nullableString(
                item,
                "lastMessageAt"
            ),
            createdAt = nullableString(item, "createdAt"),
            updatedAt = nullableString(item, "updatedAt"),
            isFavorite = item.optBoolean("isFavorite", false),
            isArchived = item.optBoolean("isArchived", false),
            isUnread = item.optBoolean("isUnread", false)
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

    private fun isValidConversationId(
        value: String
    ): Boolean {
        return Regex("^[a-f0-9]{64}$").matches(value)
    }

    private fun isValidMessageId(
        value: String
    ): Boolean {
        return value.isNotBlank() &&
            value.length <= 128 &&
            Regex("^[A-Za-z0-9_-]+$").matches(value)
    }

    // Obtener token Firebase y ejecutar la petición autenticada.
    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<JSONObject>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                mainHandler.post {
                    callback(Result.failure(error))
                }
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
                    "El servidor devolvió una respuesta no válida.",
                    error
                )
            }

            if (statusCode !in 200..299) {
                throw Exception(
                    "Error HTTP $statusCode: " +
                        responseJson.optString(
                            "error",
                            "No se pudo completar la operación."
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
