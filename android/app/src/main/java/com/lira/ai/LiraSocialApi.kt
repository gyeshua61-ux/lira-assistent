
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

data class LiraSocialStats(
    val followers: Int,
    val following: Int,
    val isFollowing: Boolean,
    val posts: Int,
    val isPrivate: Boolean = false,
    val requestPending: Boolean = false
)

data class LiraFollowRequest(
    val uid: String,
    val liraId: String,
    val displayName: String,
    val photoUrl: String?
)

object LiraSocialApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getProfileStats(
        liraId: String,
        callback: (Result<LiraSocialStats>) -> Unit
    ) {
        execute(
            method = "GET",
            liraId = liraId,
            callback = callback
        )
    }

    fun follow(
        liraId: String,
        callback: (Result<LiraSocialStats>) -> Unit
    ) {
        execute(
            method = "POST",
            liraId = liraId,
            callback = callback
        )
    }

    fun unfollow(
        liraId: String,
        callback: (Result<LiraSocialStats>) -> Unit
    ) {
        execute(
            method = "DELETE",
            liraId = liraId,
            callback = callback
        )
    }

    fun getFollowRequests(
        callback: (Result<List<LiraFollowRequest>>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                deliver(callback, Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val connection = openConnection(
                        path = "/api/social/follow-requests",
                        method = "GET",
                        token = token
                    )

                    val requests = try {
                        val response = readResponse(connection)

                        val result = response.getJSONObject("result")
                        val array = result.optJSONArray("requests")
                            ?: throw Exception(
                                "La respuesta de solicitudes no es válida."
                            )

                        val parsed = ArrayList<LiraFollowRequest>(
                            array.length()
                        )

                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index)
                                ?: continue

                            val uid = item.optString("uid", "").trim()
                            val liraId = item.optString(
                                "liraId",
                                ""
                            ).trim().removePrefix("@")

                            if (
                                uid.isBlank() ||
                                !Regex("^[a-zA-Z0-9_]{3,20}$")
                                    .matches(liraId)
                            ) {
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

                            parsed.add(
                                LiraFollowRequest(
                                    uid = uid,
                                    liraId = liraId,
                                    displayName = item.optString(
                                        "displayName",
                                        ""
                                    ),
                                    photoUrl = photoUrl
                                )
                            )
                        }

                        parsed
                    } finally {
                        connection.disconnect()
                    }

                    deliver(
                        callback,
                        Result.success(requests)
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

    fun acceptFollowRequest(
        liraId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        resolveFollowRequest(
            liraId = liraId,
            action = "accept",
            callback = callback
        )
    }

    fun rejectFollowRequest(
        liraId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        resolveFollowRequest(
            liraId = liraId,
            action = "reject",
            callback = callback
        )
    }

    private fun resolveFollowRequest(
        liraId: String,
        action: String,
        callback: (Result<Unit>) -> Unit
    ) {
        val cleanId = normalizeLiraId(liraId)

        if (cleanId == null) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador LIRA no es válido."
                    )
                )
            )
            return
        }

        if (action !in listOf("accept", "reject")) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "La operación solicitada no es válida."
                    )
                )
            )
            return
        }

        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                deliver(callback, Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val encodedId = URLEncoder.encode(
                        cleanId,
                        "UTF-8"
                    )

                    val connection = openConnection(
                        path = "/api/social/follow-requests/" +
                            "$encodedId/$action",
                        method = "POST",
                        token = token
                    )

                    try {
                        readResponse(connection)
                    } finally {
                        connection.disconnect()
                    }

                    deliver(
                        callback,
                        Result.success(Unit)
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

    private fun execute(
        method: String,
        liraId: String,
        callback: (Result<LiraSocialStats>) -> Unit
    ) {
        val cleanId = normalizeLiraId(liraId)

        if (cleanId == null) {
            deliver(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador LIRA no es válido."
                    )
                )
            )
            return
        }

        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                deliver(callback, Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val encodedId = URLEncoder.encode(
                        cleanId,
                        "UTF-8"
                    )

                    val path = if (method == "GET") {
                        "/api/social/profile-stats/$encodedId"
                    } else {
                        "/api/social/follow/$encodedId"
                    }

                    val connection = openConnection(
                        path = path,
                        method = method,
                        token = token
                    )

                    val stats = try {
                        val response = readResponse(connection)
                        val data = response.getJSONObject("result")

                        LiraSocialStats(
                            followers = data.optInt(
                                "followers",
                                0
                            ),
                            following = data.optInt(
                                "following",
                                0
                            ),
                            isFollowing = data.optBoolean(
                                "isFollowing",
                                false
                            ),
                            posts = data.optInt(
                                "posts",
                                0
                            ),
                            isPrivate = data.optBoolean(
                                "isPrivate",
                                false
                            ),
                            requestPending = data.optBoolean(
                                "requestPending",
                                false
                            )
                        )
                    } finally {
                        connection.disconnect()
                    }

                    deliver(
                        callback,
                        Result.success(stats)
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

    private fun normalizeLiraId(
        value: String
    ): String? {
        val cleanId = value.trim()
            .removePrefix("@")
            .lowercase()

        return cleanId.takeIf {
            Regex("^[a-z0-9_]{3,20}$").matches(it)
        }
    }

    private fun openConnection(
        path: String,
        method: String,
        token: String
    ): HttpURLConnection {
        val connection = (
            URL("$BASE_URL$path")
                .openConnection() as HttpURLConnection
            )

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

        return connection
    }

    private fun readResponse(
        connection: HttpURLConnection
    ): JSONObject {
        val status = connection.responseCode

        val stream = if (status in 200..299) {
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
                "Error HTTP $status: " +
                    response.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
            )
        }

        return response
    }

    private fun <T> deliver(
        callback: (Result<T>) -> Unit,
        result: Result<T>
    ) {
        mainHandler.post {
            callback(result)
        }
    }
}
