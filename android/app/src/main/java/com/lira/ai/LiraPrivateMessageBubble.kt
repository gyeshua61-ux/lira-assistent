package com.lira.ai

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
    modifier: Modifier = Modifier,
    isStickerPlaying: Boolean = false,
    onStickerTap: () -> Unit = {},
    onReply: () -> Unit = {},
    onCopy: () -> Unit = {},
    onEdit: () -> Unit = {},
    onDeleteForMe: () -> Unit = {},
    onDeleteForEveryone: () -> Unit = {}
) {
    val isSticker = message.messageType.equals(
        "sticker",
        ignoreCase = true
    )

    val isText = message.messageType.equals(
        "text",
        ignoreCase = true
    )

    val context = LocalContext.current.applicationContext
    val currentUserId =
        FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    val mediaUrl = message.mediaUrl.orEmpty()

    var menuExpanded by remember(message.messageId) {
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

    val canCopy = isText && message.text.isNotBlank()
    val canEdit = mine && isText && message.text.isNotBlank()

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) {
            Alignment.End
        } else {
            Alignment.Start
        }
    ) {
        Box {
            if (isSticker) {
                Box(
                    modifier = Modifier
                        .combinedClickable(
                            onClick = onStickerTap,
                            onLongClick = {
                                menuExpanded = true
                            }
                        )
                ) {
                    LiraPrivateMessageContent(
                        message = message,
                        isStickerPlaying = isStickerPlaying
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .widthIn(max = 290.dp)
                        .background(
                            color = if (mine) {
                                sentBubble
                            } else {
                                receivedBubble
                            },
                            shape = RoundedCornerShape(
                                topStart = 17.dp,
                                topEnd = 17.dp,
                                bottomStart = if (mine) {
                                    17.dp
                                } else {
                                    5.dp
                                },
                                bottomEnd = if (mine) {
                                    5.dp
                                } else {
                                    17.dp
                                }
                            )
                        )
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                menuExpanded = true
                            }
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

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = {
                    menuExpanded = false
                },
                shape = RoundedCornerShape(12.dp),
                containerColor = Color(0xFF24272D)
            ) {
                DropdownMenuItem(
                    text = {
                        MenuText("Responder")
                    },
                    onClick = {
                        menuExpanded = false
                        onReply()
                    }
                )

                if (canCopy) {
                    DropdownMenuItem(
                        text = {
                            MenuText("Copiar")
                        },
                        onClick = {
                            menuExpanded = false
                            onCopy()
                        }
                    )
                }

                if (canEdit) {
                    DropdownMenuItem(
                        text = {
                            MenuText("Editar")
                        },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                }

                if (isSticker && !mine && mediaUrl.isNotBlank()) {
                    DropdownMenuItem(
                        text = {
                            MenuText(
                                if (isStickerSaved) {
                                    "Sticker guardado"
                                } else {
                                    "Guardar sticker"
                                }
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
                            } else {
                                saveError =
                                    "No se pudo guardar este sticker."
                            }

                            menuExpanded = false
                        }
                    )
                }

                DropdownMenuItem(
                    text = {
                        MenuText("Eliminar para mí")
                    },
                    onClick = {
                        menuExpanded = false
                        onDeleteForMe()
                    }
                )

                if (mine) {
                    DropdownMenuItem(
                        text = {
                            MenuText("Eliminar para todos")
                        },
                        onClick = {
                            menuExpanded = false
                            onDeleteForEveryone()
                        }
                    )
                }
            }
        }

        if (!saveError.isNullOrBlank()) {
            Text(
                text = saveError.orEmpty(),
                color = Color(0xFFFF7777),
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
        }

        Spacer(Modifier.height(4.dp))

        Text(
            text = formatPrivateMessageTime(message.createdAt),
            color = Color(0xFF777D87),
            fontSize = 9.sp
        )
    }
}

@Composable
private fun MenuText(value: String) {
    Text(
        text = value,
        color = Color(0xFFF0F1F3),
        fontSize = 13.sp
    )
}

private fun formatPrivateMessageTime(
    value: String?
): String {
    if (value.isNullOrBlank()) return ""

    return try {
        value.substringAfter("T").take(5)
    } catch (_: Exception) {
        ""
    }
}

