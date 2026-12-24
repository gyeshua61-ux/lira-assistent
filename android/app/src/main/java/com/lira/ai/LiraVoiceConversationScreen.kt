
package com.lira.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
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
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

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
    val mainHandler = remember {
        Handler(Looper.getMainLooper())
    }

    val isGroupArea = area.trim().equals(
        "groups",
        ignoreCase = true
    )

    val conversation = remember {
        mutableStateListOf<VoiceLine>()
    }

    var statusText by remember {
        mutableStateOf("Preparando LIRA LIVE...")
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    var messageText by remember {
        mutableStateOf("")
    }

    var isLiveActive by remember {
        mutableStateOf(false)
    }

    var isProcessing by remember {
        mutableStateOf(false)
    }

    var isSpeaking by remember {
        mutableStateOf(false)
    }

    var isListening by remember {
        mutableStateOf(false)
    }

    var pendingTranscript by remember {
        mutableStateOf<String?>(null)
    }

    val activePlaybackId = remember {
        AtomicLong(-1L)
    }

    val activeRequest = remember {
        AtomicReference<LiraLiveApiRequest?>(null)
    }

    val playback = remember {
        LiraLivePlaybackController()
    }

    val liveSession = remember(context) {
        LiraLiveSessionController(
            context = context,
            onStatus = { message ->
                statusText = message
                isListening = message.contains(
                    "escuchando",
                    ignoreCase = true
                )
            },
            onSpeechStarted = {
                activePlaybackId.set(-1L)

                activeRequest.getAndSet(null)?.cancel()

                playback.interruptForUserSpeech()

                isSpeaking = false
                isProcessing = false
                statusText = "Te estoy escuchando..."
            },
            onTranscript = { transcript ->
                val cleanTranscript = transcript.trim()

                if (cleanTranscript.isNotBlank()) {
                    pendingTranscript = cleanTranscript
                }
            },
            onError = { message ->
                errorMessage = message
                statusText = "Problema en el reconocimiento"
            }
        )
    }

    val audioFocus = remember(context) {
        LiraLiveAudioFocus(
            context = context,
            onFocusLost = {
                activePlaybackId.set(-1L)
                activeRequest.getAndSet(null)?.cancel()
                playback.interruptForUserSpeech()
                isSpeaking = false
                isProcessing = false
                statusText = "Audio interrumpido por el sistema"
            },
            onFocusGained = {
                if (isLiveActive && !liveSession.isListening()) {
                    liveSession.startListening()
                }
            },
            onFocusDucked = { ducked ->
                // La salida mantiene el volumen del sistema.
            },
            onFocusTransientLost = {
                activePlaybackId.set(-1L)
                activeRequest.getAndSet(null)?.cancel()
                playback.interruptForUserSpeech()
                isSpeaking = false
                isProcessing = false
                statusText =
                    "Audio pausado temporalmente; esperando al sistema..."
            }
        )
    }

    fun stopLive() {
        isLiveActive = false
        isListening = false
        isProcessing = false
        isSpeaking = false

        pendingTranscript = null

        activePlaybackId.set(-1L)

        activeRequest.getAndSet(null)?.cancel()

        playback.stopPlayback()

        liveSession.stopListening()

        audioFocus.abandonFocus()

        LiraLiveForegroundService.stop(context)

        statusText = "LIRA LIVE finalizado"
    }

    fun startLive() {
        if (isLiveActive) {
            return
        }

        if (isGroupArea && groupId.isNullOrBlank()) {
            errorMessage =
                "No se recibió el identificador de la comunidad."
            statusText = "No se pudo iniciar LIRA LIVE"
            return
        }

        errorMessage = ""

        val focusGranted = audioFocus.requestFocus()

        if (!focusGranted && !audioFocus.isFocusRequested()) {
            errorMessage =
                "Android no concedió el enfoque de audio."
            statusText = "No se pudo iniciar el audio"
            return
        }

        isLiveActive = true
        statusText = "Iniciando conversación..."

        LiraLiveForegroundService.start(context)

        if (focusGranted) {
            liveSession.startListening()
        } else {
            statusText = "Esperando disponibilidad del audio..."
        }
    }

    fun sendLiveTurn(rawText: String) {
        val cleanText = rawText.trim()

        if (
            cleanText.isBlank() ||
            !isLiveActive ||
            isProcessing
        ) {
            return
        }

        if (cleanText.length > 10000) {
            errorMessage =
                "El mensaje supera el límite de 10000 caracteres."
            return
        }

        if (isGroupArea && groupId.isNullOrBlank()) {
            errorMessage =
                "No se recibió el identificador de la comunidad."
            return
        }

        errorMessage = ""
        isProcessing = true
        isSpeaking = false

        activePlaybackId.set(-1L)
        activeRequest.getAndSet(null)?.cancel()
        playback.stopPlayback()

        conversation.add(
            VoiceLine(
                role = "user",
                content = cleanText
            )
        )

        val history = conversation
            .dropLast(1)
            .map { line ->
                LiraLiveMessage(
                    role = line.role,
                    content = line.content
                )
            }
            .takeLast(30)

        val playbackId = playback.beginPlayback()

        if (playbackId == null) {
            isProcessing = false
            errorMessage =
                "No se pudo iniciar la salida de audio de LIRA."
            statusText = "Error de reproducción"
            return
        }

        activePlaybackId.set(playbackId)

        statusText = "LIRA está preparando su respuesta..."

        val request = LiraLiveApi.sendTurn(
            text = cleanText,
            history = history,
            area = if (isGroupArea) "groups" else "informatica",
            groupId = groupId,
            onAssistantText = { assistantText ->
                val cleanAssistantText = assistantText.trim()

                if (
                    cleanAssistantText.isNotBlank() &&
                    activePlaybackId.get() == playbackId &&
                    isLiveActive
                ) {
                    mainHandler.post {
                        if (
                            activePlaybackId.get() == playbackId &&
                            isLiveActive
                        ) {
                            conversation.add(
                                VoiceLine(
                                    role = "assistant",
                                    content = cleanAssistantText
                                )
                            )

                            statusText = "LIRA está hablando..."
                        }
                    }
                }
            },
            onAudioChunk = { chunk ->
                if (
                    activePlaybackId.get() == playbackId &&
                    isLiveActive
                ) {
                    val written = playback.writeAudioChunk(
                        playbackId,
                        chunk,
                        0,
                        chunk.size
                    )

                    if (written > 0) {
                        mainHandler.post {
                            if (
                                activePlaybackId.get() == playbackId &&
                                isLiveActive
                            ) {
                                isSpeaking = true
                                statusText = "LIRA está hablando..."
                            }
                        }
                    }
                }
            },
            onComplete = {
                mainHandler.post {
                    if (activePlaybackId.get() == playbackId) {
                        playback.finishPlayback(playbackId)
                        activePlaybackId.set(-1L)
                        isSpeaking = false
                        isProcessing = false
                        statusText = "LIRA respondió"
                    }
                }
            },
            onError = { message ->
                mainHandler.post {
                    if (activePlaybackId.get() == playbackId) {
                        playback.stopPlayback()
                        activePlaybackId.set(-1L)
                        isSpeaking = false
                        isProcessing = false
                        errorMessage = message
                        statusText = "No se pudo completar la respuesta"
                    }
                }
            }
        )

        activeRequest.set(request)
    }

    val microphonePermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                startLive()
            } else {
                errorMessage =
                    "LIRA LIVE necesita permiso para utilizar el micrófono."
                statusText = "Permiso de micrófono denegado"
            }
        }

    fun requestMicrophoneAndStart() {
        val permissionGranted =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        if (permissionGranted) {
            startLive()
        } else {
            microphonePermissionLauncher.launch(
                Manifest.permission.RECORD_AUDIO
            )
        }
    }

    LaunchedEffect(pendingTranscript) {
        val transcript = pendingTranscript ?: return@LaunchedEffect

        pendingTranscript = null

        if (isLiveActive) {
            sendLiveTurn(transcript)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activePlaybackId.set(-1L)
            activeRequest.getAndSet(null)?.cancel()

            playback.close()
            liveSession.close()
            audioFocus.close()

            LiraLiveForegroundService.stop(context)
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
                        stopLive()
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
                            "LIRA LIVE · ${groupName ?: "Grupo"}"
                        } else {
                            "LIRA LIVE · Conversación"
                        },
                        color = VoiceMuted,
                        fontSize = 11.sp
                    )
                }

                Spacer(Modifier.weight(1f))

                if (isLiveActive) {
                    Text(
                        "LIVE",
                        color = Color(0xFFE4777D),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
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
                                    (if (
                                        isListening ||
                                        isProcessing ||
                                        isSpeaking
                                    ) {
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

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (isLiveActive) {
                            stopLive()
                        } else {
                            requestMicrophoneAndStart()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLiveActive) {
                            Color(0xFF713B40)
                        } else {
                            VoiceCharcoal
                        },
                        contentColor = VoiceWhite
                    ),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        if (isLiveActive) {
                            "Finalizar conversación LIVE"
                        } else {
                            "Iniciar conversación LIVE"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        activePlaybackId.set(-1L)
                        activeRequest.getAndSet(null)?.cancel()
                        playback.interruptForUserSpeech()
                        isSpeaking = false
                        isProcessing = false
                        statusText = "Respuesta interrumpida"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = isSpeaking || isProcessing,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = VoiceWhite
                    )
                ) {
                    Text("Interrumpir respuesta")
                }

                Spacer(Modifier.height(20.dp))

                if (conversation.isEmpty()) {
                    Text(
                        "Cuando inicies LIRA LIVE podrás hablar normalmente.",
                        color = VoiceMuted,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(7.dp))

                    Text(
                        "LIRA escucha desde el micrófono y responde con voz.",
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = messageText,
                    onValueChange = { value ->
                        messageText = value
                    },
                    modifier = Modifier.weight(1f),
                    enabled = isLiveActive && !isProcessing,
                    placeholder = {
                        Text(
                            "Escribir a LIRA...",
                            color = VoiceMuted
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = VoiceWhite,
                        unfocusedTextColor = VoiceWhite,
                        focusedBorderColor = VoiceSilver,
                        unfocusedBorderColor = VoiceCharcoal,
                        cursorColor = VoiceWhite
                    ),
                    shape = RoundedCornerShape(16.dp),
                    maxLines = 3
                )

                Spacer(Modifier.width(8.dp))

                Button(
                    onClick = {
                        val text = messageText.trim()

                        if (text.isNotBlank()) {
                            messageText = ""
                            sendLiveTurn(text)
                        }
                    },
                    enabled = isLiveActive &&
                        !isProcessing &&
                        messageText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VoiceCharcoal,
                        contentColor = VoiceWhite
                    ),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(
                        horizontal = 15.dp,
                        vertical = 15.dp
                    )
                ) {
                    Text("Enviar")
                }
            }
        }
    }
}    
