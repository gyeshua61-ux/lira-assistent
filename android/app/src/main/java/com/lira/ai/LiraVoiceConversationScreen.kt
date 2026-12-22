package com.lira.ai

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.elevenlabs.models.ConversationStatus

private val VoiceBlack = Color(0xFF090A0D)
private val VoiceGraphite = Color(0xFF17191D)
private val VoiceCharcoal = Color(0xFF292C32)
private val VoiceWhite = Color(0xFFF0F1F3)
private val VoiceSilver = Color(0xFFAEB3BC)
private val VoiceMuted = Color(0xFF777D87)
private val VoiceError = Color(0xFFE4777D)

private data class VoiceLine(val role: String, val content: String)

@Composable
fun LiraVoiceConversationScreen(
    onBack: () -> Unit,
    area: String = "informatica",
    groupId: String? = null,
    groupName: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val voiceManager = remember { LiraElevenLabsConversation(context) }
    val conversation = remember { mutableStateListOf<VoiceLine>() }

    var statusText by remember { mutableStateOf("Estoy aquí") }
    var errorMessage by remember { mutableStateOf("") }
    var messageText by remember { mutableStateOf("") }
    var isConnecting by remember { mutableStateOf(false) }
    var isConnected by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }

    fun applyConnectionStatus(status: ConversationStatus) {
        when (status) {
            ConversationStatus.CONNECTING -> {
                isConnecting = true
                isConnected = false
                statusText = "Conectando con LIRA..."
            }
            ConversationStatus.CONNECTED -> {
                isConnecting = false
                isConnected = true
                errorMessage = ""
                statusText = if (isMuted) "Micrófono silenciado" else "Te estoy escuchando"
            }
            ConversationStatus.DISCONNECTING -> {
                isConnecting = false
                isConnected = false
                statusText = "Cerrando conversación..."
            }
            ConversationStatus.DISCONNECTED -> {
                isConnecting = false
                isConnected = false
                isMuted = false
                isSpeaking = false
                statusText = "Conexión interrumpida"
                messageText = ""
            }
            ConversationStatus.ERROR -> {
                isConnecting = false
                isConnected = false
                isMuted = false
                isSpeaking = false
                statusText = "Error de conexión"
                messageText = ""
            }
        }
    }

    fun startConversation() {
        if (isConnecting || isConnected) return

        errorMessage = ""
        isConnecting = true
        isConnected = false
        statusText = "Solicitando sesión segura..."
        messageText = ""

        LiraVoiceApi.createSession(
            area = area,
            groupId = if (area == "groups") groupId else null
        ) { result ->
            result.fold(
                onSuccess = { voiceSession ->
                    scope.launch {
                        try {
                            voiceManager.start(
                                voiceSession = voiceSession,
                                onStatusChange = { status ->
                                    scope.launch(Dispatchers.Main) {
                                        applyConnectionStatus(status)
                                    }
                                },
                                onUserTranscript = { transcript ->
                                    scope.launch(Dispatchers.Main) {
                                        val clean = transcript.trim()
                                        if (clean.isNotEmpty()) {
                                            conversation.add(VoiceLine("user", clean))
                                        }
                                    }
                                },
                                onAgentResponse = { response ->
                                    scope.launch(Dispatchers.Main) {
                                        val clean = response.trim()
                                        if (clean.isNotEmpty()) {
                                            conversation.add(VoiceLine("assistant", clean))
                                            isSpeaking = true
                                            statusText = "LIRA está respondiendo"
                                        }
                                    }
                                },
                                onError = { _, message ->
                                    scope.launch(Dispatchers.Main) {
                                        isConnecting = false
                                        isConnected = false
                                        isMuted = false
                                        isSpeaking = false
                                        statusText = "No se pudo mantener la conexión"
                                        errorMessage = message?.takeIf { it.isNotBlank() }
                                            ?: "ElevenLabs informó un error en la conversación."
                                    }
                                }
                            )

                            // start() crea la sesión; no significa que ya esté conectada.
                            if (!isConnected) {
                                statusText = "Esperando conexión de ElevenLabs..."
                            }
                        } catch (error: Exception) {
                            isConnecting = false
                            isConnected = false
                            statusText = "No pude iniciar la conversación"
                            errorMessage = error.localizedMessage
                                ?: "Error al iniciar la sesión de voz."
                        }
                    }
                },
                onFailure = { error ->
                    isConnecting = false
                    isConnected = false
                    statusText = "No se pudo crear la sesión"
                    errorMessage = error.localizedMessage
                        ?: "No se pudo crear la sesión de voz."
                }
            )
        }
    }

    fun stopConversation() {
        scope.launch {
            isConnecting = false
            isConnected = false
            isMuted = false
            isSpeaking = false
            messageText = ""
            statusText = "Finalizando conversación..."
            try {
                voiceManager.endSession()
                statusText = "Conversación finalizada"
            } catch (error: Exception) {
                statusText = "Conversación cerrada"
                errorMessage = error.localizedMessage ?: "No se pudo cerrar limpiamente la sesión."
            }
        }
    }

    val microphonePermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startConversation()
        } else {
            errorMessage = "Debes permitir el acceso al micrófono."
        }
    }

    DisposableEffect(voiceManager) {
        onDispose {
            scope.launch {
                runCatching { voiceManager.endSession() }
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = VoiceBlack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) {
                    Text("‹", color = VoiceWhite, fontSize = 32.sp)
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("LIRA", color = VoiceWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (area == "groups") "Voz de la comunidad · ${groupName ?: "Grupo"}"
                        else "Conversación en tiempo real",
                        color = VoiceMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(25.dp))
                Box(
                    modifier = Modifier.size(116.dp).background(VoiceGraphite, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier.size(88.dp).background(VoiceCharcoal, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("L", color = VoiceWhite, fontSize = 48.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text("LIRA", color = VoiceWhite, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(statusText, color = VoiceSilver, fontSize = 13.sp)

                Row(
                    modifier = Modifier.fillMaxWidth().height(72.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val bars = listOf(13, 22, 34, 19, 42, 26, 15, 31, 43, 20, 34, 15, 25, 38, 18, 29, 13)
                    bars.forEachIndexed { index, height ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .width(4.dp)
                                .height((if (isSpeaking) height + (index % 3) * 5 else height / 2).dp)
                                .background(
                                    if (isSpeaking) VoiceWhite else VoiceMuted,
                                    RoundedCornerShape(5.dp)
                                )
                        )
                    }
                }

                if (conversation.isEmpty()) {
                    Text("Puedes hablar conmigo o escribirme.", color = VoiceMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(7.dp))
                    Text("Te escucharé y responderé en tiempo real.", color = VoiceMuted, fontSize = 11.sp)
                }

                conversation.forEach { line ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        horizontalArrangement = if (line.role == "user") Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .background(
                                    if (line.role == "user") VoiceCharcoal else VoiceGraphite,
                                    RoundedCornerShape(17.dp)
                                )
                                .padding(13.dp)
                        ) {
                            Text(
                                if (line.role == "user") "Tú" else "LIRA",
                                color = VoiceSilver,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(line.content, color = VoiceWhite, fontSize = 13.sp, lineHeight = 19.sp)
                        }
                    }
                }

                if (isConnecting) {
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = VoiceSilver,
                        strokeWidth = 2.dp
                    )
                }

                if (errorMessage.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(errorMessage, color = VoiceError, fontSize = 12.sp)
                }
                Spacer(Modifier.height(20.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (isConnected || isConnecting) stopConversation()
                        else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.weight(1f),
                    enabled = true,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isConnected || isConnecting) Color(0xFF71383D) else VoiceCharcoal,
                        contentColor = VoiceWhite
                    ),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Text(
                        when {
                            isConnected -> "Finalizar"
                            isConnecting -> "Cancelar"
                            else -> "Hablar con LIRA"
                        },
                        fontSize = 12.sp
                    )
                }

                if (isConnected) {
                    Button(
                        onClick = {
                            scope.launch {
                                val nextMuted = !isMuted
                                try {
                                    if (voiceManager.setMicrophoneMuted(nextMuted)) {
                                        isMuted = nextMuted
                                        statusText = if (nextMuted) "Micrófono silenciado" else "Te estoy escuchando"
                                    } else {
                                        isConnected = false
                                        statusText = "Sesión desconectada"
                                        errorMessage = "La sesión ya no está disponible. Vuelve a conectar."
                                    }
                                } catch (error: Exception) {
                                    isConnected = false
                                    isMuted = false
                                    statusText = "Error de conexión"
                                    errorMessage = error.localizedMessage ?: "No se pudo cambiar el micrófono."
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VoiceGraphite, contentColor = VoiceWhite),
                        shape = RoundedCornerShape(15.dp)
                    ) {
                        Text(if (isMuted) "Activar" else "Silenciar", fontSize = 12.sp)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = messageText,
                    onValueChange = { messageText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Escribe a LIRA...", color = VoiceMuted) },
                    enabled = isConnected && !isConnecting,
                    maxLines = 3,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = VoiceWhite,
                        unfocusedTextColor = VoiceWhite,
                        focusedBorderColor = VoiceSilver,
                        unfocusedBorderColor = VoiceCharcoal,
                        cursorColor = VoiceWhite
                    )
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val clean = messageText.trim()
                        if (clean.isNotEmpty()) {
                            try {
                                if (voiceManager.sendUserMessage(clean)) {
                                    conversation.add(VoiceLine("user", clean))
                                    messageText = ""
                                } else {
                                    isConnected = false
                                    statusText = "Sesión desconectada"
                                    errorMessage = "No se envió el mensaje: vuelve a conectar con LIRA."
                                }
                            } catch (error: Exception) {
                                isConnected = false
                                isConnecting = false
                                statusText = "Error de conexión"
                                errorMessage = error.localizedMessage ?: "No se pudo enviar el mensaje."
                            }
                        }
                    },
                    enabled = isConnected && messageText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = VoiceCharcoal, contentColor = VoiceWhite),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Text("Enviar", fontSize = 12.sp)
                }
            }
        }
    }
}
