
package com.lira.ai

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class LiraGroupMusicFolder(
    val id: String,
    val name: String,
    val ownerUid: String,
    val ownerName: String,
    val trackCount: Int
)

data class LiraGroupMusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSeconds: Long,
    val format: String,
    val bytes: Long,
    val source: String,
    val url: String
)

data class LiraGroupMusicPlayback(
    val currentTrackId: String?,
    val status: String,
    val positionMs: Long,
    val startedAtMs: Long?,
    val queue: List<String>,
    val revision: Long,
    val updatedAtMs: Long,
    val updatedBy: String?,
    val serverTimeMs: Long
) {
    val isPlaying: Boolean
        get() = status == "playing"

    val isPaused: Boolean
        get() = status == "paused"
}

data class LiraGroupMusicPreference(
    val groupId: String,
    val userId: String,
    val preference: String
)

data class LiraGroupMusicLibrary(
    val groupId: String,
    val tracks: List<LiraGroupMusicTrack>,
    val playback: LiraGroupMusicPlayback,
    val preference: LiraGroupMusicPreference
)

object LiraGroupMusicApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private const val CONNECT_TIMEOUT_MS = 20000
    private const val READ_TIMEOUT_MS = 30000

    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getFolders(
        groupId: String,
        callback: (Result<List<LiraGroupMusicFolder>>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return

        request(
            method = "GET",
            path = "/api/groups/$encodedGroupId/playlist/folders?limit=200"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val array = json.optJSONArray("result")
                            ?: throw Exception(
                                "El servidor no devolvió las bibliotecas musicales."
                            )

                        val folders = mutableListOf<LiraGroupMusicFolder>()

                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index)
                                ?: continue

                            parseFolder(item)?.let(folders::add)
                        }

                        deliverSuccess(callback, folders)
                    } catch (error: Exception) {
                        deliverFailure(callback, error)
                    }
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    fun getFolderTracks(
        groupId: String,
        folderId: String,
        callback: (Result<List<LiraGroupMusicTrack>>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return
        val encodedFolderId = encodeValue(folderId, callback) ?: return

        request(
            method = "GET",
            path = "/api/groups/$encodedGroupId/playlist/folders/$encodedFolderId/tracks?limit=500"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val array = json.optJSONArray("result")
                            ?: throw Exception(
                                "El servidor no devolvió las canciones de la carpeta."
                            )

                        val tracks = mutableListOf<LiraGroupMusicTrack>()

                        for (index in 0 until array.length()) {
                            val item = array.optJSONObject(index)
                                ?: continue

                            parseTrack(item)?.let(tracks::add)
                        }

                        deliverSuccess(callback, tracks)
                    } catch (error: Exception) {
                        deliverFailure(callback, error)
                    }
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    fun getLibrary(
        groupId: String,
        callback: (Result<LiraGroupMusicLibrary>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return

        request(
            method = "GET",
            path = "/api/groups/$encodedGroupId/playlist/library"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val tracksJson = json.optJSONArray("tracks")
                            ?: JSONArray()

                        val tracks = mutableListOf<LiraGroupMusicTrack>()

                        for (index in 0 until tracksJson.length()) {
                            val item = tracksJson.optJSONObject(index)
                                ?: continue

                            parseTrack(item)?.let(tracks::add)
                        }

                        val playback = parsePlayback(
                            json.optJSONObject("playback")
                                ?: JSONObject()
                        )

                        val preference = parsePreference(
                            json.optJSONObject("preference")
                                ?: JSONObject(),
                            groupId
                        )

                        deliverSuccess(
                            callback,
                            LiraGroupMusicLibrary(
                                groupId = groupId,
                                tracks = tracks,
                                playback = playback,
                                preference = preference
                            )
                        )
                    } catch (error: Exception) {
                        deliverFailure(callback, error)
                    }
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    fun getPlayback(
        groupId: String,
        callback: (Result<LiraGroupMusicPlayback>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return

        request(
            method = "GET",
            path = "/api/groups/$encodedGroupId/playlist/playback"
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.optJSONObject("result")
                            ?: throw Exception(
                                "El servidor no devolvió el estado musical."
                            )

                        deliverSuccess(
                            callback,
                            parsePlayback(data)
                        )
                    } catch (error: Exception) {
                        deliverFailure(callback, error)
                    }
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    fun control(
        groupId: String,
        action: String,
        trackId: String? = null,
        positionMs: Long? = null,
        callback: (Result<LiraGroupMusicPlayback>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return

        val allowedActions = setOf(
            "play",
            "pause",
            "resume",
            "seek",
            "next",
            "stop",
            "enqueue"
        )

        if (action !in allowedActions) {
            deliverFailure(
                callback,
                IllegalArgumentException("La orden musical no es válida.")
            )
            return
        }

        val body = JSONObject().apply {
            put("action", action)
            if (trackId != null) put("trackId", trackId)
            if (positionMs != null) put("positionMs", positionMs)
        }

        request(
            method = "POST",
            path = "/api/groups/$encodedGroupId/playlist/control",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.optJSONObject("result")
                            ?: throw Exception(
                                "El servidor no devolvió el estado actualizado."
                            )

                        deliverSuccess(
                            callback,
                            parsePlayback(data)
                        )
                    } catch (error: Exception) {
                        deliverFailure(callback, error)
                    }
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    fun setPreference(
        groupId: String,
        preference: String,
        callback: (Result<LiraGroupMusicPreference>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return

        if (preference !in setOf("IN_GROUP", "GENERAL", "MUTED")) {
            deliverFailure(
                callback,
                IllegalArgumentException("La preferencia no es válida.")
            )
            return
        }

        val body = JSONObject().apply {
            put("preference", preference)
        }

        request(
            method = "PUT",
            path = "/api/groups/$encodedGroupId/playlist/preference",
            body = body
        ) { result ->
            result.fold(
                onSuccess = { json ->
                    try {
                        val data = json.optJSONObject("result")
                            ?: throw Exception(
                                "No se pudo guardar la preferencia."
                            )

                        deliverSuccess(
                            callback,
                            parsePreference(data, groupId)
                        )
                    } catch (error: Exception) {
                        deliverFailure(callback, error)
                    }
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    fun deleteTrack(
        groupId: String,
        trackId: String,
        callback: (Result<Boolean>) -> Unit
    ) {
        val encodedGroupId = encodeGroupId(groupId, callback) ?: return
        val encodedTrackId = encodeValue(trackId, callback) ?: return

        request(
            method = "DELETE",
            path = "/api/groups/$encodedGroupId/playlist/tracks/$encodedTrackId"
        ) { result ->
            result.fold(
                onSuccess = {
                    deliverSuccess(callback, true)
                },
                onFailure = { error ->
                    deliverFailure(callback, error)
                }
            )
        }
    }

    private fun parseFolder(
        json: JSONObject
    ): LiraGroupMusicFolder? {
        val id = json.optString("id").trim()
        val name = json.optString("name").trim()

        if (id.isBlank() || name.isBlank()) {
            return null
        }

        return LiraGroupMusicFolder(
            id = id,
            name = name,
            ownerUid = json.optString("ownerUid"),
            ownerName = json.optString("ownerName"),
            trackCount = json.optInt("trackCount", 0)
                .coerceAtLeast(0)
        )
    }

    private fun parseTrack(
        json: JSONObject
    ): LiraGroupMusicTrack? {
        val id = json.optString("id").trim()
        val title = json.optString(
            "title",
            json.optString("name")
        ).trim()
        val url = json.optString("url").trim()

        if (
            id.isBlank() ||
            title.isBlank() ||
            !url.startsWith("https://")
        ) {
            return null
        }

        return LiraGroupMusicTrack(
            id = id,
            title = title,
            artist = json.optString("artist", "Artista desconocido"),
            album = json.optString("album"),
            durationSeconds = json.optDouble("duration", 0.0)
                .toLong()
                .coerceAtLeast(0L),
            format = json.optString("format"),
            bytes = json.optLong("bytes", 0L).coerceAtLeast(0L),
            source = json.optString("source", "library"),
            url = url
        )
    }

    private fun parsePlayback(
        json: JSONObject
    ): LiraGroupMusicPlayback {
        val queueJson = json.optJSONArray("queue") ?: JSONArray()

        val queue = buildList {
            for (index in 0 until queueJson.length()) {
                val id = queueJson.optString(index).trim()
                if (id.isNotBlank()) add(id)
            }
        }

        val startedAt = if (json.isNull("startedAtMs")) {
            null
        } else {
            json.optLong("startedAtMs").takeIf { it > 0L }
        }

        val updatedBy = json.optString("updatedBy")
            .takeIf { it.isNotBlank() && it != "null" }

        val status = json.optString("status", "stopped")
            .takeIf {
                it in setOf("stopped", "playing", "paused")
            } ?: "stopped"

        return LiraGroupMusicPlayback(
            currentTrackId = json.optString("currentTrackId")
                .takeIf { it.isNotBlank() && it != "null" },
            status = status,
            positionMs = json.optLong("positionMs", 0L)
                .coerceAtLeast(0L),
            startedAtMs = startedAt,
            queue = queue,
            revision = json.optLong("revision", 0L)
                .coerceAtLeast(0L),
            updatedAtMs = json.optLong("updatedAtMs", 0L)
                .coerceAtLeast(0L),
            updatedBy = updatedBy,
            serverTimeMs = json.optLong("serverTimeMs", 0L)
                .coerceAtLeast(0L)
        )
    }

    private fun parsePreference(
        json: JSONObject,
        fallbackGroupId: String
    ): LiraGroupMusicPreference {
        val preference = json.optString("preference", "IN_GROUP")
            .takeIf {
                it in setOf("IN_GROUP", "GENERAL", "MUTED")
            } ?: "IN_GROUP"

        return LiraGroupMusicPreference(
            groupId = json.optString("groupId", fallbackGroupId),
            userId = json.optString("userId"),
            preference = preference
        )
    }

    private fun <T> encodeGroupId(
        groupId: String,
        callback: (Result<T>) -> Unit
    ): String? {
        return encodeValue(groupId, callback)
    }

    private fun <T> encodeValue(
        value: String,
        callback: (Result<T>) -> Unit
    ): String? {
        val clean = value.trim()

        if (clean.isBlank() || clean.length > 200) {
            deliverFailure(
                callback,
                IllegalArgumentException(
                    "El identificador solicitado no es válido."
                )
            )
            return null
        }

        return URLEncoder.encode(clean, "UTF-8")
    }
    
    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<JSONObject>) -> Unit
    ) {
        FirebaseTokenProvider.getToken(
            forceRefresh = false,
            onResult = { tokenResult ->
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
        )
    }

    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): JSONObject {
        val connection = URL("$BASE_URL$path")
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false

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
            }.orEmpty()

            val response = try {
                JSONObject(responseText)
            } catch (_: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida."
                )
            }

            if (status !in 200..299) {
                throw Exception(
                    response.optString(
                        "error",
                        "Error HTTP $status al conectar con Playlist."
                    )
                )
            }

            if (
                response.has("success") &&
                !response.optBoolean("success", false)
            ) {
                throw Exception(
                    response.optString(
                        "error",
                        "No se pudo completar la operación musical."
                    )
                )
            }

            return response
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> deliverSuccess(
        callback: (Result<T>) -> Unit,
        value: T
    ) {
        mainHandler.post {
            callback(Result.success(value))
        }
    }

    private fun <T> deliverFailure(
        callback: (Result<T>) -> Unit,
        error: Throwable
    ) {
        mainHandler.post {
            callback(Result.failure(error))
        }
    }
}

@Composable
fun LiraGroupMusicPlayer(
    tracks: List<LiraGroupMusicTrack>,
    playback: LiraGroupMusicPlayback,
    preference: String,
    isController: Boolean,
    currentPositionMs: Long = playback.positionMs,
    isLoading: Boolean = false,
    errorMessage: String? = null,
    onPlayTrack: (String) -> Unit,
    onTogglePlayback: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onEnqueue: (String) -> Unit,
    onPreferenceChange: (String) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    groupId: String = ""
) {
    val context = LocalContext.current

    var folders by remember(groupId) {
        mutableStateOf<List<LiraGroupMusicFolder>>(emptyList())
    }

    var selectedFolderId by remember(groupId) {
        mutableStateOf<String?>(null)
    }

    var folderTracks by remember(groupId) {
        mutableStateOf<List<LiraGroupMusicTrack>>(emptyList())
    }

    var isLoadingFolders by remember(groupId) {
        mutableStateOf(false)
    }

    var isLoadingFolderTracks by remember(groupId) {
        mutableStateOf(false)
    }

    var libraryError by remember(groupId) {
        mutableStateOf("")
    }

    var sliderPosition by remember(playback.currentTrackId) {
        mutableStateOf(currentPositionMs.toFloat().coerceAtLeast(0f))
    }

    var isSeeking by remember(playback.currentTrackId) {
        mutableStateOf(false)
    }

    val selectedFolder = folders.firstOrNull {
        it.id == selectedFolderId
    }

    val currentTrack = (
        folderTracks + tracks
    ).firstOrNull {
        it.id == playback.currentTrackId
    }

    val durationMs = (
        (currentTrack?.durationSeconds ?: 0L) * 1000L
    ).coerceAtLeast(0L)

    fun loadFolderTracks(folder: LiraGroupMusicFolder) {
        if (groupId.isBlank()) {
            libraryError = "No se pudo identificar el grupo."
            return
        }

        selectedFolderId = folder.id
        isLoadingFolderTracks = true
        libraryError = ""

        LiraGroupMusicApi.getFolderTracks(
            groupId = groupId,
            folderId = folder.id
        ) { result ->
            result.fold(
                onSuccess = { loadedTracks ->
                    folderTracks = loadedTracks
                    isLoadingFolderTracks = false
                },
                onFailure = { error ->
                    folderTracks = emptyList()
                    isLoadingFolderTracks = false
                    libraryError = error.message
                        ?: "No se pudieron cargar las canciones."
                }
            )
        }
    }

    fun loadFolders() {
        if (groupId.isBlank()) {
            libraryError = "No se pudo identificar el grupo."
            return
        }

        isLoadingFolders = true
        libraryError = ""

        LiraGroupMusicApi.getFolders(groupId) { result ->
            result.fold(
                onSuccess = { loadedFolders ->
                    folders = loadedFolders
                    isLoadingFolders = false

                    val currentFolder = loadedFolders.firstOrNull {
                        it.id == selectedFolderId
                    }

                    val nextFolder = currentFolder
                        ?: loadedFolders.firstOrNull()

                    if (nextFolder == null) {
                        selectedFolderId = null
                        folderTracks = emptyList()
                    } else {
                        loadFolderTracks(nextFolder)
                    }
                },
                onFailure = { error ->
                    isLoadingFolders = false
                    libraryError = error.message
                        ?: "No se pudieron cargar las bibliotecas."
                }
            )
        }
    }

    fun openPlaylistWeb() {
        try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://lira-assistent-production-c3bb890d.up.railway.app/playlist.html"
                )
            )

            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            libraryError = "No hay un navegador disponible para abrir Playlist Web."
        } catch (error: Exception) {
            libraryError = error.message
                ?: "No se pudo abrir Playlist Web."
        }
    }

    LaunchedEffect(groupId) {
        if (groupId.isNotBlank()) {
            loadFolders()
        }
    }

    LaunchedEffect(currentPositionMs, isSeeking) {
        if (!isSeeking) {
            sliderPosition = currentPositionMs
                .toFloat()
                .coerceAtLeast(0f)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xFF101215))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "PLAYLIST",
                    color = Color(0xFFF1F2F4),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Biblioteca musical compartida",
                    color = Color(0xFFA8AFB9),
                    fontSize = 12.sp
                )
            }

            Button(
                onClick = {
                    onRefresh()
                    loadFolders()
                },
                enabled = !isLoading && !isLoadingFolders
            ) {
                Text("Actualizar")
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(17.dp))
                .background(Color(0xFF1B1E23))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "TUS OPCIONES",
                color = Color(0xFFF1F2F4),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Button(
                    onClick = {
                        selectedFolderId = null
                        folderTracks = emptyList()
                        loadFolders()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !isLoadingFolders
                ) {
                    Text(
                        text = "Bibliotecas musicales",
                        fontSize = 11.sp
                    )
                }

                Button(
                    onClick = ::openPlaylistWeb,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Añadir música",
                        fontSize = 11.sp
                    )
                }
            }

            Text(
                text = "Crea y administra tus carpetas desde Playlist Web. Aquí puedes explorar y reproducir la música compartida.",
                color = Color(0xFFA8AFB9),
                fontSize = 11.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(17.dp))
                .background(Color(0xFF1B1E23))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "CARPETAS COMPARTIDAS",
                    color = Color(0xFFF1F2F4),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "${folders.size} bibliotecas",
                    color = Color(0xFFA8AFB9),
                    fontSize = 10.sp
                )
            }

            if (isLoadingFolders && folders.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color(0xFFB7C5D8),
                        strokeWidth = 2.dp
                    )

                    Spacer(modifier = Modifier.size(9.dp))

                    Text(
                        text = "Cargando bibliotecas...",
                        color = Color(0xFFA8AFB9),
                        fontSize = 12.sp
                    )
                }
            } else if (folders.isEmpty()) {
                Text(
                    text = "Todavía no hay carpetas compartidas. Puedes añadir música desde Playlist Web.",
                    color = Color(0xFFA8AFB9),
                    fontSize = 12.sp
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items(
                        items = folders,
                        key = { folder -> folder.id }
                    ) { folder ->
                        val selected = folder.id == selectedFolderId

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) {
                                        Color(0xFF303640)
                                    } else {
                                        Color(0xFF101215)
                                    }
                                )
                                .clickable {
                                    loadFolderTracks(folder)
                                }
                                .padding(
                                    horizontal = 11.dp,
                                    vertical = 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(39.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(Color(0xFF303640)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "♫",
                                    color = Color(0xFFB7C5D8),
                                    fontSize = 21.sp
                                )
                            }

                            Spacer(modifier = Modifier.size(10.dp))

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = folder.name,
                                    color = Color(0xFFF1F2F4),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Text(
                                    text = "${folder.trackCount} canciones",
                                    color = Color(0xFFA8AFB9),
                                    fontSize = 10.sp
                                )
                            }

                            Text(
                                text = if (selected) "Abierta" else "Abrir",
                                color = Color(0xFFB7C5D8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
        
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF1B1E23))
                .padding(15.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                text = "REPRODUCIENDO EN EL GRUPO",
                color = Color(0xFFF1F2F4),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF303640)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "♫",
                    color = Color(0xFFB7C5D8),
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = currentTrack?.title
                    ?: "Ninguna canción seleccionada",
                color = Color(0xFFF1F2F4),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = currentTrack?.artist
                    ?.ifBlank { "Artista desconocido" }
                    ?: "Selecciona una canción de las carpetas compartidas",
                color = Color(0xFFA8AFB9),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Slider(
                value = if (durationMs > 0L) {
                    sliderPosition.coerceIn(
                        0f,
                        durationMs.toFloat()
                    )
                } else {
                    0f
                },
                onValueChange = { value ->
                    isSeeking = true
                    sliderPosition = value
                },
                onValueChangeFinished = {
                    if (isController && durationMs > 0L) {
                        onSeek(
                            sliderPosition
                                .toLong()
                                .coerceIn(0L, durationMs)
                        )
                    }

                    isSeeking = false
                },
                valueRange = 0f..durationMs
                    .coerceAtLeast(1L)
                    .toFloat(),
                enabled = isController && durationMs > 0L
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatGroupMusicTime(
                        sliderPosition.toLong()
                    ),
                    color = Color(0xFFA8AFB9),
                    fontSize = 11.sp
                )

                Text(
                    text = formatGroupMusicTime(durationMs),
                    color = Color(0xFFA8AFB9),
                    fontSize = 11.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onTogglePlayback,
                    enabled = isController && currentTrack != null
                ) {
                    Text(
                        if (playback.isPlaying) {
                            "Ⅱ Pausar"
                        } else {
                            "▶ Reproducir"
                        }
                    )
                }

                Spacer(modifier = Modifier.size(10.dp))

                Button(
                    onClick = onNext,
                    enabled = isController && playback.queue.isNotEmpty()
                ) {
                    Text("» Siguiente")
                }
            }

            if (!isController) {
                Text(
                    text = "Solo los miembros autorizados pueden controlar la reproducción.",
                    color = Color(0xFFA8AFB9),
                    fontSize = 11.sp
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(17.dp))
                .background(Color(0xFF1B1E23))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = selectedFolder?.name
                        ?: "CANCIONES DE LA BIBLIOTECA",
                    color = Color(0xFFF1F2F4),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "${folderTracks.size} canciones",
                    color = Color(0xFFA8AFB9),
                    fontSize = 10.sp
                )
            }

            if (selectedFolder == null) {
                Text(
                    text = "Selecciona una carpeta para explorar sus canciones.",
                    color = Color(0xFFA8AFB9),
                    fontSize = 12.sp
                )
            } else if (isLoadingFolderTracks) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color(0xFFB7C5D8),
                        strokeWidth = 2.dp
                    )

                    Spacer(modifier = Modifier.size(9.dp))

                    Text(
                        text = "Cargando canciones...",
                        color = Color(0xFFA8AFB9),
                        fontSize = 12.sp
                    )
                }
            } else if (folderTracks.isEmpty()) {
                Text(
                    text = "Esta carpeta todavía no contiene canciones.",
                    color = Color(0xFFA8AFB9),
                    fontSize = 12.sp
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = folderTracks,
                        key = { track -> track.id }
                    ) { track ->
                        val isCurrent =
                            track.id == playback.currentTrackId

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isCurrent) {
                                        Color(0xFF303640)
                                    } else {
                                        Color(0xFF101215)
                                    }
                                )
                                .padding(
                                    horizontal = 10.dp,
                                    vertical = 9.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(37.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF303640)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isCurrent && playback.isPlaying) {
                                        "♫"
                                    } else {
                                        "♪"
                                    },
                                    color = Color(0xFFB7C5D8),
                                    fontSize = 19.sp
                                )
                            }

                            Spacer(modifier = Modifier.size(9.dp))

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = track.title,
                                    color = Color(0xFFF1F2F4),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Text(
                                    text = track.artist.ifBlank {
                                        "Artista desconocido"
                                    },
                                    color = Color(0xFFA8AFB9),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (isController) {
                                Button(
                                    onClick = {
                                        if (isCurrent) {
                                            onTogglePlayback()
                                        } else {
                                            onPlayTrack(track.id)
                                        }
                                    }
                                ) {
                                    Text(
                                        if (isCurrent && playback.isPlaying) {
                                            "Pausar"
                                        } else {
                                            "Reproducir"
                                        },
                                        fontSize = 10.sp
                                    )
                                }

                                Spacer(modifier = Modifier.size(4.dp))

                                Button(
                                    onClick = {
                                        onEnqueue(track.id)
                                    }
                                ) {
                                    Text(
                                        "+ Cola",
                                        fontSize = 10.sp
                                    )
                                }
                            } else if (isCurrent) {
                                Text(
                                    text = "Sonando",
                                    color = Color(0xFFB7C5D8),
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(17.dp))
                .background(Color(0xFF1B1E23))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "COLA DE REPRODUCCIÓN",
                color = Color(0xFFF1F2F4),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            if (playback.queue.isEmpty()) {
                Text(
                    text = "No hay canciones pendientes.",
                    color = Color(0xFFA8AFB9),
                    fontSize = 12.sp
                )
            } else {
                playback.queue.take(12).forEachIndexed { index, id ->
                    val queuedTrack = (
                        folderTracks + tracks
                    ).firstOrNull {
                        it.id == id
                    }

                    Text(
                        text = "${index + 1}. ${
                            queuedTrack?.title ?: "Canción en otra carpeta"
                        }",
                        color = Color(0xFFA8AFB9),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (playback.queue.size > 12) {
                    Text(
                        text = "+ ${playback.queue.size - 12} canciones más",
                        color = Color(0xFFA8AFB9),
                        fontSize = 11.sp
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(17.dp))
                .background(Color(0xFF1B1E23))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "PREFERENCIAS DE ESCUCHA",
                color = Color(0xFFF1F2F4),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "Esta preferencia solo afecta a tu dispositivo. No detiene la música del grupo.",
                color = Color(0xFFA8AFB9),
                fontSize = 11.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GroupMusicPreferenceButton(
                    label = "En grupo",
                    selected = preference == "IN_GROUP",
                    modifier = Modifier.weight(1f)
                ) {
                    onPreferenceChange("IN_GROUP")
                }

                GroupMusicPreferenceButton(
                    label = "General",
                    selected = preference == "GENERAL",
                    modifier = Modifier.weight(1f)
                ) {
                    onPreferenceChange("GENERAL")
                }

                GroupMusicPreferenceButton(
                    label = "Silencio",
                    selected = preference == "MUTED",
                    modifier = Modifier.weight(1f)
                ) {
                    onPreferenceChange("MUTED")
                }
            }
        }

        if (isLoading || isLoadingFolders || isLoadingFolderTracks) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Color(0xFFB7C5D8),
                    strokeWidth = 2.dp
                )

                Spacer(modifier = Modifier.size(9.dp))

                Text(
                    text = "Sincronizando Playlist...",
                    color = Color(0xFFA8AFB9),
                    fontSize = 12.sp
                )
            }
        }

        val visibleError = libraryError.ifBlank {
            errorMessage.orEmpty()
        }

        if (visibleError.isNotBlank()) {
            Text(
                text = visibleError,
                color = Color(0xFFFF8585),
                fontSize = 12.sp
            )
        }

        Text(
            text = "La biblioteca es compartida. Las carpetas y canciones se administran desde Playlist Web; la reproducción del grupo conserva su propia cola y preferencias.",
            color = Color(0xFFA8AFB9),
            fontSize = 11.sp
        )
    }
}

@Composable
private fun GroupMusicPreferenceButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = if (selected) "✓ $label" else label,
            fontSize = 10.sp,
            maxLines = 1
        )
    }
}

private fun formatGroupMusicTime(
    milliseconds: Long
): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L

    return "%d:%02d".format(minutes, seconds)
}
