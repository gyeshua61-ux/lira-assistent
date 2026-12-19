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

    private fun execute(
        method: String,
        liraId: String,
        callback: (Result<LiraSocialStats>) -> Unit
    ) {
        val cleanId = liraId.trim().removePrefix("@").lowercase()

        if (!Regex("^[a-z0-9_]{3,20}$").matches(cleanId)) {
            callback(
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
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val encodedId = URLEncoder.encode(cleanId, "UTF-8")
                    val path = if (method == "GET") {
                        "/api/social/profile-stats/$encodedId"
                    } else {
                        "/api/social/follow/$encodedId"
                    }

                    val connection = (
                        URL("$BASE_URL$path")
                            .openConnection() as HttpURLConnection
                        )

                    val stats = try {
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

                        val response = JSONObject(responseText)

                        if (
                            status !in 200..299 ||
                            !response.optBoolean("success", false)
                        ) {
                            val message = response.optString(
                                "error",
                                "No se pudo completar la operación."
                            )

                            throw Exception(
                                "Error HTTP $status: $message"
                            )
                        }

                        val data = response.getJSONObject("result")

                        LiraSocialStats(
                            followers = data.optInt("followers", 0),
                            following = data.optInt("following", 0),
                            isFollowing = data.optBoolean(
                                "isFollowing",
                                false
                            ),
                            posts = data.optInt("posts", 0),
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

                    mainHandler.post {
                        callback(Result.success(stats))
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }
}

