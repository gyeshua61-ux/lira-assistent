package com.lira.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

private val PostEditorBackground = Color(0xFF0D0F12)
private val PostEditorSurface = Color(0xFF191C21)
private val PostEditorSurfaceLight = Color(0xFF242831)
private val PostEditorWhite = Color(0xFFF1F2F4)
private val PostEditorGray = Color(0xFFA6ABB4)
private val PostEditorMuted = Color(0xFF747B86)
private val PostEditorBlue = Color(0xFF4169E1)
private val PostEditorError = Color(0xFFFF7777)

private const val POST_EDITOR_MAX_IMAGE_BYTES = 15L * 1024L * 1024L
private const val POST_EDITOR_MAX_VIDEO_BYTES = 50L * 1024L * 1024L
private const val POST_EDITOR_MAX_CAPTION_LENGTH = 2200

private val postEditorExecutor = Executors.newSingleThreadExecutor()
private val postEditorMainHandler = Handler(Looper.getMainLooper())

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

    if (cleanType == "image/jpg") return "image/jpeg"

    if (
        cleanType != null &&
        cleanType.isNotBlank() &&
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
        else -> cleanType ?: ""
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

            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                sizeBytes = cursor.getLong(sizeIndex).coerceAtLeast(0L)
            }
        }
    }

    if (displayName == "Archivo multimedia") {
        displayName = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: displayName
    }

    return displayName to sizeBytes
}

private fun postEditorDecodePreview(
    context: Context,
    uri: Uri
): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }

    val boundsStream = resolver.openInputStream(uri) ?: return null
    boundsStream.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }

    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return null
    }

    val maxDimension = 1800
    var sampleSize = 1

    while (
        bounds.outWidth / sampleSize > maxDimension ||
        bounds.outHeight / sampleSize > maxDimension
    ) {
        sampleSize *= 2
    }

    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }

    return resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    }
}

private fun postEditorInspectMedia(
    context: Context,
    uri: Uri
): PostEditorMediaInfo {
    val metadata = postEditorReadMetadata(context, uri)
    val displayName = metadata.first
    val sizeBytes = metadata.second

    val contentType = postEditorResolveContentType(
        rawType = context.contentResolver.getType(uri),
        displayName = displayName
    )

    val isImage = contentType in postEditorImageTypes
    val isVideo = contentType in postEditorVideoTypes

    if (!isImage && !isVideo) {
        throw IllegalArgumentException(
            "Formato no admitido. Utiliza JPG, PNG, WEBP, MP4, MOV o WEBM."
        )
    }

    val maximumSize = if (isVideo) {
        POST_EDITOR_MAX_VIDEO_BYTES
    } else {
        POST_EDITOR_MAX_IMAGE_BYTES
    }

    if (sizeBytes > maximumSize) {
        throw IllegalArgumentException(
            if (isVideo) {
                "El video supera el límite permitido de 50 MB."
            } else {
                "La imagen supera el límite permitido de 15 MB."
            }
        )
    }

    val previewBitmap = if (isImage) {
        postEditorDecodePreview(context, uri)
            ?: throw IllegalArgumentException(
                "No pudimos abrir la imagen. Prueba con otro archivo."
            )
    } else {
        null
    }

    return PostEditorMediaInfo(
        displayName = displayName,
        contentType = contentType,
        sizeBytes = sizeBytes,
        previewBitmap = previewBitmap
    )
}

private fun postEditorReadBytes(
    context: Context,
    uri: Uri,
    maximumBytes: Long
): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var totalBytes = 0L

    val input = context.contentResolver.openInputStream(uri)
        ?: throw IOException(
            "No pudimos acceder al archivo seleccionado."
        )

    input.use { stream ->
        while (true) {
            val readCount = stream.read(buffer)
            if (readCount < 0) break

            totalBytes += readCount
            if (totalBytes > maximumBytes) {
                throw IllegalArgumentException(
                    "El archivo supera el tamaño máximo permitido."
                )
            }

            output.write(buffer, 0, readCount)
        }
    }

    if (totalBytes <= 0L) {
        throw IllegalArgumentException(
            "El archivo seleccionado está vacío."
        )
    }

    return output.toByteArray()
}

private fun postEditorFormatSize(sizeBytes: Long): String {
    if (sizeBytes <= 0L) return "Tamaño por verificar"

    val megabytes = sizeBytes.toDouble() / (1024.0 * 1024.0)

    return String.format(
        Locale.getDefault(),
        "%.1f MB",
        megabytes
    )
}

@Composable
fun LiraPostMediaEditor(
    onBack: () -> Unit,
    onPostPublished: (LiraPost) -> Unit
) {
    val context = LocalContext.current

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var mediaInfo by remember {
        mutableStateOf<PostEditorMediaInfo?>(null)
    }
    var caption by remember { mutableStateOf("") }
    var isInspecting by remember { mutableStateOf(false) }
    var isPublishing by remember { mutableStateOf(false) }
    var mediaError by remember { mutableStateOf("") }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var selectionVersion by remember { mutableIntStateOf(0) }

    val inspectSelectedMedia: (Uri) -> Unit = { uri ->
        selectedUri = uri
        mediaInfo = null
        mediaError = ""
        isInspecting = true

        selectionVersion += 1
        val currentVersion = selectionVersion

        postEditorExecutor.execute {
            val result = runCatching {
                postEditorInspectMedia(context, uri)
            }

            postEditorMainHandler.post {
                if (selectionVersion == currentVersion) {
                    isInspecting = false

                    result.onSuccess { info ->
                        mediaInfo = info
                        mediaError = ""
                    }

                    result.onFailure { error ->
                        mediaInfo = null
                        mediaError = error.localizedMessage
                            ?: "No pudimos procesar este archivo."
                    }
                }
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) inspectSelectedMedia(uri)
    }

    val launchMediaPicker = {
        mediaPicker.launch(
            PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageAndVideo
            )
        )
    }

    val requestBack = {
        if (selectedUri != null || caption.isNotBlank()) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = true) {
        if (!isPublishing) requestBack()
    }

    val previewUri = selectedUri
    val previewPlayer = remember(
        previewUri,
        mediaInfo?.contentType
    ) {
        if (
            previewUri != null &&
            mediaInfo?.contentType?.startsWith("video/") == true
        ) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(previewUri))
                repeatMode = Player.REPEAT_MODE_OFF
                volume = 0f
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

    val canPublish =
        selectedUri != null &&
        mediaInfo != null &&
        mediaError.isBlank() &&
        !isInspecting &&
        !isPublishing &&
        caption.length <= POST_EDITOR_MAX_CAPTION_LENGTH
      val publishPost: () -> Unit = {
        val uri = selectedUri
        val info = mediaInfo
        val captionToPublish = caption

        if (uri != null && info != null && canPublish) {
            isPublishing = true
            mediaError = ""

            val maximumBytes = if (
                info.contentType.startsWith("video/")
            ) {
                POST_EDITOR_MAX_VIDEO_BYTES
            } else {
                POST_EDITOR_MAX_IMAGE_BYTES
            }

            postEditorExecutor.execute {
                try {
                    val bytes = postEditorReadBytes(
                        context = context,
                        uri = uri,
                        maximumBytes = maximumBytes
                    )

                    LiraPostsApi.createPost(
                        fileBytes = bytes,
                        contentType = info.contentType,
                        caption = captionToPublish
                    ) { result ->
                        postEditorMainHandler.post {
                            isPublishing = false

                            result.onSuccess { post ->
                                onPostPublished(post)
                            }

                            result.onFailure { error ->
                                mediaError = error.localizedMessage
                                    ?: "No se pudo publicar el contenido."
                            }
                        }
                    }
                } catch (error: Exception) {
                    postEditorMainHandler.post {
                        isPublishing = false
                        mediaError = error.localizedMessage
                            ?: "No se pudo preparar el archivo."
                    }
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
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = !isPublishing,
                            onClick = requestBack
                        ),
                    color = PostEditorSurface
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "‹",
                            color = PostEditorWhite,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Light
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 14.dp)
                ) {
                    Text(
                        text = "Nueva publicación",
                        color = PostEditorWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Comparte algo con la comunidad",
                        color = PostEditorGray,
                        fontSize = 11.sp
                    )
                }

                Text(
                    text = "LIRA",
                    color = PostEditorGray,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
            ) {
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "CONTENIDO",
                    color = PostEditorGray,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(12.dp))

                if (selectedUri == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.88f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(PostEditorSurface)
                            .border(
                                width = 1.dp,
                                color = PostEditorSurfaceLight,
                                shape = RoundedCornerShape(24.dp)
                            )
                            .clickable(
                                enabled = !isPublishing,
                                onClick = launchMediaPicker
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                modifier = Modifier.size(76.dp),
                                shape = CircleShape,
                                color = PostEditorSurfaceLight
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "+",
                                        color = PostEditorWhite,
                                        fontSize = 42.sp,
                                        fontWeight = FontWeight.Light
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(20.dp))

                            Text(
                                text = "Selecciona una foto o video",
                                color = PostEditorWhite,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = "Elige un archivo de tu galería",
                                color = PostEditorGray,
                                fontSize = 13.sp
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            Text(
                                text = "JPG · PNG · WEBP · MP4 · MOV · WEBM",
                                color = PostEditorMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.80f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black)
                    ) {
                        when {
                            isInspecting -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = PostEditorWhite
                                    )
                                }
                            }

                            mediaInfo?.previewBitmap != null -> {
                                Image(
                                    bitmap = mediaInfo!!
                                        .previewBitmap!!
                                        .asImageBitmap(),
                                    contentDescription =
                                        "Vista previa de la publicación",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }

                            previewPlayer != null -> {
                                AndroidView(
                                    factory = { viewContext ->
                                        PlayerView(viewContext).apply {
                                            player = previewPlayer
                                            useController = true
                                            resizeMode =
                                                AspectRatioFrameLayout
                                                    .RESIZE_MODE_FIT
                                        }
                                    },
                                    update = { view ->
                                        view.player = previewPlayer
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            else -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No se puede mostrar la vista previa",
                                        color = PostEditorGray,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .clip(CircleShape)
                                .clickable(
                                    enabled = !isPublishing,
                                    onClick = launchMediaPicker
                                ),
                            color = Color.Black.copy(alpha = 0.72f)
                        ) {
                            Text(
                                text = "Cambiar",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(
                                    horizontal = 15.dp,
                                    vertical = 9.dp
                                )
                            )
                        }

                        if (mediaInfo != null) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(12.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = Color.Black.copy(alpha = 0.72f)
                            ) {
                                Text(
                                    text = if (
                                        mediaInfo!!.contentType.startsWith("video/")
                                    ) "VIDEO" else "FOTO",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(
                                        horizontal = 11.dp,
                                        vertical = 7.dp
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    mediaInfo?.let { info ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = info.displayName,
                                    color = PostEditorWhite,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = postEditorFormatSize(info.sizeBytes),
                                    color = PostEditorMuted,
                                    fontSize = 11.sp
                                )
                            }

                            TextButton(
                                onClick = {
                                    selectionVersion += 1
                                    selectedUri = null
                                    mediaInfo = null
                                    mediaError = ""
                                },
                                enabled = !isPublishing
                            ) {
                                Text(
                                    text = "Quitar",
                                    color = PostEditorGray
                                )
                            }
                        }
                    }
                }

                if (isInspecting) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Revisando el archivo seleccionado...",
                        color = PostEditorGray,
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(28.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TEXTO DE LA PUBLICACIÓN",
                        color = PostEditorGray,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    Text(
                        text = "${caption.length}/$POST_EDITOR_MAX_CAPTION_LENGTH",
                        color = if (
                            caption.length >= POST_EDITOR_MAX_CAPTION_LENGTH
                        ) PostEditorBlue else PostEditorMuted,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = caption,
                    onValueChange = { value ->
                        if (
                            value.length <= POST_EDITOR_MAX_CAPTION_LENGTH
                        ) {
                            caption = value
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isPublishing,
                    placeholder = {
                        Text(
                            text = "Escribe algo sobre esta publicación...",
                            color = PostEditorMuted
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = PostEditorWhite,
                        unfocusedTextColor = PostEditorWhite,
                        focusedContainerColor = PostEditorSurface,
                        unfocusedContainerColor = PostEditorSurface,
                        disabledContainerColor = PostEditorSurface,
                        focusedBorderColor = PostEditorBlue,
                        unfocusedBorderColor = PostEditorSurfaceLight,
                        cursorColor = PostEditorBlue
                    )
                )

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = "Una publicación puede incluir una foto o un video.",
                    color = PostEditorMuted,
                    fontSize = 11.sp
                )

                Spacer(modifier = Modifier.height(24.dp))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .background(PostEditorBackground)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                if (mediaError.isNotBlank()) {
                    Text(
                        text = mediaError,
                        color = PostEditorError,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(
                            bottom = 10.dp,
                            start = 3.dp
                        )
                    )
                }

                Button(
                    onClick = publishPost,
                    enabled = canPublish,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PostEditorBlue,
                        contentColor = Color.White,
                        disabledContainerColor = PostEditorSurfaceLight,
                        disabledContentColor = PostEditorMuted
                    )
                ) {
                    if (isPublishing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(19.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Publicando...",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        Text(
                            text = "Publicar en LIRA",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = {
                showDiscardDialog = false
            },
            containerColor = PostEditorSurface,
            titleContentColor = PostEditorWhite,
            textContentColor = PostEditorGray,
            title = {
                Text("¿Descartar publicación?")
            },
            text = {
                Text(
                    "Se perderá
  
