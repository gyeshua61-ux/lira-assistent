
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
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private fun isIntentionalInterruptionTranscript(rawTranscript: String): Boolean {
    val value = Normalizer.normalize(rawTranscript.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex(" +"), " ")
        .trim()
    if (value.isBlank()) return false
    if (value == "y eso") return true
    val commands = setOf("espera", "un momento", "espera un momento", "alto", "detente", "para un momento", "espera por favor")
    if (value in commands) return true
    val phrases = listOf(
        "que quisiste decir", "que quieres decir", "que significa",
        "como funciona", "por que ocurre", "que pasa con",
        "explicame eso", "explicame esa parte", "explicame mejor",
        "puedes explicarme", "puedes repetir", "no entendi",
        "no comprendi", "aclara esa parte", "repite esa parte"
    )
    if (phrases.any(value::contains)) return true
    val refersToExplanation = listOf("esa parte", "eso que dijiste", "lo que dijiste", "tu explicacion", "esa explicacion").any(value::contains)
    val asksQuestion = listOf("que ", "como ", "por que", "cual ", "donde ", "cuando ").any(value::contains)
    return refersToExplanation && asksQuestion
}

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
    groupName: String? = null,
    conversationType: String = "member"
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

    val activeTurnId = remember { AtomicLong(0L) }
    val assistantTurnActive = remember { AtomicBoolean(false) }
    val speechStartedDuringAssistant = remember { AtomicBoolean(false) }
    val conversationHistory = remember { mutableListOf<LiraLiveMessage>() }
    val currentUserPrompt = remember { AtomicReference<String?>(null) }
    val assistantResponseBuffer = remember { StringBuilder() }

    val activeRequest = remember {
        AtomicReference<LiraLiveApiRequest?>(null)
    }

    val queuedSpeechSegments = remember {
        AtomicLong(0L)
    }

    val streamFinished = remember {
        AtomicReference(false)
    }

    val speechChunkBuffer = remember {
        StringBuilder()
    }

    fun preserveCurrentTurn() {
        val userText = currentUserPrompt.getAndSet(null)
        val assistantText = assistantResponseBuffer.toString().trim()
        if (!userText.isNullOrBlank()) conversationHistory.add(LiraLiveMessage("user", userText.take(10000)))
        if (assistantText.isNotBlank()) conversationHistory.add(LiraLiveMessage("assistant", assistantText.take(10000)))
        while (conversationHistory.size > 30) conversationHistory.removeAt(0)
        assistantResponseBuffer.setLength(0)
    }

    val voiceEngine = remember(context) {
        LiraSherpaTts(context)
    }

    val liveSession = remember(context) {
        LiraLiveSessionController(
            context = context,
            onStatus = { message ->
                if (!assistantTurnActive.get()) statusText = message
                isListening = message.contains("escuchando", ignoreCase = true)
            },
            onSpeechStarted = {
                val assistantWasActive = assistantTurnActive.get()
                speechStartedDuringAssistant.set(assistantWasActive)
                if (!assistantWasActive) statusText = "Te estoy escuchando..."
            },
            onTranscript = transcriptCallback@{ transcript ->
                val cleanTranscript = transcript.trim()
                if (cleanTranscript.isNotBlank()) {
                    val interruptedAssistant = speechStartedDuringAssistant.getAndSet(false)
                    
                    if (interruptedAssistant) {
                        preserveCurrentTurn()
                        activeTurnId.incrementAndGet()
                        activeRequest.getAndSet(null)?.cancel()
                        voiceEngine.stop()
                        speechChunkBuffer.setLength(0)
                        queuedSpeechSegments.set(0L)
                        streamFinished.set(false)
                        assistantTurnActive.set(false)
                        isSpeaking = false
                        isProcessing = false
                        statusText = "Intervención detectada. Te escucho..."
                    }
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
                preserveCurrentTurn()
                assistantTurnActive.set(false)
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
                preserveCurrentTurn()
                assistantTurnActive.set(false)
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

    fun finishLiveTurnIfReady(turnId: Long) {
        if (
            activeTurnId.get() != turnId ||
            !isLiveActive ||
            !streamFinished.get() ||
            queuedSpeechSegments.get() > 0L
        ) {
            return
        }

        isSpeaking = false
        isProcessing = false
        assistantTurnActive.set(false)
        preserveCurrentTurn()
        statusText = "Te estoy escuchando..."

        if (!liveSession.isListening()) {
            liveSession.startListening()
        }
    }

    fun enqueueSpeechSegment(segment: String, turnId: Long) {
        val cleanSegment = segment.trim()

        if (
            cleanSegment.isBlank() ||
            activeTurnId.get() != turnId ||
            !isLiveActive
        ) {
            return
        }

        queuedSpeechSegments.incrementAndGet()
        statusText = "LIRA está preparando la voz..."

        voiceEngine.speak(
            text = cleanSegment,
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
                if (activeTurnId.get() == turnId && isLiveActive) {
                    val remaining = queuedSpeechSegments.decrementAndGet()
                        .coerceAtLeast(0L)
                    if (remaining == 0L && streamFinished.get()) {
                        finishLiveTurnIfReady(turnId)
                    }
                }
            },
            onError = { message ->
                if (
                    activeTurnId.get() == turnId &&
                    isLiveActive
                ) {
                    voiceEngine.stop()
                    queuedSpeechSegments.set(0L)
                    streamFinished.set(true)
                    speechChunkBuffer.setLength(0)
                    preserveCurrentTurn()
                    assistantTurnActive.set(false)
                    isSpeaking = false
                    isProcessing = false
                    errorMessage = message
                    statusText = "No se pudo generar la voz de LIRA"
                }
            }
        )
    }
        fun flushReadySpeechSegments(turnId: Long, flushRemainder: Boolean = false) {
        /*
         * Se agrupan frases sin esperar a que se acumule demasiado texto.
         * Esto permite iniciar la síntesis antes durante la respuesta SSE.
         */
        val minimumSegmentCharacters = 28

        while (speechChunkBuffer.isNotEmpty()) {
            var boundary = -1

            for (index in 0 until speechChunkBuffer.length) {
                val character = speechChunkBuffer[index]
                val isSentenceEnd = character == '.' ||
                    character == '!' ||
                    character == '?' ||
                    character == '…'
                val hasBoundary = index == speechChunkBuffer.lastIndex ||
                    speechChunkBuffer[index + 1].isWhitespace()

                if (isSentenceEnd && hasBoundary) {
                    val candidateLength = index + 1

                    if (
                        candidateLength >= minimumSegmentCharacters ||
                        flushRemainder
                    ) {
                        boundary = candidateLength
                        break
                    }
                }
            }

            if (boundary < 0 && !flushRemainder) {
                return
            }

            val end = if (boundary >= 0) boundary else speechChunkBuffer.length
            val segment = speechChunkBuffer.substring(0, end).trim()
            speechChunkBuffer.delete(0, end)

            if (segment.isNotBlank()) {
                enqueueSpeechSegment(segment, turnId)
            }

            while (
                speechChunkBuffer.isNotEmpty() &&
                speechChunkBuffer[0].isWhitespace()
            ) {
                speechChunkBuffer.deleteCharAt(0)
            }

            if (boundary < 0) {
                return
            }
        }
    }
        fun stopLive() {
        isLiveActive = false
        isListening = false
        isProcessing = false
        isSpeaking = false
        assistantTurnActive.set(false)
        speechStartedDuringAssistant.set(false)
        pendingTranscript = null
        currentUserPrompt.set(null)
        assistantResponseBuffer.setLength(0)
        conversationHistory.clear()
        speechChunkBuffer.setLength(0)
        queuedSpeechSegments.set(0L)
        streamFinished.set(false)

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

        if (
            conversationType != "member" &&
            conversationType != "admin"
        ) {
            errorMessage = "El modo de conversación de LIRA LIVE no es válido."
            return
        }

        if (!isGroupArea && conversationType != "member") {
            errorMessage = "El modo administrativo solo está disponible en Grupos."
            return
        }

        errorMessage = ""
        isProcessing = true
        isSpeaking = false
        assistantTurnActive.set(true)
        speechStartedDuringAssistant.set(false)
        currentUserPrompt.set(cleanText)
        assistantResponseBuffer.setLength(0)

        val turnId = activeTurnId.incrementAndGet()

        activeRequest.getAndSet(null)?.cancel()
        voiceEngine.stop()
        speechChunkBuffer.setLength(0)
        queuedSpeechSegments.set(0L)
        streamFinished.set(false)

        statusText = "LIRA está pensando..."

        val request = LiraLiveApi.sendTurn(
            text = cleanText,
            history = conversationHistory.toList(),
            area = if (isGroupArea) {
                "groups"
            } else {
                "informatica"
            },
            groupId = groupId,
            conversationType = conversationType,
            onAssistantText = { assistantText ->
                // El texto final se conserva para validar el cierre.
                // La voz se alimenta exclusivamente con fragmentos SSE.
                if (activeTurnId.get() == turnId) {
                    if (assistantText.isBlank()) {
                        errorMessage = "LIRA terminó sin contenido de voz."
                    } else {
                        assistantResponseBuffer.setLength(0)
                        assistantResponseBuffer.append(assistantText)
                    }
                }
            },
            onAssistantChunk = { chunk ->
                if (
                    chunk.isNotBlank() &&
                    activeTurnId.get() == turnId &&
                    isLiveActive
                ) {
                    speechChunkBuffer.append(chunk)
                    assistantResponseBuffer.append(chunk)
                    flushReadySpeechSegments(turnId)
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
                    flushReadySpeechSegments(
                        turnId = turnId,
                        flushRemainder = true
                    )
                    streamFinished.set(true)

                    if (queuedSpeechSegments.get() == 0L) {
                        finishLiveTurnIfReady(turnId)
                    } else {
                        statusText = "LIRA está hablando..."
                    }
                }
            },
            onError = { message ->
                mainHandler.post {
                    if (
                        activeTurnId.get() == turnId &&
                        isLiveActive
                    ) {
                        voiceEngine.stop()
                        speechChunkBuffer.setLength(0)
                        queuedSpeechSegments.set(0L)
                        streamFinished.set(true)

                        preserveCurrentTurn()
                        assistantTurnActive.set(false)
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
                        preserveCurrentTurn()
                        assistantTurnActive.set(false)
                        speechStartedDuringAssistant.set(false)
                        activeTurnId.incrementAndGet()
                        speechChunkBuffer.setLength(0)
                        queuedSpeechSegments.set(0L)
                        streamFinished.set(false)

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
