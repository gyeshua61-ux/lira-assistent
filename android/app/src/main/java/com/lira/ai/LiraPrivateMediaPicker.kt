package com.lira.ai

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PRIVATE_MEDIA_MAX_IMAGE_BYTES = 20L * 1024L * 1024L
private const val PRIVATE_MEDIA_MAX_VIDEO_BYTES = 100L * 1024L * 1024L

private val PRIVATE_MEDIA_IMAGE_TYPES = setOf(
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/gif"
)

private val PRIVATE_MEDIA_VIDEO_TYPES = setOf(
    "video/mp4",
    "video/quicktime",
    "video/webm",
    "video/3gpp"
)

@Composable
fun LiraPrivateMediaPickerButton(
    enabled: Boolean = true,
    onMediaSelected: (ByteArray, String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = remember(context) {
        CoroutineScope(Dispatchers.Main)
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val contentType = context.contentResolver
                            .getType(uri)
                            ?.substringBefore(";")
                            ?.trim()
                            ?.lowercase()
                            ?: throw IllegalArgumentException(
                                "No se pudo identificar el formato del archivo."
                            )

                        val isImage = contentType in PRIVATE_MEDIA_IMAGE_TYPES
                        val isVideo = contentType in PRIVATE_MEDIA_VIDEO_TYPES

                        if (!isImage && !isVideo) {
                            throw IllegalArgumentException(
                                "Este formato multimedia no está permitido."
                            )
                        }

                        val maxBytes = if (isImage) {
                            PRIVATE_MEDIA_MAX_IMAGE_BYTES
                        } else {
                            PRIVATE_MEDIA_MAX_VIDEO_BYTES
                        }

                        val bytes = context.contentResolver
                            .openInputStream(uri)
                            ?.use { input ->
                                val output = java.io.ByteArrayOutputStream()
                                val buffer = ByteArray(8192)
                                var totalBytes = 0L

                                while (true) {
                                    val count = input.read(buffer)
                                    if (count == -1) break

                                    totalBytes += count

                                    if (totalBytes > maxBytes) {
                                        throw IllegalArgumentException(
                                            if (isImage) {
                                                "La imagen no puede superar los 20 MB."
                                            } else {
                                                "El vídeo no puede superar los 100 MB."
                                            }
                                        )
                                    }

                                    output.write(buffer, 0, count)
                                }

                                output.toByteArray()
                            }
                            ?: throw IllegalArgumentException(
                                "No se pudo leer el archivo seleccionado."
                            )

                        if (bytes.isEmpty()) {
                            throw IllegalArgumentException(
                                "El archivo seleccionado está vacío."
                            )
                        }

                        Pair(bytes, contentType)
                    }

                    onMediaSelected(result.first, result.second)
                } catch (error: Exception) {
                    onError(
                        error.localizedMessage
                            ?: "No se pudo procesar el archivo seleccionado."
                    )
                }
            }
        }
    }

    IconButton(
        onClick = {
            launcher.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                )
            )
        },
        enabled = enabled,
        modifier = modifier.size(42.dp)
    ) {
        Text(
            text = "+",
            color = if (enabled) Color.White else Color.Gray,
            fontSize = 27.sp
        )
    }
}
