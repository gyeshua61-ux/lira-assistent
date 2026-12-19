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
import androidx.compose.runtime.LaunchedEffect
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

private const val POST_EDITOR_MAX_IMAGE_BYTES =
    15L * 1024L * 1024L

private const val POST_EDITOR_MAX_VIDEO_BYTES =
    50L * 1024L * 1024L

private const val POST_EDITOR_MAX_CAPTION_LENGTH = 2200

private val postEditorExecutor =
    Executors.newSingleThreadExecutor()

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
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }

        if (options.outWidth <= 0 || options.outHeight <= 0) {
            return null
        }

        var sampleSize = 1

        while (
            options.outWidth / sampleSize > 1600 ||
            options.outHeight / sampleSize > 1600
        ) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it,
                null,
                decodeOptions
            )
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

    val megabytes = kilobytes / 1024.0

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

    var selectionVersion by remember {
        mutableIntStateOf(0)
    }

    var previewPlayer by remember {
        mutableStateOf<ExoPlayer?>(null)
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
            selectionVersion += 1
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
                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                )
            )
        }
    }

    LaunchedEffect(selectionVersion, selectedUri) {
        val uri = selectedUri ?: run {
            isInspecting = false
            mediaInfo = null
            return@LaunchedEffect
        }

        isInspecting = true
        mediaError = ""

        try {
            val metadata = postEditorReadMetadata(
                context = context,
                uri = uri
            )

            val displayName = metadata.first
            val declaredSize = metadata.second

            val contentType = postEditorResolveContentType(
                rawType = context.contentResolver.getType(uri),
                displayName = displayName
            )

            val isImage = contentType in postEditorImageTypes
            val isVideo = contentType in postEditorVideoTypes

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

            val previewBitmap = if (isImage) {
                postEditorCreateImagePreview(
                    context = context,
                    uri = uri
                )
            } else {
                null
            }

            if (selectedUri == uri) {
                mediaInfo = PostEditorMediaInfo(
                    displayName = displayName,
                    contentType = contentType,
                    sizeBytes = declaredSize,
                    previewBitmap = previewBitmap
                )
            }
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

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer?.release()
            previewPlayer = null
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
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                modifier = Modifier.size(76.dp),
                                shape = CircleShape,
                                color = PostEditorSurfaceLight
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "+",
                                        color = PostEditorWhite,
                                        fontSize = 42.sp,
                                        fontWeight = FontWeight.Light
                                    )
                                }
                            }

                            Spacer(
                                modifier = Modifier.height(18.dp)
                            )

                            Text(
                                text = "Seleccionar contenido",
                                color = PostEditorWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(
                                modifier = Modifier.height(7.dp)
                            )

                            Text(
                                text = "Fotos o videos desde tu galería",
                                color = PostEditorGray,
                                fontSize = 12.sp
                            )

                            Spacer(
                                modifier = Modifier.height(14.dp)
                            )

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
                            .aspectRatio(0.88f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(PostEditorSurface)
                    ) {
                        val currentInfo = mediaInfo

                        when {
                            isInspecting -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.align(
                                        Alignment.Center
                                    ),
                                    color = PostEditorBlue
                                )
                            }

                            currentInfo?.previewBitmap != null -> {
                                Image(
                                    bitmap = currentInfo.previewBitmap
                                        .asImageBitmap(),
                                    contentDescription = "Vista previa",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Fit
                                )
                            }

                            currentInfo?.contentType
                                ?.startsWith("video/") == true -> {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { viewContext ->
                                        PlayerView(viewContext).apply {
                                            player = previewPlayer
                                            useController = true
                                            resizeMode =
                                                AspectRatioFrameLayout
                                                    .RESIZE_MODE_FIT
                                            setShowBuffering(
                                                PlayerView
                                                    .SHOW_BUFFERING_WHEN_PLAYING
                                            )
                                        }
                                    },
                                    update = { playerView ->
                                        playerView.player = previewPlayer
                                    }
                                )
                            }

                            else -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.align(
                                        Alignment.Center
                                    ),
                                    color = PostEditorBlue
                                )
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
                            color = Color(0xCC101216)
                        ) {
                            Text(
                                text = "Cambiar",
                                modifier = Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 9.dp
                                ),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        if (
                            currentInfo?.contentType
                                ?.startsWith("video/") == true
                        ) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(12.dp),
                                color = Color(0xCC101216),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "VIDEO",
                                    modifier = Modifier.padding(
                                        horizontal = 10.dp,
                                        vertical = 6.dp
                                    ),
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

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
                                    text = postEditorFormatSize(
                                        info.sizeBytes
                                    ),
                                    color = PostEditorMuted,
                                    fontSize = 10.sp
                                )
                            }

                            TextButton(
                                enabled = !isPublishing,
                                onClick = {
                                    selectedUri = null
                                    mediaInfo = null
                                    mediaError = ""
                                }
                            ) {
                                Text(
                                    text = "Quitar",
                                    color = PostEditorError
                                )
                            }
                        }
                    }
                }

                if (isInspecting) {
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = PostEditorBlue,
                            strokeWidth = 2.dp
                        )

                        Spacer(modifier = Modifier.width(10.dp))

                        Text(
                            text = "Revisando el archivo...",
                            color = PostEditorGray,
                            fontSize = 12.sp
                        )
                    }
                }

                if (mediaError.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFF321D22),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = mediaError,
                            modifier = Modifier.padding(13.dp),
                            color = PostEditorError,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(26.dp))

                Text(
                    text = "DESCRIPCIÓN",
                    color = PostEditorGray,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = caption,
                    onValueChange = {
                        if (
                            it.length <= POST_EDITOR_MAX_CAPTION_LENGTH
                        ) {
                            caption = it
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isPublishing,
                    placeholder = {
                        Text(
                            text = "Escribe algo sobre esta publicación...",
                            color = PostEditorMuted,
                            fontSize = 13.sp
                        )
                    },
                    minLines = 4,
                    maxLines = 7,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = PostEditorWhite,
                        unfocusedTextColor = PostEditorWhite,
                        disabledTextColor = PostEditorGray,
                        focusedBorderColor = PostEditorBlue,
                        unfocusedBorderColor = PostEditorSurfaceLight,
                        focusedContainerColor = PostEditorSurface,
                        unfocusedContainerColor = PostEditorSurface,
                        cursorColor = PostEditorBlue
                    )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 7.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = "${caption.length}/$POST_EDITOR_MAX_CAPTION_LENGTH",
                        color = if (
                            caption.length >= POST_EDITOR_MAX_CAPTION_LENGTH
                        ) {
                            PostEditorError
                        } else {
                            PostEditorMuted
                        },
                        fontSize = 10.sp
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = PostEditorSurface,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = "Antes de publicar",
                            color = PostEditorWhite,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(
                            modifier = Modifier.height(7.dp)
                        )

                        Text(
                            text = "Comprueba que el contenido y la descripción sean correctos. Tu publicación podrá aparecer en el feed de LIRA.",
                            color = PostEditorGray,
                            fontSize = 11.sp,
                            lineHeight = 17.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = PostEditorBackground,
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(
                            horizontal = 20.dp,
                            vertical = 14.dp
                        )
                ) {
                    Button(
                        onClick = publishPost,
                        enabled = canPublish,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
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

                            Spacer(
                                modifier = Modifier.width(10.dp)
                            )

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
                Text(
                    text = "¿Descartar publicación?",
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "Se perderá el contenido que seleccionaste y el texto que escribiste."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        selectedUri = null
                        mediaInfo = null
                        caption = ""
                        mediaError = ""
                        onBack()
                    }
                ) {
                    Text(
                        text = "Descartar",
                        color = PostEditorError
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
                        color = PostEditorWhite
                    )
                }
            }
        )
    }
}
