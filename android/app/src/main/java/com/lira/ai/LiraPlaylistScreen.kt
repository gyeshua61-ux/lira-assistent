package com.lira.ai

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import com.google.firebase.auth.FirebaseAuth

private val PlaylistBackground = Color(0xFF090A0D)
private val PlaylistSurface = Color(0xFF15171C)
private val PlaylistElevated = Color(0xFF20232A)
private val PlaylistWhite = Color(0xFFF4F5F7)
private val PlaylistGray = Color(0xFF9DA3AE)
private val PlaylistAccent = Color(0xFF477BDF)
private val PlaylistDanger = Color(0xFFFF6577)

@Composable
fun LiraPlaylistScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val currentUid = FirebaseAuth.getInstance()
        .currentUser?.uid.orEmpty()

    val folders = remember {
        mutableStateListOf<LiraPlaylistFolder>()
    }

    val tracks = remember {
        mutableStateListOf<LiraPlaylistTrack>()
    }

    var selectedFolder by remember {
        mutableStateOf<LiraPlaylistFolder?>(null)
    }

    var currentTrack by remember {
        mutableStateOf<LiraPlaylistTrack?>(null)
    }

    var mediaPlayer by remember {
        mutableStateOf<MediaPlayer?>(null)
    }

    var searchText by remember {
        mutableStateOf("")
    }

    var publicMusicQuery by remember {
        mutableStateOf("")
    }

    var newFolderName by remember {
        mutableStateOf("")
    }

    var showCreateFolder by remember {
        mutableStateOf(false)
    }

    var folderToDelete by remember {
        mutableStateOf<LiraPlaylistFolder?>(null)
    }

    var trackToDelete by remember {
        mutableStateOf<LiraPlaylistTrack?>(null)
    }

    var loadingFolders by remember {
        mutableStateOf(true)
    }

    var loadingTracks by remember {
        mutableStateOf(false)
    }

    var creatingFolder by remember {
        mutableStateOf(false)
    }

    var uploadingTrack by remember {
        mutableStateOf(false)
    }

    var deletingItem by remember {
        mutableStateOf(false)
    }

    var isPreparing by remember {
        mutableStateOf(false)
    }

    var isPlaying by remember {
        mutableStateOf(false)
    }

    var isPrepared by remember {
        mutableStateOf(false)
    }

    var screenError by remember {
        mutableStateOf("")
    }

    var incomingAudioUris by remember {
        mutableStateOf<List<Uri>>(emptyList())
    }

    var showIncomingImportDialog by remember {
        mutableStateOf(false)
    }

    var sharedLink by remember {
        mutableStateOf<String?>(null)
    }

    var showSharedLinkDialog by remember {
        mutableStateOf(false)
    }

    val pendingPlaylistRequest = LiraPlaylistIntentBridge.pendingRequest

    var playerError by remember {
        mutableStateOf("")
    }

    fun refreshFolders() {
        loadingFolders = true
        screenError = ""

        LiraPlaylistApi.getFolders(limit = 200) { result ->
            result.onSuccess { data ->
                folders.clear()
                folders.addAll(data)
                loadingFolders = false
            }.onFailure { error ->
                screenError = error.message
                    ?: "No se pudieron cargar las carpetas."
                loadingFolders = false
            }
        }
    }

    fun searchPublicMusic(provider: LiraPublicMusicCatalog.Provider) {
        val query = publicMusicQuery.trim()
        if (query.isBlank()) {
            screenError = "Escribe una canción o artista para buscar."
            return
        }
        screenError = ""
        LiraPublicMusicCatalog.search(context, provider, query)
    }

    fun refreshTracks(folderId: String) {
        loadingTracks = true
        screenError = ""

        LiraPlaylistApi.getTracks(
            folderId = folderId,
            limit = 500
        ) { result ->
            result.onSuccess { data ->
                tracks.clear()
                tracks.addAll(data)
                loadingTracks = false
            }.onFailure { error ->
                screenError = error.message
                    ?: "No se pudieron cargar las canciones."
                loadingTracks = false
            }
        }
    }

    fun stopPlayback() {
        mediaPlayer?.run {
            try {
                stop()
            } catch (_: Exception) {
            }

            release()
        }

        mediaPlayer = null
        currentTrack = null
        isPlaying = false
        isPreparing = false
        isPrepared = false
    }

    fun startPlayback(track: LiraPlaylistTrack) {
        playerError = ""
        isPreparing = true
        isPlaying = false
        isPrepared = false

        mediaPlayer?.release()
        mediaPlayer = null

        try {
            val newPlayer = MediaPlayer()
            mediaPlayer = newPlayer
            currentTrack = track

            newPlayer.setOnPreparedListener { preparedPlayer ->
                if (mediaPlayer === preparedPlayer) {
                    isPreparing = false
                    isPrepared = true
                    preparedPlayer.start()
                    isPlaying = true
                }
            }

            newPlayer.setOnCompletionListener {
                isPlaying = false
            }

            newPlayer.setOnErrorListener { _, _, _ ->
                isPreparing = false
                isPlaying = false
                isPrepared = false
                playerError = "No se pudo reproducir este audio."
                true
            }

            newPlayer.setDataSource(track.secureUrl)
            newPlayer.prepareAsync()

        } catch (error: Exception) {
            mediaPlayer?.release()
            mediaPlayer = null
            currentTrack = null
            isPreparing = false
            isPrepared = false
            playerError = error.message
                ?: "No se pudo iniciar la reproducción."
        }
    }

    fun togglePlayback() {
        val player = mediaPlayer ?: return

        try {
            if (isPlaying && player.isPlaying) {
                player.pause()
                isPlaying = false
            } else if (isPrepared) {
                player.start()
                isPlaying = true
            }
        } catch (error: Exception) {
            playerError = error.message
                ?: "No se pudo cambiar la reproducción."
        }
    }

    fun playAdjacent(offset: Int) {
        val activeTrack = currentTrack ?: return

        val currentIndex = tracks.indexOfFirst {
            it.id == activeTrack.id
        }

        if (currentIndex < 0) return

        val nextIndex = currentIndex + offset

        if (nextIndex !in tracks.indices) return

        startPlayback(tracks[nextIndex])
    }

    fun createFolder() {
        val cleanName = newFolderName.trim()

        if (cleanName.isBlank() || creatingFolder) return

        creatingFolder = true
        screenError = ""

        LiraPlaylistApi.createFolder(cleanName) { result ->
            result.onSuccess { folder ->
                folders.removeAll {
                    it.id == folder.id
                }

                folders.add(0, folder)
                newFolderName = ""
                showCreateFolder = false
                creatingFolder = false

                if (incomingAudioUris.isNotEmpty()) {
                    showIncomingImportDialog = true
                }
            }.onFailure { error ->
                screenError = error.message
                    ?: "No se pudo crear la carpeta."
                creatingFolder = false
            }
        }
    }

    fun deleteSelectedFolder() {
        val folder = folderToDelete ?: return

        if (deletingItem) return

        deletingItem = true
        screenError = ""

        LiraPlaylistApi.deleteFolder(folder.id) { result ->
            result.onSuccess {
                folders.removeAll {
                    it.id == folder.id
                }

                if (selectedFolder?.id == folder.id) {
                    selectedFolder = null
                    tracks.clear()
                }

                if (currentTrack?.folderId == folder.id) {
                    stopPlayback()
                }

                folderToDelete = null
                deletingItem = false
            }.onFailure { error ->
                screenError = error.message
                    ?: "No se pudo eliminar la carpeta."
                folderToDelete = null
                deletingItem = false
            }
        }
    }

    fun deleteSelectedTrack() {
        val folder = selectedFolder ?: return
        val track = trackToDelete ?: return

        if (deletingItem) return

        deletingItem = true
        screenError = ""

        LiraPlaylistApi.deleteTrack(
            folderId = folder.id,
            trackId = track.id
        ) { result ->
            result.onSuccess {
                tracks.removeAll {
                    it.id == track.id
                }

                if (currentTrack?.id == track.id) {
                    stopPlayback()
                }
                                trackToDelete = null
                deletingItem = false
                refreshFolders()
            }.onFailure { error ->
                screenError = error.message
                    ?: "No se pudo eliminar la canción."
                trackToDelete = null
                deletingItem = false
            }
        }
    }

    fun uploadSelectedAudio(uri: Uri, onFinished: () -> Unit = {}) {
        val folder = selectedFolder ?: return

        val contentType = context.contentResolver
            .getType(uri)
            .orEmpty()
            .substringBefore(";")
            .trim()
            .lowercase()

        val fileSize = playlistFileSize(context, uri)
        val fileName = playlistFileName(context, uri)

        val title = fileName.substringBeforeLast(
            ".",
            fileName
        ).ifBlank {
            "Canción"
        }

        if (!contentType.startsWith("audio/")) {
            screenError = "El archivo seleccionado no es un audio válido."
            onFinished()
            return
        }

        if (fileSize <= 0L || fileSize > 100L * 1024L * 1024L) {
            screenError = "El audio debe ocupar entre 1 byte y 100 MB."
            onFinished()
            return
        }

        uploadingTrack = true
        screenError = ""

        LiraPlaylistApi.uploadTrack(
            folderId = folder.id,
            title = title,
            contentType = contentType,
            contentLength = fileSize,
            openInputStream = {
                context.contentResolver.openInputStream(uri)
            }
        ) { result ->
            result.onSuccess {
                uploadingTrack = false
                refreshTracks(folder.id)
                refreshFolders()
                onFinished()
            }.onFailure { error ->
                screenError = error.message
                    ?: "No se pudo subir el audio."
                uploadingTrack = false
                onFinished()
            }
        }
    }

    fun uploadNextIncomingAudio() {
        val nextUri = incomingAudioUris.firstOrNull() ?: run {
            showIncomingImportDialog = false
            return
        }

        uploadSelectedAudio(nextUri) {
            incomingAudioUris = incomingAudioUris.drop(1)
            if (incomingAudioUris.isNotEmpty()) {
                uploadNextIncomingAudio()
            } else {
                showIncomingImportDialog = false
                screenError = "Importación de audios completada."
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            uploadSelectedAudio(uri)
        }
    }

    LaunchedEffect(Unit) {
        refreshFolders()
    }

    LaunchedEffect(pendingPlaylistRequest?.requestId) {
        val request = pendingPlaylistRequest ?: return@LaunchedEffect
        LiraPlaylistIntentBridge.consume()

        if (request.audioUris.isNotEmpty()) {
            incomingAudioUris = request.audioUris
            showIncomingImportDialog = true
        }

        val text = request.sharedText?.trim().orEmpty()
        if (text.startsWith("https://", ignoreCase = true)) {
            sharedLink = text
            showSharedLinkDialog = true
        }

        val provider = request.oauthProvider
        val result = request.oauthResult
        if (provider != null && result != null) {
            if (result == "success") {
                LiraPlaylistApi.getMusicConnections { connectionResult ->
                    connectionResult.onSuccess { connections ->
                        val connected = connections.any {
                            it.provider == provider && it.connected
                        }
                        screenError = if (connected) {
                            "Cuenta de $provider vinculada correctamente."
                        } else {
                            "No se pudo confirmar la conexión de $provider."
                        }
                    }.onFailure { error ->
                        screenError = error.message
                            ?: "No se pudo verificar la conexión musical."
                    }
                }
            } else {
                screenError = if (result == "denied") {
                    "Se canceló la autorización de $provider."
                } else {
                    "No se pudo completar la conexión de $provider."
                }
            }
        }
    }

    LaunchedEffect(selectedFolder?.id) {
        val folderId = selectedFolder?.id

        if (folderId == null) {
            tracks.clear()
            loadingTracks = false
        } else {
            refreshTracks(folderId)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = PlaylistBackground
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PlaylistBackground)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "‹",
                    color = PlaylistWhite,
                    fontSize = 34.sp,
                    modifier = Modifier.clickable {
                        if (selectedFolder != null) {
                            selectedFolder = null
                            screenError = ""
                        } else {
                            onBack()
                        }
                    }
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 16.dp)
                ) {
                    Text(
                        text = "LIRA MUSIC",
                        color = PlaylistWhite,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Biblioteca musical compartida",
                        color = PlaylistGray,
                        fontSize = 12.sp
                    )
                }

                Text(
                    text = "♫",
                    color = PlaylistWhite,
                    fontSize = 27.sp
                )
            }

            if (selectedFolder == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = PlaylistSurface
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Tu música. Tu biblioteca.",
                                color = PlaylistWhite,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = "Explora carpetas públicas y crea tus propias colecciones.",
                                color = PlaylistGray,
                                fontSize = 13.sp
                            )

                            Text(
                                text = "${folders.size} carpetas compartidas",
                                color = PlaylistAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            newFolderName = ""
                            showCreateFolder = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !creatingFolder
                    ) {
                        Text(
                            text = if (creatingFolder) {
                                "Creando carpeta..."
                            } else {
                                "+ Crear mi carpeta"
                            }
                        )
                    }

                    OutlinedTextField(
                        value = searchText,
                        onValueChange = {
                            searchText = it
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        singleLine = true,
                        label = {
                            Text("Buscar carpetas")
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Explorar música",
                        color = PlaylistWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Busca canciones y artistas en servicios musicales públicos.",
                        color = PlaylistGray,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    OutlinedTextField(
                        value = publicMusicQuery,
                        onValueChange = { publicMusicQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        singleLine = true,
                        label = { Text("Canción o artista") }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                searchPublicMusic(LiraPublicMusicCatalog.Provider.SPOTIFY)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Spotify")
                        }

                        OutlinedButton(
                            onClick = {
                                searchPublicMusic(LiraPublicMusicCatalog.Provider.SOUNDCLOUD)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("SoundCloud")
                        }
                    }

                    Text(
                        text = "Lark Player: comparte un archivo de audio desde Lark Player hacia LIRA para importarlo en una de tus carpetas.",
                        color = PlaylistGray,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                    )

                }

                if (loadingFolders) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = PlaylistAccent
                        )
                    }
                } else {
                    val visibleFolders = folders.filter {
                        it.name.contains(
                            searchText.trim(),
                            ignoreCase = true
                        )
                    }

                    if (visibleFolders.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (searchText.isBlank()) {
                                    "Todavía no hay carpetas compartidas."
                                } else {
                                    "No se encontraron carpetas."
                                },
                                color = PlaylistGray,
                                fontSize = 14.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = visibleFolders,
                                key = { it.id }
                            ) { folder ->
                                PlaylistFolderCard(
                                    folder = folder,
                                    isOwner = folder.ownerUid == currentUid,
                                    onClick = {
                                        selectedFolder = folder
                                        screenError = ""
                                    },
                                    onDelete = {
                                        folderToDelete = folder
                                    }
                                )
                            }
                        }
                    }
                }
            } else {
                val folder = selectedFolder!!

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = folder.name,
                        color = PlaylistWhite,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = "Creada por ${
                            folder.ownerName.ifBlank {
                                folder.ownerLiraId.ifBlank {
                                    "Usuario LIRA"
                                }
                            }
                        }",
                        color = PlaylistGray,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (folder.ownerUid == currentUid) {
                            Button(
                                onClick = {
                                    audioPicker.launch(
                                        arrayOf("audio/*")
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !uploadingTrack
                            ) {
                                Text(
                                    text = if (uploadingTrack) {
                                        "Subiendo..."
                                    } else {
                                        "+ Agregar audio"
                                    }
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                refreshTracks(folder.id)
                            },
                            enabled = !loadingTracks
                        ) {
                            Text("Actualizar")
                        }
                    }

                    Text(
                        text = "${tracks.size} de 500 canciones",
                        color = PlaylistGray,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(
                            start = 2.dp,
                            bottom = 8.dp
                        )
                    )
                }

                if (loadingTracks || uploadingTrack) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = PlaylistAccent
                        )
                    }
                }

                if (!loadingTracks && tracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (folder.ownerUid == currentUid) {
                                "Esta carpeta está vacía. Agrega tu primera canción."
                            } else {
                                "Esta carpeta todavía no tiene canciones."
                            },
                            color = PlaylistGray,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = tracks,
                            key = { it.id }
                        ) { track ->
                            PlaylistTrackRow(
                                track = track,
                                isCurrent = currentTrack?.id == track.id,
                                isOwner = track.ownerUid == currentUid,
                                onPlay = {
                                    startPlayback(track)
                                },
                                onDelete = {
                                    trackToDelete = track
                                }
                            )
                        }
                    }
                }
            }
                                                onDelete = {
                                        folderToDelete = folder
                                    }
                                )
                            }
                        }
                    }
                }
            } else {
                val folder = selectedFolder!!

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = folder.name,
                        color = PlaylistWhite,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = "Creada por ${
                            folder.ownerName.ifBlank {
                                folder.ownerLiraId.ifBlank {
                                    "Usuario LIRA"
                                }
                            }
                        }",
                        color = PlaylistGray,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (folder.ownerUid == currentUid) {
                            Button(
                                onClick = {
                                    audioPicker.launch(
                                        arrayOf("audio/*")
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !uploadingTrack
                            ) {
                                Text(
                                    text = if (uploadingTrack) {
                                        "Subiendo..."
                                    } else {
                                        "+ Agregar audio"
                                    }
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                refreshTracks(folder.id)
                            },
                            enabled = !loadingTracks
                        ) {
                            Text("Actualizar")
                        }
                    }

                    Text(
                        text = "${tracks.size} de 500 canciones",
                        color = PlaylistGray,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(
                            start = 2.dp,
                            bottom = 8.dp
                        )
                    )
                }

                if (loadingTracks || uploadingTrack) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = PlaylistAccent
                        )
                    }
                }

                if (!loadingTracks && tracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (folder.ownerUid == currentUid) {
                                "Esta carpeta está vacía. Agrega tu primera canción."
                            } else {
                                "Esta carpeta todavía no tiene canciones."
                            },
                            color = PlaylistGray,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = tracks,
                            key = { it.id }
                        ) { track ->
                            PlaylistTrackRow(
                                track = track,
                                isCurrent = currentTrack?.id == track.id,
                                isOwner = track.ownerUid == currentUid,
                                onPlay = {
                                    startPlayback(track)
                                },
                                onDelete = {
                                    trackToDelete = track
                                }
                            )
                        }
                    }
                }
            }

            if (screenError.isNotBlank()) {
                Text(
                    text = screenError,
                    color = PlaylistDanger,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 16.dp,
                        vertical = 6.dp
                    )
                )
            }

            if (playerError.isNotBlank()) {
                Text(
                    text = playerError,
                    color = PlaylistDanger,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 16.dp,
                        vertical = 4.dp
                    )
                )
            }

            currentTrack?.let { track ->
                PlaylistPlayerBar(
                    track = track,
                    isPlaying = isPlaying,
                    isPreparing = isPreparing,
                    onPrevious = {
                        playAdjacent(-1)
                    },
                    onToggle = {
                        togglePlayback()
                    },
                    onNext = {
                        playAdjacent(1)
                    },
                    onStop = {
                        stopPlayback()
                    }
                )
            }
        }
    }

    if (showIncomingImportDialog) {
        AlertDialog(
            onDismissRequest = {
                showIncomingImportDialog = false
            },
            title = {
                Text("Importar música compartida")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Se recibieron ${incomingAudioUris.size} archivo(s) de audio. Selecciona una carpeta tuya o crea una nueva."
                    )
                    folders.filter { it.ownerUid == currentUid }.forEach { folder ->
                        TextButton(
                            onClick = {
                                selectedFolder = folder
                                showIncomingImportDialog = false
                                uploadNextIncomingAudio()
                            }
                        ) {
                            Text(folder.name)
                        }
                    }
                    if (folders.none { it.ownerUid == currentUid }) {
                        Text(
                            "Todavía no tienes carpetas propias. Crea una para importar estos audios.",
                            color = PlaylistGray
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        newFolderName = ""
                        showCreateFolder = true
                        showIncomingImportDialog = false
                    }
                ) {
                    Text("Crear carpeta")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    incomingAudioUris = emptyList()
                    showIncomingImportDialog = false
                }) {
                    Text("Cancelar importación")
                }
            },
            containerColor = PlaylistSurface,
            titleContentColor = PlaylistWhite,
            textContentColor = PlaylistGray
        )
    }

    if (showSharedLinkDialog) {
        AlertDialog(
            onDismissRequest = { showSharedLinkDialog = false },
            title = { Text("Enlace compartido") },
            text = { Text("¿Quieres abrir este enlace?\n${sharedLink.orEmpty()}") },
            confirmButton = {
                TextButton(onClick = {
                    val link = sharedLink
                    showSharedLinkDialog = false
                    if (!link.isNullOrBlank()) {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(link))
                            )
                        }.onFailure {
                            screenError = "No hay una aplicación disponible para abrir el enlace."
                        }
                    }
                }) { Text("Abrir") }
            },
            dismissButton = {
                TextButton(onClick = { showSharedLinkDialog = false }) {
                    Text("Cancelar")
                }
            },
            containerColor = PlaylistSurface,
            titleContentColor = PlaylistWhite,
            textContentColor = PlaylistGray
        )
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = {
                if (!creatingFolder) {
                    showCreateFolder = false
                }
            },
            title = {
                Text("Nueva carpeta musical")
            },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = {
                        if (it.length <= 60) {
                            newFolderName = it
                        }
                    },
                    singleLine = true,
                    label = {
                        Text("Nombre de la carpeta")
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        createFolder()
                    },
                    enabled = !creatingFolder &&
                        newFolderName.isNotBlank()
                ) {
                    Text("Crear")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCreateFolder = false
                    },
                    enabled = !creatingFolder
                ) {
                    Text("Cancelar")
                }
            },
            containerColor = PlaylistSurface,
            titleContentColor = PlaylistWhite,
            textContentColor = PlaylistGray
        )
    }

    folderToDelete?.let { folder ->
        AlertDialog(
            onDismissRequest = {
                if (!deletingItem) {
                    folderToDelete = null
                }
            },
            title = {
                Text("Eliminar carpeta")
            },
            text = {
                Text(
                    "Se eliminarán la carpeta \"${folder.name}\" y sus canciones. Esta acción no se puede deshacer."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteSelectedFolder()
                    },
                    enabled = !deletingItem
                ) {
                    Text(
                        "Eliminar",
                        color = PlaylistDanger
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        folderToDelete = null
                    },
                    enabled = !deletingItem
                ) {
                    Text("Cancelar")
                }
            },
            containerColor = PlaylistSurface,
            titleContentColor = PlaylistWhite,
            textContentColor = PlaylistGray
        )
    }

    trackToDelete?.let { track ->
        AlertDialog(
            onDismissRequest = {
                if (!deletingItem) {
                    trackToDelete = null
                }
            },
            title = {
                Text("Eliminar canción")
            },
            text = {
                Text(
                    "¿Quieres eliminar \"${track.title}\" de tu carpeta?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteSelectedTrack()
                    },
                    enabled = !deletingItem
                ) {
                    Text(
                        "Eliminar",
                        color = PlaylistDanger
                    )
                }
            },
                        dismissButton = {
                TextButton(
                    onClick = {
                        trackToDelete = null
                    },
                    enabled = !deletingItem
                ) {
                    Text("Cancelar")
                }
            },
            containerColor = PlaylistSurface,
            titleContentColor = PlaylistWhite,
            textContentColor = PlaylistGray
        )
    }
}

@Composable
private fun PlaylistFolderCard(
    folder: LiraPlaylistFolder,
    isOwner: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(17.dp))
            .clickable(onClick = onClick),
        color = PlaylistSurface,
        shape = RoundedCornerShape(17.dp)
    ) {
        Row(
            modifier = Modifier.padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(PlaylistElevated),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "♫",
                    color = PlaylistWhite,
                    fontSize = 25.sp
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = folder.name,
                    color = PlaylistWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "${folder.trackCount} canciones · ${
                        if (isOwner) "Tu carpeta" else "Compartida"
                    }",
                    color = PlaylistGray,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (isOwner) {
                Text(
                    text = "⋮",
                    color = PlaylistGray,
                    fontSize = 24.sp,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable(onClick = onDelete)
                )
            } else {
                Text(
                    text = "›",
                    color = PlaylistGray,
                    fontSize = 25.sp
                )
            }
        }
    }
}

@Composable
private fun PlaylistTrackRow(
    track: LiraPlaylistTrack,
    isCurrent: Boolean,
    isOwner: Boolean,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        color = if (isCurrent) {
            PlaylistElevated
        } else {
            PlaylistSurface
        },
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = 11.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isCurrent) "♫" else "▶",
                color = PlaylistAccent,
                fontSize = 19.sp,
                modifier = Modifier
                    .clickable(onClick = onPlay)
                    .padding(end = 12.dp)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onPlay)
            ) {
                Text(
                    text = track.title,
                    color = PlaylistWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = listOf(
                        track.artist,
                        track.album
                    ).filter {
                        it.isNotBlank()
                    }.joinToString(" · ")
                        .ifBlank {
                            "Audio compartido"
                        },
                    color = PlaylistGray,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isOwner) {
                Text(
                    text = "×",
                    color = PlaylistDanger,
                    fontSize = 21.sp,
                    modifier = Modifier
                        .padding(start = 12.dp)
                        .clickable(onClick = onDelete)
                )
            }
        }
    }
}

@Composable
private fun PlaylistPlayerBar(
    track: LiraPlaylistTrack,
    isPlaying: Boolean,
    isPreparing: Boolean,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        color = PlaylistElevated,
        shape = RoundedCornerShape(17.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp)
        ) {
            Text(
                text = "REPRODUCIENDO AHORA",
                color = PlaylistAccent,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = track.title,
                        color = PlaylistWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = track.artist.ifBlank {
                            "Artista desconocido"
                        },
                        color = PlaylistGray,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                TextButton(onClick = onPrevious) {
                    Text("|◀")
                }

                TextButton(
                    onClick = onToggle,
                    enabled = !isPreparing
                ) {
                    Text(
                        when {
                            isPreparing -> "..."
                            isPlaying -> "Ⅱ"
                            else -> "▶"
                        },
                        color = PlaylistWhite
                    )
                }

                TextButton(onClick = onNext) {
                    Text("▶|")
                }

                TextButton(onClick = onStop) {
                    Text(
                        "×",
                        color = PlaylistDanger
                    )
                }
            }
        }
    }
}

private fun playlistFileName(
    context: Context,
    uri: Uri
): String {
    val cursor = context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )

    cursor?.use {
        if (it.moveToFirst()) {
            val index = it.getColumnIndex(
                OpenableColumns.DISPLAY_NAME
            )

            if (index >= 0) {
                val name = it.getString(index)

                if (!name.isNullOrBlank()) {
                    return name
                }
            }
        }
    }

    return uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.ifBlank {
            "audio"
        }
        ?: "audio"
}

private fun playlistFileSize(
    context: Context,
    uri: Uri
): Long {
    val cursor = context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.SIZE),
        null,
        null,
        null
    )

    cursor?.use {
        if (it.moveToFirst()) {
            val index = it.getColumnIndex(
                OpenableColumns.SIZE
            )

            if (index >= 0 && !it.isNull(index)) {
                val size = it.getLong(index)

                if (size > 0L) {
                    return size
                }
            }
        }
    }

    return try {
        context.contentResolver
            .openAssetFileDescriptor(uri, "r")
            ?.use {
                it.length
            }
            ?: -1L
    } catch (_: Exception) {
        -1L
    }
}
