package com.lira.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateChatsScreen(
    onBack: () -> Unit = {},
    onOpenGroups: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    val themes = remember {
        listOf(
            ChatTheme(
                "Negro",
                Color(0xFF08090B),
                Color(0xFF34373D),
                Color(0xFF202329)
            ),
            ChatTheme(
                "Grafito",
                Color(0xFF17191D),
                Color(0xFF41454D),
                Color(0xFF292C32)
            ),
            ChatTheme(
                "Gris oscuro",
                Color(0xFF22252A),
                Color(0xFF50545C),
                Color(0xFF34383F)
            )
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
    var recipientLiraId by remember { mutableStateOf("") }

    var replyMessage by remember {
        mutableStateOf<LiraPrivateMessage?>(null)
    }
    var editingMessage by remember {
        mutableStateOf<LiraPrivateMessage?>(null)
    }
    var pendingDeleteMessage by remember {
        mutableStateOf<LiraPrivateMessage?>(null)
    }

    var showFilterMenu by remember { mutableStateOf(false) }
    var showNewConversation by remember { mutableStateOf(false) }
    var showChatOptions by remember { mutableStateOf(false) }
    var showThemePicker by remember { mutableStateOf(false) }
    var showVoiceNoteComposer by remember { mutableStateOf(false) }
    var showStickerPanel by remember { mutableStateOf(false) }
    var activeStickerMessageId by remember { mutableStateOf<String?>(null) }
    var showStickerCreator by remember { mutableStateOf(false) }

    var isLoadingConversations by remember { mutableStateOf(false) }
    var isLoadingMessages by remember { mutableStateOf(false) }
    var isSendingMessage by remember { mutableStateOf(false) }
    var isSendingVoiceNote by remember { mutableStateOf(false) }
    var isCreatingConversation by remember { mutableStateOf(false) }
    var isDeletingMessage by remember { mutableStateOf(false) }

    var errorMessage by remember { mutableStateOf("") }
    var infoMessage by remember { mutableStateOf("") }

    var refreshCounter by remember { mutableIntStateOf(0) }
    var messageRefreshCounter by remember { mutableIntStateOf(0) }

    val activeTheme = selectedConversation?.let {
        contactThemes[it.conversationId]
    } ?: themes.first()

    fun loadConversations() {
        if (currentUid.isBlank()) {
            errorMessage = "No se encontró una sesión activa."
            return
        }

        isLoadingConversations = true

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
                onFailure = {
                    errorMessage = it.localizedMessage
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
                        if (it.conversationId == updated.conversationId) {
                            updated
                        } else {
                            it
                        }
                    }

                    if (
                        selectedConversation?.conversationId ==
                        updated.conversationId
                    ) {
                        selectedConversation = updated
                    }
                },
                onFailure = {
                    errorMessage = it.localizedMessage
                        ?: "No se pudieron guardar las preferencias."
                }
            )
        }
    }

    fun loadMessages(conversationId: String) {
        isLoadingMessages = true

        LiraPrivateChatApi.getMessages(
            conversationId = conversationId,
            limit = 50
        ) { result ->
            isLoadingMessages = false

            result.fold(
                onSuccess = { page ->
                    if (
                        selectedConversation?.conversationId ==
                        conversationId
                    ) {
                        messages = page.messages
                    }

                    val conversation = selectedConversation

                    if (
                        conversation?.conversationId == conversationId &&
                        conversation.isUnread
                    ) {
                        updateConversationPreference(
                            conversation,
                            markRead = true
                        )
                    }
                },
                onFailure = {
                    errorMessage = it.localizedMessage
                        ?: "No se pudieron cargar los mensajes."
                }
            )
        }
    }

    fun sendCurrentText() {
        val conversation = selectedConversation ?: return
        val cleanText = messageText.trim()

        if (cleanText.isEmpty() || isSendingMessage) return

        isSendingMessage = true
        errorMessage = ""

        val editing = editingMessage
        val replying = replyMessage

        val callback: (Result<LiraPrivateMessage>) -> Unit = { result ->
            isSendingMessage = false

            result.fold(
                onSuccess = { saved ->
                    messages = if (editing != null) {
                        messages.map {
                            if (it.messageId == saved.messageId) {
                                saved
                            } else {
                                it
                            }
                        }
                    } else {
                        messages + saved
                    }

                    messageText = ""
                    editingMessage = null
                    replyMessage = null
                    refreshCounter++
                },
                onFailure = {
                    errorMessage = it.localizedMessage
                        ?: "No se pudo guardar el mensaje."
                }
            )
        }

        when {
            editing != null -> {
                LiraPrivateChatApi.editMessage(
                    conversationId = conversation.conversationId,
                    messageId = editing.messageId,
                    newText = cleanText,
                    callback = callback
                )
            }

            replying != null -> {
                LiraPrivateChatApi.sendMessageWithReply(
                    conversationId = conversation.conversationId,
                    message = cleanText,
                    replyToMessageId = replying.messageId,
                    callback = callback
                )
            }

            else -> {
                LiraPrivateChatApi.sendMessage(
                    conversationId = conversation.conversationId,
                    message = cleanText,
                    callback = callback
                )
            }
        }
    }

    fun deleteSelectedMessage(forEveryone: Boolean) {
        val conversation = selectedConversation ?: return
        val message = pendingDeleteMessage ?: return

        if (isDeletingMessage) return

        isDeletingMessage = true

        val callback: (Result<Unit>) -> Unit = { result ->
            isDeletingMessage = false

            result.fold(
                onSuccess = {
                    messages = messages.filterNot {
                        it.messageId == message.messageId
                    }
                    pendingDeleteMessage = null
                },
                onFailure = {
                    errorMessage = it.localizedMessage
                        ?: "No se pudo eliminar el mensaje."
                }
            )
        }

        if (forEveryone) {
            LiraPrivateChatApi.deleteMessageForEveryone(
                conversation.conversationId,
                message.messageId,
                callback
            )
        } else {
            LiraPrivateChatApi.deleteMessageForMe(
                conversation.conversationId,
                message.messageId,
                callback
            )
        }
    }
        LaunchedEffect(refreshCounter) {
        loadConversations()
    }

    LaunchedEffect(
        selectedConversation?.conversationId,
        messageRefreshCounter
    ) {
        activeStickerMessageId = null
        val conversationId = selectedConversation?.conversationId

        if (conversationId == null) {
            messages = emptyList()
        } else {
            messages = emptyList()
            loadMessages(conversationId)
        }
    }

    val filteredConversations = conversations.filter { conversation ->
        val query = searchText.trim().removePrefix("@")

        val matchesSearch =
            conversation.participantName.contains(
                searchText,
                ignoreCase = true
            ) ||
                conversation.participantLiraId.contains(
                    query,
                    ignoreCase = true
                )

        val matchesFilter = when (selectedFilter) {
            "Favoritos" ->
                conversation.isFavorite && !conversation.isArchived

            "No leídos" ->
                conversation.isUnread && !conversation.isArchived

            "Archivados" ->
                conversation.isArchived

            else ->
                !conversation.isArchived
        }

        matchesSearch && matchesFilter
    }
            if (showStickerCreator) {
        LiraStickerScreen(
            onBack = {
                showStickerCreator = false
            }
        )
    } else if (selectedConversation == null) {
        ConversationListScreen(
            conversations = filteredConversations,
            searchText = searchText,
            selectedFilter = selectedFilter,
            isLoading = isLoadingConversations,
            errorMessage = errorMessage,
            showFilterMenu = showFilterMenu,
            onBack = onBack,
            onSearchChange = {
                searchText = it
            },
            onOpenGroups = onOpenGroups,
            onRefresh = {
                refreshCounter++
            },
            onFilterMenuChange = {
                showFilterMenu = it
            },
            onFilterSelected = {
                selectedFilter = it
            },
            onNewConversation = {
                recipientLiraId = ""
                errorMessage = ""
                infoMessage = ""
                showNewConversation = true
            },
            onConversationSelected = {
                selectedConversation = it
                messageText = ""
                replyMessage = null
                editingMessage = null
                showVoiceNoteComposer = false
                errorMessage = ""
            },
            onFavorite = {
                updateConversationPreference(
                    it,
                    isFavorite = !it.isFavorite
                )
            },
            onArchive = {
                updateConversationPreference(
                    it,
                    isArchived = !it.isArchived
                )
            }
        )
    } else {
        val contact = selectedConversation!!

        PrivateChatConversationScreen(
            contact = contact,
            messages = messages,
            currentUid = currentUid,
            theme = activeTheme,
            activeStickerMessageId = activeStickerMessageId,
            onStickerTap = { message ->
                activeStickerMessageId =
                    if (activeStickerMessageId == message.messageId) null
                    else message.messageId
            },
            messageText = messageText,
            isLoading = isLoadingMessages,
            isSending = isSendingMessage,
            errorMessage = errorMessage,
            replyMessage = replyMessage,
            editingMessage = editingMessage,
            showVoiceNoteComposer = showVoiceNoteComposer,
            isSendingVoiceNote = isSendingVoiceNote,
            onBack = {
                selectedConversation = null
                activeStickerMessageId = null
                messageText = ""
                replyMessage = null
                editingMessage = null
                showVoiceNoteComposer = false
                showChatOptions = false
                showThemePicker = false
                errorMessage = ""
                refreshCounter++
            },
            onOpenProfile = {
                val id = contact.participantLiraId
                    .trim()
                    .removePrefix("@")
                if (id.isNotBlank()) onOpenProfile(id)
            },
            onVideoCall = {
                context.startActivity(
                    PrivateCallActivity.createOutgoingIntent(
                        context,
                        contact.conversationId,
                        "video",
                        contact.participantName,
                        contact.participantPhotoUrl.orEmpty(),
                        contact.participantLiraId
                    )
                )
            },
            onAudioCall = {
                context.startActivity(
                    PrivateCallActivity.createOutgoingIntent(
                        context,
                        contact.conversationId,
                        "audio",
                        contact.participantName,
                        contact.participantPhotoUrl.orEmpty(),
                        contact.participantLiraId
                    )
                )
            },
            onOptions = {
                showChatOptions = true
            },
            onMessageChange = {
                messageText = it
            },
            onSend = {
                sendCurrentText()
            },
            onOpenStickers = {
                showStickerPanel = true
            },
            onStartVoiceNote = {
                showVoiceNoteComposer = true
            },
            onReply = {
                replyMessage = it
                editingMessage = null
            },
            onCopy = {
                clipboard.setText(AnnotatedString(it.text))
            },
            onEdit = {
                editingMessage = it
                replyMessage = null
                messageText = it.text
            },
            onDelete = {
                pendingDeleteMessage = it
            },
            onClearComposer = {
                messageText = ""
                replyMessage = null
                editingMessage = null
            },
            onVoiceNoteCancel = {
                if (!isSendingVoiceNote) showVoiceNoteComposer = false
            },
            onVoiceNoteSending = {
                isSendingVoiceNote = it
            },
            onVoiceNoteSent = { sent ->
                messages = messages + sent
                showVoiceNoteComposer = false
                isSendingVoiceNote = false
                refreshCounter++
            },
            onVoiceNoteError = {
                errorMessage = it
            },
            onMediaSent = { sent ->
                if (selectedConversation?.conversationId == contact.conversationId) {
                    messages = messages + sent
                }
                refreshCounter++
            }
        )
    }

    if (showStickerPanel && selectedConversation != null && !showStickerCreator) {
        ModalBottomSheet(
            onDismissRequest = { showStickerPanel = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
            containerColor = ChatGraphite,
            contentColor = ChatWhite,
            tonalElevation = 0.dp
        ) {
            LiraStickerPanel(
                stickers = emptyList(),
                modifier = Modifier.fillMaxWidth(),
                onClose = { showStickerPanel = false },
                onCreateSticker = {
                    showStickerPanel = false
                    showStickerCreator = true
                },
                onStickerSelected = { sticker ->
                    val conversation = selectedConversation
                    if (conversation != null && !isSendingMessage) {
                        showStickerPanel = false
                        isSendingMessage = true
                        LiraStickerChatSender.sendSticker(
                            context = context,
                            conversationId = conversation.conversationId,
                            stickerId = sticker.id
                        ) { result ->
                            isSendingMessage = false
                            result.fold(
                                onSuccess = { sent ->
                                    if (selectedConversation?.conversationId == conversation.conversationId) {
                                        messages = messages + sent
                                    }
                                    refreshCounter++
                                },
                                onFailure = {
                                    errorMessage = it.localizedMessage ?: "No se pudo enviar el sticker."
                                }
                            )
                        }
                    }
                }
            )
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
                    color = ChatWhite
                )
            },
            text = {
                Column {
                    Text(
                        "Escribe el identificador LIRA de la persona.",
                        color = ChatSilver,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = recipientLiraId,
                        onValueChange = {
                            recipientLiraId = it.take(80)
                        },
                        singleLine = true,
                        placeholder = {
                            Text("@usuario")
                        },
                        enabled = !isCreatingConversation,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = ChatWhite,
                            unfocusedTextColor = ChatWhite,
                            focusedBorderColor = ChatSilver,
                            unfocusedBorderColor = ChatMuted,
                            cursorColor = ChatWhite
                        )
                    )

                    if (infoMessage.isNotBlank()) {
                        Text(
                            infoMessage,
                            color = ChatSilver,
                            fontSize = 12.sp
                        )
                    }

                    if (errorMessage.isNotBlank()) {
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
                    enabled = !isCreatingConversation &&
                        recipientLiraId
                            .trim()
                            .removePrefix("@")
                            .isNotBlank(),
                    onClick = {
                        val target = recipientLiraId
                            .trim()
                            .removePrefix("@")

                        isCreatingConversation = true
                        errorMessage = ""
                        infoMessage = ""

                        LiraPrivateChatApi.createConversation(target) { result ->
                            isCreatingConversation = false

                            result.fold(
                                onSuccess = { conversation ->
                                    showNewConversation = false
                                    recipientLiraId = ""

                                    conversations = listOf(conversation) +
                                        conversations.filterNot {
                                            it.conversationId ==
                                                conversation.conversationId
                                        }

                                    selectedConversation = conversation
                                    refreshCounter++
                                },
                                onFailure = {
                                    errorMessage = it.localizedMessage
                                        ?: "No se pudo crear la conversación."
                                }
                            )
                        }
                    }
                ) {
                    if (isCreatingConversation) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(17.dp),
                            color = ChatWhite,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            "Crear",
                            color = ChatWhite
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingConversation,
                    onClick = {
                        showNewConversation = false
                    }
                ) {
                    Text(
                        "Cancelar",
                        color = ChatSilver
                    )
                }
            }
        )
    }
        val activeConversationId = selectedConversation?.conversationId

    if (
        showThemePicker &&
        activeConversationId != null
    ) {
        AlertDialog(
            onDismissRequest = {
                showThemePicker = false
            },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Personalizar conversación",
                    color = ChatWhite
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    themes.forEach { theme ->
                        val selected =
                            contactThemes[activeConversationId]?.name ==
                                theme.name ||
                                (
                                    contactThemes[activeConversationId] == null &&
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
                                    contactThemes[activeConversationId] = theme
                                    showThemePicker = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                                                    ) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(theme.background)
                            )

                            Spacer(Modifier.width(12.dp))

                            Text(
                                theme.name,
                                color = ChatWhite,
                                modifier = Modifier.weight(1f)
                            )

                            if (selected) {
                                Text(
                                    "✓",
                                    color = ChatWhite
                                )
                            }
                        }
                    }

                    TextButton(
                        onClick = {
                            contactThemes.remove(activeConversationId)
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
                    Text(
                        "Cerrar",
                        color = ChatWhite
                    )
                }
            }
        )
    }

    if (
        showChatOptions &&
        selectedConversation != null
    ) {
        AlertDialog(
            onDismissRequest = {
                showChatOptions = false
            },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Opciones del chat",
                    color = ChatWhite
                )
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

                    TextButton(
                        onClick = {
                            val conversation =
                                selectedConversation ?: return@TextButton

                            updateConversationPreference(
                                conversation,
                                isFavorite = !conversation.isFavorite
                            )

                            showChatOptions = false
                        }
                    ) {
                        Text(
                            if (
                                selectedConversation?.isFavorite == true
                            ) {
                                "Quitar de favoritos"
                            } else {
                                "Añadir a favoritos"
                            },
                            color = ChatWhite
                        )
                    }

                    TextButton(
                        onClick = {
                            val conversation =
                                selectedConversation ?: return@TextButton

                            updateConversationPreference(
                                conversation,
                                isArchived = !conversation.isArchived
                            )

                            selectedConversation = null
                            showChatOptions = false
                        }
                    ) {
                        Text(
                            "Archivar conversación",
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
                    Text(
                        "Cerrar",
                        color = ChatWhite
                    )
                }
            }
        )
    }

    if (pendingDeleteMessage != null) {
        val message = pendingDeleteMessage!!
        val canDeleteForEveryone =
            message.senderUid == currentUid

        AlertDialog(
            onDismissRequest = {
                if (!isDeletingMessage) {
                    pendingDeleteMessage = null
                }
            },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Eliminar mensaje",
                    color = ChatWhite
                )
            },
            text = {
                Text(
                    "¿Quieres eliminar este mensaje de la conversación?",
                    color = ChatSilver
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isDeletingMessage,
                    onClick = {
                        deleteSelectedMessage(false)
                    }
                ) {
                    Text(
                        "Eliminar para mí",
                        color = ChatWhite
                    )
                }
            },
            dismissButton = {
                Row {
                    if (canDeleteForEveryone) {
                        TextButton(
                            enabled = !isDeletingMessage,
                            onClick = {
                                deleteSelectedMessage(true)
                            }
                        ) {
                            Text(
                                "Para todos",
                                color = ChatError
                            )
                        }
                    }

                    TextButton(
                        enabled = !isDeletingMessage,
                        onClick = {
                            pendingDeleteMessage = null
                        }
                    ) {
                        Text(
                            "Cancelar",
                            color = ChatSilver
                        )
                    }
                }
            }
        )
    }
}

@Composable
private fun ConversationListScreen(
    conversations: List<LiraPrivateConversation>,
    searchText: String,
    selectedFilter: String,
    isLoading: Boolean,
    errorMessage: String,
    showFilterMenu: Boolean,
    onBack: () -> Unit,
    onSearchChange: (String) -> Unit,
    onOpenGroups: () -> Unit,
    onRefresh: () -> Unit,
    onFilterMenuChange: (Boolean) -> Unit,
    onFilterSelected: (String) -> Unit,
    onNewConversation: () -> Unit,
    onConversationSelected: (LiraPrivateConversation) -> Unit,
    onFavorite: (LiraPrivateConversation) -> Unit,
    onArchive: (LiraPrivateConversation) -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(ChatBlack)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 18.dp,
                    vertical = 16.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "‹",
                color = ChatWhite,
                fontSize = 30.sp,
                modifier = Modifier.clickable(onClick = onBack)
            )

            Spacer(Modifier.width(12.dp))

            Text(
                "Mensajes",
                color = ChatWhite,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )

            ChatRefreshIcon(
                modifier = Modifier.size(22.dp).clickable(onClick = onRefresh)
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(25.dp))
                    .background(ChatGraphite)
                    .padding(
                        horizontal = 13.dp,
                        vertical = 14.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChatSearchIcon(modifier = Modifier.size(19.dp))

                Spacer(Modifier.width(8.dp))

                BasicTextField(
                    value = searchText,
                    onValueChange = onSearchChange,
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

            TextButton(
                onClick = onOpenGroups
            ) {
                Text(
                    "Grupos",
                    color = ChatWhite
                )
            }

            Box {
                Box(
                    Modifier
                        .size(43.dp)
                        .clip(CircleShape)
                        .background(ChatCharcoal)
                        .clickable {
                            onFilterMenuChange(true)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "+",
                        color = ChatWhite,
                        fontSize = 26.sp
                    )
                }

                DropdownMenu(
                    expanded = showFilterMenu,
                    onDismissRequest = {
                        onFilterMenuChange(false)
                    },
                    containerColor = ChatGraphite
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Nueva conversación",
                                color = ChatWhite
                            )
                        },
                        onClick = {
                            onFilterMenuChange(false)
                            onNewConversation()
                        }
                    )

                    HorizontalDivider(
                        color = ChatCharcoal
                    )

                    listOf(
                        "Todos",
                        "Favoritos",
                        "No leídos",
                        "Archivados"
                    ).forEach { filter ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (selectedFilter == filter) {
                                        "✓  $filter"
                                    } else {
                                        filter
                                    },
                                    color = ChatWhite
                                )
                            },
                            onClick = {
                                onFilterSelected(filter)
                                onFilterMenuChange(false)
                            }
                        )
                    }
                }
            }
        }

        if (errorMessage.isNotBlank()) {
            Text(
                errorMessage,
                color = ChatError,
                fontSize = 12.sp,
                modifier = Modifier.padding(
                    horizontal = 17.dp,
                    vertical = 8.dp
                )
            )
        }

        when {
            isLoading && conversations.isEmpty() -> {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = ChatWhite
                    )
                }
            }

            conversations.isEmpty() -> {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No hay conversaciones en esta sección.",
                        color = ChatSilver,
                        textAlign = TextAlign.Center
                    )
                }
            }

            else -> {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        horizontal = 14.dp,
                        vertical = 8.dp
                    )
                ) {
                    items(
                        conversations,
                        key = { it.conversationId }
                    ) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            onClick = {
                                onConversationSelected(conversation)
                            },
                            onFavorite = {
                                onFavorite(conversation)
                            },
                            onArchive = {
                                onArchive(conversation)
                            }
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun ConversationRow(
    conversation: LiraPrivateConversation,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    onArchive: () -> Unit
) {
    var menuExpanded by remember(conversation.conversationId) {
        mutableStateOf(false)
    }

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(
                    horizontal = 5.dp,
                    vertical = 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ContactAvatar(
                initial = conversation.participantName
                    .firstOrNull()
                    ?.uppercase() ?: "U"
            )

            Spacer(Modifier.width(12.dp))

            Column(
                Modifier.weight(1f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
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

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                        Text(
                            " ★",
                            color = ChatSilver,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Box {
                Text(
                    "⋮",
                    color = ChatSilver,
                    fontSize = 22.sp,
                    modifier = Modifier
                        .clickable {
                            menuExpanded = true
                        }
                        .padding(
                            horizontal = 9.dp,
                            vertical = 5.dp
                        )
                )

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = {
                        menuExpanded = false
                    },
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
                            onFavorite()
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
                            onArchive()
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
}

@Composable
private fun PrivateChatConversationScreen(
    contact: LiraPrivateConversation,
    messages: List<LiraPrivateMessage>,
    currentUid: String,
    theme: ChatTheme,
    activeStickerMessageId: String?,
    onStickerTap: (LiraPrivateMessage) -> Unit,
    messageText: String,
    isLoading: Boolean,
    isSending: Boolean,
    errorMessage: String,
    repl
                        vertical = 8.dp
                )
            )
        }

        when {
            isLoading && conversations.isEmpty() -> {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = ChatWhite
                    )
                }
            }

            conversations.isEmpty() -> {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No hay conversaciones en esta sección.",
                        color = ChatSilver,
                        textAlign = TextAlign.Center
                    )
                }
            }

            else -> {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        horizontal = 14.dp,
                        vertical = 8.dp
                    )
                ) {
                    items(
                        conversations,
                        key = { it.conversationId }
                    ) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            onClick = {
                                onConversationSelected(conversation)
                            },
                            onFavorite = {
                                onFavorite(conversation)
                            },
                            onArchive = {
                                onArchive(conversation)
                            }
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun ConversationRow(
    conversation: LiraPrivateConversation,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    onArchive: () -> Unit
) {
    var menuExpanded by remember(conversation.conversationId) {
        mutableStateOf(false)
    }

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(
                    horizontal = 5.dp,
                    vertical = 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ContactAvatar(
                initial = conversation.participantName
                    .firstOrNull()
                    ?.uppercase() ?: "U"
            )

            Spacer(Modifier.width(12.dp))

            Column(
                Modifier.weight(1f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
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

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                        Text(
                            " ★",
                            color = ChatSilver,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Box {
                Text(
                    "⋮",
                    color = ChatSilver,
                    fontSize = 22.sp,
                    modifier = Modifier
                        .clickable {
                            menuExpanded = true
                        }
                        .padding(
                            horizontal = 9.dp,
                            vertical = 5.dp
                        )
                )

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = {
                        menuExpanded = false
                    },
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
                            onFavorite()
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
                            onArchive()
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
}

@Composable
private fun PrivateChatConversationScreen(
    contact: LiraPrivateConversation,
    messages: List<LiraPrivateMessage>,
    currentUid: String,
    theme: ChatTheme,
    activeStickerMessageId: String?,
    onStickerTap: (LiraPrivateMessage) -> Unit,
    messageText: String,
    isLoading: Boolean,
    isSending: Boolean,
    errorMessage: String,
    replyMessage: LiraPrivateMessage?,
    editingMessage: LiraPrivateMessage?,
    showVoiceNoteComposer: Boolean,
    isSendingVoiceNote: Boolean,
    onBack: () -> Unit,
    onOpenProfile: () -> Unit,
    onVideoCall: () -> Unit,
    onAudioCall: () -> Unit,
    onOptions: () -> Unit,
    onMessageChange: (String) -> Unit,
    onSend: () -> Unit,
    onOpenStickers: () -> Unit,
    onStartVoiceNote: () -> Unit,
    onReply: (LiraPrivateMessage) -> Unit,
    onCopy: (LiraPrivateMessage) -> Unit,
    onEdit: (LiraPrivateMessage) -> Unit,
    onDelete: (LiraPrivateMessage) -> Unit,
    onClearComposer: () -> Unit,
    onVoiceNoteCancel: () -> Unit,
    onVoiceNoteSending: (Boolean) -> Unit,
    onVoiceNoteSent: (LiraPrivateMessage) -> Unit,
    onVoiceNoteError: (String) -> Unit,
    onMediaSent: (LiraPrivateMessage) -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(theme.background)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(ChatBlack.copy(alpha = 0.96f))
                .padding(
                    horizontal = 11.dp,
                    vertical = 11.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "‹",
                color = ChatWhite,
                fontSize = 30.sp,
                modifier = Modifier.clickable(onClick = onBack)
            )

            Spacer(Modifier.width(8.dp))

            ContactAvatar(
                initial = contact.participantName
                    .firstOrNull()
                    ?.uppercase() ?: "U",
                modifier = Modifier.clickable(onClick = onOpenProfile)
            )

            Spacer(Modifier.width(10.dp))

            Column(
                Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenProfile)
            ) {
                Text(
                    contact.participantName,
                    color = ChatWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )

                Text(
                    if (contact.participantLiraId.isNotBlank()) {
                        "@${contact.participantLiraId.removePrefix("@")}"
                    } else {
                        "Cuenta LIRA"
                    },
                    color = ChatMuted,
                    fontSize = 11.sp
                )
            }

            ChatVideoCallIcon(
                modifier = Modifier.size(23.dp).clickable(onClick = onVideoCall).padding(2.dp)
            )
            Spacer(Modifier.width(15.dp))
            ChatPhoneCallIcon(
                modifier = Modifier.size(22.dp).clickable(onClick = onAudioCall).padding(2.dp)
            )
            Spacer(Modifier.width(15.dp))
            ChatMoreIcon(
                modifier = Modifier.size(22.dp).clickable(onClick = onOptions).padding(2.dp)
            )
        }

        if (errorMessage.isNotBlank()) {
            Text(
                errorMessage,
                color = ChatError,
                fontSize = 12.sp,
                modifier = Modifier.padding(
                    horizontal = 13.dp,
                    vertical = 6.dp
                )
            )
        }

        if (isLoading && messages.isEmpty()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = ChatWhite
                )
            }
        } else {
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    horizontal = 13.dp,
                    vertical = 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            "Esta conversación acaba de comenzar.",
                            color = ChatMuted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 30.dp)
                        )
                    }
                }

                items(
                    messages,
                    key = { it.messageId }
                ) { message ->
                    LiraPrivateMessageBubble(
                        message = message,
                        mine = message.senderUid == currentUid,
                        sentBubble = theme.sentBubble,
                        receivedBubble = theme.receivedBubble,
                        isStickerPlaying = activeStickerMessageId == message.messageId,
                        onStickerTap = { onStickerTap(message) },
                        onReply = {
                            onReply(message)
                        },
                        onCopy = {
                            onCopy(message)
                        },
                        onEdit = {
                            onEdit(message)
                        },
                        onDeleteForMe = {
                            onDelete(message)
                        },
                        onDeleteForEveryone = {
                            onDelete(message)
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
                        onVoiceNoteCancel()
                    }
                },
                onSend = { audioBytes, durationMs ->
                    onVoiceNoteSending(true)

                    LiraVoiceNotesApi.sendVoiceNote(
                        conversationId = contact.conversationId,
                        audioBytes = audioBytes,
                        durationMs = durationMs
                    ) { result ->
                        onVoiceNoteSending(false)

                        result.fold(
                            onSuccess = {
                                onVoiceNoteSent(it)
                            },
                            onFailure = {
                                onVoiceNoteError(
                                    it.localizedMessage
                                        ?: "No se pudo enviar la nota de voz."
                                )
                            }
                        )
                    }
                }
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(ChatBlack.copy(alpha = 0.97f))
                .navigationBarsPadding()
                .imePadding()
                .padding(
                    horizontal = 9.dp,
                    vertical = 9.dp
                )
        ) {
            if (
                replyMessage != null ||
                editingMessage != null
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ChatCharcoal)
                        .padding(
                            horizontal = 11.dp,
                            vertical = 8.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        Modifier.weight(1f)
                    ) {
                        Text(
                            if (editingMessage != null) {
                                "Editando mensaje"
                            } else {
                                "Respondiendo"
                            },
                            color = ChatWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Text(
                            (editingMessage ?: replyMessage)
                                ?.text.orEmpty(),
                            color = ChatSilver,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }

                    Text(
                        "×",
                        color = ChatWhite,
                        fontSize = 21.sp,
                        modifier = Modifier.clickable {
                            onClearComposer()
                        }
                    )
                }

                Spacer(Modifier.height(7.dp))
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChatStickerIcon(
                    modifier = Modifier.size(24.dp).clickable(onClick = onOpenStickers).padding(2.dp)
                )

                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(25.dp))
                        .background(ChatGraphite)
                        .padding(
                            horizontal = 13.dp,
                            vertical = 12.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = messageText,
                        onValueChange = {
                            if (it.length <= 4000) {
                                onMessageChange(it)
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

                    Spacer(Modifier.width(8.dp))

                    LiraPrivateMediaPreview(
                        conversationId = contact.conversationId,
                        enabled = !isSending,
                        onMessageSent = { sent ->
                            onMediaSent(sent)
                        },
                        onError = onVoiceNoteError
                    )
                }

                Spacer(Modifier.width(8.dp))

                if (messageText.isBlank()) {
                    ChatMicrophoneIcon(
                        modifier = Modifier
                            .size(24.dp)
                            .clickable {
                                if (!showVoiceNoteComposer && !isSendingVoiceNote) onStartVoiceNote()
                            }
                            .padding(2.dp)
                    )
                } else {
                    Box(
                        Modifier
                            .size(43.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSending) {
                                    ChatCharcoal
                                } else {
                                    ChatAccent
                                }
                            )
                            .clickable(
                                enabled = !isSending,
                                onClick = onSend
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(
                                Modifier.size(18.dp),
                                color = ChatWhite,
                                strokeWidth = 2.dp
                            )
                        } else {
                            ChatSendIcon(
                                modifier = Modifier.size(20.dp),
                                color = ChatBlack
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactAvatar(
    initial: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(ChatCharcoal),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initial,
            color = ChatWhite,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun formatChatTime(value: String?): String {
    if (value.isNullOrBlank()) return ""

    return try {
        value.substringAfter("T").take(5)
    } catch (_: Exception) {
        ""
    }
}

@Composable
private fun ChatRefreshIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.78f, size.height * 0.37f)
            lineTo(size.width * 0.78f, size.height * 0.12f)
            lineTo(size.width * 0.55f, size.height * 0.12f)
            moveTo(size.width * 0.78f, size.height * 0.12f)
            cubicTo(size.width * 0.98f, size.height * 0.35f, size.width * 0.94f, size.height * 0.70f, size.width * 0.66f, size.height * 0.84f)
            cubicTo(size.width * 0.37f, size.height * 0.98f, size.width * 0.08f, size.height * 0.77f, size.width * 0.10f, size.height * 0.47f)
            cubicTo(size.width * 0.11f, size.height * 0.25f, size.width * 0.27f, size.height * 0.12f, size.width * 0.43f, size.height * 0.12f)
        }
        drawPath(path, ChatSilver, style = Stroke(stroke))
    }
}

@Composable
private fun ChatSearchIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        drawCircle(
            ChatSilver,
            radius = size.minDimension * 0.30f,
            center = Offset(size.width * 0.42f, size.height * 0.40f),
            style = Stroke(stroke)
        )
        drawLine(
            ChatSilver,
            Offset(size.width * 0.63f, size.height * 0.63f),
            Offset(size.width * 0.91f, size.height * 0.91f),
            strokeWidth = stroke
        )
    }
}

@Composable
private fun ChatVideoCallIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        drawRoundRect(
            color = ChatWhite,
            topLeft = Offset(size.width * 0.08f, size.height * 0.22f),
            size = Size(size.width * 0.58f, size.height * 0.56f),
            cornerRadius = CornerRadius(3.dp.toPx()),
            style = Stroke(stroke)
        )
        val lens = Path().apply {
            moveTo(size.width * 0.70f, size.height * 0.39f)
            lineTo(size.width * 0.94f, size.height * 0.25f)
            lineTo(size.width * 0.94f, size.height * 0.75f)
            lineTo(size.width * 0.70f, size.height * 0.61f)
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
private fun ChatPhoneCallIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.25f, size.height * 0.12f)
            cubicTo(
                size.width * 0.14f,
                size.height * 0.17f,
                size.width * 0.14f,
                size.height * 0.31f,
                size.width * 0.22f,
                size.height * 0.47f
            )
            cubicTo(
                size.width * 0.34f,
                size.height * 0.69f,
                size.width * 0.54f,
                size.height * 0.86f,
                size.width * 0.75f,
                size.height * 0.88f
            )
            cubicTo(
                size.width * 0.91f,
                size.height * 0.89f,
                size.width * 0.94f,
                size.height * 0.75f,
                size.width * 0.86f,
                size.height * 0.65f
            )
            lineTo(size.width * 0.72f, size.height * 0.53f)
            lineTo(size.width * 0.57f, size.height * 0.65f)
            cubicTo(
                size.width * 0.46f,
                size.height * 0.60f,
                size.width * 0.37f,
                size.height * 0.50f,
                size.width * 0.34f,
                size.height * 0.39f
            )
            lineTo(size.width * 0.45f, size.height * 0.25f)
            lineTo(size.width * 0.34f, size.height * 0.12f)
            close()
        }
        drawPath(
            path,
            ChatWhite,
            style = Stroke(1.8.dp.toPx())
        )
    }
}

@Composable
private fun ChatMoreIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val radius = size.minDimension * 0.075f
        val centerX = size.width * 0.50f
        drawCircle(
            ChatWhite,
            radius,
            Offset(centerX, size.height * 0.20f)
        )
        drawCircle(
            ChatWhite,
            radius,
            Offset(centerX, size.height * 0.50f)
        )
        drawCircle(
            ChatWhite,
            radius,
            Offset(centerX, size.height * 0.80f)
        )
    }
}

@Composable
private fun ChatStickerIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        drawRoundRect(
            color = ChatSilver,
            topLeft = Offset(
                size.width * 0.10f,
                size.height * 0.10f
            ),
            size = Size(
                size.width * 0.80f,
                size.height * 0.80f
            ),
            cornerRadius = CornerRadius(5.dp.toPx()),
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
                val smile = Path().apply {
            moveTo(size.width * 0.34f, size.height * 0.58f)
            cubicTo(
                size.width * 0.42f,
                size.height * 0.75f,
                size.width * 0.61f,
                size.height * 0.75f,
                size.width * 0.69f,
                size.height * 0.58f
            )
        }
        drawPath(
            smile,
            ChatSilver,
            style = Stroke(stroke)
        )
    }
}

@Composable
private fun ChatMicrophoneIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        drawRoundRect(
            color = ChatWhite,
            topLeft = Offset(
                size.width * 0.36f,
                size.height * 0.08f
            ),
            size = Size(
                size.width * 0.28f,
                size.height * 0.52f
            ),
            cornerRadius = CornerRadius(8.dp.toPx()),
            style = Stroke(stroke)
        )
        val base = Path().apply {
            moveTo(size.width * 0.20f, size.height * 0.48f)
            cubicTo(
                size.width * 0.20f,
                size.height * 0.78f,
                size.width * 0.80f,
                size.height * 0.78f,
                size.width * 0.80f,
                size.height * 0.48f
            )
            moveTo(size.width * 0.50f, size.height * 0.78f)
            lineTo(size.width * 0.50f, size.height * 0.94f)
            moveTo(size.width * 0.34f, size.height * 0.94f)
            lineTo(size.width * 0.66f, size.height * 0.94f)
        }
        drawPath(
            base,
            ChatWhite,
            style = Stroke(stroke)
        )
    }
}

@Composable
private fun ChatSendIcon(
    modifier: Modifier = Modifier,
    color: Color = ChatBlack
) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.12f)
            lineTo(size.width * 0.90f, size.height * 0.50f)
            lineTo(size.width * 0.12f, size.height * 0.88f)
            lineTo(size.width * 0.28f, size.height * 0.53f)
            lineTo(size.width * 0.65f, size.height * 0.50f)
            lineTo(size.width * 0.28f, size.height * 0.47f)
            close()
        }
        drawPath(
            path,
            color
        )
    }
}
