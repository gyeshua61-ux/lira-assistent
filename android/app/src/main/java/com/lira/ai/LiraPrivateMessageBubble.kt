package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LiraPrivateMessageBubble(
    message: LiraPrivateMessage,
    mine: Boolean,
    sentBubble: androidx.compose.ui.graphics.Color,
    receivedBubble: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val isSticker = message.messageType.equals(
        "sticker",
        ignoreCase = true
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) {
            Alignment.End
        } else {
            Alignment.Start
        }
    ) {
        if (isSticker) {
            LiraPrivateMessageContent(
                message = message,
                modifier = Modifier.widthIn(max = 116.dp)
            )
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = 290.dp)
                    .background(
                        color = if (mine) sentBubble else receivedBubble,
                        shape = RoundedCornerShape(
                            topStart = 17.dp,
                            topEnd = 17.dp,
                            bottomStart = if (mine) 17.dp else 5.dp,
                            bottomEnd = if (mine) 5.dp else 17.dp
                        )
                    )
                    .padding(
                        horizontal = 14.dp,
                        vertical = 11.dp
                    )
            ) {
                LiraPrivateMessageContent(
                    message = message
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        Text(
            text = formatPrivateMessageTime(message.createdAt),
            color = androidx.compose.ui.graphics.Color(0xFF777D87),
            fontSize = 9.sp
        )
    }
}

private fun formatPrivateMessageTime(value: String?): String {
    if (value.isNullOrBlank()) return ""

    return try {
        value.substringAfter("T").take(5)
    } catch (_: Exception) {
        ""
    }
}
