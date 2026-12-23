package com.lira.ai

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
import org.json.JSONObject

private val VoiceBlack = Color(0xFF090A0D)
private val VoiceGraphite = Color(0xFF17191D)
private val VoiceCharcoal = Color(0xFF292C32)
private val VoiceWhite = Color(0xFFF0F1F3)
private val VoiceSilver = Color(0xFFAEB3BC)
private val VoiceMuted = Color(0xFF777D87)
private val VoiceError = Color(0xFFE4777D)

private data class VoiceLine(
    val role: String,
    val content: String
)

@Composable
fun LiraVoiceConversationScreen(
    onBack: () -> Unit,
    area: String = "informatica",
    groupId: String? = null,
    groupName: String? = null
) {
    val context = LocalContext.current

    val voiceOutput = remember(context) {
        LiraSherpaTts(context)
    }

    DisposableEffect(voiceOutput) {
        onDispose {
            voiceOutput.release()
        }
    }

    val conversation = remember {
        mutableStateListOf<VoiceLine>()
    }

    var statusText by remember {
        mutableStateOf("Estoy aquí")
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    var messageText by remember {
        mutableStateOf("")
    }

    var isProcessing by remember {
        mutableStateOf(false)
    }

    var voiceRepliesEnabled by remember {
        mutableStateOf(true)
    }

    var isSpeaking by remember {
        mutableStateOf(false)
    }

    var lastReply by remember {
        mutableStateOf("")
    }

    val isGroupArea = area.trim().equals(
        "groups",
        ignoreCase = true
    )

    fun stopVoiceOutput() {
        voiceOutput.stop()
        isSpeaking = false
    }

    fun speakReply(reply: String) {
        val cleanReply = reply.trim()

        if (cleanReply.isBlank()) return

        lastReply = cleanReply

        if (!voiceRepliesEnabled) {
            isSpeaking = false
            statusText = "Respuesta recibida · voz desactivada"
            return
        }

        stopVoiceOutput()
        errorMessage = ""
        statusText = "LIRA está preparando la voz..."

        voiceOutput.speak(
            text = cleanReply,
            onStarted = {
                isSpeaking = true
                statusText = "LIRA está hablando..."
            },
            onCompleted = {
                isSpeaking = false
                statusText = "LIRA respondió"
            },
            onError = { error ->
                isSpeaking = false
                statusText = "Respuesta recibida"
                errorMessage =
                    "No se pudo reproducir la respuesta con voz local: $error"
            }
        )
    }

    fun sendToLira(rawMessage: String) {
        val cleanMessage = rawMessage.trim()

        if (cleanMessage.isBlank() || isProcessing) {
            return
        }

        if (cleanMessage.length > 10000) {
            errorMessage =
                "El mensaje supera el límite de 10000 caracteres."
            return
        }

        if (isGroupArea && groupId.isNullOrBlank()) {
            errorMessage =
                "No se recibió el identificador de la comunidad."
            statusText = "No se pudo conectar con LIRA"
            return
        }

        stopVoiceOutput()
        errorMessage = ""
        isProcessing = true
        statusText = "LIRA está pensando..."

        conversation.add(
            VoiceLine(
                role = "user",
                content = cleanMessage
            )
        )

        if (isGroupArea) {
            LiraGroupAssistantApi.sendMessage(
                groupId = groupId!!,
                message = cleanMessage
            ) { result ->
                result.fold(
                    onSuccess = { response ->
                        val responseObject =
                            response.result as? JSONObject

                        val reply = responseObject
                            ?.optString("reply")
                            ?.trim()
                            .orEmpty()

                        if (reply.isNotBlank()) {
                            conversation.add(
                                VoiceLine(
                                    role = "assistant",
                                    content = reply
                                )
                            )

                            errorMessage = ""
                            speakReply(reply)
                        } else {
                            statusText = "Respuesta no disponible"
                            errorMessage =
                                "El servidor no devolvió el texto de respuesta de LIRA."
                        }

                        isProcessing = false
                    },
                    onFailure = { error ->
                        isProcessing = false
                        statusText = "No se pudo conectar con LIRA"
                        errorMessage = error.localizedMessage
                            ?: "No se pudo enviar el mensaje a LIRA Grupos."
                    }
                )
            }
        } else {
            val history = conversation
                .dropLast(1)
                .map { line ->
                    LiraChatMessage(
                        role = line.role,
                        content = line.content
                    )
                }
                .takeLast(30)

            LiraApiClient.sendMessage(
                message = cleanMessage,
                history = history
            ) { result ->
                result.fold(
                    onSuccess = { reply ->
                        val cleanReply = reply.trim()

                        if (cleanReply.isNotBlank()) {
                            conversation.add(
                                VoiceLine(
                                    role = "assistant",
                                    content = cleanReply
                                )
                            )

                            errorMessage = ""
                            speakReply(cleanReply)
                        } else {
                            statusText = "Respuesta no disponible"
                            errorMessage =
                                "LIRA no devolvió una respuesta válida."
                        }

                        isProcessing = false
                    },
                    onFailure = { error ->
                        isProcessing = false
                        statusText = "No se pudo conectar con LIRA"
                        errorMessage = error.localizedMessage
                            ?: "No se pudo enviar el mensaje a LIRA."
                    }
                )
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = VoiceBlack
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        stopVoiceOutput()
                        onBack()
                    }
                ) {
                    Text(
                        "‹",
                        color = VoiceWhite,
                        fontSize = 32.sp
                    )
                }

                Spacer(Modifier.width(8.dp))

                Column {
                    Text(
                        "LIRA",
                        color = VoiceWhite,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        if (isGroupArea) {
                            "Voz de la comunidad · ${groupName ?: "Grupo"}"
                        } else {
                            "Conversación con LIRA"
                        },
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
                    modifier = Modifier
                        .size(116.dp)
                        .background(
                            VoiceGraphite,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .background(
                                VoiceCharcoal,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "L",
                            color = VoiceWhite,
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    "LIRA",
                    color = VoiceWhite,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    statusText,
                    color = VoiceSilver,
                    fontSize = 13.sp
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val bars = listOf(
                        13, 22, 34, 19, 42, 26,
                        15, 31, 43, 20, 34, 15,
                        25, 38, 18, 29, 13
                    )

                    bars.forEach { height ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .width(4.dp)
                                .height(
                                    (if (isProcessing || isSpeaking) {
                                        height
                                    } else {
                                        height / 2
                                    }).dp
                                )
                                .background(
                                    VoiceMuted,
                                    RoundedCornerShape(5.dp)
                                )
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            voiceRepliesEnabled = !voiceRepliesEnabled

                            if (voiceRepliesEnabled) {
                                statusText = "Respuestas por voz activadas"
                            } else {
                                stopVoiceOutput()
                                statusText = "Respuestas por voz desactivadas"
                            }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            horizontal = 5.dp,
                            vertical = 8.dp
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = VoiceWhite
                        )
                    ) {
                        Text(
                            if (voiceRepliesEnabled) {
                                "Voz: activada"
                            } else {
                                "Voz: apagada"
                            },
                            fontSize = 10.sp,
                            maxLines = 2
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            stopVoiceOutput()
                            statusText = "Reproducción detenida"
                        },
                        modifier = Modifier.weight(1f),
                        enabled = isSpeaking,
                        contentPadding = PaddingValues(
                            horizontal = 5.dp,
                            vertical = 8.dp
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = VoiceWhite
                        )
                    ) {
                        Text(
                            "Detener",
                            fontSize = 10.sp
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            speakReply(lastReply)
                        },
                        modifier = Modifier.weight(1f),
                        enabled = voiceRepliesEnabled &&
                            lastReply.isNotBlank() &&
                            !isProcessing,
                        contentPadding = PaddingValues(
                            horizontal = 5.dp,
                            vertical = 8.dp
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = VoiceWhite
                        )
                    ) {
                        Text(
                            "Repetir",
                            fontSize = 10.sp
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                                if (conversation.isEmpty()) {
                    Text(
                        "Puedes hablar conmigo o escribirme.",
                        color = VoiceMuted,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(7.dp))

                    Text(
                        "El reconocimiento se realiza en tu teléfono.",
                        color = VoiceMuted,
                        fontSize = 11.sp
                    )
                }

                conversation.forEach { line ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        horizontalArrangement = if (
                            line.role == "user"
                        ) {
                            Arrangement.End
                        } else {
                            Arrangement.Start
                        }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .background(
                                    if (line.role == "user") {
                                        VoiceCharcoal
                                    } else {
                                        VoiceGraphite
                                    },
                                    RoundedCornerShape(17.dp)
                                )
                                .padding(13.dp)
                        ) {
                            Text(
                                if (line.role == "user") {
                                    "Tú"
                                } else {
                                    "LIRA"
                                },
                                color = VoiceSilver,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(Modifier.height(5.dp))

                            Text(
                                line.content,
                                color = VoiceWhite,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }

                if (isProcessing) {
                    Spacer(Modifier.height(12.dp))

                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = VoiceSilver,
                        strokeWidth = 2.dp
                    )
                }

                if (errorMessage.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))

                    Text(
                        errorMessage,
                        color = VoiceError,
                        fontSize = 12.sp
                    )
                }

                Spacer(Modifier.height(20.dp))
            }

            LiraVoiceCapture(
                modifier = Modifier.padding(bottom = 10.dp),
                onTranscription = { transcription ->
                    sendToLira(transcription)
                },
                onError = { error ->
                    errorMessage = error
                    statusText = "No se pudo reconocer la voz"
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = messageText,
                    onValueChange = {
                        messageText = it
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            "Escribe a LIRA...",
                            color = VoiceMuted
                        )
                    },
                    enabled = !isProcessing,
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
                            messageText = ""
                            sendToLira(clean)
                        }
                    },
                    enabled = !isProcessing &&
                        messageText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VoiceCharcoal,
                        contentColor = VoiceWhite
                    ),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Text(
                        "Enviar",
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
