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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext

private val VoiceScreenBlack = Color(0xFF090A0D)
private val VoiceScreenGraphite = Color(0xFF17191D)
private val VoiceScreenCharcoal = Color(0xFF292C32)
private val VoiceScreenWhite = Color(0xFFF0F1F3)
private val VoiceScreenSilver = Color(0xFFAEB3BC)
private val VoiceScreenMuted = Color(0xFF777D87)
private val VoiceScreenError = Color(0xFFE4777D)

private data class LiraVoiceConversationLine(
    val role: String,
    val content: String
)

@Composable
fun LiraVoiceConversationScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current

    val conversation = remember {
        mutableStateListOf<LiraVoiceConversationLine>()
    }

    val history = remember {
        mutableStateListOf<LiraChatMessage>()
    }

    var messageText by remember {
        mutableStateOf("")
    }

    var statusText by remember {
        mutableStateOf("Estoy aquí")
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    var isProcessing by remember {
        mutableStateOf(false)
    }

    var isSpeaking by remember {
        mutableStateOf(false)
    }

    var listeningEnabled by remember {
        mutableStateOf(false)
    }

    var speakingEnabled by remember {
        mutableStateOf(false)
    }

    var voiceStatusLoaded by remember {
        mutableStateOf(false)
    }

    LaunchedEffect(Unit) {
        LiraVoiceApi.getStatus { result ->
            result.fold(
                onSuccess = { status ->
                    listeningEnabled = status.listeningEnabled
                    speakingEnabled = status.speakingEnabled
                    voiceStatusLoaded = true

                    statusText = when {
                        status.listeningEnabled &&
                            status.speakingEnabled -> "Estoy aquí"

                        status.listeningEnabled ->
                            "Puedo escucharte; falta configurar mi voz."

                        status.speakingEnabled ->
                            "Puedo hablar; falta configurar la escucha."

                        else -> "La voz todavía no está configurada."
                    }
                },
                onFailure = { error ->
                    voiceStatusLoaded = true
                    statusText = "No pude conectar con el servicio vocal."
                    errorMessage = error.localizedMessage
                        ?: "No se pudo consultar el estado de voz."
                }
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            LiraVoicePlayback.stop()
        }
    }

    fun sendToLira(rawMessage: String) {
        val cleanMessage = rawMessage.trim()

        if (cleanMessage.isBlank() || isProcessing) return

        errorMessage = ""
        messageText = ""
        isProcessing = true
        isSpeaking = false
        statusText = "Estoy pensando..."

        LiraVoicePlayback.stop()

        conversation.add(
            LiraVoiceConversationLine(
                role = "user",
                content = cleanMessage
            )
        )

        val previousHistory = history.toList()

        LiraApiClient.sendMessage(
            message = cleanMessage,
            history = previousHistory
        ) { result ->
            result.fold(
                onSuccess = { reply ->
                    conversation.add(
                        LiraVoiceConversationLine(
                            role = "assistant",
                            content = reply
                        )
                    )

                    history.add(
                        LiraChatMessage(
                            role = "user",
                            content = cleanMessage
                        )
                    )

                    history.add(
                        LiraChatMessage(
                            role = "assistant",
                            content = reply
                        )
                    )

                    if (history.size > 30) {
                        history.removeAt(0)
                    }

                    if (speakingEnabled) {
                        statusText = "Estoy preparando mi voz..."

                        LiraVoiceApi.speak(reply) { speechResult ->
                            speechResult.fold(
                                onSuccess = { speech ->
                                    LiraVoicePlayback.play(
                                        context = context,
                                        speech = speech,
                                        onStarted = {
                                            isSpeaking = true
                                            isProcessing = false
                                            statusText = "Estoy hablando..."
                                        },
                                        onCompleted = {
                                            isSpeaking = false
                                            statusText = "Estoy aquí"
                                        },
                                        onError = { message ->
                                            isSpeaking = false
                                            isProcessing = false
                                            statusText = "Estoy aquí"
                                            errorMessage = message
                                        }
                                    )
                                },
                                onFailure = { error ->
                                    isProcessing = false
                                    isSpeaking = false
                                    statusText = "Estoy aquí"
                                    errorMessage = error.localizedMessage
                                        ?: "No pude generar mi voz."
                                }
                            )
                        }
                    } else {
                        isProcessing = false
                        statusText = "Estoy aquí"
                    }
                },
                onFailure = { error ->
                    isProcessing = false
                    statusText = "Estoy aquí"
                    errorMessage = error.localizedMessage
                        ?: "No pude responder en este momento."
                }
            )
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = VoiceScreenBlack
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
                    .padding(top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) {
                    Text(
                        "‹",
                        color = VoiceScreenWhite,
                        fontSize = 32.sp
                    )
                }

                Spacer(Modifier.width(8.dp))

                Column {
                    Text(
                        "LIRA",
                        color = VoiceScreenWhite,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "Conversación por voz",
                        color = VoiceScreenMuted,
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
                Spacer(Modifier.height(22.dp))

                Box(
                    modifier = Modifier
                        .size(116.dp)
                        .background(
                            VoiceScreenGraphite,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .background(
                                VoiceScreenCharcoal,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "L",
                            color = VoiceScreenWhite,
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    "LIRA",
                    color = VoiceScreenWhite,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.height(5.dp))

                Text(
                    statusText,
                    color = VoiceScreenSilver,
                    fontSize = 13.sp
                )

                Spacer(Modifier.height(22.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val bars = listOf(
                        13, 22, 34, 19, 42, 26, 15,
                        31, 43, 20, 34, 15, 25, 38,
                        18, 29, 13
                    )

                    bars.forEachIndexed { index, barHeight ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .width(4.dp)
                                .height(
                                    if (isSpeaking) {
                                        (barHeight + (index % 3) * 5).dp
                                    } else {
                                        (barHeight / 2).dp
                                    }
                                )
                                .background(
                                    if (isSpeaking) {
                                        VoiceScreenWhite
                                    } else {
                                        VoiceScreenMuted
                                    },
                                    RoundedCornerShape(5.dp)
                                )
                        )
                    }
                }

                Spacer(Modifier.height(15.dp))

                if (conversation.isEmpty()) {
                    Text(
                        "Puedes hablar conmigo o escribirme.",
                        color = VoiceScreenMuted,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        "Te escucharé y responderé con mi propia voz.",
                        color = VoiceScreenMuted,
                        fontSize = 11.sp
                    )
                }

                conversation.forEach { line ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        horizontalArrangement = if (line.role == "user") {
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
                                        VoiceScreenCharcoal
                                    } else {
                                        VoiceScreenGraphite
                                    },
                                    RoundedCornerShape(17.dp)
                                )
                                .padding(13.dp)
                        ) {
                            Text(
                                if (line.role == "user") "Tú" else "LIRA",
                                color = VoiceScreenSilver,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(Modifier.height(5.dp))

                            Text(
                                line.content,
                                color = VoiceScreenWhite,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }

                if (isProcessing) {
                    Spacer(Modifier.height(12.dp))

                    CircularProgressIndicator(
                        modifier = Modifier.size(23.dp),
                        color = VoiceScreenSilver,
                        strokeWidth = 2.dp
                    )
                }

                if (errorMessage.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))

                    Text(
                        errorMessage,
                        color = VoiceScreenError,
                        fontSize = 12.sp
                    )
                }

                Spacer(Modifier.height(18.dp))
            }

            if (!voiceStatusLoaded) {
                Text(
                    "Conectando con los servicios de voz...",
                    color = VoiceScreenMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            if (listeningEnabled) {
                LiraVoiceCapture(
                    modifier = Modifier.fillMaxWidth(),
                    onTranscription = { transcription ->
                        sendToLira(transcription)
                    },
                    onError = { message ->
                        errorMessage = message
                        statusText = "Estoy aquí"
                    }
                )
            } else {
                Text(
                    "La escucha por micrófono estará disponible cuando se configure Groq Whisper.",
                    color = VoiceScreenMuted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            VoiceScreenGraphite,
                            RoundedCornerShape(18.dp)
                        )
                        .padding(15.dp)
                )
            }

            Spacer(Modifier.height(10.dp))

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
                            color = VoiceScreenMuted
                        )
                    },
                    maxLines = 3,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = VoiceScreenWhite,
                        unfocusedTextColor = VoiceScreenWhite,
                        focusedBorderColor = VoiceScreenSilver,
                        unfocusedBorderColor = VoiceScreenCharcoal,
                        cursorColor = VoiceScreenWhite
                    )
                )

                Spacer(Modifier.width(8.dp))

                Button(
                    onClick = {
                        sendToLira(messageText)
                    },
                    enabled = messageText.isNotBlank() && !isProcessing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VoiceScreenCharcoal,
                        contentColor = VoiceScreenWhite
                    ),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Text("Enviar", fontSize = 12.sp)
                }
            }
        }
    }
}
