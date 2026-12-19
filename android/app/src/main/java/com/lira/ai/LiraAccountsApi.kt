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

data class LiraAccountProfile(
    val liraId: String,
    val displayName: String
)

data class LiraAccountProfileLookup(
    val exists: Boolean,
    val profile: LiraAccountProfile?,
    val email: String?,
    val photoUrl: String?,
    val isPrivate: Boolean = false
)

data class LiraAccountSearchResult(
    val uid: String,
    val liraId: String,
    val displayName: String,
    val photoUrl: String?
)

data class LiraPublicProfile(
    val liraId: String,
    val displayName: String,
    val photoUrl: String?,
    val coverUrl: String?,
    val coverType: String?,
    val bio: String,
    val externalLink: String,
    val pronouns: String
)

object LiraAccountsApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_PROFILE_IMAGE_SIZE =
        5 * 1024 * 1024

    private const val ACCOUNT_SEARCH_LIMIT = 20
    private const val ACCOUNT_RECOMMENDATION_LIMIT = 12

    private val allowedImageTypes = setOf(
        "image/jpeg",
        "image/png",
        "image/webp"
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun deliverResult(
        callback: (Result<String>) -> Unit,
        result: Result<String>
    ) {
        mainHandler.post {
            callback(result)
        }
    }

    private fun <T> deliverTypedResult(
        callback: (Result<T>) -> Unit,
        result: Result<T>
    ) {
        mainHandler.post {
            callback(result)
        }
    }

    // Consultar el perfil de la cuenta autenticada.
    fun getProfile(
        callback: (Result<LiraAccountProfileLookup>) -> Unit
    ) {
        request(
            method = "GET",
            path = "/api/accounts/profile"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")
                        val exists = data.optBoolean("exists", false)

                        if (!exists) {
                            callback(
                                Result.success(
                                    LiraAccountProfileLookup(
                                        exists = false,
                                        profile = null,
                                        email = null,
                                        photoUrl = null
                                    )
                                )
                            )
                            return@fold
                        }

                        val profileData = data.getJSONObject("profile")

                        val profile = LiraAccountProfile(
                            liraId = profileData.getString("liraId"),
                            displayName = profileData.optString(
                                "displayName",
                                ""
                            )
                        )

                        val emailValue = profileData.opt("email")
                        val photoValue = profileData.opt("photoUrl")
                        val isPrivate = profileData.optBoolean(
                            "isPrivate",
                            false
                        )

                        val email = if (
                            emailValue == null ||
                            emailValue == JSONObject.NULL
                        ) {
                            null
                        } else {
                            emailValue.toString()
                        }

                        val photoUrl = if (
                            photoValue == null ||
                            photoValue == JSONObject.NULL
                        ) {
                            null
                        } else {
                            photoValue.toString()
                        }

                        callback(
                            Result.success(
                                LiraAccountProfileLookup(
                                    exists = true,
                                    profile = profile,
                                    email = email,
                                    photoUrl = photoUrl,
                                    isPrivate = isPrivate
                                )
                            )
                        )

                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta del perfil no es válida.",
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

    // Actualizar la privacidad de la cuenta autenticada.
    fun updateAccountPrivacy(
        isPrivate: Boolean,
        callback: (Result<Boolean>) -> Unit
    ) {
        val body = JSONObject().apply {
            put("isPrivate", isPrivate)
        }

        request(
            method = "PATCH",
            path = "/api/accounts/profile/privacy",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")
                        val savedValue = data.getBoolean("isPrivate")

                        if (savedValue != isPrivate) {
                            callback(
                                Result.failure(
                                    Exception(
                                        "El servidor no confirmó el cambio de privacidad."
                                    )
                                )
                            )
                        } else {
                            callback(Result.success(savedValue))
                        }
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta de privacidad no es válida.",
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

    // Registrar el identificador y el nombre visible.
    fun saveProfile(
        liraId: String,
        displayName: String,
        callback: (Result<LiraAccountProfile>) -> Unit
    ) {
        val cleanLiraId = liraId.trim()
        val cleanDisplayName = displayName.trim()

        if (!isValidLiraId(cleanLiraId)) {
            deliverTypedResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador debe tener entre 3 y 20 caracteres. Usa letras, números o guion bajo."
                    )
                )
            )
            return
        }

        if (cleanDisplayName.length !in 2..40) {
            deliverTypedResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El nombre debe tener entre 2 y 40 caracteres."
                    )
                )
            )
            return
        }

        val body = JSONObject().apply {
            put("liraId", cleanLiraId)
            put("displayName", cleanDisplayName)
        }

        request(
            method = "POST",
            path = "/api/accounts/profile",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")

                        callback(
                            Result.success(
                                LiraAccountProfile(
                                    liraId = data.getString("liraId"),
                                    displayName = data.getString("displayName")
                                )
                            )
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "La respuesta del perfil no es válida.",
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

    // Subir la fotografía de perfil a Railway y Cloudinary.
    fun uploadProfilePhoto(
        imageBytes: ByteArray,
        contentType: String,
        callback: (Result<String>) -> Unit
    ) {
        val cleanContentType = contentType
            .substringBefore(';')
            .trim()
            .lowercase()

        if (imageBytes.isEmpty()) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException("La imagen está vacía.")
                )
            )
            return
        }

        if (imageBytes.size > MAX_PROFILE_IMAGE_SIZE) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "La imagen no puede superar los 5 MB."
                    )
                )
            )
            return
        }

        if (cleanContentType !in allowedImageTypes) {
            deliverResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "Solo se permiten imágenes JPG, PNG o WEBP."
                    )
                )
            )
            return
        }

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
                    val photoUrl = executeUploadProfilePhoto(
                        imageBytes = imageBytes,
                        contentType = cleanContentType,
                        token = token
                    )

                    deliverResult(
                        callback,
                        Result.success(photoUrl)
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
        // Buscar una cuenta mediante su identificador exacto.
    // Se conserva para las invitaciones de grupos y otros módulos.
    fun searchAccount(
        liraId: String,
        callback: (Result<LiraAccountSearchResult>) -> Unit
    ) {
        val cleanLiraId = liraId.trim()

        if (!isValidLiraId(cleanLiraId)) {
            deliverTypedResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "Escribe un identificador LIRA válido."
                    )
                )
            )
            return
        }

        val encodedId = URLEncoder.encode(
            cleanLiraId.removePrefix("@"),
            "UTF-8"
        )

        request(
            method = "GET",
            path = "/api/accounts/search?liraId=$encodedId"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")
                        val photoValue = data.opt("photoUrl")

                        val photoUrl = if (
                            photoValue == null ||
                            photoValue == JSONObject.NULL
                        ) {
                            null
                        } else {
                            photoValue.toString()
                        }

                        val account = LiraAccountSearchResult(
                            uid = data.getString("uid"),
                            liraId = data.getString("liraId"),
                            displayName = data.optString(
                                "displayName",
                                ""
                            ),
                            photoUrl = photoUrl
                        )

                        callback(Result.success(account))

                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "Los datos de la cuenta no son válidos.",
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

    // Buscar varias cuentas por nombre visible o identificador.
    // Devuelve una lista para la pantalla Explorar.
    fun searchAccounts(
        query: String,
        callback: (Result<List<LiraAccountSearchResult>>) -> Unit
            ) {
        val cleanQuery = query.trim()

        if (cleanQuery.length !in 2..40) {
            deliverTypedResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "Escribe al menos 2 caracteres para buscar cuentas."
                    )
                )
            )
            return
        }

        val encodedQuery = URLEncoder.encode(
            cleanQuery,
            "UTF-8"
        )

        request(
            method = "GET",
            path = "/api/accounts/search-many?q=$encodedQuery&limit=$ACCOUNT_SEARCH_LIMIT"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")
                        val accountsJson = data.getJSONArray("accounts")
                        val accounts = mutableListOf<LiraAccountSearchResult>()

                        for (index in 0 until accountsJson.length()) {
                            val accountData = accountsJson.getJSONObject(index)

                            val uid = accountData.optString("uid", "")
                            val liraId = accountData.optString("liraId", "")

                            if (
                                uid.isBlank() ||
                                liraId.isBlank()
                            ) {
                                continue
                            }

                            val photoValue = accountData.opt("photoUrl")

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

                            accounts.add(
                                LiraAccountSearchResult(
                                    uid = uid,
                                    liraId = liraId,
                                    displayName = accountData.optString(
                                        "displayName",
                                        ""
                                    ),
                                    photoUrl = photoUrl
                                )
                            )
                        }

                        callback(Result.success(accounts))

                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "Los resultados de búsqueda no son válidos.",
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

    // Consultar el perfil público de otra cuenta.
    fun getPublicProfile(
        liraId: String,
        callback: (Result<LiraPublicProfile>) -> Unit
    ) {
        val cleanId = liraId.trim().removePrefix("@")

        if (!isValidLiraId(cleanId)) {
            deliverTypedResult(
                callback,
                Result.failure(
                    IllegalArgumentException(
                        "El identificador LIRA no es válido."
                    )
                )
            )
            return
        }

        val encodedId = URLEncoder.encode(cleanId, "UTF-8")

        request(
            method = "GET",
            path = "/api/accounts/public/$encodedId"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")

                        fun nullableString(key: String): String? {
                            val value = data.opt(key)

                            return if (
                                value == null ||
                                value == JSONObject.NULL
                            ) {
                                null
                            } else {
                                value.toString().takeIf {
                                    it.isNotBlank()
                                }
                            }
                        }

                        callback(
                            Result.success(
                                LiraPublicProfile(
                                    liraId = data.getString("liraId"),
                                    displayName = data.optString(
                                        "displayName",
                                        ""
                                    ),
                                    photoUrl = nullableString("photoUrl"),
                                    coverUrl = nullableString("coverUrl"),
                                    coverType = nullableString("coverType"),
                                    bio = nullableString("bio") ?: "",
                                    externalLink = nullableString("externalLink") ?: "",
                                    pronouns = nullableString("pronouns") ?: ""
                                )
                            )
                        )
                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "Los datos del perfil público no son válidos.",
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

    // Obtener recomendaciones de cuentas públicas desde Railway.
    fun getRecommendedAccounts(
        limit: Int = ACCOUNT_RECOMMENDATION_LIMIT,
        callback: (Result<List<LiraAccountSearchResult>>) -> Unit
    ) {
        val safeLimit = limit.coerceIn(1, 20)

        request(
            method = "GET",
            path = "/api/accounts/recommendations?limit=$safeLimit"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.getJSONObject("result")
                        val accountsJson = data.getJSONArray("accounts")
                        val accounts = mutableListOf<LiraAccountSearchResult>()

                        for (index in 0 until accountsJson.length()) {
                            val accountData = accountsJson.getJSONObject(index)

                            val uid = accountData.optString("uid", "")
                            val liraId = accountData.optString("liraId", "")

                            if (
                                uid.isBlank() ||
                                liraId.isBlank()
                            ) {
                                continue
                            }

                            val photoValue = accountData.opt("photoUrl")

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

                            accounts.add(
                                LiraAccountSearchResult(
                                    uid = uid,
                                    liraId = liraId,
                                    displayName = accountData.optString(
                                        "displayName",
                                        ""
                                    ),
                                    photoUrl = photoUrl
                                )
                            )
                        }

                        callback(Result.success(accounts))

                    } catch (error: Exception) {
                        callback(
                            Result.failure(
                                Exception(
                                    "Las recomendaciones recibidas no son válidas.",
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
        // Validar formato del identificador.
    private fun isValidLiraId(value: String): Boolean {
        val normalized = value
            .trim()
            .removePrefix("@")
            .lowercase()

        return Regex("^[a-z0-9_]{3,20}$")
            .matches(normalized)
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

    // Comunicación HTTPS con Railway.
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
                    InputStreamReader(
                        it,
                        Charsets.UTF_8
                    )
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
                val message = responseJson.optString(
                    "error",
                    "No se pudo completar la operación."
                )

                throw Exception(
                    "Error HTTP $statusCode: $message"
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
        // Enviar los bytes de la fotografía como cuerpo de la petición.
    private fun executeUploadProfilePhoto(
        imageBytes: ByteArray,
        contentType: String,
        token: String
    ): String {

        val connection = (
            URL("$BASE_URL/api/accounts/profile/photo")
                .openConnection() as HttpURLConnection
            )

        try {
            connection.requestMethod = "PUT"
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
            connection.doOutput = true

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            connection.setRequestProperty(
                "Content-Type",
                contentType
            )

            connection.setFixedLengthStreamingMode(
                imageBytes.size
            )

            connection.outputStream.use { output ->
                output.write(imageBytes)
                output.flush()
            }

            val statusCode = connection.responseCode

            val stream = if (statusCode in 200..299) {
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

            val responseJson = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida.",
                    error
                )
            }

            if (statusCode !in 200..299) {
                val message = responseJson.optString(
                    "error",
                    "No se pudo subir la fotografía."
                )

                throw Exception(
                    "Error HTTP $statusCode: $message"
                )
            }

            if (!responseJson.optBoolean("success", false)) {
                throw Exception(
                    responseJson.optString(
                        "error",
                        "No se pudo subir la fotografía."
                    )
                )
            }

            val photoUrl = responseJson
                .getJSONObject("result")
                .optString("photoUrl", "")

            if (photoUrl.isBlank()) {
                throw Exception(
                    "El servidor no devolvió la dirección de la fotografía."
                )
            }

            return photoUrl

        } finally {
            connection.disconnect()
        }
    }
}
