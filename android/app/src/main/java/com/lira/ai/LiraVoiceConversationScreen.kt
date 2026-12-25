package com.lira.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
private val VoiceLive = Color(0xFFB8D8C0)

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

    var statusText by remember {
        mutableStateOf("Preparando LIRA LIVE...")
    }

    var errorMessage by remember {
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

    val activeTurnId = remember {
        AtomicLong(0L)
    }

    val activeRequest = remember {
        AtomicReference<LiraLiveApiRequest?>(null)
    }

    val voiceEngine = remember(context) {
        LiraSherpaTts(context)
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
                activeTurnId.incrementAndGet()

                activeRequest.getAndSet(null)?.cancel()

                voiceEngine.stop()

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
                activeTurnId.incrementAndGet()
                activeRequest.getAndSet(null)?.cancel()
                voiceEngine.stop()

                isSpeaking = false
                isProcessing = false
                statusText = "Audio interrumpido por el sistema"
            },
            onFocusGained = {
                if (
                    isLiveActive &&
                    !liveSession.isListening()
                ) {
                    liveSession.startListening()
                }
            },
            onFocusDucked = { _ ->
                // Android administra la atenuación del audio.
            },
            onFocusTransientLost = {
                activeTurnId.incrementAndGet()
                activeRequest.getAndSet(null)?.cancel()
                voiceEngine.stop()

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

        activeTurnId.incrementAndGet()

        activeRequest.getAndSet(null)?.cancel()

        voiceEngine.stop()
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

        if (
            !focusGranted &&
            !audioFocus.isFocusRequested()
        ) {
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

        val turnId = activeTurnId.incrementAndGet()

        activeRequest.getAndSet(null)?.cancel()
        voiceEngine.stop()

        statusText = "LIRA está pensando..."

        val request = LiraLiveApi.sendTurn(
            text = cleanText,
            history = emptyList(),
            area = if (isGroupArea) {
                "groups"
            } else {
                "informatica"
            },
            groupId = groupId,
            onAssistantText = { assistantText ->
                val cleanAssistantText = assistantText.trim()

                if (
                    cleanAssistantText.isNotBlank() &&
                    activeTurnId.get() == turnId &&
                    isLiveActive
                ) {
                    statusText = "LIRA está preparando la voz..."

                    voiceEngine.speak(
                        text = cleanAssistantText,
                        onStarted = {
                            if (
                                activeTurnId.get() == turnId &&
                                isLiveActive
                            ) {
                                isSpeaking = true
                                statusText = "LIRA está hablando..."
                            }
                        },
                        onCompleted = {
                            if (
                                activeTurnId.get() == turnId &&
                                isLiveActive
                            ) {
                                isSpeaking = false
                                isProcessing = false
                                statusText = "Te estoy escuchando..."
                            }
                        },
                        onError = { message ->
                            if (
                                activeTurnId.get() == turnId &&
                                isLiveActive
                            ) {
                                isSpeaking = false
                                isProcessing = false
                                errorMessage = message
                                statusText =
                                    "No se pudo generar la voz de LIRA"
                            }
                        }
                    )
                }
            },
            onAudioChunk = { _ ->
                // El audio se genera localmente en Android.
            },
            onComplete = {
                if (
                    activeTurnId.get() == turnId &&
                    isLiveActive
                ) {
                    statusText = "LIRA está preparando la voz..."
                }
            },
            onError = { message ->
                mainHandler.post {
                    if (
                        activeTurnId.get() == turnId &&
                        isLiveActive
                    ) {
                        voiceEngine.stop()

                        isSpeaking = false
                        isProcessing = false

                        errorMessage = message
                        statusText =
                            "No se pudo completar la respuesta"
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
        val transcript = pendingTranscript
            ?: return@LaunchedEffect

        pendingTranscript = null
        sendLiveTurn(transcript)
    }

    DisposableEffect(Unit) {
        onDispose {
            activeTurnId.incrementAndGet()
            activeRequest.getAndSet(null)?.cancel()

            voiceEngine.release()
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
                .padding(horizontal = 22.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 12.dp),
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
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        if (isGroupArea) {
                            "LIVE · ${groupName ?: "Grupo"}"
                        } else {
                            "LIVE · Conversación"
                        },
                        color = VoiceMuted,
                        fontSize = 11.sp
                    )
                }

                Spacer(Modifier.weight(1f))

                if (isLiveActive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(
                                    VoiceLive,
                                    CircleShape
                                )
                        )

                        Spacer(Modifier.width(6.dp))

                        Text(
                            "EN VIVO",
                            color = VoiceLive,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(230.dp)
                            .background(
                                VoiceGraphite,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(
                                    if (isSpeaking) {
                                        194.dp
                                    } else {
                                        178.dp
                                    }
                                )
                                .background(
                                    VoiceCharcoal,
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(
                                        if (isListening) {
                                            148.dp
                                        } else {
                                            132.dp
                                        }
                                    )
                                    .background(
                                        VoiceGraphite,
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "L",
                                    color = VoiceWhite,
                                    fontSize = 76.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(30.dp))

                    Text(
                        "LIRA",
                        color = VoiceWhite,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(10.dp))

                    Text(
                        statusText,
                        color = VoiceSilver,
                        fontSize = 14.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        when {
                            isSpeaking ->
                                "Puedes interrumpirme cuando quieras."

                            isListening ->
                                "Habla con naturalidad. Te estoy escuchando."

                            isProcessing ->
                                "Estoy preparando una respuesta."

                            isLiveActive ->
                                "Conversación activa."

                            else ->
                                "Inicia una conversación por voz."
                        },
                        color = VoiceMuted,
                        fontSize = 12.sp
                    )

                    if (errorMessage.isNotBlank()) {
                        Spacer(Modifier.height(18.dp))

                        Text(
                            errorMessage,
                            color = VoiceError,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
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
                        .height(58.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLiveActive) {
                            Color(0xFF713B40)
                        } else {
                            VoiceCharcoal
                        },
                        contentColor = VoiceWhite
                    ),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        if (isLiveActive) {
                            "Finalizar conversación"
                        } else {
                            "Iniciar conversación"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(Modifier.height(12.dp))

                OutlinedButton(
                    onClick = {
                        activeTurnId.incrementAndGet()

                        activeRequest.getAndSet(null)?.cancel()
                        voiceEngine.stop()

                        isSpeaking = false
                        isProcessing = false

                        statusText = if (isLiveActive) {
                            "Respuesta interrumpida. Te escucho..."
                        } else {
                            "Respuesta interrumpida"
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    enabled = isSpeaking || isProcessing,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = VoiceWhite,
                        disabledContentColor = VoiceMuted
                    ),
                    border = ButtonDefaults.outlinedButtonBorder
                ) {
                    Text(
                        "Interrumpir a LIRA",
                        fontSize = 13.sp
                    )
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    "La voz se procesa localmente en este dispositivo.",
                    color = VoiceMuted,
                    fontSize = 10.sp
                )
            }
        }
    }
} 
