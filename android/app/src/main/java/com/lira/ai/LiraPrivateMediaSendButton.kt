
package com.lira.ai

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LiraPrivateMediaSendButton(
    conversationId: String,
    enabled: Boolean = true,
    onMessageSent: (LiraPrivateMessage) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var isUploading by remember(conversationId) {
        mutableStateOf(false)
    }

    LiraPrivateMediaPickerButton(
        enabled = enabled && !isUploading,
        onMediaSelected = { fileBytes, contentType ->
            if (!isUploading) {
                isUploading = true

                LiraPrivateChatMediaApi.uploadMedia(
                    conversationId = conversationId,
                    fileBytes = fileBytes,
                    contentType = contentType
                ) { result ->
                    isUploading = false

                    result.fold(
                        onSuccess = { message ->
                            onMessageSent(message)
                        },
                        onFailure = { error ->
                            onError(
                                error.localizedMessage
                                    ?: "No se pudo enviar el archivo multimedia."
                            )
                        }
                    )
                }
            }
        },
        onError = onError,
        modifier = modifier
    )
}
