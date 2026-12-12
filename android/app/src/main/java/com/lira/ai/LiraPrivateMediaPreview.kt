
package com.lira.ai

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LiraPrivateMediaPreview(
    conversationId: String,
    enabled: Boolean = true,
    onMessageSent: (LiraPrivateMessage) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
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

    LiraPrivateMediaPickerButton(
        enabled = enabled && !isUploading,
        onMediaSelected = { bytes, contentType ->
            pendingBytes = bytes
            pendingType = contentType
            previewError = null
        },
        onError = onError,
        modifier = modifier
    )

    val bytes = pendingBytes
    val type = pendingType

    if (bytes != null && type != null) {
        val isImage = type.startsWith("image/")
        val bitmap = remember(bytes, type) {
            if (isImage) {
                BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size
                )?.asImageBitmap()
            } else {
                null
            }
        }

        AlertDialog(
            onDismissRequest = {
                if (!isUploading) {
                    pendingBytes = null
                    pendingType = null
                    previewError = null
                }
            },
            title = {
                Text("Vista previa")
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .background(
                                Color(0xFF17191D),
                                RoundedCornerShape(14.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isImage && bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = "Vista previa de imagen",
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = ContentScale.Fit
                            )
                        } else {
                            Text(
                                text = if (isImage) "No se pudo mostrar la imagen" else "Vídeo seleccionado",
                                color = Color.White,
                                fontSize = 15.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = if (isImage) "Imagen" else "Vídeo",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp
                    )

                    Text(
                        text = "${bytes.size / (1024 * 1024)} MB",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )

                    if (previewError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = previewError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp
                        )
                    }

                    if (isUploading) {
                        Spacer(Modifier.height(14.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Enviando archivo...",
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = enabled && !isUploading,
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
                                        pendingBytes = null
                                        pendingType = null
                                        previewError = null
                                        onMessageSent(message)
                                    },
                                    onFailure = { error ->
                                        previewError = error.localizedMessage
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
