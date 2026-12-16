package com.lira.ai

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

@Composable
fun LiraPrivateMessageContent(
    message: LiraPrivateMessage,
    modifier: Modifier = Modifier
) {
    when (message.messageType.lowercase()) {
        "voice" -> {
            if (!message.mediaUrl.isNullOrBlank()) {
                LiraVoiceNotePlayer(
                    mediaUrl = message.mediaUrl.orEmpty(),
                    durationMs = message.durationMs ?: 0L
                )
            } else {
                Text(
                    text = "Nota de voz no disponible.",
                    color = Color(0xFFB8BDC5),
                    fontSize = 12.sp,
                    modifier = modifier
                )
            }
        }

        "image", "video", "sticker" -> {
            if (!message.mediaUrl.isNullOrBlank()) {
                LiraPrivateMediaMessage(
                    mediaUrl = message.mediaUrl.orEmpty(),
                    contentType = message.contentType,
                    modifier = modifier
                )
            } else {
                Text(
                    text = if (
                        message.messageType.equals(
                            "sticker",
                            ignoreCase = true
                        )
                    ) {
                        "Sticker no disponible."
                    } else {
                        "Archivo multimedia no disponible."
                    },
                    color = Color(0xFFB8BDC5),
                    fontSize = 12.sp,
                    modifier = modifier
                )
            }
        }

        else -> {
            Text(
                text = message.text,
                color = Color(0xFFF0F1F3),
                fontSize = 13.sp,
                modifier = modifier
            )
        }
    }
}
