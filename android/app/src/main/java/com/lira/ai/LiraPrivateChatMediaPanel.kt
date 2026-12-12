package com.lira.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
fun LiraPrivateChatMediaPanel(
    conversationId: String,
    messages: List<LiraPrivateMessage>,
    currentUid: String,
    sentBubble: Color,
    receivedBubble: Color,
    enabled: Boolean = true,
    onMessageSent: (LiraPrivateMessage) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            items(
                items = messages,
                key = { message -> message.messageId }
            ) { message ->
                LiraPrivateMessageBubble(
                    message = message,
                    mine = message.senderUid == currentUid,
                    sentBubble = sentBubble,
                    receivedBubble = receivedBubble
                )
            }
        }

        LiraPrivateMediaPreview(
            conversationId = conversationId,
            enabled = enabled,
            onMessageSent = onMessageSent,
            onError = onError
        )
    }
}
