package com.lira.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.auth.FirebaseAuth

private val ChatBlack = Color(0xFF08090B)
private val ChatGraphite = Color(0xFF17191D)
private val ChatCharcoal = Color(0xFF292C32)
private val ChatWhite = Color(0xFFF0F1F3)
private val ChatSilver = Color(0xFFAEB3BC)
private val ChatMuted = Color(0xFF777D87)
private val ChatAccent = Color(0xFFB8BDC5)
private val ChatError = Color(0xFFFF7777)

private data class ChatTheme(
    val name: String,
    val background: Color,
    val sentBubble: Color,
    val receivedBubble: Color
)

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class
)
@Composable
fun PrivateChatsScreen(
    onBack: () -> Unit = {},
    onOpenGroups: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    val themes = remember {
        listOf(
            ChatTheme("Negro", Color(0xFF08090B), Color(0xFF34373D), Color(0xFF202329)),
            ChatTheme("Grafito", Color(0xFF17191D), Color(0xFF41454D), Color(0xFF292C32)),
            ChatTheme("Gris oscuro", Color(0xFF22252A), Color(0xFF50545C), Color(0xFF34383F))
        )
    }

    val contactThemes = remember {
        mutableStateMapOf<String, ChatTheme>()
    }

    var conversations by remember {
        mutableStateOf<List<LiraPrivateConversation>>(emptyList())
    }

    var messages by remember {
        mutableStateOf<List<LiraPrivateMessage>>(emptyList())
    }

    var selectedConversation by remember {
        mutableStateOf<LiraPrivateConversation?>(null)
    }

    var searchText by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Todos") }
    var messageText by remember { mutableStateOf("") }
    var showVoiceNoteComposer by remember { mutableStateOf(false) }
    var showStickerCreator by remember { mutableStateOf(false) }
    var showStickerPanel by remember { mutableStateOf(false) }
    var isSendingVoiceNote by remember { mutableStateOf(false) }
    var isSendingSticker by remember { mutableStateOf(false) }
    var recipientLiraId by remember { mutableStateOf("") }

    var showNewConversation by remember { mutableStateOf(false) }
    var showThemePicker by remember { mutableStateOf(false) }
    var showChatOptions by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }

    var isLoadingConversations by remember { mutableStateOf(false) }
    var isLoadingMessages by remember { mutableStateOf(false) }
    var isSendingMessage by remember { mutableStateOf(false) }
    var isCreatingConversation by remember { mutableStateOf(false) }

    var errorMessage by remember { mutableStateOf("") }
    var infoMessage by remember { mutableStateOf("") }

    var refreshCounter by remember { mutableIntStateOf(0) }
    var messageRefreshCounter by remember { mutableIntStateOf(0) }

    // Solo un sticker puede reproducirse a la vez.
    var activeStickerMessageId by remember {
        mutableStateOf<String?>(null)
    }

    // Mensaje seleccionado para responder.
    var replyMessage by remember {
        mutableStateOf<LiraPrivateMessage?>(null)
    }

    // Mensaje propio que se está editando.
    var editingMessage by remember {
        mutableStateOf<LiraPrivateMessage?>(null)
    }

    fun loadConversations() {
        if (currentUid.isBlank()) {
            errorMessage = "No se encontró una sesión activa."
            return
        }

        isLoadingConversations = true
        errorMessage = ""

        LiraPrivateChatApi.getConversations { result ->
            isLoadingConversations = false

            result.fold(
                onSuccess = { data ->
                    conversations = data

                    val selectedId = selectedConversation?.conversationId

                    if (selectedId != null) {
                        selectedConversation = data.firstOrNull {
                            it.conversationId == selectedId
                        } ?: selectedConversation
                    }
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las conversaciones."
                }
            )
        }
    }

    fun updateConversationPreference(
        conversation: LiraPrivateConversation,
        isFavorite: Boolean? = null,
        isArchived: Boolean? = null,
        markRead: Boolean = false
    ) {
        LiraPrivateChatApi.updateConversationPreferences(
            conversationId = conversation.conversationId,
            isFavorite = isFavorite,
            isArchived = isArchived,
            markRead = markRead
        ) { result ->
            result.fold(
                onSuccess = { updated ->
                    conversations = conversations.map {
                        if (it.conversationId == updated.conversationId) updated else it
                    }
                    if (selectedConversation?.conversationId == updated.conversationId) {
                        selectedConversation = updated
                    }
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron guardar las preferencias."
                }
            )
        }
    }

    fun loadMessages(conversationId: String) {
        isLoadingMessages = true
        errorMessage = ""

        LiraPrivateChatApi.getMessages(
            conversationId = conversationId,
            limit = 50
        ) { result ->
            isLoadingMessages = false

            result.fold(
                onSuccess = { page ->
                    messages = page.messages

                    selectedConversation?.let { conversation ->
                        if (
                            conversation.conversationId == conversationId &&
                            conversation.isUnread
                        ) {
                            updateConversationPreference(
                                conversation,
                                markRead = true
                            )
                        }
                    }
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar los mensajes."
                }
            )
        }
    }

    fun deleteMessage(
        message: LiraPrivateMessage,
        forEveryone: Boolean
    ) {
        val conversationId =
            selectedConversation?.conversationId ?: return

        val operation: (
            (Result<Unit>) -> Unit
        ) -> Unit = { callback ->
            if (forEveryone) {
                LiraPrivateChatApi.deleteMessageForEveryone(
                    conversationId,
                    message.messageId,
                    callback
                )
            } else {
                LiraPrivateChatApi.deleteMessageForMe(
                    conversationId,
                    message.messageId,
                    callback
                )
            }
        }

        operation { result ->
            result.fold(
                onSuccess = {
                    if (forEveryone) {
                        messages = messages.map {
                            if (it.messageId == message.messageId) {
                                it.copy(
                                    text = "Este mensaje fue eliminado",
                                    mediaUrl = null,
                                    deletedForEveryone = true
                                )
                            } else {
                                it
                            }
                        }
                    } else {
                        messages = messages.filterNot {
                            it.messageId == message.messageId
                        }
                    }
                    activeStickerMessageId = null
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo eliminar el mensaje."
                }
            )
        }
    }

    fun sendCurrentText() {
        val conversationId =
            selectedConversation?.conversationId ?: return
        val cleanText = messageText.trim()

        if (
            cleanText.isEmpty() ||
            cleanText.length > 4000 ||
            isSendingMessage
        ) return

        val messageBeingEdited = editingMessage
        val messageBeingReplied = replyMessage
        isSendingMessage = true
        errorMessage = ""

        val callback: (Result<LiraPrivateMessage>) -> Unit = { result ->
            isSendingMessage = false

            result.fold(
                onSuccess = { savedMessage ->
                    if (
                        selectedConversation?.conversationId ==
                        conversationId
                    ) {
                        messages = if (messageBeingEdited != null) {
                            messages.map {
                                if (it.messageId == messageBeingEdited.messageId) {
                                    savedMessage
                                } else {
                                    it
                                }
                            }
                        } else {
                            messages + savedMessage
                        }
                        messageText = ""
                        replyMessage = null
                        editingMessage = null
                    }
                    messageRefreshCounter++
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: if (messageBeingEdited != null) {
                            "No se pudo editar el mensaje."
                        } else {
                            "No se pudo enviar el mensaje."
                        }
                }
            )
        }

        when {
            messageBeingEdited != null -> {
                LiraPrivateChatApi.editMessage(
                    conversationId = conversationId,
                    messageId = messageBeingEdited.messageId,
                    newText = cleanText,
                    callback = callback
                )
            }
            messageBeingReplied != null -> {
                LiraPrivateChatApi.sendMessageWithReply(
                    conversationId = conversationId,
                    message = cleanText,
                    replyToMessageId = messageBeingReplied.messageId,
                    callback = callback
                )
            }
            else -> {
                LiraPrivateChatApi.sendMessage(
                    conversationId = conversationId,
                    message = cleanText,
                    callback = callback
                )
            }
        }
    }

    LaunchedEffect(refreshCounter) {
        loadConversations()
    }

    LaunchedEffect(
        selectedConversation?.conversationId,
        messageRefreshCounter
    ) {
        val conversationId = selectedConversation?.conversationId

        activeStickerMessageId = null
        replyMessage = null
        editingMessage = null

        if (conversationId != null) {
            messages = emptyList()
            loadMessages(conversationId)
        } else {
            messages = emptyList()
        }
    }

    val filteredConversations = conversations.filter { conversation ->
        val matchesSearch =
            conversation.participantName.contains(searchText, ignoreCase = true) ||
                conversation.participantLiraId.contains(
                    searchText.removePrefix("@"),
                    ignoreCase = true
                )

        val matchesFilter = when (selectedFilter) {
            "Favoritos" -> conversation.isFavorite && !conversation.isArchived
            "No leídos" -> conversation.isUnread && !conversation.isArchived
            "Archivados" -> conversation.isArchived
            else -> !conversation.isArchived
        }

        matchesSearch && matchesFilter
    }

    val activeTheme = selectedConversation?.let {
        contactThemes[it.conversationId]
    } ?: themes.first()

    if (selectedConversation == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ChatBlack)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "‹",
                    color = ChatWhite,
                    fontSize = 30.sp,
                    modifier = Modifier.clickable { onBack() }
                )

                Spacer(Modifier.width(12.dp))

                Text(
                    "Mensajes",
                    color = ChatWhite,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    "↻",
                    color = ChatSilver,
                    fontSize = 22.sp,
                    modifier = Modifier.clickable { refreshCounter++ }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(ChatGraphite)
                        .padding(horizontal = 14.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⌕", color = ChatSilver, fontSize = 21.sp)
                    Spacer(Modifier.width(9.dp))

                    BasicTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = TextStyle(
                            color = ChatWhite,
                            fontSize = 14.sp
                        ),
                        decorationBox = { inner ->
                            Box {
                                if (searchText.isEmpty()) {
                                    Text(
                                        "Buscar conversaciones...",
                                        color = ChatMuted,
                                        fontSize = 13.sp
                                    )
                                }
                                inner()
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(28.dp))
                        .background(ChatGraphite)
                        .clickable { onOpenGroups() }
                        .padding(horizontal = 15.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChatGroupIcon()
                    Spacer(Modifier.width(7.dp))
                    Text(
                        "Grupos",
                        color = ChatWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(ChatCharcoal)
                            .clickable { showFilterMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "+",
                            color = ChatWhite,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Light
                        )
                    }

                    DropdownMenu(
                        expanded = showFilterMenu,
                        onDismissRequest = { showFilterMenu = false },
                        containerColor = ChatGraphite
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text("Nueva conversación", color = ChatWhite)
                            },
                            onClick = {
                                showFilterMenu = false
                                recipientLiraId = ""
                                infoMessage = ""
                                errorMessage = ""
                                showNewConversation = true
                            }
                        )

                        HorizontalDivider(color = ChatCharcoal)

                        listOf(
                            "Favoritos",
                            "No leídos",
                            "Archivados"
                        ).forEach { filter ->
                            DropdownMenuItem(
                                text = {
                                    Text(filter, color = ChatWhite)
                                },
                                onClick = {
                                    selectedFilter = filter
                                    showFilterMenu = false
                                }
                            )
                        }

                        DropdownMenuItem(
                            text = {
                                Text("Todos", color = ChatSilver)
                            },
                                            ChatPhoneIcon(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            context.startActivity(
                                PrivateCallActivity.createOutgoingIntent(
                                    context,
                                    contact.conversationId,
                                    "audio",
                                    contact.participantName,
                                    contact.participantPhotoUrl.orEmpty()
                                )
                            )
                        }
                        .padding(9.dp),
                    iconSize = 22.dp
                )

                Text(
                    "↻",
                    color = ChatSilver,
                    fontSize = 21.sp,
                    modifier = Modifier.clickable {
                        messageRefreshCounter++
                    }
                )

                Spacer(Modifier.width(12.dp))

                Text(
                    "⋮",
                    color = ChatWhite,
                    fontSize = 23.sp,
                    modifier = Modifier.clickable {
                        showChatOptions = true
                    }
                )
            }

            if (errorMessage.isNotBlank()) {
                Text(
                    errorMessage,
                    color = ChatError,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 14.dp,
                        vertical = 7.dp
                    )
                )
            }

            if (isLoadingMessages && messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = ChatWhite)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(
                        horizontal = 15.dp,
                        vertical = 18.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                "Esta conversación acaba de comenzar.",
                                color = ChatMuted,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 30.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    items(
                        messages,
                        key = { it.messageId }
                    ) { message ->
                        PrivateMessageItem(
                            message = message,
                            mine = message.senderUid == currentUid,
                            theme = activeTheme,
                            currentUid = currentUid,
                            isStickerPlaying =
                                activeStickerMessageId == message.messageId,
                            onStickerTap = {
                                activeStickerMessageId =
                                    if (activeStickerMessageId == message.messageId) {
                                        null
                                    } else {
                                        message.messageId
                                    }
                            },
                            onReply = {
                                replyMessage = message
                                editingMessage = null
                                messageText = ""
                            },
                            onCopy = {
                                if (message.text.isNotBlank()) {
                                    clipboardManager.setText(
                                        AnnotatedString(message.text)
                                    )
                                }
                            },
                            onEdit = {
                                if (
                                    message.senderUid == currentUid &&
                                    message.messageType.equals(
                                        "text",
                                        ignoreCase = true
                                    ) &&
                                    !message.deletedForEveryone
                                ) {
                                    editingMessage = message
                                    replyMessage = null
                                    messageText = message.text
                                }
                            },
                            onDeleteForMe = {
                                deleteMessage(message, false)
                            },
                            onDeleteForEveryone = {
                                deleteMessage(message, true)
                            }
                        )
                    }
                }
            }

            if (showVoiceNoteComposer) {
                LiraVoiceNoteRecorder(
                    isSending = isSendingVoiceNote,
                    onCancel = {
                        if (!isSendingVoiceNote) {
                            showVoiceNoteComposer = false
                        }
                    },
                    onSend = { audioBytes, durationMs ->
                        isSendingVoiceNote = true
                        errorMessage = ""

                        LiraVoiceNotesApi.sendVoiceNote(
                            conversationId = contact.conversationId,
                            audioBytes = audioBytes,
                            durationMs = durationMs
                        ) { result ->
                            isSendingVoiceNote = false

                            result.fold(
                                onSuccess = { voiceMessage ->
                                    if (
                                        selectedConversation?.conversationId ==
                                        contact.conversationId
                                    ) {
                                        messages = messages + voiceMessage
                                        showVoiceNoteComposer = false
                                    }
                                    refreshCounter++
                                },
                                onFailure = { error ->
                                    if (
                                        selectedConversation?.conversationId ==
                                        contact.conversationId
                                    ) {
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudo enviar la nota de voz."
                                    }
                                }
                            )
                        }
                    }
                )
            }

            val composerContext = editingMessage ?: replyMessage
            if (composerContext != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ChatBlack.copy(alpha = 0.90f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (editingMessage != null) {
                                "Editando mensaje"
                            } else {
                                "Respondiendo a " + if (
                                    composerContext.senderUid == currentUid
                                ) {
                                    "ti"
                                } else {
                                    contact.participantName
                                }
                            },
                            color = ChatAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            composerContext.text.ifBlank {
                                when (composerContext.messageType.lowercase()) {
                                    "sticker" -> "Sticker"
                                    "voice" -> "Nota de voz"
                                    "image" -> "Imagen"
                                    "video" -> "Vídeo"
                                    else -> "Mensaje"
                                }
                            },
                            color = ChatSilver,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Text(
                        "×",
                        color = ChatSilver,
                        fontSize = 22.sp,
                        modifier = Modifier
                            .clickable {
                                editingMessage = null
                                replyMessage = null
                                messageText = ""
                            }
                            .padding(horizontal = 8.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChatBlack.copy(alpha = 0.96f))
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChatStickerIcon(
                    modifier = Modifier
                        .padding(horizontal = 5.dp)
                        .clickable { showStickerPanel = true }
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(ChatGraphite)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = messageText,
                        onValueChange = {
                            if (it.length <= 4000) {
                                messageText = it
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = false,
                        maxLines = 4,
                        textStyle = TextStyle(
                            color = ChatWhite,
                            fontSize = 14.sp
                        ),
                        decorationBox = { inner ->
                            Box {
                                if (messageText.isEmpty()) {
                                    Text(
                                        "Escribe un mensaje...",
                                        color = ChatMuted,
                                        fontSize = 13.sp
                                    )
                                }
                                inner()
                            }
                        }
                    )

                    Spacer(Modifier.width(9.dp))
                    Text("☺", color = ChatSilver, fontSize = 20.sp)
                    Spacer(Modifier.width(12.dp))

                    LiraPrivateMediaPreview(
                        conversationId = contact.conversationId,
                        enabled = !isSendingMessage && !isSendingVoiceNote,
                        onMessageSent = { mediaMessage ->
                            if (
                                selectedConversation?.conversationId ==
                                contact.conversationId
                            ) {
                                messages = messages + mediaMessage
                                errorMessage = ""
                            }
                            refreshCounter++
                        },
                        onError = { error ->
                            errorMessage = error
                        },
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }

                Spacer(Modifier.width(9.dp))

                if (messageText.isBlank()) {
                    ChatMicrophoneIcon(
                        modifier = Modifier
                            .clickable {
                                if (
                                    !showVoiceNoteComposer &&
                                    !isSendingVoiceNote
                                ) {
                                    showVoiceNoteComposer = true
                                }
                            }
                            .padding(horizontal = 5.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSendingMessage) ChatCharcoal else ChatAccent
                            )
                            .clickable(enabled = !isSendingMessage) {
                                sendCurrentText()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSendingMessage) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(19.dp),
                                color = ChatWhite,
                                strokeWidth = 2.dp
                            )
                        } else {
                            ChatSendIcon()
                        }
                    }
                }
            }
        }
    }

    if (showNewConversation) {
        AlertDialog(
            onDismissRequest = {
                if (!isCreatingConversation) {
                    showNewConversation = false
                }
            },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Nueva conversación",
                    color = ChatWhite,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column {
                    Text(
                        "Escribe el identificador LIRA de la persona.",
                        color = ChatSilver,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(14.dp))

                    OutlinedTextField(
                        value = recipientLiraId,
                        onValueChange = {
                            recipientLiraId = it
                            errorMessage = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !isCreatingConversation,
                        placeholder = {
                            Text("@usuario123")
                        },
                        label = {
                            Text("Identificador LIRA")
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = ChatWhite,
                            unfocusedTextColor = ChatWhite,
                            focusedBorderColor = ChatWhite,
                            unfocusedBorderColor = ChatMuted,
                            focusedLabelColor = ChatWhite,
                            unfocusedLabelColor = ChatSilver,
                            cursorColor = ChatWhite
                        )
                    )

                    if (errorMessage.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            errorMessage,
                            color = ChatError,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isCreatingConversation,
                    onClick = {
                        val cleanId = recipientLiraId
                            .trim()
                            .removePrefix("@")

                        if (cleanId.isBlank()) {
                            errorMessage = "Escribe un identificador LIRA."
                        } else {
                            isCreatingConversation = true
                            errorMessage = ""

                            LiraPrivateChatApi.createConversation(
                                recipientLiraId = cleanId
                            ) { result ->
                                isCreatingConversation = false

                                result.fold(
                                    onSuccess = { conversation ->
                                        conversations =
                                            conversations.filterNot {
                                                it.conversationId ==
                                                    conversation.conversationId
                                            } + conversation

                                        showNewConversation = false
                                        selectedConversation = conversation
                                        recipientLiraId = ""
                                        messageText = ""
                                        messages = emptyList()
                                    },
                                    onFailure = { error ->
                                        errorMessage =
                                            error.localizedMessage
                                                ?: "No se pudo iniciar la conversación."
                                    }
                                )
                            }
                        }
                    }
                ) {
                    Text(
                        if (isCreatingConversation) {
                            "Buscando..."
                        } else {
                            "Continuar"
                        },
                        color = ChatAccent
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingConversation,
                    onClick = {
                        showNewConversation = false
                        errorMessage = ""
                    }
                ) {
                    Text("Cancelar", color = ChatSilver)
                }
            }
        )
    }

    if (showThemePicker && selectedConversation != null) {
                                 }
                        }
                ) {
                    Text(
                        contact.participantName,
                        color = ChatWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        if (contact.participantLiraId.isNotBlank()) {
                            "@${contact.participantLiraId}"
                        } else {
                            "Cuenta LIRA"
                        },
                        color = ChatMuted,
                        fontSize = 11.sp
                    )
                }

                ChatCameraIcon(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            context.startActivity(
                                PrivateCallActivity.createOutgoingIntent(
                                    context,
                                    contact.conversationId,
                                    "video",
                                    contact.participantName,
                                    contact.participantPhotoUrl.orEmpty()
                                )
                            )
                        }
                        .padding(9.dp),
                    iconSize = 22.dp
                )

                ChatPhoneIcon(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            context.startActivity(
                                PrivateCallActivity.createOutgoingIntent(
                                    context,
                                    contact.conversationId,
                                    "audio",
                                    contact.participantName,
                                    contact.participantPhotoUrl.orEmpty()
                                )
                            )
                        }
                        .padding(9.dp),
                    iconSize = 22.dp
                )

                Text(
                    "↻",
                    color = ChatSilver,
                    fontSize = 21.sp,
                    modifier = Modifier.clickable {
                        messageRefreshCounter++
                    }
                )

                Spacer(Modifier.width(12.dp))

                Text(
                    "⋮",
                    color = ChatWhite,
                    fontSize = 23.sp,
                    modifier = Modifier.clickable {
                        showChatOptions = true
                    }
                )
                                )
            }
                        if (errorMessage.isNotBlank()) {
                Text(
                    errorMessage,
                    color = ChatError,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 14.dp,
                        vertical = 7.dp
                    )
                )
            }

            if (isLoadingMessages && messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = ChatWhite)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(
                        horizontal = 15.dp,
                        vertical = 18.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                "Esta conversación acaba de comenzar.",
                                color = ChatMuted,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 30.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    items(
                        messages,
                        key = { it.messageId }
                    ) { message ->
                        PrivateMessageItem(
                            message = message,
                            mine = message.senderUid == currentUid,
                            theme = activeTheme
                        )
                    }
                }
            }

            if (showVoiceNoteComposer) {
                LiraVoiceNoteRecorder(
                    isSending = isSendingVoiceNote,
                    onCancel = {
                        if (!isSendingVoiceNote) {
                            showVoiceNoteComposer = false
                        }
                    },
                    onSend = { audioBytes, durationMs ->
                        isSendingVoiceNote = true
                        errorMessage = ""

                        LiraVoiceNotesApi.sendVoiceNote(
                            conversationId = contact.conversationId,
                            audioBytes = audioBytes,
                            durationMs = durationMs
                        ) { result ->
                            isSendingVoiceNote = false

                            result.fold(
                                onSuccess = { voiceMessage ->
                                    if (
                                        selectedConversation?.conversationId ==
                                        contact.conversationId
                                    ) {
                                        messages = messages + voiceMessage
                                        showVoiceNoteComposer = false
                                    }
                                    refreshCounter++
                                },
                                onFailure = { error ->
                                    if (
                                        selectedConversation?.conversationId ==
                                        contact.conversationId
                                    ) {
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudo enviar la nota de voz."
                                    }
                                }
                            )
                        }
                    }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChatBlack.copy(alpha = 0.96f))
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChatStickerIcon(
                    modifier = Modifier
                        .padding(horizontal = 5.dp)
                        .clickable { showStickerPanel = true }
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(ChatGraphite)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = messageText,
                        onValueChange = {
                            if (it.length <= 4000) {
                                messageText = it
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = false,
                        maxLines = 4,
                        textStyle = TextStyle(
                            color = ChatWhite,
                            fontSize = 14.sp
                        ),
                        decorationBox = { inner ->
                            Box {
                                if (messageText.isEmpty()) {
                                    Text(
                                        "Escribe un mensaje...",
                                        color = ChatMuted,
                                        fontSize = 13.sp
                                    )
                                }
                                inner()
                            }
                        }
                    )

                    Spacer(Modifier.width(9.dp))
                    Text("☺", color = ChatSilver, fontSize = 20.sp)
                    Spacer(Modifier.width(12.dp))

                    LiraPrivateMediaPreview(
                        conversationId = contact.conversationId,
                        enabled = !isSendingMessage && !isSendingVoiceNote,
                        onMessageSent = { mediaMessage ->
                            if (
                                selectedConversation?.conversationId ==
                                contact.conversationId
                            ) {
                                messages = messages + mediaMessage
                                errorMessage = ""
                            }
                            refreshCounter++
                        },
                        onError = { error ->
                            errorMessage = error
                        },
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }

                Spacer(Modifier.width(9.dp))

                if (messageText.isBlank()) {
                    ChatMicrophoneIcon(
                        modifier = Modifier
                            .clickable {
                                if (
                                    !showVoiceNoteComposer &&
                                    !isSendingVoiceNote
                                ) {
                                    showVoiceNoteComposer = true
                                }
                            }
                            .padding(horizontal = 5.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSendingMessage) ChatCharcoal else ChatAccent
                            )
                            .clickable(enabled = !isSendingMessage) {
                                val text = messageText.trim()

                                if (
                                    text.isNotEmpty() &&
                                    text.length <= 4000
                                ) {
                                    isSendingMessage = true
                                    errorMessage = ""

                                    LiraPrivateChatApi.sendMessage(
                                        conversationId = contact.conversationId,
                                        message = text
                                    ) { result ->
                                        isSendingMessage = false

                                        result.fold(
                                            onSuccess = { sentMessage ->
                                                messages = messages + sentMessage
                                                messageText = ""
                                                refreshCounter++
                                            },
                                            onFailure = { error ->
                                                errorMessage = error.localizedMessage
                                                    ?: "No se pudo enviar el mensaje."
                                            }
                                        )
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSendingMessage) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(19.dp),
                                color = ChatWhite,
                                strokeWidth = 2.dp
                            )
                        } else {
                            ChatSendIcon()
                        }
                    }
                }
            }
        }
    }

    if (showNewConversation) {
        AlertDialog(
            onDismissRequest = {
                if (!isCreatingConversation) {
                    showNewConversation = false
                }
            },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Nueva conversación",
                    color = ChatWhite,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column {
                    Text(
                        "Escribe el identificador LIRA de la persona.",
                        color = ChatSilver,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(14.dp))

                    OutlinedTextField(
                        value = recipientLiraId,
                        onValueChange = {
                            recipientLiraId = it
                            errorMessage = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !isCreatingConversation,
                        placeholder = {
                            Text("@usuario123")
                                                    },
                        label = {
                            Text("Identificador LIRA")
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = ChatWhite,
                            unfocusedTextColor = ChatWhite,
                            focusedBorderColor = ChatWhite,
                            unfocusedBorderColor = ChatMuted,
                            focusedLabelColor = ChatWhite,
                            unfocusedLabelColor = ChatSilver,
                            cursorColor = ChatWhite
                        )
                    )

                    if (errorMessage.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            errorMessage,
                            color = ChatError,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isCreatingConversation,
                    onClick = {
                        val cleanId = recipientLiraId
                            .trim()
                            .removePrefix("@")

                        if (cleanId.isBlank()) {
                            errorMessage = "Escribe un identificador LIRA."
                        } else {
                            isCreatingConversation = true
                            errorMessage = ""

                            LiraPrivateChatApi.createConversation(
                                recipientLiraId = cleanId
                            ) { result ->
                                isCreatingConversation = false

                                result.fold(
                                    onSuccess = { conversation ->
                                        conversations =
                                            conversations.filterNot {
                                                it.conversationId ==
                                                    conversation.conversationId
                                            } + conversation

                                        showNewConversation = false
                                        selectedConversation = conversation
                                        recipientLiraId = ""
                                        messageText = ""
                                        messages = emptyList()
                                    },
                                    onFailure = { error ->
                                        errorMessage =
                                            error.localizedMessage
                                                ?: "No se pudo iniciar la conversación."
                                    }
                                )
                            }
                        }
                    }
                ) {
                    Text(
                        if (isCreatingConversation) {
                            "Buscando..."
                        } else {
                            "Continuar"
                        },
                        color = ChatAccent
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingConversation,
                    onClick = {
                        showNewConversation = false
                        errorMessage = ""
                    }
                ) {
                    Text("Cancelar", color = ChatSilver)
                }
            }
        )
    }

    if (showThemePicker && selectedConversation != null) {
        val conversationId = selectedConversation!!.conversationId

        AlertDialog(
            onDismissRequest = {
                showThemePicker = false
            },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Personalizar conversación",
                    color = ChatWhite,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        "Elige el estilo de esta conversación.",
                        color = ChatSilver,
                                                fontSize = 12.sp
                    )
                                        themes.forEach { theme ->
                        val selected =
                            contactThemes[conversationId]?.name == theme.name ||
                                (
                                    contactThemes[conversationId] == null &&
                                        theme.name == themes.first().name
                                )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) {
                                        ChatCharcoal
                                    } else {
                                        ChatGraphite
                                    }
                                )
                                .clickable {
                                    contactThemes[conversationId] = theme
                                    showThemePicker = false
                                }
                                .padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(39.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(theme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .size(10.dp, 17.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(theme.receivedBubble)
                                    )

                                    Box(
                                        Modifier
                                            .size(10.dp, 17.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(theme.sentBubble)
                                    )
                                }
                            }

                            Spacer(Modifier.width(12.dp))

                            Text(
                                theme.name,
                                color = ChatWhite,
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp
                            )

                            if (selected) {
                                Text(
                                    "✓",
                                    color = ChatAccent,
                                    fontSize = 18.sp
                                )
                            }
                        }
                    }

                    TextButton(
                        onClick = {
                            contactThemes.remove(conversationId)
                            showThemePicker = false
                        }
                    ) {
                        Text(
                            "Restaurar tema original",
                            color = ChatSilver
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showThemePicker = false
                    }
                ) {
                    Text("Cerrar", color = ChatAccent)
                }
            }
        )
    }

    if (showStickerPanel && selectedConversation != null) {
        ModalBottomSheet(
            onDismissRequest = {
                showStickerPanel = false
            },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = false
            ),
            containerColor = ChatGraphite,
            contentColor = ChatWhite,
            tonalElevation = 0.dp
        ) {
            LiraStickerPanel(
                modifier = Modifier.fillMaxWidth(),
                stickers = emptyList(),
                onClose = {
                    showStickerPanel = false
                },
                onCreateSticker = {
                    showStickerPanel = false
                    showStickerCreator = true
                },
                onStickerSelected = { sticker ->
                    val conversationId =
                        selectedConversation?.conversationId

                    if (!isSendingSticker) {
                        if (conversationId.isNullOrBlank()) {
                            errorMessage =
                                "No hay una conversación activa."
                        } else {
                            isSendingSticker = true
                            errorMessage = ""

                            LiraStickerChatSender.sendSticker(
                                context = context,
                                conversationId = conversationId,
                                stickerId = sticker.id
                            ) { result ->
                                isSendingSticker = false

                                result.fold(
                                    onSuccess = { sentMessage ->
                                        if (
                                            selectedConversation
                                                ?.conversationId == conversationId
                                        ) {
                                            messages = messages + sentMessage
                                            messageRefreshCounter++
                                        }
                                        showStickerPanel = false
                                    },
                                    onFailure = { error ->
                                        errorMessage =
                                            error.localizedMessage
                                                ?: "No se pudo enviar el sticker."
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    }

    if (showStickerCreator && selectedConversation != null) {
        Dialog(
            onDismissRequest = {
                showStickerCreator = false
                showStickerPanel = true
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false
            )
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = ChatBlack
            ) {
                LiraStickerScreen(
                    onBack = {
                        showStickerCreator = false
                        showStickerPanel = true
                    }
                )
            }
        }
    }

    if (showChatOptions) {
        AlertDialog(
            onDismissRequest = {
                showChatOptions = false
            },
            containerColor = ChatGraphite,
            title = {
                Text("Opciones del chat", color = ChatWhite)
            },
            text = {
                Column {
                    TextButton(
                        onClick = {
                            showChatOptions = false
                            showThemePicker = true
                        }
                    ) {
                        Text(
                            "Personalizar fondo y colores",
                            color = ChatWhite
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showChatOptions = false
                    }
                ) {
                    Text("Listo", color = ChatAccent)
                }
            }
        )
    }
        }
        @Composable
private fun PrivateConversationItem(
    conversation: LiraPrivateConversation,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleArchive: () -> Unit
) {
    var menuExpanded by remember(conversation.conversationId) {
        mutableStateOf(false)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ContactAvatar(
            initial = conversation.participantName.firstOrNull()?.uppercase() ?: "U"
        )

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conversation.participantName,
                    color = ChatWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )

                Text(
                    formatChatTime(conversation.lastMessageAt),
                    color = ChatMuted,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(5.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conversation.lastMessage.ifBlank {
                        "@${conversation.participantLiraId}"
                    },
                    color = ChatSilver,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )

                if (conversation.isUnread) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(ChatSilver)
                    )
                }

                if (conversation.isFavorite) {
                    Text(" ★", color = ChatSilver, fontSize = 11.sp)
                }
            }
        }

        Box {
            Text(
                "⋮",
                color = ChatSilver,
                fontSize = 22.sp,
                modifier = Modifier
                    .clickable { menuExpanded = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = ChatGraphite
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (conversation.isFavorite) {
                                "Quitar de favoritos"
                            } else {
                                "Añadir a favoritos"
                            },
                            color = ChatWhite
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleFavorite()
                    }
                )

                DropdownMenuItem(
                    text = {
                        Text(
                            if (conversation.isArchived) {
                                "Desarchivar"
                            } else {
                                "Archivar"
                            },
                            color = ChatWhite
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleArchive()
                    }
                )
            }
        }
    }

    HorizontalDivider(
        color = ChatCharcoal.copy(alpha = 0.45f),
        thickness = 0.6.dp
    )
}

@Composable
private fun ContactAvatar(
    initial: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(47.dp)
            .background(ChatCharcoal, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initial,
            color = ChatWhite,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun PrivateMessageItem(
    message: LiraPrivateMessage,
    mine: Boolean,
    theme: ChatTheme
) {
    LiraPrivateMessageBubble(
        message = message,
        mine = mine,
        sentBubble = theme.sentBubble,
        receivedBubble = theme.receivedBubble
    )
}

@Composable
private fun ChatGroupIcon() {
    Canvas(Modifier.size(21.dp)) {
        val stroke = 1.8.dp.toPx()

        drawCircle(
            ChatWhite,
            size.minDimension * 0.13f,
            Offset(size.width * 0.36f, size.height * 0.30f),
            style = Stroke(stroke)
        )

        drawCircle(
            ChatWhite,
            size.minDimension * 0.11f,
            Offset(size.width * 0.70f, size.height * 0.36f),
            style = Stroke(stroke)
        )

        drawArc(
            ChatWhite,
            200f,
            140f,
            false,
            Offset(size.width * 0.08f, size.height * 0.42f),
            Size(size.width * 0.58f, size.height * 0.52f),
            style = Stroke(stroke)
        )

        drawArc(
            ChatWhite,
            200f,
            140f,
            false,
            Offset(size.width * 0.43f, size.height * 0.46f),
            Size(size.width * 0.48f, size.height * 0.46f),
            style = Stroke(stroke)
        )
    }
}

@Composable
private fun ChatStickerIcon(modifier: Modifier = Modifier) {
    Canvas(modifier.size(25.dp)) {
        val stroke = 1.8.dp.toPx()

        drawRoundRect(
            ChatSilver,
            Offset(size.width * 0.12f, size.height * 0.12f),
            Size(size.width * 0.76f, size.height * 0.76f),
            CornerRadius(6.dp.toPx()),
            style = Stroke(stroke)
        )

        drawCircle(
            ChatSilver,
            size.minDimension * 0.035f,
            Offset(size.width * 0.39f, size.height * 0.42f)
        )

        drawCircle(
            ChatSilver,
            size.minDimension * 0.035f,
            Offset(size.width * 0.62f, size.height * 0.42f)
        )

        drawArc(
            ChatSilver,
            15f,
            150f,
            false,
            Offset(size.width * 0.34f, size.height * 0.42f),
            Size(size.width * 0.34f, size.height * 0.30f),
            style = Stroke(stroke)
        )
    }
}

@Composable
private fun ChatCameraIcon(
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp
) {
    Canvas(modifier.size(iconSize)) {
        val stroke = 1.9.dp.toPx()

        drawRoundRect(
            ChatWhite,
            Offset(size.width * 0.08f, size.height * 0.25f),
            Size(size.width * 0.62f, size.height * 0.52f),
            CornerRadius(3.dp.toPx()),
            style = Stroke(stroke)
        )

        drawCircle(
            ChatWhite,
            size.minDimension * 0.13f,
            Offset(size.width * 0.39f, size.height * 0.51f),
            style = Stroke(stroke)
        )

        val lens = Path().apply {
            moveTo(size.width * 0.72f, size.height * 0.38f)
            lineTo(size.width * 0.94f, size.height * 0.25f)
            lineTo(size.width * 0.94f, size.height * 0.76f)
            lineTo(size.width * 0.72f, size.height * 0.63f)
            close()
        }

        drawPath(
            lens,
            ChatWhite,
            style = Stroke(stroke)
        )
    }
}

@Composable
private fun ChatPhoneIcon(
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp
) {
    Canvas(modifier.size(iconSize)) {
        val stroke = 2.dp.toPx()
        val phone = Path().apply {
            moveTo(size.width * 0.25f, size.height * 0.12f)
            cubicTo(
                size.width * 0.16f, size.height * 0.08f,
                size.width * 0.09f, size.height * 0.17f,
                size.width * 0.12f, size.height * 0.28f
            )
            cubicTo(
                size.width * 0.22f, size.height * 0.58f,
                size.width * 0.42f, size.height * 0.78f,
                size.width * 0.72f, size.height * 0.88f
            )
            cubicTo(
                size.width * 0.83f, size.height * 0.91f,
                size.width * 0.92f, size.height * 0.84f,
                size.width * 0.88f, size.height * 0.74f
            )
            lineTo(size.width * 0.72f, size.height * 0.61f)
            lineTo(size.width * 0.58f, size.height * 0.72f)
            cubicTo(
                size.width * 0.43f, size.height * 0.65f,
                size.width * 0.35f, size.height * 0.57f,
                size.width * 0.28f, size.height * 0.42f
            )
            lineTo(size.width * 0.39f, size.height * 0.28f)
            close()
        }
        drawPath(phone, ChatWhite, style = Stroke(stroke))
    }
}

@Composable
private fun ChatMicrophoneIcon(modifier: Modifier = Modifier) {
    Canvas(modifier.size(23.dp)) {
        val stroke = 2.dp.toPx()

        drawRoundRect(
            ChatWhite,
            Offset(size.width * 0.38f, size.height * 0.08f),
            Size(size.width * 0.24f, size.height * 0.48f),
            CornerRadius(size.width * 0.12f),
            style = Stroke(stroke)
        )

        drawArc(
            ChatWhite,
            0f,
            180f,
            false,
            Offset(size.width * 0.20f, size.height * 0.27f),
            Size(size.width * 0.60f, size.height * 0.52f),
            style = Stroke(stroke)
        )

        drawLine(
            ChatWhite,
            Offset(size.width * 0.50f, size.height * 0.78f),
            Offset(size.width * 0.50f, size.height * 0.94f),
            stroke
        )

        drawLine(
            ChatWhite,
            Offset(size.width * 0.34f, size.height * 0.94f),
            Offset(size.width * 0.66f, size.height * 0.94f),
            stroke
        )
    }
}

@Composable
private fun ChatSendIcon() {
    Canvas(Modifier.size(23.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.10f, size.height * 0.48f)
            lineTo(size.width * 0.90f, size.height * 0.10f)
            lineTo(size.width * 0.61f, size.height * 0.90f)
            lineTo(size.width * 0.47f, size.height * 0.57f)
            close()
        }

        drawPath(
            path,
            Color.White,
            style = Stroke(2.dp.toPx())
        )
    }
}

private fun formatChatTime(value: String?): String {
    if (value.isNullOrBlank()) {
        return ""
    }

    return try {
        val timePart = value.substringAfter("T")
        timePart.take(5)
    } catch (_: Exception) {
        ""
    }
}
                  
