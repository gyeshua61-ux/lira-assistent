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

data class LiraPost(
    val id: String,
    val liraId: String,
    val displayName: String,
    val photoUrl: String?,
    val caption: String,
    val mediaUrl: String,
    val mediaType: String,
    val contentType: String,
    val createdAt: String?,
    val likesCount: Int = 0,
    val repostsCount: Int = 0
)

data class LiraPostsResult(
    val posts: List<LiraPost>,
    val total: Int
)

data class LiraPostRelationResult(
    val active: Boolean,
    val changed: Boolean,
    val count: Int
)

object LiraPostsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_IMAGE_SIZE = 15 * 1024 * 1024
    private const val MAX_VIDEO_SIZE = 50 * 1024 * 1024

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val imageTypes = setOf(
        "image/jpeg",
        "image/png",
        "image/webp"
    )

    private val videoTypes = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm"
    )

    // Consultar publicaciones de un perfil.
    fun getProfilePosts(
        liraId: String,
        callback: (Result<LiraPostsResult>) -> Unit
    ) {
        val cleanId = normalizeLiraId(liraId)

        if (cleanId == null) {
            callback(Result.failure(
                IllegalArgumentException(
                    "El identificador LIRA no es válido."
                )
            ))
            return
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/posts/profile/$cleanId",
            contentType = null,
            bytes = null,
            parser = ::parsePosts,
            callback = callback
        )
    }

    // Consultar los Me gusta de la cuenta autenticada.
    fun getLikedPosts(
        liraId: String,
        callback: (Result<LiraPostsResult>) -> Unit
    ) {
        val cleanId = normalizeLiraId(liraId)

        if (cleanId == null) {
            callback(Result.failure(
                IllegalArgumentException(
                    "El identificador LIRA no es válido."
                )
            ))
            return
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/posts/profile/$cleanId/likes",
            contentType = null,
            bytes = null,
            parser = ::parsePosts,
            callback = callback
        )
    }

    // Consultar los Reposteos de la cuenta autenticada.
    fun getRepostedPosts(
        liraId: String,
        callback: (Result<LiraPostsResult>) -> Unit
    ) {
        val cleanId = normalizeLiraId(liraId)

        if (cleanId == null) {
            callback(Result.failure(
                IllegalArgumentException(
                    "El identificador LIRA no es válido."
                )
            ))
            return
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/posts/profile/$cleanId/reposts",
            contentType = null,
            bytes = null,
            parser = ::parsePosts,
            callback = callback
        )
    }

    // Dar Me gusta.
    fun likePost(
        ownerLiraId: String,
        postId: String,
        callback: (Result<LiraPostRelationResult>) -> Unit
    ) {
        updateRelation(
            ownerLiraId = ownerLiraId,
            postId = postId,
            relation = "like",
            method = "POST",
            callback = callback
        )
    }

    // Quitar Me gusta.
    fun unlikePost(
        ownerLiraId: String,
        postId: String,
        callback: (Result<LiraPostRelationResult>) -> Unit
    ) {
        updateRelation(
            ownerLiraId = ownerLiraId,
            postId = postId,
            relation = "like",
            method = "DELETE",
            callback = callback
        )
    }

    // Repostear una publicación.
    fun repostPost(
        ownerLiraId: String,
        postId: String,
        callback: (Result<LiraPostRelationResult>) -> Unit
    ) {
        updateRelation(
            ownerLiraId = ownerLiraId,
            postId = postId,
            relation = "repost",
            method = "POST",
            callback = callback
        )
    }

    // Retirar un Reposteo.
    fun unrepostPost(
        ownerLiraId: String,
        postId: String,
        callback: (Result<LiraPostRelationResult>) -> Unit
    ) {
        updateRelation(
            ownerLiraId = ownerLiraId,
            postId = postId,
            relation = "repost",
            method = "DELETE",
            callback = callback
        )
    }

    private fun updateRelation(
        ownerLiraId: String,
        postId: String,
        relation: String,
        method: String,
        callback: (Result<LiraPostRelationResult>) -> Unit
    ) {
        val cleanId = normalizeLiraId(ownerLiraId)
        val cleanPostId = postId.trim()

        if (cleanId == null) {
            callback(Result.failure(
                IllegalArgumentException(
                    "El identificador del propietario no es válido."
                )
            ))
            return
        }

        if (
            cleanPostId.isBlank() ||
            cleanPostId.length > 150 ||
            !Regex("^[a-zA-Z0-9_-]+$").matches(cleanPostId)
        ) {
            callback(Result.failure(
                IllegalArgumentException(
                    "El identificador de la publicación no es válido."
                )
            ))
            return
        }

        authenticatedRequest(
            method = method,
            path = "/api/posts/$cleanId/$cleanPostId/$relation",
            contentType = null,
            bytes = null,
            parser = ::parseRelationResult,
            callback = callback
        )
    }

    // Crear una publicación multimedia.
    fun createPost(
        fileBytes: ByteArray,
        contentType: String,
        caption: String,
        callback: (Result<LiraPost>) -> Unit
    ) {
        val cleanType = contentType
            .substringBefore(';')
            .trim()
            .lowercase()

        val isImage = cleanType in imageTypes
        val isVideo = cleanType in videoTypes

        if (!isImage && !isVideo) {
            callback(Result.failure(
                IllegalArgumentException(
                    "Formato no permitido. Usa JPG, PNG, WEBP, MP4, MOV o WEBM."
                )
            ))
            return
        }

        val maxSize = if (isVideo) {
            MAX_VIDEO_SIZE
        } else {
            MAX_IMAGE_SIZE
        }

        if (fileBytes.isEmpty() || fileBytes.size > maxSize) {
            callback(Result.failure(
                IllegalArgumentException(
                    if (isVideo) {
                        "El video no puede superar los 50 MB."
                    } else {
                        "La imagen no puede superar los 15 MB."
                    }
                )
            ))
            return
        }

        if (caption.length > 2200) {
            callback(Result.failure(
                IllegalArgumentException(
                    "El texto no puede superar los 2200 caracteres."
                )
            ))
            return
        }

        val encodedCaption = URLEncoder.encode(
            caption.trim(),
            "UTF-8"
        )

        authenticatedRequest(
            method = "POST",
            path = "/api/posts?caption=$encodedCaption",
            contentType = cleanType,
            bytes = fileBytes,
            parser = ::parsePost,
            callback = callback
        )
    }

    private fun normalizeLiraId(value: String): String? {
        val normalized = value
            .trim()
            .removePrefix("@")
            .lowercase()

        return normalized.takeIf {
            Regex("^[a-z0-9_]{3,20}$").matches(it)
        }
    }

    private fun parsePosts(data: JSONObject): LiraPostsResult {
        val array = data.optJSONArray("posts")
        val posts = mutableListOf<LiraPost>()

        if (array != null) {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                posts.add(parsePost(item))
            }
        }

        return LiraPostsResult(
            posts = posts,
            total = data.optInt("total", posts.size)
        )
    }

    private fun parsePost(data: JSONObject): LiraPost {
        return LiraPost(
            id = data.optString("id"),
            liraId = data.optString("liraId"),
            displayName = data.optString("displayName"),
            photoUrl = data.optString("photoUrl")
                .takeIf { it.isNotBlank() && it != "null" },
            caption = data.optString("caption"),
            mediaUrl = data.optString("mediaUrl"),
            mediaType = data.optString("mediaType"),
            contentType = data.optString("contentType"),
            createdAt = data.opt("createdAt")
                ?.takeIf { it != JSONObject.NULL }
                ?.toString(),
            likesCount = data.optInt("likesCount", 0),
            repostsCount = data.optInt("repostsCount", 0)
        )
    }

    private fun parseRelationResult(
        data: JSONObject
    ): LiraPostRelationResult {
        return LiraPostRelationResult(
            active = data.optBoolean("active", false),
            changed = data.optBoolean("changed", false),
            count = data.optInt("count", 0)
        )
    }

    private fun <T> authenticatedRequest(
        method: String,
        path: String,
        contentType: String?,
        bytes: ByteArray?,
        parser: (JSONObject) -> T,
        callback: (Result<T>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->
            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val connection = URL(
                        "$BASE_URL$path"
                    ).openConnection() as HttpURLConnection

                    val result = try {
                        connection.requestMethod = method
                        connection.connectTimeout = 20000
                        connection.readTimeout = 120000

                        connection.setRequestProperty(
                            "Accept",
                            "application/json"
                        )
                        connection.setRequestProperty(
                            "Authorization",
                            "Bearer $token"
                        )

                        if (bytes != null && contentType != null) {
                            connection.doOutput = true

                            connection.setRequestProperty(
                                "Content-Type",
                                contentType
                            )

                            connection.setFixedLengthStreamingMode(
                                bytes.size
                            )

                            connection.outputStream.use {
                                it.write(bytes)
                            }
                        }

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
                            ).readText()
                        } ?: ""

                        val response = JSONObject(responseText)

                        if (
                            status !in 200..299 ||
                            !response.optBoolean("success", false)
                        ) {
                            throw Exception(
                                response.optString(
                                    "error",
                                    "No se pudo completar la operación."
                                )
                            )
                        }

                        val data = response.getJSONObject("result")
                        parser(data)
                    } finally {
                        connection.disconnect()
                    }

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
}

