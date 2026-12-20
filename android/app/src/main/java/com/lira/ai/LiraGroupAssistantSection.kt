package com.lira.ai

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

private val LiraGroupBackground = Color(0xFF08090B)
private val LiraGroupSurface = Color(0xFF17191D)
private val LiraGroupSurfaceLight = Color(0xFF24272D)
private val LiraGroupText = Color(0xFFF0F1F3)
private val LiraGroupSecondary = Color(0xFFAEB3BC)
private val LiraGroupMuted = Color(0xFF777D87)
private val LiraGroupAccent = Color(0xFF5478D8)

private data class LiraGroupChatMessage(
    val id: Long,
    val content: String,
    val fromLira: Boolean
)

@Composable
fun LiraGroupAssistantSection(
    groupId: String,
    groupName: String,
    modifier: Modifier = Modifier
) {
    val messages = remember(groupId) {
        mutableStateListOf<LiraGroupChatMessage>()
    }

    var messageText by remember(groupId) {
        mutableStateOf("")
    }

    var isSending by remember(groupId) {
        mutableStateOf(false)
    }

    var errorMessage by remember(groupId) {
        mutableStateOf("")
    }

    var isCheckingStatus by remember(groupId) {
        mutableStateOf(true)
    }

    var isInitialized by remember(groupId) {
        mutableStateOf(false)
    }

    var isLiraEnabled by remember(groupId) {
        mutableStateOf(false)
    }

    var canManageLira by remember(groupId) {
        mutableStateOf(false)
    }

    var isInitializing by remember(groupId) {
        mutableStateOf(false)
    }

    var statusMessage by remember(groupId) {
        mutableStateOf("")
    }

    val listState = rememberLazyListState()

    LaunchedEffect(groupId) {
        messages.clear()
        messageText = ""
        errorMessage = ""

        messages.add(
            LiraGroupChatMessage(
                id = System.currentTimeMillis(),
                content = "Soy LIRA, el asistente de esta comunidad. " +
                    "Puedo ayudarte a organizar ideas, analizar propuestas " +
                    "y trabajar con las tareas y proyectos compartidos.",
                fromLira = true
            )
        )
    }

    LaunchedEffect(groupId) {
        isCheckingStatus = true
        isInitialized = false
        isLiraEnabled = false
        canManageLira = false
        isInitializing = false
        statusMessage = ""

        LiraGroupAssistantApi.getSettings(groupId) { result ->
            isCheckingStatus = false

            result.onSuccess { response ->
                val settings = response.result as? JSONObject

                if (settings == null) {
                    isInitialized = false
                    canManageLira = true
                    statusMessage = ""
                } else {
                    isInitialized = true
                    isLiraEnabled = settings.optBoolean("enabled", true)
                    canManageLira = true
                }
            }.onFailure { error ->
                val message = error.message.orEmpty()

                if (message.contains("HTTP 403")) {
                    // Los miembros pueden utilizar LIRA, pero no consultar
                    // la configuración administrativa.
                    isInitialized = true
                    isLiraEnabled = true
                    canManageLira = false
                    statusMessage = ""
                } else {
                    statusMessage = message.ifBlank {
                        "No se pudo consultar el estado de LIRA."
                    }
                }
            }
        }
    }

    fun initializeLira() {
        if (isInitializing || !canManageLira) return

        isInitializing = true
        statusMessage = ""

        LiraGroupAssistantApi.initialize(groupId) { result ->
            isInitializing = false

            result.onSuccess { response ->
                val settings = response.result as? JSONObject
                isInitialized = true
                isLiraEnabled = settings?.optBoolean("enabled", true) ?: true
                canManageLira = true

                messages.add(
                    LiraGroupChatMessage(
                        id = System.currentTimeMillis(),
                        content = "LIRA quedó inicializada para esta comunidad. " +
                            "Ya puedes comenzar a trabajar conmigo.",
                        fromLira = true
                    )
                )
            }.onFailure { error ->
                statusMessage = error.message
                    ?: "No se pudo inicializar LIRA."
            }
        }
    }

    fun enableLira() {
        if (isInitializing || !canManageLira) return

        isInitializing = true
        statusMessage = ""

        LiraGroupAssistantApi.updateSettings(
            groupId = groupId,
            enabled = true
        ) { result ->
            isInitializing = false

            result.onSuccess {
                isLiraEnabled = true
                statusMessage = ""
            }.onFailure { error ->
                statusMessage = error.message
                    ?: "No se pudo activar LIRA."
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun sendMessage() {
        val cleanMessage = messageText.trim()

        if (
            cleanMessage.isBlank() ||
            cleanMessage.length > 10000 ||
            isSending
        ) {
            return
        }

        val currentMessage = cleanMessage

        messages.add(
            LiraGroupChatMessage(
                id = System.currentTimeMillis(),
                content = currentMessage,
                fromLira = false
            )
        )

        messageText = ""
        errorMessage = ""
        isSending = true

        LiraGroupAssistantApi.sendMessage(
            groupId = groupId,
            message = currentMessage
        ) { result ->
            isSending = false

            result.onSuccess { response ->
                val payload = response.result as? JSONObject
                val reply = payload?.optString("reply").orEmpty()
                val enabled = payload?.optBoolean("enabled", true) ?: true

                val answer = when {
                    !enabled -> {
                        "LIRA está desactivada en esta comunidad."
                    }

                    reply.isNotBlank() -> reply

                    else -> {
                        "LIRA recibió tu mensaje, pero no devolvió una respuesta válida."
                    }
                }

                messages.add(
                    LiraGroupChatMessage(
                        id = System.currentTimeMillis() + 1,
                        content = answer,
                        fromLira = true
                    )
                )
            }.onFailure { error ->
                errorMessage = error.message
                    ?: "No se pudo conectar con LIRA."

                messages.add(
                    LiraGroupChatMessage(
                        id = System.currentTimeMillis() + 1,
                        content = "No pude completar esta solicitud. " +
                            "Revisa el aviso de conexión e inténtalo nuevamente.",
                        fromLira = true
                    )
                )
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(LiraGroupBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 15.dp)
        ) {
                     Row(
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
                        "LIRA",
                        color = LiraGroupText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        groupName,
                        color = LiraGroupMuted,
                        fontSize = 11.sp
                    )
                }

                Box(
                    modifier = Modifier
                        .background(
                            LiraGroupSurface,
                            RoundedCornerShape(20.dp)
                        )
                        .padding(
                            horizontal = 10.dp,
                            vertical = 6.dp
                        )
                ) {
                    Text(
                        "COMUNIDAD",
                        color = LiraGroupSecondary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.7.sp
                    )
                }
            }

            Spacer(Modifier.height(13.dp))

            Text(
                "Un espacio de trabajo compartido. " +
                    "LIRA conserva su capacidad de análisis y adapta " +
                    "sus respuestas al contexto y las instrucciones del grupo.",
                color = LiraGroupSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }

        HorizontalDivider(
            color = LiraGroupSurfaceLight.copy(alpha = 0.65f)
        )

        if (isCheckingStatus) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = LiraGroupAccent,
                        strokeWidth = 2.dp
                    )
                    Text(
                        "Comprobando LIRA en esta comunidad...",
                        color = LiraGroupMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }
        } else if (!isInitialized && canManageLira) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(22.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Activa LIRA para esta comunidad",
                        color = LiraGroupText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "La comunidad tendrá un espacio compartido con la inteligencia LIRA. " +
                            "Su configuración podrá adaptarse a las instrucciones de sus administradores.",
                        color = LiraGroupSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Button(
                        onClick = { initializeLira() },
                        enabled = !isInitializing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LiraGroupAccent,
                            contentColor = Color.White,
                            disabledContainerColor = LiraGroupSurfaceLight,
                            disabledContentColor = LiraGroupMuted
                        )
                    ) {
                        if (isInitializing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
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
                            color = Color(0xFFE28A8A),
                            fontSize = 11.sp
                        )
                    }
                }
            }
        } else if (statusMessage.isNotBlank() && !isInitialized) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(22.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    statusMessage,
                    color = Color(0xFFE28A8A),
                    fontSize = 12.sp
                )
            }
        } else if (!isLiraEnabled && canManageLira) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(22.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "LIRA está desactivada",
                        color = LiraGroupText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Un administrador puede volver a activarla cuando la comunidad lo necesite.",
                        color = LiraGroupSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Button(
                        onClick = { enableLira() },
                        enabled = !isInitializing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LiraGroupAccent,
                            contentColor = Color.White
                        )
                    ) {
                        if (isInitializing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text("Activar LIRA")
                        }
                    }
                    if (statusMessage.isNotBlank()) {
                        Text(
                            statusMessage,
                            color = Color(0xFFE28A8A),
                            fontSize = 11.sp
                        )
                    }
                }
            }
        } else {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 13.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(
                items = messages,
                key = { it.id }
            ) { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.fromLira) {
                        Arrangement.Start
                    } else {
                        Arrangement.End
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .background(
                                color = if (message.fromLira) {
                                    LiraGroupSurface
                                } else {
                                    LiraGroupSurfaceLight
                                },
                                shape = RoundedCornerShape(16.dp)
                            )
                            .padding(
                                horizontal = 13.dp,
                                vertical = 11.dp
                            )
                    ) {
                        Text(
                            if (message.fromLira) "LIRA" else "TÚ",
                            color = if (message.fromLira) {
                                LiraGroupAccent
                            } else {
                                LiraGroupSecondary
                            },
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )

                        Spacer(Modifier.height(5.dp))

                        Text(
                            message.content,
                            color = LiraGroupText,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            if (isSending) {
                item {
                    Row(
                        modifier = Modifier
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = LiraGroupAccent,
                            strokeWidth = 2.dp
                        )

                        Text(
                            "LIRA está preparando una respuesta...",
                            color = LiraGroupMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 9.dp)
                        )
                    }
                }
            }
                    }

        }

        if (isInitialized && isLiraEnabled) {
        if (errorMessage.isNotBlank()) {
            Text(
                errorMessage,
                color = Color(0xFFE28A8A),
                fontSize = 11.sp,
                modifier = Modifier.padding(
                    horizontal = 15.dp,
                    vertical = 5.dp
                )
            )
        }

        HorizontalDivider(
            color = LiraGroupSurfaceLight.copy(alpha = 0.65f)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = messageText,
                onValueChange = {
                    if (it.length <= 10000) {
                        messageText = it
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .background(
                        LiraGroupSurface,
                        RoundedCornerShape(22.dp)
                    )
                    .padding(
                        horizontal = 15.dp,
                        vertical = 13.dp
                    ),
                enabled = !isSending,
                textStyle = TextStyle(
                    color = LiraGroupText,
                    fontSize = 13.sp
                ),
                maxLines = 5,
                decorationBox = { innerTextField ->
                    Box {
                        if (messageText.isEmpty()) {
                            Text(
                                "Escribe a LIRA...",
                                color = LiraGroupMuted,
                                fontSize = 13.sp
                            )
                        }

                        innerTextField()
                    }
                }
            )

            Spacer(Modifier.size(8.dp))

            Button(
                onClick = { sendMessage() },
                enabled = messageText.isNotBlank() && !isSending,
                shape = CircleShape,
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.buttonColors(
                    containerColor = LiraGroupAccent,
                    contentColor = Color.White,
                    disabledContainerColor = LiraGroupSurfaceLight,
                    disabledContentColor = LiraGroupMuted
                ),
                modifier = Modifier.size(47.dp)
            ) {
                Text(
                    "↑",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        }
    }
}
