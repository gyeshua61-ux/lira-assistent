package com.lira.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale

private val StoryCreateBackground = Color(0xFF0D0F12)
private val StoryCreateSurface = Color(0xFF191C21)
private val StoryCreateWhite = Color(0xFFF1F2F4)
private val StoryCreateGray = Color(0xFFA6ABB4)
private val StoryCreateBlue = Color(0xFF4169E1)
private val StoryCreateError = Color(0xFFFF7777)

private const val STORY_CREATE_MAX_BYTES = 50L * 1024L * 1024L
private const val STORY_CREATE_MAX_CAPTION = 500

private val storyCreateImageTypes = setOf(
    "image/jpeg",
    "image/png",
    "image/webp"
)

private val storyCreateVideoTypes = setOf(
    "video/mp4",
    "video/quicktime",
    "video/webm"
)

private data class StoryCreateMediaInfo(
    val displayName: String,
    val contentType: String,
    val sizeBytes: Long,
    val previewBitmap: Bitmap?
)

private fun storyCreateResolveType(
    rawType: String?,
    displayName: String
): String {
    val cleanType = rawType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)

    if (cleanType == "image/jpg") {
        return "image/jpeg"
    }

    if (
        !cleanType.isNullOrBlank() &&
        cleanType != "application/octet-stream"
    ) {
        return cleanType
    }

    return when (
        displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    ) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> cleanType.orEmpty()
    }
}

private fun storyCreateReadMetadata(
    context: Context,
    uri: Uri
): Pair<String, Long> {
    var name = "Archivo multimedia"
    var size = 0L

    context.contentResolver.query(
        uri,
        arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE
        ),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(
                OpenableColumns.DISPLAY_NAME
            )
            val sizeIndex = cursor.getColumnIndex(
                OpenableColumns.SIZE
            )

            if (nameIndex >= 0) {
                name = cursor.getString(nameIndex)
                    ?.takeIf { it.isNotBlank() }
                    ?: name
            }

            if (sizeIndex >= 0) {
                size = cursor.getLong(sizeIndex)
            }
        }
    }

    return name to size
}

private fun storyCreateReadBytes(
    context: Context,
    uri: Uri
): ByteArray {
    val output = ByteArrayOutputStream()
    var total = 0L

    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(64 * 1024)

        while (true) {
            val count = input.read(buffer)

            if (count < 0) break

            total += count

            if (total > STORY_CREATE_MAX_BYTES) {
                throw IOException("El archivo supera el límite de 50 MB.")
            }

            output.write(buffer, 0, count)
        }
    } ?: throw IOException("No se pudo abrir el archivo seleccionado.")

    if (total == 0L) {
        throw IOException("El archivo seleccionado está vacío.")
    }

    return output.toByteArray()
}

private fun storyCreateImagePreview(
    context: Context,
    uri: Uri
): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }

        var sample = 1

        while (
            bounds.outWidth / sample > 1600 ||
            bounds.outHeight / sample > 1600
        ) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    } catch (_: Exception) {
        null
    }
}

private fun storyCreateFormatSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"

    val kb = bytes / 1024.0

    if (kb < 1024.0) {
        return String.format(Locale.getDefault(), "%.1f KB", kb)
    }

    return String.format(
        Locale.getDefault(),
        "%.1f MB",
        kb / 1024.0
    )
}

@Composable
fun LiraStoryCreateScreen(
    onBack: () -> Unit,
    onStoryPublished: (LiraStory) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var mediaInfo by remember {
        mutableStateOf<StoryCreateMediaInfo?>(null)
    }
    var caption by remember { mutableStateOf("") }
    var mediaError by remember { mutableStateOf("") }
    var publishError by remember { mutableStateOf("") }
    var inspecting by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }

    val hasContent = selectedUri != null || caption.isNotBlank()

    fun requestBack() {
        if (publishing) return

        if (hasContent) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = true) {
        requestBack()
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            mediaInfo = null
            mediaError = ""
            publishError = ""
            inspecting = true
        }
    }

    fun openPicker() {
        if (!publishing) {
            picker.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                )
            )
        }
    }

    val previewPlayer = remember(
        selectedUri,
        mediaInfo?.contentType
    ) {
        val uri = selectedUri
        val type = mediaInfo?.contentType

        if (
            uri != null &&
            type != null &&
            type in storyCreateVideoTypes
        ) {
            ExoPlayer.Builder(context)
                .build()
                .apply {
                    setMediaItem(MediaItem.fromUri(uri))
                    repeatMode = Player.REPEAT_MODE_ONE
                    playWhenReady = false
                    prepare()
                }
        } else {
            null
        }
    }

    DisposableEffect(previewPlayer) {
        onDispose {
            previewPlayer?.release()
        }
    }

    LaunchedEffect(selectedUri) {
        val uri = selectedUri

        if (uri == null) {
            mediaInfo = null
            inspecting = false
            return@LaunchedEffect
        }

        inspecting = true
        mediaError = ""
        publishError = ""

        try {
            val inspected = withContext(Dispatchers.IO) {
                val metadata = storyCreateReadMetadata(context, uri)
                val displayName = metadata.first
                val contentType = storyCreateResolveType(
                    context.contentResolver.getType(uri),
                    displayName
                )

                val isImage = contentType in storyCreateImageTypes
                val isVideo = contentType in storyCreateVideoTypes

                if (!isImage && !isVideo) {
                    throw IOException(
                        "Formato no permitido. Usa JPG, PNG, WEBP, MP4, MOV o WEBM."
                    )
                }

                if (
                    metadata.second > STORY_CREATE_MAX_BYTES
                ) {
                    throw IOException("El archivo supera el límite de 50 MB.")
                }

                val bitmap = if (isImage) {
                    storyCreateImagePreview(context, uri)
                } else {
                    null
                }

                StoryCreateMediaInfo(
                    displayName = displayName,
                    contentType = contentType,
                    sizeBytes = metadata.second,
                    previewBitmap = bitmap
                )
            }

            mediaInfo = inspected
        } catch (error: Exception) {
            mediaInfo = null
            mediaError = error.message
                ?: "No se pudo leer el archivo seleccionado."
        } finally {
            inspecting = false
        }
    }
        val canPublish = selectedUri != null &&
        mediaInfo != null &&
        !inspecting &&
        !publishing &&
        caption.length <= STORY_CREATE_MAX_CAPTION

    fun publishStory() {
        val uri = selectedUri ?: return
        val info = mediaInfo ?: return

        if (!canPublish) return

        publishing = true
        publishError = ""

        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    storyCreateReadBytes(context, uri)
                }

                LiraStoriesApi.createStory(
                    fileBytes = bytes,
                    contentType = info.contentType,
                    caption = caption.trim()
                ) { result ->
                    publishing = false

                    result
                        .onSuccess { story ->
                            onStoryPublished(story)
                        }
                        .onFailure { error ->
                            publishError = error.message
                                ?: "No se pudo publicar la historia."
                        }
                }
            } catch (error: Exception) {
                publishing = false
                publishError = error.message
                    ?: "No se pudo preparar el archivo."
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = StoryCreateBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = { requestBack() },
                    enabled = !publishing
                ) {
                    Text(
                        text = "Cancelar",
                        color = StoryCreateGray,
                        fontSize = 15.sp
                    )
                }

                Text(
                    text = "Nueva historia",
                    color = StoryCreateWhite,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )

                TextButton(
                    onClick = { publishStory() },
                    enabled = canPublish
                ) {
                    Text(
                        text = "Publicar",
                        color = if (canPublish) {
                            StoryCreateBlue
                        } else {
                            StoryCreateGray
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(9f / 14f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(StoryCreateSurface),
                contentAlignment = Alignment.Center
            ) {
                val info = mediaInfo

                when {
                    inspecting -> {
                        CircularProgressIndicator(
                            color = StoryCreateBlue
                        )
                    }

                    info?.previewBitmap != null -> {
                        Image(
                            bitmap = info.previewBitmap.asImageBitmap(),
                            contentDescription = "Vista previa de la historia",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }

                    info != null &&
                        info.contentType in storyCreateVideoTypes -> {
                        AndroidView(
                            factory = { viewContext ->
                                PlayerView(viewContext).apply {
                                    player = previewPlayer
                                    useController = true
                                    setShowBuffering(
                                        PlayerView.SHOW_BUFFERING_WHEN_PLAYING
                                    )
                                }
                            },
                            update = { view ->
                                view.player = previewPlayer
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    else -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "＋",
                                color = StoryCreateGray,
                                fontSize = 42.sp
                            )

                            Text(
                                text = "Selecciona una foto o un video",
                                color = StoryCreateWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )

                            Text(
                                text = "JPG, PNG, WEBP, MP4, MOV o WEBM",
                                color = StoryCreateGray,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { openPicker() },
                enabled = !publishing && !inspecting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = StoryCreateSurface,
                    contentColor = StoryCreateWhite
                )
            ) {
                Text(
                    text = if (selectedUri == null) {
                        "Elegir desde la galería"
                    } else {
                        "Cambiar archivo"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }

            mediaInfo?.let { info ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(StoryCreateSurface)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = info.displayName,
                        color = StoryCreateWhite,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = "${info.contentType} · ${
                            storyCreateFormatSize(info.sizeBytes)
                        }",
                        color = StoryCreateGray,
                        fontSize = 12.sp
                    )
                }
            }

            OutlinedTextField(
                value = caption,
                onValueChange = {
                    caption = it.take(STORY_CREATE_MAX_CAPTION)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !publishing,
                label = {
                    Text("Añade un texto")
                },
                placeholder = {
                    Text("Escribe algo sobre tu historia...")
                },
                supportingText = {
                    Text(
                        text = "${caption.length}/$STORY_CREATE_MAX_CAPTION",
                        color = StoryCreateGray
                    )
                },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(15.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = StoryCreateWhite,
                    unfocusedTextColor = StoryCreateWhite,
                    focusedBorderColor = StoryCreateBlue,
                    unfocusedBorderColor = StoryCreateGray,
                    focusedLabelColor = StoryCreateBlue,
                    unfocusedLabelColor = StoryCreateGray,
                    cursorColor = StoryCreateBlue
                )
            )

            if (mediaError.isNotBlank()) {
                Text(
                    text = mediaError,
                    color = StoryCreateError,
                    fontSize = 13.sp
                )
            }

            if (publishError.isNotBlank()) {
                Text(
                    text = publishError,
                    color = StoryCreateError,
                    fontSize = 13.sp
                )
            }

            if (publishing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = StoryCreateBlue,
                        strokeWidth = 2.dp
                    )

                    Spacer(modifier = Modifier.size(12.dp))

                    Text(
                        text = "Publicando historia...",
                        color = StoryCreateGray,
                        fontSize = 14.sp
                    )
                }
            } else {
                Text(
                    text = "Las historias publicadas estarán disponibles durante 24 horas.",
                    color = StoryCreateGray,
                    fontSize = 12.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = {
                showDiscardDialog = false
            },
            title = {
                Text("¿Descartar historia?")
            },
            text = {
                Text("Perderás el archivo seleccionado y el texto escrito.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    }
                ) {
                    Text(
                        text = "Descartar",
                        color = StoryCreateError
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                    }
                ) {
                    Text("Continuar editando")
                }
            },
            containerColor = StoryCreateSurface,
            titleContentColor = StoryCreateWhite,
            textContentColor = StoryCreateGray
        )
    }
}
