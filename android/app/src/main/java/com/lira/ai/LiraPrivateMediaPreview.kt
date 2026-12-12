package com.lira.ai

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val MediaPreviewBackground = Color(0xFF17191D)
private val MediaPreviewText = Color(0xFFB8BDC5)
private val MediaPreviewWhite = Color(0xFFF0F1F3)
private val MediaPreviewError = Color(0xFFFF7777)

@Composable
fun LiraPrivateMediaPreview(
    conversationId: String,
    enabled: Boolean = true,
    onMessageSent: (LiraPrivateMessage) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var pendingBytes by remember(conversationId) {
        mutableStateOf<ByteArray?>(null)
    }

    var pendingType by remember(conversationId) {
        mutableStateOf<String?>(null)
    }

    var isUploading by remember(conversationId) {
        mutableStateOf(false)
    }

    var previewError by remember(conversationId) {
        mutableStateOf<String?>(null)
    }

    var previewBitmap by remember {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }

    var isPreparingPreview by remember {
        mutableStateOf(false)
    }

    var previewPlayer by remember {
        mutableStateOf<ExoPlayer?>(null)
    }

    var previewFile by remember {
        mutableStateOf<File?>(null)
    }

    val currentPreviewPlayer by rememberUpdatedState(previewPlayer)
    val currentPreviewFile by rememberUpdatedState(previewFile)

    val bytes = pendingBytes
    val type = pendingType
    val isImage = type?.startsWith("image/") == true
    val isVideo = type?.startsWith("video/") == true

    fun clearPreview() {
        try {
            previewPlayer?.release()
        } catch (_: Exception) {
        }

        previewPlayer = null

        try {
            previewFile?.delete()
        } catch (_: Exception) {
        }

        previewFile = null
        previewBitmap = null
        isPreparingPreview = false
    }

    LaunchedEffect(bytes, type) {
        clearPreview()
        previewError = null

        if (bytes == null || type == null) {
            return@LaunchedEffect
        }

        if (isImage) {
            isPreparingPreview = true

            val bitmap = withContext(Dispatchers.IO) {
                try {
                    val bounds = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }

                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        bounds
                    )

                    var sampleSize = 1

                    while (
                        bounds.outWidth / sampleSize > 1280 ||
                        bounds.outHeight / sampleSize > 1280
                    ) {
                        sampleSize *= 2
                    }

                    val options = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                    }

                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        options
                    )?.asImageBitmap()
                } catch (_: Exception) {
                    null
                }
            }

            previewBitmap = bitmap
            isPreparingPreview = false

            if (bitmap == null) {
                previewError = "No se pudo preparar la imagen."
            }
        } else if (isVideo) {
            isPreparingPreview = true

            try {
                val file = withContext(Dispatchers.IO) {
                    File.createTempFile(
                        "lira_media_preview_",
                        ".video",
                        context.cacheDir
                    ).apply {
                        writeBytes(bytes)
                    }
                }

                previewFile = file

                val player = ExoPlayer.Builder(context).build().apply {
                    setMediaItem(
                        MediaItem.fromUri(Uri.fromFile(file))
                    )
                    playWhenReady = false
                    prepare()
                }

                previewPlayer = player
            } catch (error: Exception) {
                previewError = error.localizedMessage
                    ?: "No se pudo preparar el vídeo."
            } finally {
                isPreparingPreview = false
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                currentPreviewPlayer?.release()
            } catch (_: Exception) {
            }

            try {
                currentPreviewFile?.delete()
            } catch (_: Exception) {
            }
        }
    }
        LiraPrivateMediaPickerButton(
        enabled = enabled && !isUploading,
        onMediaSelected = { selectedBytes, contentType ->
            clearPreview()
            pendingBytes = selectedBytes
            pendingType = contentType
            previewError = null
        },
        onError = onError,
        modifier = modifier
    )

    if (bytes != null && type != null) {
        AlertDialog(
            onDismissRequest = {
                if (!isUploading) {
                    clearPreview()
                    pendingBytes = null
                    pendingType = null
                    previewError = null
                }
            },
            containerColor = MediaPreviewBackground,
            title = {
                Text(
                    text = "Vista previa",
                    color = MediaPreviewWhite
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .background(
                                Color.Black,
                                RoundedCornerShape(14.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            isPreparingPreview -> {
                                CircularProgressIndicator(
                                    color = MediaPreviewWhite,
                                    strokeWidth = 2.dp
                                )
                            }

                            isImage && previewBitmap != null -> {
                                Image(
                                    bitmap = previewBitmap!!,
                                    contentDescription = "Vista previa de imagen",
                                    modifier = Modifier.fillMaxWidth(),
                                    contentScale = ContentScale.Fit
                                )
                            }

                            isVideo && previewPlayer != null -> {
                                AndroidView(
                                    modifier = Modifier.fillMaxWidth(),
                                    factory = { viewContext ->
                                        PlayerView(viewContext).apply {
                                            player = previewPlayer
                                            useController = true
                                            controllerAutoShow = true
                                            controllerHideOnTouch = false
                                        }
                                    },
                                    update = { view ->
                                        if (view.player !== previewPlayer) {
                                            view.player = previewPlayer
                                        }
                                    }
                                )
                            }

                            else -> {
                                Text(
                                    text = if (isImage) {
                                        "No se pudo mostrar la imagen."
                                    } else {
                                        "No se pudo preparar el vídeo."
                                    },
                                    color = MediaPreviewText,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }

                    Text(
                        text = if (isImage) {
                            "Imagen seleccionada"
                        } else {
                            "Vídeo seleccionado"
                        },
                        color = MediaPreviewWhite,
                        fontSize = 14.sp
                    )

                    Text(
                        text = String.format(
                            "%.1f MB",
                            bytes.size / (1024f * 1024f)
                        ),
                        color = MediaPreviewText,
                        fontSize = 12.sp
                    )

                    if (previewError != null) {
                        Text(
                            text = previewError.orEmpty(),
                            color = MediaPreviewError,
                            fontSize = 12.sp
                        )
                    }

                    if (isUploading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(end = 9.dp),
                                color = MediaPreviewWhite,
                                strokeWidth = 2.dp
                            )

                            Text(
                                text = "Enviando archivo...",
                                color = MediaPreviewText,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = enabled &&
                        !isUploading &&
                        !isPreparingPreview &&
                        previewError == null,
                    onClick = {
                        if (!isUploading) {
                            isUploading = true
                            previewError = null

                            LiraPrivateChatMediaApi.uploadMedia(
                                conversationId = conversationId,
                                fileBytes = bytes,
                                contentType = type
                            ) { result ->
                                isUploading = false

                                result.fold(
                                    onSuccess = { message ->
                                        clearPreview()
                                        pendingBytes = null
                                        pendingType = null
                                        previewError = null
                                        onMessageSent(message)
                                    },
                                    onFailure = { error ->
                                        previewError =
                                            error.localizedMessage
                                                ?: "No se pudo enviar el archivo."

                                        onError(previewError.orEmpty())
                                    }
                                )
                            }
                        }
                    }
                ) {
                    Text("Enviar")
                }
            },
            dismissButton = {
                OutlinedButton(
                    enabled = !isUploading,
                    onClick = {
                        clearPreview()
                        pendingBytes = null
                        pendingType = null
                        previewError = null
                    }
                ) {
                    Text("Cancelar")
                }
            }
        )
    }
}
