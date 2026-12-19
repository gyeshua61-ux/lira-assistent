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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale

private val PostEditorBackground = Color(0xFF0D0F12)
private val PostEditorSurface = Color(0xFF191C21)
private val PostEditorSurfaceLight = Color(0xFF242831)
private val PostEditorWhite = Color(0xFFF1F2F4)
private val PostEditorGray = Color(0xFFA6ABB4)
private val PostEditorMuted = Color(0xFF747B86)
private val PostEditorBlue = Color(0xFF4169E1)
private val PostEditorError = Color(0xFFFF7777)

private const val POST_EDITOR_MAX_IMAGE_BYTES =
    15L * 1024L * 1024L

private const val POST_EDITOR_MAX_VIDEO_BYTES =
    50L * 1024L * 1024L

private const val POST_EDITOR_MAX_CAPTION_LENGTH = 2200

private val postEditorImageTypes = setOf(
    "image/jpeg",
    "image/png",
    "image/webp"
)

private val postEditorVideoTypes = setOf(
    "video/mp4",
    "video/quicktime",
    "video/webm"
)

private data class PostEditorMediaInfo(
    val displayName: String,
    val contentType: String,
    val sizeBytes: Long,
    val previewBitmap: Bitmap?
)

private fun postEditorResolveContentType(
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

    val extension = displayName
        .substringAfterLast('.', "")
        .lowercase(Locale.ROOT)

    return when (extension) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> cleanType.orEmpty()
    }
}

private fun postEditorReadMetadata(
    context: Context,
    uri: Uri
): Pair<String, Long> {
    var displayName = "Archivo multimedia"
    var sizeBytes = 0L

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
                displayName = cursor.getString(nameIndex)
                    ?.takeIf { it.isNotBlank() }
                    ?: displayName
            }

            if (sizeIndex >= 0) {
                sizeBytes = cursor.getLong(sizeIndex)
            }
        }
    }

    return displayName to sizeBytes
}

private fun postEditorReadBytes(
    context: Context,
    uri: Uri,
    maximumBytes: Long
): ByteArray {
    val output = ByteArrayOutputStream()
    var totalBytes = 0L

    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(64 * 1024)

        while (true) {
            val count = input.read(buffer)

            if (count < 0) {
                break
            }

            totalBytes += count

            if (totalBytes > maximumBytes) {
                throw IOException(
                    "El archivo supera el tamaño permitido."
                )
            }

            output.write(buffer, 0, count)
        }
    } ?: throw IOException(
        "No se pudo abrir el archivo seleccionado."
    )

    if (totalBytes == 0L) {
        throw IOException(
            "El archivo seleccionado está vacío."
        )
    }

    return output.toByteArray()
}

private fun postEditorCreateImagePreview(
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

        var sampleSize = 1

        while (
            bounds.outWidth / sampleSize > 1600 ||
            bounds.outHeight / sampleSize > 1600
        ) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    } catch (_: Exception) {
        null
    }
}

private fun postEditorFormatSize(bytes: Long): String {
    if (bytes < 1024L) {
        return "$bytes B"
    }

    val kilobytes = bytes / 1024.0

    if (kilobytes < 1024.0) {
        return String.format(
            Locale.getDefault(),
            "%.1f KB",
            kilobytes
        )
    }

    return String.format(
        Locale.getDefault(),
        "%.1f MB",
        kilobytes / 1024.0
    )
}

@Composable
fun LiraPostMediaEditor(
    onBack: () -> Unit,
    onPostPublished: (LiraPost) -> Unit,
    videoOnly: Boolean = false
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var selectedUri by remember {
        mutableStateOf<Uri?>(null)
    }

    var mediaInfo by remember {
        mutableStateOf<PostEditorMediaInfo?>(null)
    }

    var caption by remember {
        mutableStateOf("")
    }

    var mediaError by remember {
        mutableStateOf("")
    }

    var publishError by remember {
        mutableStateOf("")
    }

    var isInspecting by remember {
        mutableStateOf(false)
    }

    var isPublishing by remember {
        mutableStateOf(false)
    }

    var showDiscardDialog by remember {
                mutableStateOf(false)
    }

    val hasUnsavedContent =
        selectedUri != null || caption.isNotBlank()

    val canPublish =
        selectedUri != null &&
        mediaInfo != null &&
        !isInspecting &&
        !isPublishing &&
        caption.length <= POST_EDITOR_MAX_CAPTION_LENGTH

    fun requestBack() {
        if (isPublishing) {
            return
        }

        if (hasUnsavedContent) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = true) {
        requestBack()
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            mediaInfo = null
            mediaError = ""
            publishError = ""
            isInspecting = true
        }
    }

    fun launchMediaPicker() {
        if (!isPublishing) {
            mediaPicker.launch(
                PickVisualMediaRequest(
                    if (videoOnly) {
                        ActivityResultContracts.PickVisualMedia.VideoOnly
                    } else {
                        ActivityResultContracts.PickVisualMedia.ImageAndVideo
                    }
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
            type?.let { it in postEditorVideoTypes } == true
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
            isInspecting = false
            return@LaunchedEffect
        }

        isInspecting = true
        mediaError = ""
        publishError = ""

        try {
            val inspected = withContext(Dispatchers.IO) {
                val metadata = postEditorReadMetadata(
                    context,
                    uri
                )

                val displayName = metadata.first
                val declaredSize = metadata.second

                val contentType = postEditorResolveContentType(
                    context.contentResolver.getType(uri),
                    displayName
                )

                val isImage =
                    contentType in postEditorImageTypes

                val isVideo =
                    contentType in postEditorVideoTypes

                if (!isImage && !isVideo) {
                    throw IOException(
                        "Formato no permitido. Usa JPG, PNG, WEBP, MP4, MOV o WEBM."
                    )
                }

                val maximumBytes = if (isVideo) {
                    POST_EDITOR_MAX_VIDEO_BYTES
                } else {
                    POST_EDITOR_MAX_IMAGE_BYTES
                }

                if (declaredSize > maximumBytes) {
                    throw IOException(
                        if (isVideo) {
                            "El video no puede superar los 50 MB."
                        } else {
                            "La imagen no puede superar los 15 MB."
                        }
                    )
                }

                val preview = if (isImage) {
                    postEditorCreateImagePreview(
                        context,
                        uri
                    )
                } else {
                    null
                }

                PostEditorMediaInfo(
                    displayName = displayName,
                    contentType = contentType,
                    sizeBytes = declaredSize,
                    previewBitmap = preview
                )
            }

            if (selectedUri == uri) {
                mediaInfo = inspected
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (selectedUri == uri) {
                selectedUri = null
                mediaInfo = null
                mediaError = error.localizedMessage
                    ?: "No se pudo revisar el archivo."
            }
        } finally {
            isInspecting = false
        }
    }

    val publishPost: () -> Unit = {
        val uri = selectedUri
        val info = mediaInfo

        if (
            uri != null &&
            info != null &&
            canPublish
        ) {
            isPublishing = true
            publishError = ""

            coroutineScope.launch {
                try {
                    val maximumBytes =
                        if (info.contentType in postEditorVideoTypes) {
                            POST_EDITOR_MAX_VIDEO_BYTES
                        } else {
                            POST_EDITOR_MAX_IMAGE_BYTES
                        }

                    val fileBytes = withContext(Dispatchers.IO) {
                        postEditorReadBytes(
                            context = context,
                            uri = uri,
                            maximumBytes = maximumBytes
                        )
                    }

                    LiraPostsApi.createPost(
                        fileBytes = fileBytes,
                        contentType = info.contentType,
                        caption = caption
                    ) { result ->
                        isPublishing = false

                        result.fold(
                            onSuccess = { post ->
                                onPostPublished(post)
                            },
                            onFailure = { error ->
                                publishError =
                                    error.localizedMessage
                                        ?: "No se pudo publicar el contenido."
                            }
                        )
                    }
                } catch (error: CancellationException) {
                    isPublishing = false
                    throw error
                } catch (error: Exception) {
                    isPublishing = false
                    publishError = error.localizedMessage
                        ?: "No se pudo preparar el archivo."
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = PostEditorBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { requestBack() },
                    contentPadding = PaddingValues(
                        horizontal = 8.dp,
                        vertical = 8.dp
                    ),
                    enabled = !isPublishing
                ) {
                    Text(
                        text = "Cancelar",
                        color = PostEditorGray,
                        fontSize = 15.sp
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = if (videoOnly) "Nuevo video" else "Nueva publicación",
                    color = PostEditorWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = publishPost,
                    enabled = canPublish,
                    contentPadding = PaddingValues(
                        horizontal = 8.dp,
                        vertical = 8.dp
                    )
                ) {
                    Text(
                        text = if (isPublishing) {
                            "Publicando..."
                        } else {
                            "Publicar"
                        },
                        color = if (canPublish) {
                            Color(0xFF8EAFFF)
                        } else {
                            PostEditorMuted
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = if (videoOnly) "Comparte un video con tu comunidad" else "Comparte algo con tu comunidad",
                color = PostEditorGray,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(330.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(PostEditorSurface)
                    .border(
                        width = 1.dp,
                        color = PostEditorSurfaceLight,
                        shape = RoundedCornerShape(22.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isInspecting -> {
                        CircularProgressIndicator(
                            color = Color(0xFF8EAFFF),
                            strokeWidth = 3.dp
                        )
                    }
                                        selectedUri == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "＋",
                                color = Color(0xFF8EAFFF),
                                fontSize = 54.sp,
                                fontWeight = FontWeight.Light
                            )

                            Spacer(
                                modifier = Modifier.height(10.dp)
                            )

                            Text(
                                text = if (videoOnly) "Selecciona un video" else "Selecciona una foto o video",
                                color = PostEditorWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )

                            Text(
                                text = if (videoOnly) "Elige un video de tu galería" else "Elige contenido de tu galería",
                                color = PostEditorGray,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }

                    mediaInfo?.contentType
                        ?.let { it in postEditorVideoTypes } == true -> {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { viewContext ->
                                PlayerView(viewContext).apply {
                                    player = previewPlayer
                                    useController = true
                                }
                            },
                            update = { playerView ->
                                playerView.player = previewPlayer
                            }
                        )
                    }

                    mediaInfo?.previewBitmap != null -> {
                        Image(
                            bitmap = mediaInfo!!.previewBitmap!!.asImageBitmap(),
                            contentDescription =
                                "Vista previa de la publicación",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }

                    else -> {
                        Text(
                            text = "No se pudo generar la vista previa",
                            color = PostEditorGray,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            if (mediaInfo != null) {
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = mediaInfo!!.displayName,
                            color = PostEditorWhite,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Text(
                            text = "${mediaInfo!!.contentType} · ${
                                postEditorFormatSize(mediaInfo!!.sizeBytes)
                            }",
                            color = PostEditorGray,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    TextButton(
                        onClick = { launchMediaPicker() },
                        enabled = !isPublishing
                    ) {
                        Text(
                            text = "Cambiar",
                            color = Color(0xFF8EAFFF)
                        )
                    }

                    TextButton(
                        onClick = {
                            selectedUri = null
                            mediaInfo = null
                            mediaError = ""
                            publishError = ""
                        },
                        enabled = !isPublishing
                    ) {
                        Text(
                            text = "Quitar",
                            color = Color(0xFFFF8585)
                        )
                    }
                }
            }

            if (mediaError.isNotBlank()) {
                Text(
                    text = mediaError,
                    color = PostEditorError,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            Text(
                text = "Descripción",
                color = PostEditorWhite,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = caption,
                onValueChange = { newValue ->
                    if (
                        newValue.length <=
                                                    POST_EDITOR_MAX_CAPTION_LENGTH
                    ) {
                        caption = newValue
                        publishError = ""
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 130.dp),
                enabled = !isPublishing,
                placeholder = {
                    Text(
                        text = if (videoOnly) "Escribe algo sobre este video..." else "Escribe algo sobre esta publicación...",
                        color = PostEditorMuted
                    )
                },
                textStyle = TextStyle(
                    color = PostEditorWhite,
                    fontSize = 15.sp
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFF667FAF),
                    unfocusedBorderColor = Color(0xFF383838),
                    cursorColor = Color(0xFF8EAFFF),
                    focusedTextColor = PostEditorWhite,
                    unfocusedTextColor = PostEditorWhite,
                    disabledTextColor = PostEditorGray
                ),
                shape = RoundedCornerShape(16.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    text = "${caption.length}/$POST_EDITOR_MAX_CAPTION_LENGTH",
                    color = PostEditorGray,
                    fontSize = 12.sp
                )
            }

            if (publishError.isNotBlank()) {
                Text(
                    text = publishError,
                    color = PostEditorError,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = { launchMediaPicker() },
                enabled = !isPublishing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF242A35),
                    contentColor = PostEditorWhite,
                    disabledContainerColor = Color(0xFF292929),
                    disabledContentColor = PostEditorMuted
                )
            ) {
                Text(
                    text = if (selectedUri == null) {
                        if (videoOnly) "Seleccionar video" else "Seleccionar contenido"
                    } else {
                        if (videoOnly) "Elegir otro video" else "Elegir otro contenido"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = publishPost,
                enabled = canPublish,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF496DAF),
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFF292929),
                    disabledContentColor = PostEditorMuted
                )
            ) {
                if (isPublishing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )

                    Spacer(
                        modifier = Modifier.width(10.dp)
                    )
                }

                Text(
                    text = if (isPublishing) {
                        "Publicando..."
                    } else if (videoOnly) {
                        "Compartir video"
                    } else {
                        "Compartir publicación"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = {
                showDiscardDialog = false
            },
            title = {
                Text(
                    text = if (videoOnly) "¿Descartar video?" else "¿Descartar publicación?",
                    color = PostEditorWhite,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = if (videoOnly) "Perderás el video y el texto que hayas preparado." else "Perderás el contenido y el texto que hayas preparado.",
                    color = PostEditorGray
                )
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
                        color = Color(0xFFFF8585)
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                    }
                ) {
                    Text(
                        text = "Continuar editando",
                        color = Color(0xFF8EAFFF)
                    )
                }
            },
            containerColor = PostEditorSurface,
            shape = RoundedCornerShape(20.dp)
        )
    }
}
