
package com.lira.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.json.JSONArray
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LiraPlaylistFolder(
    val id: String,
    val name: String,
    val ownerUid: String,
    val ownerName: String,
    val ownerLiraId: String,
    val trackCount: Int,
    val status: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

data class LiraPlaylistTrack(
    val id: String,
    val folderId: String,
    val title: String,
    val artist: String,
    val album: String,
    val secureUrl: String,
    val format: String,
    val bytes: Long,
    val duration: Double,
    val ownerUid: String,
    val createdAtMs: Long
)

data class LiraMusicConnection(
    val provider: String,
    val connected: Boolean,
    val accountName: String?,
    val connectedAt: String?,
    val expiresAt: Long?,
    val scopes: List<String>
)

object LiraPlaylistApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val MAX_FOLDERS = 200
    private const val MAX_TRACKS = 500
    private const val MAX_TRACK_BYTES = 100L * 1024L * 1024L

    private const val MAX_FOLDER_NAME = 60
    private const val MAX_TRACK_TITLE = 160
    private const val MAX_TRACK_ARTIST = 160
    private const val MAX_TRACK_ALBUM = 160

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val audioTypes = setOf(
        "audio/mp4",
        "audio/m4a",
        "audio/x-m4a",
        "audio/mpeg",
        "audio/aac",
        "audio/ogg",
        "audio/webm",
        "audio/wav",
        "audio/x-wav",
        "audio/flac"
    )

    private val supportedMusicProviders = setOf(
        "spotify",
        "soundcloud"
    )

    private fun <T> deliverFailure(
        callback: (Result<T>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }

    private fun encode(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    private fun <T> validateFolderId(
        folderId: String,
        callback: (Result<T>) -> Unit
    ): String? {
        val cleanId = folderId.trim()

        if (!cleanId.matches(Regex("^[a-fA-F0-9-]{36}$"))) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El identificador de la carpeta no es válido."
                )
            )
            return null
        }

        return encode(cleanId)
    }

    private fun <T> validateTrackId(
        trackId: String,
        callback: (Result<T>) -> Unit
    ): String? {
        val cleanId = trackId.trim()

        if (!cleanId.matches(Regex("^[a-fA-F0-9-]{36}$"))) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El identificador de la canción no es válido."
                )
            )
            return null
        }

        return encode(cleanId)
    }

    private fun validateText(
        value: String,
        maxLength: Int,
        field: String,
        required: Boolean
    ): String {
        val cleanValue = value.trim()

        if (required && cleanValue.isBlank()) {
            throw IllegalArgumentException("$field es obligatorio.")
        }

        if (cleanValue.length > maxLength) {
            throw IllegalArgumentException(
                "$field supera el límite permitido."
            )
        }

        return cleanValue
    }

    private fun <T> authenticatedRequest(
        callback: (Result<T>) -> Unit,
        operation: (String) -> T
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                deliverFailure(callback, error)
                return@getToken
            }

            executor.execute {
                try {
                    val result = operation(token)

                    mainHandler.post {
                        callback(Result.success(result))
                    }
                } catch (error: Exception) {
                    deliverFailure(callback, error)
                }
            }
        }
    }

    // Consultar carpetas compartidas.

    fun getFolders(
        limit: Int = 100,
        callback: (Result<List<LiraPlaylistFolder>>) -> Unit
    ) {
        if (limit !in 1..MAX_FOLDERS) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El límite debe estar entre 1 y $MAX_FOLDERS."
                )
            )
            return
        }

        authenticatedRequest(callback) { token ->

            val response = executeJsonRequest(
                method = "GET",
                path = "/api/playlist/folders?limit=$limit",
                token = token
            )

            val array = response.optJSONArray("result")
                ?: throw IOException(
                    "El servidor no devolvió la lista de carpetas."
                )

            val folders = mutableListOf<LiraPlaylistFolder>()

            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                folders.add(parseFolder(item))
            }

            folders
        }
    }

    // Crear una carpeta propia.

    fun createFolder(
        name: String,
        callback: (Result<LiraPlaylistFolder>) -> Unit
    ) {
        val cleanName = try {
            validateText(
                value = name,
                maxLength = MAX_FOLDER_NAME,
                field = "El nombre de la carpeta",
                required = true
            )
        } catch (error: Exception) {
            deliverFailure(callback, error)
            return
        }

        val body = JSONObject().apply {
            put("name", cleanName)
        }

        authenticatedRequest(callback) { token ->

            val response = executeJsonRequest(
                method = "POST",
                path = "/api/playlist/folders",
                token = token,
                body = body
            )

            val result = response.optJSONObject("result")
                ?: throw IOException(
                    "El servidor no devolvió la carpeta creada."
                )

            parseFolder(result)
        }
    }
    
    // Consultar una carpeta.

    fun getFolder(
        folderId: String,
        callback: (Result<LiraPlaylistFolder>) -> Unit
    ) {
        val encodedId = validateFolderId(folderId, callback) ?: return

        authenticatedRequest(callback) { token ->
            val response = executeJsonRequest(
                method = "GET",
                path = "/api/playlist/folders/$encodedId",
                token = token
            )

            val result = response.optJSONObject("result")
                ?: throw IOException(
                    "El servidor no devolvió los datos de la carpeta."
                )

            parseFolder(result)
        }
    }

    // Consultar canciones de una carpeta.

    fun getTracks(
        folderId: String,
        limit: Int = 200,
        callback: (Result<List<LiraPlaylistTrack>>) -> Unit
    ) {
        val encodedId = validateFolderId(folderId, callback) ?: return

        if (limit !in 1..MAX_TRACKS) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El límite debe estar entre 1 y $MAX_TRACKS."
                )
            )
            return
        }

        authenticatedRequest(callback) { token ->
            val response = executeJsonRequest(
                method = "GET",
                path = "/api/playlist/folders/$encodedId/tracks?limit=$limit",
                token = token
            )

            val array = response.optJSONArray("result")
                ?: throw IOException(
                    "El servidor no devolvió la lista de canciones."
                )

            val tracks = mutableListOf<LiraPlaylistTrack>()

            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                tracks.add(parseTrack(item))
            }

            tracks
        }
    }

    // Subir una canción a una carpeta propia.

    fun uploadTrack(
        folderId: String,
        title: String,
        artist: String = "",
        album: String = "",
        contentType: String,
        contentLength: Long,
        openInputStream: () -> InputStream?,
        callback: (Result<LiraPlaylistTrack>) -> Unit
    ) {
        val encodedId = validateFolderId(folderId, callback) ?: return

        val cleanTitle: String
        val cleanArtist: String
        val cleanAlbum: String

        try {
            cleanTitle = validateText(
                title, MAX_TRACK_TITLE, "El título", true
            )
            cleanArtist = validateText(
                artist, MAX_TRACK_ARTIST, "El artista", false
            )
            cleanAlbum = validateText(
                album, MAX_TRACK_ALBUM, "El álbum", false
            )
        } catch (error: Exception) {
            deliverFailure(callback, error)
            return
        }

        val cleanContentType = contentType
            .substringBefore(";")
            .trim()
            .lowercase()

        if (cleanContentType !in audioTypes) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El formato de audio no está permitido."
                )
            )
            return
        }

        if (contentLength < 1L || contentLength > MAX_TRACK_BYTES) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El audio debe ocupar entre 1 byte y 100 MB."
                )
            )
            return
        }

        val query = buildString {
            append("?title=")
            append(encode(cleanTitle))
            append("&artist=")
            append(encode(cleanArtist))
            append("&album=")
            append(encode(cleanAlbum))
        }

        authenticatedRequest(callback) { token ->
            val response = executeJsonRequest(
                method = "POST",
                path = "/api/playlist/folders/$encodedId/tracks$query",
                token = token,
                contentType = cleanContentType,
                contentLength = contentLength,
                openInputStream = openInputStream
            )

            val result = response.optJSONObject("result")
                ?: throw IOException(
                    "El servidor no confirmó la canción subida."
                )

            parseTrack(result)
        }
    }

    // Eliminar una canción propia.

    fun deleteTrack(
        folderId: String,
        trackId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        val encodedFolderId = validateFolderId(folderId, callback) ?: return
        val encodedTrackId = validateTrackId(trackId, callback) ?: return

        authenticatedRequest(callback) { token ->
            executeJsonRequest(
                method = "DELETE",
                path = "/api/playlist/folders/$encodedFolderId/tracks/$encodedTrackId",
                token = token
            )
            Unit
        }
    }

    // Eliminar una carpeta propia y su contenido.

    fun deleteFolder(
        folderId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        val encodedId = validateFolderId(folderId, callback) ?: return

        authenticatedRequest(callback) { token ->
            executeJsonRequest(
                method = "DELETE",
                path = "/api/playlist/folders/$encodedId",
                token = token
            )
            Unit
        }
    }

    // Consultar el estado de Spotify y SoundCloud.

    fun getMusicConnections(
        callback: (Result<List<LiraMusicConnection>>) -> Unit
    ) {
        authenticatedRequest(callback) { token ->
            val response = executeJsonRequest(
                method = "GET",
                path = "/api/music/connections",
                token = token
            )

            val array = response.optJSONArray("connections")
                ?: throw IOException(
                    "El servidor no devolvió los estados de conexión musical."
                )

            val connections = mutableListOf<LiraMusicConnection>()

            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                connections.add(parseMusicConnection(item))
            }

            connections
        }
    }

    // Iniciar OAuth. El servidor genera state y PKCE.

    fun startMusicConnection(
        provider: String,
        callback: (Result<String>) -> Unit
    ) {
        val cleanProvider = provider.trim().lowercase()

        if (cleanProvider !in supportedMusicProviders) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "Solo se admite Spotify o SoundCloud."
                )
            )
            return
        }

        authenticatedRequest(callback) { token ->
            val response = executeJsonRequest(
                method = "POST",
                path = "/api/music/$cleanProvider/connect/start",
                token = token
            )

            val authorizeUrl = response.optString("authorizeUrl", "")
            validateAuthorizationUrl(authorizeUrl, cleanProvider)
            authorizeUrl
        }
    }

    // Desconectar una cuenta musical.

    fun disconnectMusicProvider(
        provider: String,
        callback: (Result<Unit>) -> Unit
    ) {
        val cleanProvider = provider.trim().lowercase()

        if (cleanProvider !in supportedMusicProviders) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "Solo se admite Spotify o SoundCloud."
                )
            )
            return
        }

        authenticatedRequest(callback) { token ->
            executeJsonRequest(
                method = "POST",
                path = "/api/music/$cleanProvider/disconnect",
                token = token
            )
            Unit
        }
    }
    
    // Validar que OAuth abra únicamente el proveedor esperado.

    private fun validateAuthorizationUrl(
        value: String,
        provider: String
    ) {
        val uri = try {
            java.net.URI(value)
        } catch (error: Exception) {
            throw IOException("El servidor devolvió una URL OAuth no válida.")
        }

        val expectedHost = when (provider) {
            "spotify" -> "accounts.spotify.com"
            "soundcloud" -> "secure.soundcloud.com"
            else -> throw IOException("Proveedor musical no admitido.")
        }

        if (
            uri.scheme != "https" ||
            !uri.host.equals(expectedHost, ignoreCase = true) ||
            uri.userInfo != null ||
            uri.port != -1
        ) {
            throw IOException(
                "La dirección de autorización no pertenece al proveedor esperado."
            )
        }
    }

    // Convertir estado de conexión JSON a modelo Android.

    private fun parseMusicConnection(
        json: JSONObject
    ): LiraMusicConnection {
        val provider = json.optString("provider", "").lowercase()

        if (provider !in supportedMusicProviders) {
            throw IOException("El servidor devolvió un proveedor no admitido.")
        }

        val scopesArray = json.optJSONArray("scopes")
        val scopes = mutableListOf<String>()

        if (scopesArray != null) {
            for (index in 0 until scopesArray.length()) {
                val scope = scopesArray.optString(index, "")
                if (scope.isNotBlank()) scopes.add(scope)
            }
        }

        val expiresAt = if (
            json.isNull("expiresAt") ||
            !json.has("expiresAt")
        ) {
            null
        } else {
            json.optLong("expiresAt").takeIf { it > 0L }
        }

        return LiraMusicConnection(
            provider = provider,
            connected = json.optBoolean("connected", false),
            accountName = json.optString("accountName")
                .takeIf { it.isNotBlank() && it != "null" },
            connectedAt = json.optString("connectedAt")
                .takeIf { it.isNotBlank() && it != "null" },
            expiresAt = expiresAt,
            scopes = scopes
        )
    }

    // Convertir respuestas JSON a modelos.

    private fun parseFolder(
        json: JSONObject
    ): LiraPlaylistFolder {
        val id = json.optString("id", "")
        val name = json.optString("name", "")
        val ownerUid = json.optString("ownerUid", "")
        val status = json.optString("status", "")

        if (
            id.isBlank() ||
            name.isBlank() ||
            ownerUid.isBlank()
        ) {
            throw IOException(
                "El servidor devolvió datos incompletos de una carpeta."
            )
        }

        return LiraPlaylistFolder(
            id = id,
            name = name,
            ownerUid = ownerUid,
            ownerName = json.optString("ownerName", ""),
            ownerLiraId = json.optString("ownerLiraId", ""),
            trackCount = json.optInt("trackCount", 0),
            status = status,
            createdAtMs = json.optLong("createdAtMs", 0L),
            updatedAtMs = json.optLong("updatedAtMs", 0L)
        )
    }

    private fun parseTrack(
        json: JSONObject
    ): LiraPlaylistTrack {
        val id = json.optString("id", "")
        val folderId = json.optString("folderId", "")
        val title = json.optString("title", "")
        val secureUrl = json.optString("secureUrl", "")
        val ownerUid = json.optString("ownerUid", "")

        if (
            id.isBlank() ||
            folderId.isBlank() ||
            title.isBlank() ||
            !secureUrl.startsWith("https://") ||
            ownerUid.isBlank()
        ) {
            throw IOException(
                "El servidor devolvió datos incompletos de una canción."
            )
        }

        return LiraPlaylistTrack(
            id = id,
            folderId = folderId,
            title = title,
            artist = json.optString("artist", ""),
            album = json.optString("album", ""),
            secureUrl = secureUrl,
            format = json.optString("format", ""),
            bytes = json.optLong("bytes", 0L),
            duration = json.optDouble("duration", 0.0),
            ownerUid = ownerUid,
            createdAtMs = json.optLong("createdAtMs", 0L)
        )
    }

    // Ejecutar solicitudes HTTPS autenticadas.

    private fun executeJsonRequest(
        method: String,
        path: String,
        token: String,
        body: JSONObject? = null,
        contentType: String? = null,
        contentLength: Long? = null,
        openInputStream: (() -> InputStream?)? = null
    ): JSONObject {
        val connection = (
            URL("$BASE_URL$path").openConnection()
                as HttpURLConnection
        )

        val isUpload = openInputStream != null

        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = if (isUpload) 180000 else 30000
            connection.useCaches = false

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            if (isUpload) {
                val expectedLength = contentLength
                    ?: throw IOException("No se indicó el tamaño del archivo.")

                val mimeType = contentType
                    ?: throw IOException("No se indicó el formato del archivo.")

                connection.doOutput = true

                connection.setRequestProperty(
                    "Content-Type",
                    mimeType
                )

                connection.setFixedLengthStreamingMode(expectedLength)

                val input = openInputStream.invoke()
                    ?: throw IOException("No se pudo abrir el archivo de audio.")

                input.use { source ->
                    connection.outputStream.use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var totalBytes = 0L

                        while (true) {
                            val count = source.read(buffer)
                            if (count == -1) break

                            totalBytes += count.toLong()

                            if (totalBytes > expectedLength) {
                                throw IOException(
                                    "El archivo supera el tamaño declarado."
                                )
                            }

                            output.write(buffer, 0, count)
                        }

                        if (totalBytes != expectedLength) {
                            throw IOException(
                                "La lectura del archivo quedó incompleta."
                            )
                        }

                        output.flush()
                    }
                }
            } else if (body != null) {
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

            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = responseStream?.use { stream ->
                BufferedReader(
                    InputStreamReader(stream, Charsets.UTF_8)
                ).use { reader ->
                    reader.readText()
                }
            } ?: ""

            val responseJson = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw IOException(
                    "El servidor devolvió una respuesta no válida."
                )
            }

            if (statusCode !in 200..299) {
                val message = responseJson.optString(
                    "error",
                    "Error de conexión con LIRA Playlist."
                )

                throw IOException("Error HTTP $statusCode: $message")
            }

            if (!responseJson.optBoolean("success", false)) {
                throw IOException(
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
