package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors

data class LiraNotificationActor(
    val uid: String,
    val liraId: String,
    val displayName: String,
    val photoUrl: String?
)

data class LiraNotificationTarget(
    val type: String,
    val id: String,
    val ownerUid: String
)

data class LiraNotificationItem(
    val id: String,
    val type: String,
    val actor: LiraNotificationActor?,
    val target: LiraNotificationTarget?,
    val message: String,
    val groupKey: String?,
    val isRead: Boolean,
    val createdAt: String?,
    val updatedAt: String?,
    val readAt: String?,
    val actors: List<LiraNotificationActor>,
    val notificationIds: List<String>,
    val actorCount: Int,
    val unreadCount: Int
)

data class LiraNotificationsPagination(
    val limit: Int,
    val hasMore: Boolean,
    val nextCursor: String?
)

data class LiraNotificationsPage(
    val notifications: List<LiraNotificationItem>,
    val pagination: LiraNotificationsPagination,
    val filterType: String,
    val unreadOnly: Boolean
)

data class LiraUnreadCount(
    val unreadCount: Int
)

data class LiraNotificationMutation(
    val notificationId: String?,
    val groupKey: String?,
    val updatedCount: Int,
    val isRead: Boolean
)

object LiraNotificationsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val DEFAULT_LIMIT = 20
    private const val MAX_LIMIT = 50

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val allowedTypes = setOf(
        "all",
        "follow",
        "follow_request",
        "like",
        "comment",
        "reply",
        "mention"
    )

    private fun deliverFailure(
        callback: (Result<LiraNotificationsPage>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun deliverCountFailure(
        callback: (Result<LiraUnreadCount>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun deliverMutationFailure(
        callback: (Result<LiraNotificationMutation>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun encode(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    /**
     * Consulta las notificaciones de la cuenta autenticada.
     *
     * type:
     * all, follow, follow_request, like, comment, reply, mention.
     *
     * cursor:
     * Identificador recibido en pagination.nextCursor.
     */
    fun getNotifications(
        limit: Int = DEFAULT_LIMIT,
        type: String = "all",
        unreadOnly: Boolean = false,
        cursor: String? = null,
        callback: (Result<LiraNotificationsPage>) -> Unit
    ) {
        val cleanType = type.trim().lowercase()
        val cleanCursor = cursor?.trim()

        if (limit !in 1..MAX_LIMIT) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El límite debe estar entre 1 y $MAX_LIMIT."
                )
            )
            return
        }

        if (cleanType !in allowedTypes) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El filtro de notificaciones no es válido."
                )
            )
            return
        }

        if (cleanCursor != null &&
            (cleanCursor.isBlank() ||
                cleanCursor.length > 150 ||
                cleanCursor.contains("/"))
        ) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El cursor de paginación no es válido."
                )
            )
            return
        }

        val query = buildString {
            append("?limit=$limit")
            append("&type=${encode(cleanType)}")
            append("&unreadOnly=$unreadOnly")

            if (!cleanCursor.isNullOrBlank()) {
                append("&cursor=${encode(cleanCursor)}")
            }
        }

        executeRequest(
            method = "GET",
            path = "/api/notifications$query",
            callback = callback,
            parser = ::parseNotificationsPage
        )
    }

    /**
     * Consulta el total de eventos no leídos.
     */
    fun getUnreadCount(
        callback: (Result<LiraUnreadCount>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                deliverCountFailure(callback, error)
                return@getToken
            }

            executor.execute {
                try {
                    val json = performRequest(
                        method = "GET",
                        path = "/api/notifications/unread-count",
                        token = token
                    )

                    val result = json.optJSONObject("result")
                        ?: throw Exception(
                            "El servidor no devolvió el contador."
                        )

                    val count = result.optInt("unreadCount", 0)

                    if (count < 0) {
                        throw Exception(
                            "El contador de notificaciones no es válido."
                        )
                    }

                    val response = LiraUnreadCount(
                        unreadCount = count
                    )

                    mainHandler.post {
                        callback(Result.success(response))
                    }

                } catch (error: Exception) {
                    deliverCountFailure(callback, error)
                }
            }
        }
    }

    /**
     * Marca una notificación individual como leída.
     */
    fun markAsRead(
        notificationId: String,
        callback: (Result<LiraNotificationMutation>) -> Unit
    ) {
        val id = validateId(notificationId, callback) ?: return

        executeMutation(
            path = "/api/notifications/${encode(id)}/read",
            groupKey = null,
            notificationId = id,
            callback = callback
        )
    }

    /**
     * Marca como leídos todos los eventos de un grupo de Me gusta.
     */
    fun markLikeGroupAsRead(
        groupKey: String,
        callback: (Result<LiraNotificationMutation>) -> Unit
    ) {
        val key = validateId(groupKey, callback) ?: return

        executeMutation(
            path = "/api/notifications/groups/${encode(key)}/read",
            groupKey = key,
            notificationId = null,
            callback = callback
        )
    }

    /**
     * Marca todas las notificaciones de la cuenta como leídas.
     */
    fun markAllAsRead(
        callback: (Result<LiraNotificationMutation>) -> Unit
    ) {
        executeMutation(
            path = "/api/notifications/read-all",
            groupKey = null,
            notificationId = null,
            callback = callback
        )
    }

    private fun validateId(
        value: String,
        callback: (Result<LiraNotificationMutation>) -> Unit
    ): String? {
        val clean = value.trim()

        if (
            clean.isBlank() ||
            clean.length > 150 ||
            clean.contains("/")
        ) {
            deliverMutationFailure(
                callback,
                IllegalArgumentException(
                    "El identificador de la notificación no es válido."
                )
            )
            return null
        }

        return clean
    }

    private fun executeMutation(
        path: String,
        groupKey: String?,
        notificationId: String?,
        callback: (Result<LiraNotificationMutation>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                deliverMutationFailure(callback, error)
                return@getToken
            }

            executor.execute {
                try {
                    val json = performRequest(
                        method = "PATCH",
                        path = path,
                        token = token
                    )

                    val result = json.optJSONObject("result")
                        ?: throw Exception(
                            "El servidor no devolvió el resultado."
                        )

                    val returnedNotificationId = result.optString(
                        "notificationId",
                        ""
                    ).takeIf { it.isNotBlank() }

                    val returnedGroupKey = result.optString(
                        "groupKey",
                        ""
                    ).takeIf { it.isNotBlank() }

                    val response = LiraNotificationMutation(
                        notificationId = returnedNotificationId
                            ?: notificationId,
                        groupKey = returnedGroupKey ?: groupKey,
                        updatedCount = result.optInt(
                            "updatedCount",
                            0
                        ),
                        isRead = result.optBoolean(
                            "isRead",
                            result.optBoolean("allRead", false)
                        )
                    )

                    mainHandler.post {
                        callback(Result.success(response))
                    }

                } catch (error: Exception) {
                    deliverMutationFailure(callback, error)
                }
            }
        }
    }

    private fun <T> executeRequest(
        method: String,
        path: String,
        callback: (Result<T>) -> Unit,
        parser: (JSONObject) -> T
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
                    val json = performRequest(
                        method = method,
                        path = path,
                        token = token
                    )

                    val parsed = parser(json)

                    mainHandler.post {
                        callback(Result.success(parsed))
                    }

                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }

    private fun performRequest(
        method: String,
        path: String,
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

            val json = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida."
                )
            }

            if (statusCode !in 200..299) {
                throw Exception(
                    "Error HTTP $statusCode: " +
                        json.optString(
                            "error",
                            "No se pudo completar la operación."
                        )
                )
            }

            if (!json.optBoolean("success", false)) {
                throw Exception(
                    json.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
                )
            }

            return json

        } finally {
            connection.disconnect()
        }
    }

    private fun parseNotificationsPage(
        json: JSONObject
    ): LiraNotificationsPage {
        val result = json.optJSONObject("result")
            ?: throw Exception(
                "El servidor no devolvió la lista de notificaciones."
            )

        val notificationArray = result.optJSONArray("notifications")
            ?: JSONArray()

        val notifications = mutableListOf<LiraNotificationItem>()

        for (index in 0 until notificationArray.length()) {
            val item = notificationArray.optJSONObject(index)
                ?: continue

            notifications.add(parseNotification(item))
        }

        val paginationJson = result.optJSONObject("pagination")
            ?: JSONObject()

        val filtersJson = result.optJSONObject("filters")
            ?: JSONObject()

        val pagination = LiraNotificationsPagination(
            limit = paginationJson.optInt("limit", DEFAULT_LIMIT),
            hasMore = paginationJson.optBoolean("hasMore", false),
            nextCursor = paginationJson.optString(
                "nextCursor",
                ""
            ).takeIf { it.isNotBlank() }
        )

        return LiraNotificationsPage(
            notifications = notifications,
            pagination = pagination,
            filterType = filtersJson.optString("type", "all"),
            unreadOnly = filtersJson.optBoolean("unreadOnly", false)
        )
    }

    private fun parseNotification(
        json: JSONObject
    ): LiraNotificationItem {
        val actorsJson = json.optJSONArray("actors")
            ?: JSONArray()

        val idsJson = json.optJSONArray("notificationIds")
            ?: JSONArray()

        val actors = mutableListOf<LiraNotificationActor>()
        val notificationIds = mutableListOf<String>()

        for (index in 0 until actorsJson.length()) {
            val actor = actorsJson.optJSONObject(index)
                ?: continue

            actors.add(parseActor(actor))
        }

        for (index in 0 until idsJson.length()) {
            val id = idsJson.optString(index)

            if (id.isNotBlank()) {
                notificationIds.add(id)
            }
        }

        return LiraNotificationItem(
            id = json.optString("id"),
            type = json.optString("type"),
            actor = json.optJSONObject("actor")?.let(::parseActor),
            target = json.optJSONObject("target")?.let(::parseTarget),
            message = json.optString("message"),
            groupKey = json.optString(
                "groupKey",
                ""
            ).takeIf { it.isNotBlank() },
            isRead = json.optBoolean("isRead", false),
            createdAt = json.optString(
                "createdAt",
                ""
            ).takeIf { it.isNotBlank() },
            updatedAt = json.optString(
                "updatedAt",
                ""
            ).takeIf { it.isNotBlank() },
            readAt = json.optString(
                "readAt",
                ""
            ).takeIf { it.isNotBlank() },
            actors = actors,
            notificationIds = notificationIds,
            actorCount = json.optInt(
                "actorCount",
                actors.size
            ),
            unreadCount = json.optInt("unreadCount", 0)
        )
    }

    private fun parseActor(
        json: JSONObject
    ): LiraNotificationActor {
        return LiraNotificationActor(
            uid = json.optString("uid"),
            liraId = json.optString("liraId"),
            displayName = json.optString("displayName"),
            photoUrl = json.optString(
                "photoUrl",
                ""
            ).takeIf { it.isNotBlank() }
        )
    }

    private fun parseTarget(
        json: JSONObject
    ): LiraNotificationTarget {
        return LiraNotificationTarget(
            type = json.optString("type"),
            id = json.optString("id"),
            ownerUid = json.optString("ownerUid")
        )
    }
}

