package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private val LiraGroupBackground = Color(0xFF08090B)
private val LiraGroupSurface = Color(0xFF17191D)
private val LiraGroupSurfaceLight = Color(0xFF24272D)
private val LiraGroupText = Color(0xFFF0F1F3)
private val LiraGroupSecondary = Color(0xFFAEB3BC)
private val LiraGroupMuted = Color(0xFF777D87)
private val LiraGroupAccent = Color(0xFF5478D8)
private val LiraGroupError = Color(0xFFE28A8A)

private data class LiraGroupAdminChatMessage(
    val id: String,
    val role: String,
    val content: String
)

@Composable
fun LiraGroupAssistantSection(
    groupId: String,
    groupName: String,
    modifier: Modifier = Modifier,
    onOpenLive: () -> Unit = {}
) {
    val adminMessages = remember(groupId) {
        mutableStateListOf<LiraGroupAdminChatMessage>()
    }

    val authorizedAdminIds = remember(groupId) {
        mutableStateListOf<String>()
    }

    val groupMembers = remember(groupId) {
        mutableStateListOf<LiraRemoteMember>()
    }

    var messageText by remember(groupId) { mutableStateOf("") }
    var instructions by remember(groupId) { mutableStateOf("") }
    var ownerId by remember(groupId) { mutableStateOf("") }

    var isCheckingStatus by remember(groupId) { mutableStateOf(true) }
    var hasAdminAccess by remember(groupId) { mutableStateOf(false) }
    var isInitialized by remember(groupId) { mutableStateOf(false) }
    var isLiraEnabled by remember(groupId) { mutableStateOf(false) }
    var keepConversationContext by remember(groupId) { mutableStateOf(true) }
    var confirmedEnabled by remember(groupId) { mutableStateOf(false) }
    var confirmedInstructions by remember(groupId) { mutableStateOf("") }
    var confirmedKeepConversationContext by remember(groupId) { mutableStateOf(true) }

    var isInitializing by remember(groupId) { mutableStateOf(false) }
    var isSavingSettings by remember(groupId) { mutableStateOf(false) }
    var isSending by remember(groupId) { mutableStateOf(false) }
    var isLoadingMembers by remember(groupId) { mutableStateOf(false) }
    var showAddAdminDialog by remember(groupId) { mutableStateOf(false) }
    var selectedAdminToRemove by remember(groupId) { mutableStateOf<String?>(null) }

    var statusMessage by remember(groupId) { mutableStateOf("") }
    var errorMessage by remember(groupId) { mutableStateOf("") }

    val listState = rememberLazyListState()
    var showWorkspace by remember(groupId) { mutableStateOf(false) }

    fun applySettings(settings: JSONObject) {
        isInitialized = true
        isLiraEnabled = settings.optBoolean("enabled", true)
        instructions = settings.optString("instructions", "")
        ownerId = settings.optString("ownerId", "")

        authorizedAdminIds.clear()

        val admins = settings.optJSONArray("admins") ?: JSONArray()

        for (index in 0 until admins.length()) {
            val memberId = admins.optString(index).trim()

            if (
                memberId.isNotBlank() &&
                !authorizedAdminIds.contains(memberId)
            ) {
                authorizedAdminIds.add(memberId)
            }
        }

        val preferences = settings.optJSONObject("settings")

        keepConversationContext =
            preferences?.optBoolean("keepConversationContext", true)
                ?: true

        confirmedEnabled = isLiraEnabled
        confirmedInstructions = instructions
        confirmedKeepConversationContext = keepConversationContext
    }

    fun loadAdminHistory() {
        LiraGroupAdminApi.getAdminHistory(groupId) { result ->
            result.onSuccess { response ->
                val array = response.result as? JSONArray ?: JSONArray()
                val loaded = mutableListOf<LiraGroupAdminChatMessage>()

                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val role = item.optString("role")
                    val content = item.optString("content")

                    if (
                        role in listOf("user", "assistant") &&
                        content.isNotBlank()
                    ) {
                        loaded.add(
                            LiraGroupAdminChatMessage(
                                id = "history-$index-$role",
                                role = role,
                                content = content
                            )
                        )
                    }
                }

                adminMessages.clear()
                adminMessages.addAll(loaded)
            }.onFailure { error ->
                errorMessage = error.message
                    ?: "No se pudo cargar el historial administrativo."
            }
        }
    }

    fun loadGroupMembers() {
        if (isLoadingMembers) return

        isLoadingMembers = true

        LiraGroupsApi.getMembers(groupId) { result ->
            isLoadingMembers = false

            result.onSuccess { response ->
                groupMembers.clear()
                groupMembers.addAll(
                    LiraGroupsModels.members(response)
                )
            }.onFailure { error ->
                errorMessage = error.message
                    ?: "No se pudieron consultar los miembros."
            }
        }
    }

    fun loadAdminPanel() {
        isCheckingStatus = true
        hasAdminAccess = false
        statusMessage = ""
        errorMessage = ""

        LiraGroupAssistantApi.getSettings(groupId) { result ->
            isCheckingStatus = false

            result.onSuccess { response ->
                hasAdminAccess = true

                val settings = response.result as? JSONObject

                if (settings == null) {
                    isInitialized = false
                    isLiraEnabled = false
                    authorizedAdminIds.clear()
                    adminMessages.clear()
                    return@onSuccess
                }

                applySettings(settings)
                loadAdminHistory()
                loadGroupMembers()
            }.onFailure { error ->
                val message = error.message.orEmpty()

                if (message.contains("HTTP 403")) {
                    hasAdminAccess = false
                    isInitialized = false
                    adminMessages.clear()

                    statusMessage =
                        "Este espacio es privado y requiere autorización administrativa."
                } else {
                    hasAdminAccess = false
                                        statusMessage = message.ifBlank {
                        "No se pudo consultar la configuración de LIRA."
                    }
                }
            }
        }
    }

    fun initializeLira() {
        if (isInitializing || !hasAdminAccess) return

        isInitializing = true
        statusMessage = ""

        LiraGroupAssistantApi.initialize(groupId) { result ->
            isInitializing = false

            result.onSuccess { response ->
                val settings = response.result as? JSONObject

                if (settings != null) {
                    applySettings(settings)
                    statusMessage =
                        "LIRA quedó inicializada en esta comunidad."
                    loadAdminHistory()
                    loadGroupMembers()
                } else {
                    loadAdminPanel()
                }
            }.onFailure { error ->
                statusMessage = error.message
                    ?: "No se pudo inicializar LIRA."
            }
        }
    }

    fun saveSettings() {
        if (
            !hasAdminAccess ||
            !isInitialized ||
            isSavingSettings
        ) return

        isSavingSettings = true
        statusMessage = ""
        errorMessage = ""

        LiraGroupAssistantApi.updateSettings(
            groupId = groupId,
            enabled = isLiraEnabled,
            instructions = instructions,
            keepConversationContext = keepConversationContext
        ) { result ->
            isSavingSettings = false

            result.onSuccess { response ->
                val settings = response.result as? JSONObject

                if (settings != null) {
                    applySettings(settings)
                } else {
                    confirmedEnabled = isLiraEnabled
                    confirmedInstructions = instructions
                    confirmedKeepConversationContext = keepConversationContext
                }

                statusMessage = "Configuración de LIRA guardada."
            }.onFailure { error ->
                isLiraEnabled = confirmedEnabled
                instructions = confirmedInstructions
                keepConversationContext = confirmedKeepConversationContext
                errorMessage = error.message
                    ?: "No se pudo guardar la configuración."
            }
        }
    }

    fun addAuthorizedAdmin(memberId: String) {
        if (!hasAdminAccess) return

        LiraGroupAdminApi.addAdmin(
            groupId = groupId,
            memberId = memberId
        ) { result ->
            result.onSuccess {
                statusMessage =
                    "Miembro autorizado para administrar LIRA."
                showAddAdminDialog = false
                loadAdminPanel()
            }.onFailure { error ->
                errorMessage = error.message
                    ?: "No se pudo autorizar al miembro."
            }
        }
    }

    fun removeAuthorizedAdmin(memberId: String) {
        if (
            !hasAdminAccess ||
            memberId == ownerId
        ) return

        LiraGroupAdminApi.removeAdmin(
            groupId = groupId,
            memberId = memberId
        ) { result ->
            result.onSuccess {
                statusMessage = "Autorización de LIRA retirada."
                loadAdminPanel()
            }.onFailure { error ->
                errorMessage = error.message
                    ?: "No se pudo retirar la autorización."
            }
        }
    }

    fun sendAdminMessage() {
        val cleanMessage = messageText.trim()

        if (
            !hasAdminAccess ||
            !isInitialized ||
            !isLiraEnabled ||
            cleanMessage.isBlank() ||
            cleanMessage.length > 10000 ||
            isSending
        ) return

        isSending = true
        messageText = ""
        errorMessage = ""

        val localMessageId = "local-user-${System.nanoTime()}"
        adminMessages.add(
            LiraGroupAdminChatMessage(
                id = localMessageId,
                role = "user",
                content = cleanMessage
            )
        )

        LiraGroupAdminApi.sendAdminMessage(
            groupId = groupId,
            message = cleanMessage
        ) { result ->
            isSending = false

            result.onSuccess { response ->
                val payload = response.result as? JSONObject
                val reply = payload?.optString("reply").orEmpty()
                val enabled = payload?.optBoolean("enabled", true) ?: true

                val answer = when {
                    !enabled ->
                        "LIRA está desactivada en esta comunidad."

                    reply.isNotBlank() -> reply

                    else ->
                        "LIRA recibió la consulta, pero no devolvió una respuesta válida."
                }

                adminMessages.add(
                    LiraGroupAdminChatMessage(
                        id = "local-assistant-${System.nanoTime()}",
                        role = "assistant",
                        content = answer
                    )
                )

                if (keepConversationContext) {
                    loadAdminHistory()
                }
            }.onFailure { error ->
                adminMessages.removeAll { it.id == localMessageId }
                                if (messageText.isBlank()) {
                    messageText = cleanMessage
                }
                errorMessage = error.message
                    ?: "No se pudo enviar la consulta administrativa."
            }
        }
    }

    LaunchedEffect(groupId) {
        adminMessages.clear()
        authorizedAdminIds.clear()
        groupMembers.clear()
        messageText = ""
        loadAdminPanel()
    }

    LaunchedEffect(adminMessages.size) {
        if (adminMessages.isNotEmpty()) {
            val lastIndex = listState.layoutInfo.totalItemsCount - 1
                        if (lastIndex >= 0) {
                listState.animateScrollToItem(lastIndex)
            }
        }
    }

    val candidates = groupMembers.filter { member ->
        member.userId !in authorizedAdminIds &&
            member.role.uppercase() !in listOf("OWNER", "ADMIN")
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LiraGroupBackground)
    ) {
             if (showWorkspace && hasAdminAccess && isInitialized) {
            LiraGroupWorkspaceSection(
                groupId = groupId,
                modifier = Modifier.weight(1f),
                onBack = { showWorkspace = false }
            )
        } else {
        Row(

            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(39.dp)
                    .background(
                        LiraGroupSurfaceLight,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "L",
                    color = LiraGroupText,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 11.dp)
            ) {
                Text(
                    "LIRA · ADMINISTRACIÓN",
                    color = LiraGroupText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    groupName,
                    color = LiraGroupMuted,
                    fontSize = 11.sp
                )
            }
            // BLOQUE NUEVO LIVE
TextButton(
    onClick = onOpenLive,
    enabled = hasAdminAccess && isInitialized && isLiraEnabled,
    contentPadding = PaddingValues(
        horizontal = 6.dp,
        vertical = 4.dp
    )
) {
    Text(
        "LIVE",
        color = if (
            hasAdminAccess && isInitialized && isLiraEnabled
        ) LiraGroupAccent else LiraGroupMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold
    )
}

// BLOQUE QUE YA EXISTÍA: NO LO BORRES
TextButton(onClick = { showWorkspace = true }

            TextButton(
                onClick = { showWorkspace = true },
                enabled = hasAdminAccess && isInitialized
            ) {
                Text(
                    "Espacio",
                    color = if (hasAdminAccess && isInitialized) LiraGroupAccent else LiraGroupMuted,
                    fontSize = 11.sp
                )
            }

            TextButton(
                onClick = { loadAdminPanel() }
            ) {
                Text(
                    "Actualizar",
                    color = LiraGroupSecondary,
                    fontSize = 11.sp
                )
            }
        }

        HorizontalDivider(
            color = LiraGroupSurfaceLight
        )

        if (isCheckingStatus) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = LiraGroupAccent
                )
            }
        } else if (!hasAdminAccess) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .padding(25.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    "ACCESO RESTRINGIDO",
                    color = LiraGroupText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(9.dp))

                Text(
                    statusMessage.ifBlank {
                        "Solo los administradores autorizados pueden entrar en este panel."
                    },
                    color = LiraGroupSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            }
        } else if (!isInitialized) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    "INICIALIZAR LIRA",
                    color = LiraGroupText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(9.dp))

                Text(
                    "Activa el espacio de inteligencia de esta comunidad. " +
                        "La memoria y las herramientas compartidas permanecerán aisladas de otras comunidades.",
                    color = LiraGroupSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = { initializeLira() },
                    enabled = !isInitializing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LiraGroupAccent
                    )
                ) {
                    if (isInitializing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(17.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("Inicializar LIRA")
                    }
                }

                if (statusMessage.isNotBlank()) {
                    Text(
                        statusMessage,
                        color = LiraGroupSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                state = listState,
                contentPadding = PaddingValues(
                    horizontal = 14.dp,
                    vertical = 13.dp
                ),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                if (statusMessage.isNotBlank()) {
                    item {
                        Text(
                            statusMessage,
                            modifier = Modifier.padding(horizontal = 4.dp),
                            color = LiraGroupSecondary,
                            fontSize = 11.sp
                        )
                    }
                }

                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                LiraGroupSurface,
                                RoundedCornerShape(15.dp)
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "CONFIGURACIÓN DE LIRA",
                            color = LiraGroupText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                Modifier.weight(1f)
                            ) {
                                Text(
                                    "LIRA activa",
                                    color = LiraGroupText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    "Permite o bloquea el uso de LIRA en la comunidad.",
                                    color = LiraGroupMuted,
                                    fontSize = 10.sp
                                )
                            }

                            Switch(
                                checked = isLiraEnabled,
                                onCheckedChange = {
                                    isLiraEnabled = it
                                }
                            )
                        }

                        HorizontalDivider(
                            color = LiraGroupSurfaceLight
                        )

                        Text(
                            "INSTRUCCIONES DE LA COMUNIDAD",
                            color = LiraGroupSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )

                        OutlinedTextField(
                            value = instructions,
                            onValueChange = {
                                instructions = it.take(8000)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isSavingSettings,
                            minLines = 4,
                            maxLines = 8,
                            placeholder = {
                                Text(
                                    "Escribe las instrucciones que LIRA debe seguir en esta comunidad."
                                )
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                Modifier.weight(1f)
                            ) {
                                Text(
                                    "Conservar contexto de conversación",
                                    color = LiraGroupText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    "Si está activado, LIRA conserva por separado el historial público y el administrativo. Nunca los mezcla.",
                                    color = LiraGroupMuted,
                                    fontSize = 10.sp
                                )
                            }

                            Switch(
                                checked = keepConversationContext,
                                onCheckedChange = {
                                    keepConversationContext = it
                                }
                            )
                        }

                        Button(
                            onClick = { saveSettings() },
                            enabled = !isSavingSettings,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LiraGroupAccent
                            )
                        ) {
                            if (isSavingSettings) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Guardar configuración")
                            }
                        }
                    }
                }

                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                LiraGroupSurface,
                                RoundedCornerShape(15.dp)
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "ADMINISTRADORES AUTORIZADOS",
                            color = LiraGroupText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            "Solo las personas autorizadas pueden administrar la configuración de LIRA.",
                            color = LiraGroupMuted,
                            fontSize = 10.sp
                        )

                        authorizedAdminIds.forEach { adminId ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                                              Text(
                                    adminId,
                                    modifier = Modifier.weight(1f),
                                    color = LiraGroupText,
                                    fontSize = 11.sp
                                )

                                if (adminId != ownerId) {
                                    TextButton(
                                        onClick = {
                                            selectedAdminToRemove = adminId
                                        }
                                    ) {
                                        Text(
                                            "Retirar",
                                            color = LiraGroupError
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                showAddAdminDialog = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Autorizar administrador")
                        }
                    }
                }

                items(
                    items = adminMessages,
                    key = { it.id }
                ) { chatMessage ->
                    AdminMessageBubble(chatMessage)
                }

                if (isSending) {
                    item {
                        Text(
                            "LIRA está preparando una respuesta…",
                            color = LiraGroupMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                if (errorMessage.isNotBlank()) {
                    item {
                                                                        Text(
                            errorMessage,
                            color = LiraGroupError,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LiraGroupSurface)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                                     value = messageText,
                    onValueChange = {
                        messageText = it.take(10000)
                    },
                    modifier = Modifier.weight(1f),
                    enabled = isLiraEnabled && !isSending,
                    placeholder = {
                        Text("Consulta a LIRA…")
                    },
                    maxLines = 4
                )

                TextButton(
                    onClick = { sendAdminMessage() },
                    enabled = messageText.isNotBlank() &&
                        isLiraEnabled &&
                        !isSending
                ) {
                    Text("Enviar", color = LiraGroupAccent)
                }

            }
        }
        }
    }

    if (showAddAdminDialog) {
        AlertDialog(
            onDismissRequest = {
                showAddAdminDialog = false
            },
            title = {
                Text("Autorizar administrador")
            },
            text = {
                Column {
                    if (candidates.isEmpty()) {
                        Text(
                            "No hay miembros disponibles para autorizar."
                        )
                    } else {
                        candidates.forEach { member ->
                            TextButton(
                                onClick = {
                                    addAuthorizedAdmin(member.userId)
                                    showAddAdminDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(member.userId)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAddAdminDialog = false
                    }
                ) {
                    Text("Cerrar")
                }
            }
        )
    }

    selectedAdminToRemove?.let { adminId ->
        AlertDialog(
            onDismissRequest = {
                selectedAdminToRemove = null
            },
            title = {
                Text("Retirar autorización")
            },
            text = {
                Text(
                    "¿Quieres retirar los permisos administrativos de este miembro?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        removeAuthorizedAdmin(adminId)
                        selectedAdminToRemove = null
                    }
                ) {
                    Text(
                        "Retirar",
                        color = LiraGroupError
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        selectedAdminToRemove = null
                    }
                ) {
                    Text("Cancelar")
                }
            }
        )
    }
}


@Composable
private fun AdminMessageBubble(
    message: LiraGroupAdminChatMessage
) {
    val isUserMessage = message.role == "user"

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUserMessage) {
            Arrangement.End
        } else {
            Arrangement.Start
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .background(
                    color = if (isUserMessage) {
                        LiraGroupSurfaceLight
                    } else {
                        LiraGroupSurface
                    },
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(
                    horizontal = 13.dp,
                    vertical = 10.dp
                )
        ) {
            Text(
                text = if (isUserMessage) "Tú" else "LIRA",
                color = if (isUserMessage) {
                    LiraGroupSecondary
                } else {
                    LiraGroupAccent
                },
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(5.dp))

            Text(
                text = message.content,
                color = LiraGroupText,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
    }
}  
