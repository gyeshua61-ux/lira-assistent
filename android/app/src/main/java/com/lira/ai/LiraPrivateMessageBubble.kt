package com.lira.ai

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiraPrivateMessageBubble(
    message: LiraPrivateMessage,
    mine: Boolean,
    sentBubble: Color,
    receivedBubble: Color,
    modifier: Modifier = Modifier
) {
    val isSticker = message.messageType.equals(
        "sticker",
        ignoreCase = true
    )

    val context = LocalContext.current.applicationContext
    val currentUserId = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val mediaUrl = message.mediaUrl.orEmpty()

    var saveMenuExpanded by remember(message.messageId) {
        mutableStateOf(false)
    }

    var isStickerSaved by remember(
        message.messageId,
        currentUserId,
        mediaUrl
    ) {
        mutableStateOf(
            !mine &&
                mediaUrl.isNotBlank() &&
                LiraSavedStickerStore.contains(
                    context = context,
                    userId = currentUserId,
                    mediaUrl = mediaUrl
                )
        )
    }

    var saveError by remember(message.messageId) {
        mutableStateOf<String?>(null)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) {
            Alignment.End
        } else {
            Alignment.Start
        }
    ) {
        if (isSticker) {
            Box(
                modifier = Modifier
                    .widthIn(max = 116.dp)
                    .combinedClickable(
                        enabled = !mine &&
                            mediaUrl.isNotBlank() &&
                            currentUserId.isNotBlank(),
                        onClick = {
                            saveMenuExpanded = true
                        },
                        onLongClick = {
                            saveMenuExpanded = true
                        }
                    )
            ) {
                LiraPrivateMessageContent(
                    message = message,
                    modifier = Modifier.widthIn(max = 116.dp)
                )

                if (!mine && mediaUrl.isNotBlank()) {
                    DropdownMenu(
                        expanded = saveMenuExpanded,
                        onDismissRequest = {
                            saveMenuExpanded = false
                        },
                        shape = RoundedCornerShape(12.dp),
                        containerColor = Color(0xFF24272D)
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isStickerSaved) {
                                        "Guardado"
                                    } else {
                                        "Guardar sticker"
                                    },
                                    color = Color(0xFFF0F1F3),
                                    fontSize = 13.sp
                                )
                            },
                            leadingIcon = {
                                Text(
                                    text = if (isStickerSaved) "✓" else "☆",
                                    color = Color(0xFFF0F1F3),
                                    fontSize = 18.sp
                                )
                            },
                            enabled = !isStickerSaved,
                            onClick = {
                                val saved = LiraSavedStickerStore.save(
                                    context = context,
                                    userId = currentUserId,
                                    mediaUrl = mediaUrl,
                                    contentType = message.contentType
                                        ?: "video/mp4"
                                )

                                if (saved) {
                                    isStickerSaved = true
                                    saveError = null
                                    saveMenuExpanded = false
                                } else {
                                    saveError =
                                        "No se pudo guardar este sticker."
                                    saveMenuExpanded = false
                                }
                            }
                        )
                    }
                }
            }

            if (!mine && !saveError.isNullOrBlank()) {
                Text(
                    text = saveError.orEmpty(),
                    color = Color(0xFFFF7777),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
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
            color = Color(0xFF777D87),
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
