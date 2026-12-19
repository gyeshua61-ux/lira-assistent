
package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LiraConnection(
    val uid: String,
    val liraId: String,
    val displayName: String,
    val photoUrl: String?,
    val isFollower: Boolean,
    val isFollowing: Boolean
)

data class LiraConnectionsPage(
    val type: String,
    val connections: List<LiraConnection>,
    val nextCursor: String?,
    val hasMore: Boolean,
    val limited: Boolean
)

object LiraConnectionsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val DEFAULT_PAGE_SIZE = 50
    private const val MAX_PAGE_SIZE = 100

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getConnections(
        type: String,
        cursor: String? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
        callback: (Result<LiraConnectionsPage>) -> Unit
    ) {
        val cleanType = type.trim().lowercase()

        if (cleanType !in listOf(
                "friends",
                "followers",
                "following"
            )
        ) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El tipo de conexión no es válido."
                    )
                )
            )
            return
        }

        if (limit !in 1..MAX_PAGE_SIZE) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El límite debe estar entre 1 y $MAX_PAGE_SIZE."
                    )
                )
            )
            return
        }

        if (cursor != null && cursor.length > 150) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El cursor de paginación no es válido."
                    )
                )
            )
            return
        }

        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                deliver(
                    callback,
                    Result.failure(error)
                )
                return@getToken
            }

            executor.execute {
                try {
                    val page = executeRequest(
                        type = cleanType,
                        cursor = cursor,
                        limit = limit,
                        token = token
                    )

                    deliver(
                        callback,
                        Result.success(page)
                    )

                } catch (error: Exception) {
                    deliver(
                        callback,
                        Result.failure(error)
                    )
                }
            }
        }
    }

    private fun executeRequest(
        type: String,
        cursor: String?,
        limit: Int,
        token: String
    ): LiraConnectionsPage {

        val query = StringBuilder()
            .append("?limit=")
            .append(limit)

        if (!cursor.isNullOrBlank()) {
            query.append("&cursor=")
                .append(
                    URLEncoder.encode(cursor, "UTF-8")
                )
        }

        val connection = (
            URL(
                "$BASE_URL/api/social/connections/$type$query"
            ).openConnection() as HttpURLConnection
        )

        try {
            connection.requestMethod = "GET"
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

            val status = connection.responseCode

            val stream = if (status in 200..299) {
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

            if (
                status !in 200..299 ||
                !response.optBoolean("success", false)
            ) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudieron cargar las conexiones."
                    )
                )
            }

            val result = response.getJSONObject("result")
            val array = result.getJSONArray("connections")

            val connections = ArrayList<LiraConnection>(
                array.length()
            )

            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index)
                    ?: continue

                val uid = item.optString("uid", "")
                val liraId = item.optString("liraId", "")

                if (uid.isBlank() || liraId.isBlank()) {
                    continue
                }

                val photoValue = item.opt("photoUrl")

                val photoUrl = if (
                    photoValue == null ||
                    photoValue == JSONObject.NULL
                ) {
                    null
                } else {
                    photoValue.toString().takeIf {
                        it.isNotBlank()
                    }
                }

                connections.add(
                    LiraConnection(
                        uid = uid,
                        liraId = liraId,
                        displayName = item.optString(
                            "displayName",
                            ""
                        ),
                        photoUrl = photoUrl,
                        isFollower = item.optBoolean(
                            "isFollower",
                            false
                        ),
                        isFollowing = item.optBoolean(
                            "isFollowing",
                            false
                        )
                    )
                )
            }

            val cursorValue = result.opt("nextCursor")

            val nextCursor = if (
                cursorValue == null ||
                cursorValue == JSONObject.NULL
            ) {
                null
            } else {
                cursorValue.toString().takeIf {
                    it.isNotBlank()
                }
            }

            return LiraConnectionsPage(
                type = result.optString("type", type),
                connections = connections,
                nextCursor = nextCursor,
                hasMore = result.optBoolean(
                    "hasMore",
                    false
                ),
                limited = result.optBoolean(
                    "limited",
                    false
                )
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun deliver(
        callback: (Result<LiraConnectionsPage>) -> Unit,
        result: Result<LiraConnectionsPage>
    ) {
        mainHandler.post {
            callback(result)
        }
    }
}
