
package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LiraStoryAccount(
    val uid: String,
    val liraId: String,
    val displayName: String,
    val photoUrl: String?
)

data class LiraStory(
    val id: String,
    val ownerUid: String,
    val ownerLiraId: String,
    val displayName: String,
    val photoUrl: String?,
    val mediaUrl: String,
    val mediaType: String,
    val contentType: String,
    val caption: String,
    val duration: Double?,
    val viewsCount: Int,
    val createdAt: String?,
    val expiresAt: String?
)

data class LiraStoryGroup(
    val account: LiraStoryAccount,
    val stories: List<LiraStory>
)

data class LiraStoriesFeed(
    val groups: List<LiraStoryGroup>,
    val totalAccounts: Int
)

data class LiraAccountStories(
    val account: LiraStoryAccount,
    val stories: List<LiraStory>,
    val total: Int
)

data class LiraStoryViewResult(
    val recorded: Boolean,
    val viewsCount: Int
)

data class LiraStoryDeleteResult(
    val deleted: Boolean,
    val storyId: String
)

object LiraStoriesApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_STORY_SIZE = 50 * 1024 * 1024
    private const val MAX_CAPTION_LENGTH = 500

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

    private fun deliverFailure(
        callback: (Result<LiraStoriesFeed>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun <T> deliverResult(
        callback: (Result<T>) -> Unit,
        result: Result<T>
    ) {
        mainHandler.post {
            callback(result)
        }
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

    private fun normalizeStoryId(value: String): String? {
        val clean = value.trim()

        return clean.takeIf {
            it.isNotBlank() &&
                it.length <= 150 &&
                Regex("^[a-zA-Z0-9_-]+$").matches(it)
        }
    }

    private fun nullableString(
        json: JSONObject,
        key: String
    ): String? {
        val value = json.opt(key)

        if (value == null || value == JSONObject.NULL) {
            return null
        }

        return value.toString().takeIf {
            it.isNotBlank() && it != "null"
        }
    }

    private fun parseAccount(
        json: JSONObject
    ): LiraStoryAccount {
        return LiraStoryAccount(
            uid = json.optString("uid"),
            liraId = json.optString("liraId"),
            displayName = json.optString("displayName"),
            photoUrl = nullableString(json, "photoUrl")
        )
    }

    private fun parseStory(
        json: JSONObject
    ): LiraStory {
        val durationValue = json.optDouble(
            "duration",
            Double.NaN
        )

        return LiraStory(
            id = json.optString("id"),
            ownerUid = json.optString("ownerUid"),
            ownerLiraId = json.optString("ownerLiraId"),
            displayName = json.optString("displayName"),
            photoUrl = nullableString(json, "photoUrl"),
            mediaUrl = json.optString("mediaUrl"),
            mediaType = json.optString("mediaType"),
            contentType = json.optString("contentType"),
            caption = json.optString("caption"),
            duration = durationValue.takeIf {
                it.isFinite() && it > 0
            },
            viewsCount = json.optInt("viewsCount", 0),
            createdAt = nullableString(json, "createdAt"),
            expiresAt = nullableString(json, "expiresAt")
        )
    }

    private fun parseStories(
        array: JSONArray?
    ): List<LiraStory> {
        val stories = mutableListOf<LiraStory>()

        if (array == null) {
            return stories
        }

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            stories.add(parseStory(item))
        }

        return stories
    }

    /**
     * Consulta las historias propias y de las cuentas seguidas.
     * El backend ordena los grupos por la historia más reciente.
     */
    fun getFeed(
        callback: (Result<LiraStoriesFeed>) -> Unit
    ) {
        authenticatedRequest(
            method = "GET",
            path = "/api/stories/feed",
            contentType = null,
            bytes = null,
            parser = { result ->
                val groupsJson = result.optJSONArray("groups")
                    ?: JSONArray()

                val groups = mutableListOf<LiraStoryGroup>()

                for (index in 0 until groupsJson.length()) {
                    val item = groupsJson.optJSONObject(index)
                        ?: continue

                    val accountJson = item.optJSONObject("account")
                        ?: continue

                    groups.add(
                        LiraStoryGroup(
                            account = parseAccount(accountJson),
                            stories = parseStories(
                                item.optJSONArray("stories")
                            )
                        )
                    )
                }

                LiraStoriesFeed(
                    groups = groups,
                    totalAccounts = result.optInt(
                        "totalAccounts",
                        groups.size
                    )
                )
            },
            callback = callback
        )
    }

    /**
     * Consulta las historias activas de un perfil.
     * El backend aplica las reglas de privacidad.
     */
    fun getAccountStories(
        liraId: String,
        callback: (Result<LiraAccountStories>) -> Unit
    ) {
        val cleanId = normalizeLiraId(liraId)

        if (cleanId == null) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador LIRA no es válido."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "GET",
            path = "/api/stories/${encode(cleanId)}",
            contentType = null,
            bytes = null,
            parser = { result ->
                val accountJson = result.optJSONObject("account")
                    ?: throw Exception(
                        "El servidor no devolvió los datos del perfil."
                    )

                val stories = parseStories(
                    result.optJSONArray("stories")
                )

                LiraAccountStories(
                    account = parseAccount(accountJson),
                    stories = stories,
                    total = result.optInt("total", stories.size)
                )
            },
            callback = callback
        )
    }

    /**
     * Publica una historia de imagen o video.
     *
     * Formatos admitidos:
     * JPG, PNG, WEBP, MP4, MOV y WEBM.
     *
     * El backend establece una duración de 24 horas.
     */
    fun createStory(
        fileBytes: ByteArray,
        contentType: String,
        caption: String = "",
        callback: (Result<LiraStory>) -> Unit
    ) {
        val cleanType = contentType
            .substringBefore(';')
            .trim()
            .lowercase()

        if (
            cleanType !in imageTypes &&
            cleanType !in videoTypes
        ) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "Formato no permitido. Usa JPG, PNG, WEBP, MP4, MOV o WEBM."
                    )
                )
            )
            return
        }

        if (
            fileBytes.isEmpty() ||
            fileBytes.size > MAX_STORY_SIZE
        ) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El archivo debe tener un tamaño entre 1 byte y 50 MB."
                    )
                )
            )
            return
        }

        val cleanCaption = caption.trim()

        if (cleanCaption.length > MAX_CAPTION_LENGTH) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El texto de la historia no puede superar los 500 caracteres."
                    )
                )
            )
            return
        }

        val encodedCaption = encode(cleanCaption)

        authenticatedRequest(
            method = "POST",
            path = "/api/stories?caption=$encodedCaption",
            contentType = cleanType,
            bytes = fileBytes,
            parser = { result ->
                val storyJson = result.optJSONObject("story")
                    ?: throw Exception(
                        "El servidor no devolvió la historia publicada."
                    )

                parseStory(storyJson)
            },
            callback = callback
        )
    }

    /**
     * Registra una visualización.
     * El backend evita duplicar visualizaciones por usuario.
     */
    fun registerView(
        storyId: String,
        ownerUid: String,
        callback: (Result<LiraStoryViewResult>) -> Unit
    ) {
        val cleanStoryId = normalizeStoryId(storyId)
        val cleanOwnerUid = ownerUid.trim()

        if (cleanStoryId == null) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de la historia no es válido."
                    )
                )
            )
            return
        }

        if (
            cleanOwnerUid.isBlank() ||
            !Regex("^[a-zA-Z0-9_-]{1,128}$")
                .matches(cleanOwnerUid)
        ) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador del propietario no es válido."
                    )
                )
            )
            return
        }

        val requestBody = JSONObject()
            .put("ownerUid", cleanOwnerUid)
            .toString()
            .toByteArray(Charsets.UTF_8)

        authenticatedRequest(
            method = "POST",
            path = "/api/stories/${encode(cleanStoryId)}/view",
            contentType = "application/json",
            bytes = requestBody,
            parser = { result ->
                LiraStoryViewResult(
                    recorded = result.optBoolean("recorded", false),
                    viewsCount = result.optInt("viewsCount", 0)
                )
            },
            callback = callback
        )
    }

    /**
     * Elimina una historia perteneciente a la cuenta autenticada.
     */
    fun deleteStory(
        storyId: String,
        callback: (Result<LiraStoryDeleteResult>) -> Unit
    ) {
        val cleanStoryId = normalizeStoryId(storyId)

        if (cleanStoryId == null) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador de la historia no es válido."
                    )
                )
            )
            return
        }

        authenticatedRequest(
            method = "DELETE",
            path = "/api/stories/${encode(cleanStoryId)}",
            contentType = null,
            bytes = null,
            parser = { result ->
                LiraStoryDeleteResult(
                    deleted = result.optBoolean("deleted", false),
                    storyId = result.optString("storyId")
                )
            },
            callback = callback
        )
    }

    private fun encode(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    /**
     * Cliente HTTP autenticado.
     * Todas las respuestas se entregan en el hilo principal.
     */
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
                deliverResult(
                    callback,
                    Result.failure(error)
                )
                return@getToken
            }

            executor.execute {
                try {
                    val connection = URL(
                        "$BASE_URL$path"
                    ).openConnection() as HttpURLConnection

                    val parsedResult = try {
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

                        if (
                            bytes != null &&
                            contentType != null
                        ) {
                            connection.doOutput = true

                            connection.setRequestProperty(
                                "Content-Type",
                                contentType
                            )

                            connection.setFixedLengthStreamingMode(
                                bytes.size
                            )

                            connection.outputStream.use { output ->
                                output.write(bytes)
                                output.flush()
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
                            ).use { reader ->
                                reader.readText()
                            }
                        } ?: ""

                        val response = try {
                            JSONObject(responseText)
                        } catch (error: Exception) {
                            throw Exception(
                                "El servidor devolvió una respuesta no válida."
                            )
                        }

                        if (status !in 200..299) {
                            throw Exception(
                                "Error HTTP $status: " +
                                    response.optString(
                                        "error",
                                        "No se pudo completar la operación."
                                    )
                            )
                        }

                        if (
                            !response.optBoolean(
                                "success",
                                false
                            )
                        ) {
                            throw Exception(
                                response.optString(
                                    "error",
                                    "No se pudo completar la operación."
                                )
                            )
                        }

                        val result = response.optJSONObject("result")
                            ?: throw Exception(
                                "El servidor no devolvió los datos esperados."
                            )

                        parser(result)

                    } finally {
                        connection.disconnect()
                    }

                    deliverResult(
                        callback,
                        Result.success(parsedResult)
                    )

                } catch (error: Exception) {
                    deliverResult(
                        callback,
                        Result.failure(error)
                    )
                }
            }
        }
    }
}
