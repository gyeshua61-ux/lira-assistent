
package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.snapshots.SnapshotStateList
import kotlinx.coroutines.launch

private val InformaticaBlack = Color(0xFF08090B)
private val InformaticaSurface = Color(0xFF15171B)
private val InformaticaSurfaceLight = Color(0xFF202329)
private val InformaticaWhite = Color(0xFFF0F1F3)
private val InformaticaMuted = Color(0xFFAEB3BC)
private val InformaticaBorder = Color(0xFF30343B)
private val InformaticaAccent = Color(0xFF7895FF)
private val InformaticaError = Color(0xFFFF7777)
private val InformaticaSuccess = Color(0xFF83CFA4)

@Composable
fun LiraInformaticaScreen(
    messages: SnapshotStateList<LiraChatMessage>,
    onBack: () -> Unit,
    onOpenProjects: () -> Unit,
    groupId: String = "",
    canManageGroup: Boolean = false,
    onOpenLive: () -> Unit = {}
) {
    var selectedSection by rememberSaveable {
        mutableStateOf("lira")
    }

    var draft by rememberSaveable {
        mutableStateOf("")
    }

    var isSending by remember {
        mutableStateOf(false)
    }

    var chatError by remember {
        mutableStateOf("")
    }

    var githubStatus by remember {
        mutableStateOf<LiraGitHubStatus?>(null)
    }

    var isLoadingGitHubStatus by remember {
        mutableStateOf(false)
    }

    var githubStatusError by remember {
        mutableStateOf("")
    }

    val messageListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(selectedSection) {
        if (selectedSection == "lira") {
            isLoadingGitHubStatus = true
            githubStatusError = ""

            LiraGitHubApi.getStatus { result ->
                isLoadingGitHubStatus = false

                result.fold(
                    onSuccess = { status ->
                        githubStatus = status
                        githubStatusError = ""
                    },
                    onFailure = { error ->
                        githubStatusError = error.localizedMessage
                            ?: "No se pudo consultar la conexión GitHub."
                    }
                )
            }
        }
    }

    LaunchedEffect(messages.size, isSending, selectedSection) {
        if (selectedSection == "lira" && messages.isNotEmpty()) {
            val targetIndex = if (isSending) {
                messages.size
            } else {
                messages.lastIndex
            }

            messageListState.animateScrollToItem(targetIndex)
        }
    }

    fun sendCurrentMessage() {
        val cleanMessage = draft.trim()

        if (cleanMessage.isBlank() || isSending) return

        if (cleanMessage.length > 10000) {
            chatError = "El mensaje supera el límite de 10.000 caracteres."
            return
        }

        val history = messages.toList().takeLast(30)

        messages.add(
            LiraChatMessage(
                role = "user",
                content = cleanMessage
            )
        )

        while (messages.size > 60) {
            messages.removeAt(0)
        }

        draft = ""
        chatError = ""
        isSending = true

        LiraApiClient.sendMessage(
            message = cleanMessage,
            history = history,
            area = "informatica"
        ) { result ->
            isSending = false

            result.fold(
                onSuccess = { reply ->
                    messages.add(
                        LiraChatMessage(
                            role = "assistant",
                            content = reply
                        )
                    )

                    while (messages.size > 60) {
                        messages.removeAt(0)
                    }
                },
                onFailure = { error ->
                    chatError = error.localizedMessage
                        ?: "No se pudo enviar el mensaje a LIRA."
                }
            )

            coroutineScope.launch {
                if (messages.isNotEmpty()) {
                    messageListState.animateScrollToItem(messages.lastIndex)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InformaticaBlack)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹",
                color = InformaticaWhite,
                fontSize = 34.sp,
                modifier = Modifier
                    .padding(end = 13.dp)
                    .clickable(onClick = onBack)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "GITHUB + LIRA",
                    color = InformaticaWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Tu espacio de trabajo personal",
                    color = InformaticaMuted,
                    fontSize = 11.sp
                )
            }
            TextButton(onClick = onOpenLive) {
    Text(
        text = "LIVE",
        color = InformaticaAccent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold
    )
            }

            TextButton(onClick = onOpenProjects) {
                Text(
                    text = "Proyectos",
                    color = InformaticaAccent,
                    fontSize = 12.sp
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .background(
                    InformaticaSurface,
                    RoundedCornerShape(15.dp)
                )
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "lira" to "Conversación",
                "github" to "Mi GitHub",
                "community" to "GitHub grupo"
            ).forEach { item ->
                val selected = selectedSection == item.first

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (selected) InformaticaSurfaceLight
                            else Color.Transparent,
                            RoundedCornerShape(11.dp)
                        )
                        .clickable {
                            selectedSection = item.first
                        }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.second,
                        color = if (selected) {
                            InformaticaWhite
                        } else {
                            InformaticaMuted
                        },
                        fontSize = 11.sp,
                        fontWeight = if (selected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        when (selectedSection) {
            "github" -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    GitHubConnectionPanel()
                }
            }

            "community" -> {
                if (groupId.isBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(22.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Selecciona una comunidad para acceder a su GitHub.",
                            color = InformaticaMuted,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    CommunityGitHubSection(
                        groupId = groupId,
                        canManageGroup = canManageGroup
                    )
                }
            }
            
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp)
                ) {
                    GitHubStatusCard(
                        status = githubStatus,
                        isLoading = isLoadingGitHubStatus,
                        errorMessage = githubStatusError,
                        onManage = {
                            selectedSection = "github"
                        }
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        state = messageListState,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            vertical = 14.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (messages.isEmpty()) {
                            item {
                                InformaticaWelcomeCard()
                            }
                        }

                        itemsIndexed(
                            items = messages,
                            key = { index, message ->
                                "$index-${message.role}"
                            }
                        ) { _, message ->
                            InformaticaMessageBubble(message)
                        }

                        if (isSending) {
                            item {
                                InformaticaTypingIndicator()
                            }
                        }
                    }

                    if (chatError.isNotBlank()) {
                        Text(
                            text = chatError,
                            color = InformaticaError,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(
                                horizontal = 4.dp,
                                vertical = 5.dp
                            )
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 7.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = {
                                if (it.length <= 10000) {
                                    draft = it
                                    chatError = ""
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(min = 0.dp),
                            placeholder = {
                                Text(
                                    "Escribe a LIRA...",
                                    color = InformaticaMuted,
                                    fontSize = 13.sp
                                )
                            },
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Send
                            ),
                            keyboardActions = KeyboardActions(
                                onSend = { sendCurrentMessage() }
                            ),
                            shape = RoundedCornerShape(19.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = InformaticaWhite,
                                unfocusedTextColor = InformaticaWhite,
                                focusedBorderColor = InformaticaAccent,
                                unfocusedBorderColor = InformaticaBorder,
                                cursorColor = InformaticaAccent,
                                focusedPlaceholderColor = InformaticaMuted,
                                unfocusedPlaceholderColor = InformaticaMuted
                            )
                        )

                        Button(
                            onClick = { sendCurrentMessage() },
                            enabled = draft.isNotBlank() && !isSending,
                            modifier = Modifier.height(53.dp),
                            shape = RoundedCornerShape(17.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = InformaticaWhite,
                                contentColor = InformaticaBlack,
                                disabledContainerColor = InformaticaSurfaceLight,
                                disabledContentColor = InformaticaMuted
                            )
                        ) {
                            if (isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(17.dp),
                                    color = InformaticaBlack,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(
                                    text = "Enviar",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun GitHubStatusCard(
    status: LiraGitHubStatus?,
    isLoading: Boolean,
    errorMessage: String,
    onManage: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        color = InformaticaSurface,
        shape = RoundedCornerShape(15.dp)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = 13.dp,
                vertical = 10.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = when {
                        isLoading -> "Consultando GitHub..."
                        status?.connected == true -> "GitHub conectado"
                        status?.connected == false -> "GitHub no conectado"
                        errorMessage.isNotBlank() -> "No se pudo verificar GitHub"
                        else -> "Estado de GitHub pendiente"
                    },
                    color = when {
                        status?.connected == true -> InformaticaSuccess
                        errorMessage.isNotBlank() -> InformaticaError
                        else -> InformaticaWhite
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Text(
                    text = when {
                        status?.connected == true -> status.account?.let {
                            "Cuenta autorizada: @$it"
                        } ?: "La cuenta está autorizada para LIRA."

                        errorMessage.isNotBlank() -> errorMessage

                        else -> "Conecta tu cuenta para que LIRA trabaje con tus repositorios autorizados."
                    },
                    color = InformaticaMuted,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }

            TextButton(onClick = onManage) {
                Text(
                    text = if (status?.connected == true) {
                        "Administrar"
                    } else {
                        "Conectar"
                    },
                    color = InformaticaAccent,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun InformaticaWelcomeCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 9.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "LIRA, tu espacio de trabajo",
            color = InformaticaWhite,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "Conversa con la misma LIRA que conoce tus proyectos y memoria. Puedes pedirle que revise repositorios autorizados, explore archivos, lea código, actualice archivos y organice tareas.",
            color = InformaticaMuted,
            fontSize = 13.sp,
            lineHeight = 20.sp
        )

        Text(
            text = "Las acciones de GitHub utilizan únicamente la cuenta que conectaste y los permisos que concediste desde GitHub.",
            color = InformaticaMuted,
            fontSize = 11.sp,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun InformaticaMessageBubble(message: LiraChatMessage) {
    val isUser = message.role == "user"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) {
            Alignment.End
        } else {
            Alignment.Start
        },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = if (isUser) "TÚ" else "LIRA",
            color = InformaticaMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )

        Surface(
            modifier = Modifier.widthIn(max = 330.dp),
            color = if (isUser) {
                InformaticaSurfaceLight
            } else {
                InformaticaSurface
            },
            shape = RoundedCornerShape(
                topStart = 17.dp,
                topEnd = 17.dp,
                bottomEnd = if (isUser) 5.dp else 17.dp,
                bottomStart = if (isUser) 17.dp else 5.dp
            )
        ) {
            Text(
                text = message.content,
                color = InformaticaWhite,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(
                    horizontal = 14.dp,
                    vertical = 11.dp
                )
            )
        }
    }
}

@Composable
private fun InformaticaTypingIndicator() {
    Surface(
        color = InformaticaSurface,
        shape = RoundedCornerShape(15.dp)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = 13.dp,
                vertical = 10.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = InformaticaAccent,
                strokeWidth = 2.dp
            )

            Text(
                text = "LIRA está respondiendo...",
                color = InformaticaMuted,
                fontSize = 11.sp
            )
        }
    }
}
