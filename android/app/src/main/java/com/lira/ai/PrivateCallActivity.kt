
package com.lira.ai

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private data class PrivateCallLaunch(
    val callId: String,
    val callType: String,
    val conversationId: String,
    val outgoing: Boolean,
    val rejoin: Boolean,
    val revision: Int
)

class PrivateCallActivity : ComponentActivity() {

    companion object {
        const val EXTRA_CALL_ID = "call_id"
        const val EXTRA_CALL_TYPE = "call_type"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        const val EXTRA_OUTGOING = "outgoing"
        const val EXTRA_REJOIN = "rejoin_call"

        fun createOutgoingIntent(
            context: Context,
            conversationId: String,
            callType: String
        ): Intent {
            return Intent(
                context,
                PrivateCallActivity::class.java
            ).apply {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_CALL_TYPE, callType)
                putExtra(EXTRA_OUTGOING, true)
            }
        }

        fun createIncomingIntent(
            context: Context,
            callId: String,
            callType: String
        ): Intent {
            return Intent(
                context,
                PrivateCallActivity::class.java
            ).apply {
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CALL_TYPE, callType)
                putExtra(EXTRA_OUTGOING, false)
            }
        }
    }

    private lateinit var launchState: MutableState<PrivateCallLaunch>

    private fun readLaunch(
        source: Intent,
        revision: Int
    ): PrivateCallLaunch {
        val type = source.getStringExtra(EXTRA_CALL_TYPE)
            ?: "audio"

        return PrivateCallLaunch(
            callId = source.getStringExtra(EXTRA_CALL_ID) ?: "",
            callType = if (type == "video") "video" else "audio",
            conversationId =
                source.getStringExtra(EXTRA_CONVERSATION_ID) ?: "",
            outgoing = source.getBooleanExtra(EXTRA_OUTGOING, false),
            rejoin = source.getBooleanExtra(EXTRA_REJOIN, false),
            revision = revision
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        launchState = mutableStateOf(readLaunch(intent, 0))

        setContent {
            val launch = launchState.value

            MaterialTheme {
                key(launch.revision) {
                    PrivateCallScreen(
                        activity = this,
                        initialCallId = launch.callId,
                        conversationId = launch.conversationId,
                        callType = launch.callType,
                        outgoing = launch.outgoing,
                        rejoinRequested = launch.rejoin
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        if (::launchState.isInitialized) {
            launchState.value = readLaunch(
                source = intent,
                revision = launchState.value.revision + 1
            )
        }
    }
}

private suspend fun getCallSession(
    callId: String
): Result<LiraPrivateCallSession> =
    suspendCancellableCoroutine { continuation ->
        LiraPrivateCallApi.getCall(callId) { result ->
            if (continuation.isActive) {
                continuation.resume(result)
            }
        }
    }

@Composable
private fun PrivateCallScreen(
    activity: PrivateCallActivity,
    initialCallId: String,
    conversationId: String,
    callType: String,
    outgoing: Boolean,
    rejoinRequested: Boolean
) {
    var callId by remember { mutableStateOf(initialCallId) }

    var status by remember {
        mutableStateOf(
            when {
                rejoinRequested -> "Recuperando llamada..."
                outgoing -> "Preparando llamada..."
                else -> "Llamada entrante"
            }
        )
    }

    var busy by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var waitingForAcceptance by remember { mutableStateOf(false) }
    var microphoneEnabled by remember { mutableStateOf(true) }
    var cameraEnabled by remember { mutableStateOf(callType == "video") }
    var frontCamera by remember { mutableStateOf(true) }
    var speakerEnabled by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf("") }
    var localTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var remoteTrack by remember { mutableStateOf<VideoTrack?>(null) }

    val audioManager = remember {
        activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    val previousAudioMode = remember { audioManager.mode }
    val previousSpeakerState = remember {
        audioManager.isSpeakerphoneOn
    }

    LaunchedEffect(initialCallId, callType, rejoinRequested) {
        if (initialCallId.isNotBlank()) {
            LiraPrivateCallService.saveActiveCall(
                context = activity,
                callId = initialCallId,
                callType = callType,
                phase = if (rejoinRequested) {
                    "connecting"
                } else {
                    "ringing"
                }
            )
        }
    }

    fun refreshVideoTracks() {
        localTrack = LiraCallManager.getLocalVideoTrack()
        remoteTrack = LiraCallManager.getRemoteVideoTrack()
    }

    DisposableEffect(Unit) {
        val removeListener =
            LiraCallManager.addVideoTrackListener {
                refreshVideoTracks()
            }

        onDispose {
            removeListener()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            audioManager.isSpeakerphoneOn = previousSpeakerState
            audioManager.mode = previousAudioMode
        }
    }

    LaunchedEffect(connected) {
        if (connected) {
            elapsedSeconds = 0

            while (connected) {
                delay(1000)
                elapsedSeconds++
            }
        }
    }

    fun formatDuration(seconds: Int): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remaining = seconds % 60

        return if (hours > 0) {
            "%02d:%02d:%02d".format(
                hours,
                minutes,
                remaining
            )
        } else {
            "%02d:%02d".format(minutes, remaining)
        }
    }

    fun stopCallService() {
        LiraPrivateCallService.clearActiveCall(
            context = activity,
            callId = callId.takeIf { it.isNotBlank() }
        )

        activity.stopService(
            Intent(activity, LiraPrivateCallService::class.java)
        )
    }

    fun clearSavedCall() {
        if (callId.isNotBlank()) {
            LiraPrivateCallService.clearActiveCall(
                context = activity,
                callId = callId
            )
        }
    }

    fun finishCall(action: String) {
        if (busy) return

        busy = true
        status = "Finalizando llamada..."

        LiraCallManager.disconnect {
            LiraPrivateCallApi.endCall(
                callId = callId,
                action = action
            ) {
                connected = false
                waitingForAcceptance = false
                stopCallService()
                activity.finish()
            }
        }
    }

    fun cleanupAcceptedCall(message: String) {
        status = "No se pudo conectar"
        errorMessage = message
        connected = false
        waitingForAcceptance = false
        busy = true

        LiraCallManager.disconnect {
            if (callId.isBlank()) {
                clearSavedCall()
                busy = false
                return@disconnect
            }

            LiraPrivateCallApi.endCall(
                callId = callId,
                action = "end"
            ) {
                stopCallService()
                busy = false
            }
        }
    }

    fun connectToSession(session: LiraPrivateCallSession) {
        val serverUrl = session.serverUrl
        val token = session.participantToken

        if (serverUrl.isNullOrBlank() || token.isNullOrBlank()) {
            cleanupAcceptedCall(
                "El servidor no proporcionó los datos de conexión."
            )
            return
        }

        LiraPrivateCallService.saveActiveCall(
            context = activity,
            callId = callId,
            callType = callType,
            phase = "connecting"
        )

        status = "Conectando llamada..."
        busy = true

        LiraCallManager.connect(
            context = activity,
            serverUrl = serverUrl,
            participantToken = token,
            callType = callType
        ) { result ->
            result.fold(
                onSuccess = {
                    connected = true
                    waitingForAcceptance = false
                    busy = false
                    status = "Llamada conectada"

                    microphoneEnabled =
                        LiraCallManager.isMicrophoneEnabled()

                    cameraEnabled =
                        LiraCallManager.isCameraEnabled()

                    frontCamera =
                        LiraCallManager.isFrontCamera()

                    errorMessage = ""
                    refreshVideoTracks()

                    try {
                        LiraPrivateCallService.start(
                            activity,
                            callId,
                            callType
                        )
                    } catch (error: Exception) {
                        errorMessage =
                            "La llamada está conectada, pero no se pudo iniciar la notificación persistente."
                    }
                },
                onFailure = { error ->
                    cleanupAcceptedCall(
                        error.localizedMessage
                            ?: "No se pudo conectar la llamada."
                    )
                }
            )
        }
    }

    fun restoreCall() {
        if (busy || callId.isBlank()) {
            if (callId.isBlank()) {
                errorMessage = "No se encontró el identificador de llamada."
            }
            return
        }

        if (LiraCallManager.isConnected()) {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            connected = true
            busy = false
            waitingForAcceptance = false
            status = "Llamada conectada"

            microphoneEnabled =
                LiraCallManager.isMicrophoneEnabled()

            cameraEnabled =
                LiraCallManager.isCameraEnabled()

            frontCamera =
                LiraCallManager.isFrontCamera()

            speakerEnabled = audioManager.isSpeakerphoneOn
            errorMessage = ""
            refreshVideoTracks()

            try {
                LiraPrivateCallService.start(
                    activity,
                    callId,
                    callType
                )
            } catch (error: Exception) {
                errorMessage =
                    "La llamada continúa conectada, pero no se pudo actualizar la notificación."
            }

            return
        }

        if (LiraCallManager.isConnecting()) {
            status = "Esperando a que termine la conexión..."
            errorMessage =
                "La conexión todavía está en curso. Intenta recuperar la pantalla nuevamente."
            return
        }

        busy = true
        status = "Consultando llamada activa..."
        errorMessage = ""

        LiraPrivateCallService.saveActiveCall(
            context = activity,
            callId = callId,
            callType = callType,
            phase = "connecting"
        )

        activity.lifecycleScope.launch {
            val result = getCallSession(callId)

            result.fold(
                onSuccess = { session ->
                    when (session.status) {
                        "accepted" -> {
                            if (
                                session.callType.isNotBlank() &&
                                session.callType != callType
                            ) {
                                busy = false
                                status = "Tipo de llamada incompatible"
                                errorMessage =
                                    "El tipo de llamada recibido no coincide con esta pantalla."
                            } else {
                                connectToSession(session)
                            }
                        }

                        "ringing" -> {
                            busy = false
                            waitingForAcceptance = true
                            status = "La llamada todavía está sonando"
                            errorMessage =
                                "La otra persona aún no ha aceptado la llamada."

                            LiraPrivateCallService.saveActiveCall(
                                activity,
                                callId,
                                callType,
                                "ringing"
                            )
                        }

                        "rejected" -> {
                            busy = false
                            status = "Llamada rechazada"
                            errorMessage =
                                "La otra persona rechazó la llamada."
                            clearSavedCall()
                            stopCallService()
                        }

                        "ended" -> {
                            busy = false
                            status = "Llamada finalizada"
                            errorMessage =
                                "Esta llamada ya terminó."
                            clearSavedCall()
                            stopCallService()
                        }

                        else -> {
                            busy = false
                            status = "No se pudo recuperar la llamada"
                            errorMessage =
                                "El servidor devolvió un estado de llamada desconocido."
                        }
                    }
                },
                onFailure = { error ->
                    busy = false
                    status = "Error al recuperar la llamada"
                    errorMessage =
                        error.localizedMessage
                            ?: "No se pudo consultar el estado de la llamada."
                }
            )
        }
    }

    
    fun acceptIncomingCall() {
        if (busy || callId.isBlank()) return

        LiraPrivateCallService.saveActiveCall(
            context = activity,
            callId = callId,
            callType = callType,
            phase = "connecting"
        )

        busy = true
        errorMessage = ""
        status = "Aceptando llamada..."

        LiraPrivateCallApi.acceptCall(callId) { result ->
            result.fold(
                onSuccess = { session ->
                    connectToSession(session)
                },
                onFailure = { error ->
                    busy = false
                    status = "No se pudo aceptar"
                    errorMessage =
                        error.localizedMessage
                            ?: "No se pudo aceptar la llamada."
                }
            )
        }
    }

    fun startOutgoingCall() {
        if (busy || conversationId.isBlank()) {
            errorMessage = "No se encontró la conversación."
            return
        }

        busy = true
        status = "Llamando..."
        errorMessage = ""

        LiraPrivateCallApi.startCall(
            conversationId = conversationId,
            callType = callType
        ) { result ->
            result.fold(
                onSuccess = { session ->
                    callId = session.callId

                    LiraPrivateCallService.saveActiveCall(
                        context = activity,
                        callId = session.callId,
                        callType = callType,
                        phase = "ringing"
                    )

                    status = "Esperando respuesta..."
                    busy = false
                    waitingForAcceptance = true
                },
                onFailure = { error ->
                    busy = false
                    status = "No se pudo iniciar"
                    errorMessage =
                        error.localizedMessage
                            ?: "No se pudo iniciar la llamada."
                }
            )
        }
    }

    fun toggleSpeaker() {
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            speakerEnabled = !speakerEnabled
            audioManager.isSpeakerphoneOn = speakerEnabled
        } catch (error: Exception) {
            errorMessage = "No se pudo cambiar la salida de audio."
        }
    }

    fun toggleMicrophone() {
        val newValue = !microphoneEnabled

        LiraCallManager.setMicrophoneEnabled(newValue) { result ->
            result.fold(
                onSuccess = {
                    microphoneEnabled = newValue
                    errorMessage = ""
                },
                onFailure = {
                    errorMessage = "No se pudo cambiar el micrófono."
                }
            )
        }
    }

    fun toggleCamera() {
        val newValue = !cameraEnabled

        LiraCallManager.setCameraEnabled(newValue) { result ->
            result.fold(
                onSuccess = {
                    cameraEnabled = newValue
                    refreshVideoTracks()
                    errorMessage = ""
                },
                onFailure = {
                    errorMessage = "No se pudo cambiar la cámara."
                }
            )
        }
    }

    fun switchCamera() {
        LiraCallManager.switchCamera { result ->
            result.fold(
                onSuccess = {
                    frontCamera = LiraCallManager.isFrontCamera()
                    refreshVideoTracks()
                    errorMessage = ""
                },
                onFailure = { error ->
                    errorMessage =
                        error.localizedMessage
                            ?: "No se pudo cambiar de cámara."
                }
            )
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->
            val granted = permissions.values.all { it }

            if (!granted) {
                errorMessage =
                    "Necesitas permitir el acceso al micrófono y la cámara."
                return@rememberLauncherForActivityResult
            }

            if (rejoinRequested) {
                restoreCall()
            } else if (outgoing && callId.isBlank()) {
                startOutgoingCall()
            } else {
                acceptIncomingCall()
            }
        }

    fun requestCallPermissions() {
        val required = mutableListOf(
            Manifest.permission.RECORD_AUDIO
        )

        if (callType == "video") {
            required.add(Manifest.permission.CAMERA)
        }

        val missing = required.filter {
            ContextCompat.checkSelfPermission(
                activity,
                it
            ) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            if (rejoinRequested) {
                restoreCall()
            } else if (outgoing && callId.isBlank()) {
                startOutgoingCall()
            } else {
                acceptIncomingCall()
            }
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    LaunchedEffect(rejoinRequested, initialCallId) {
        if (!rejoinRequested || initialCallId.isBlank()) {
            return@LaunchedEffect
        }

        val required = mutableListOf(
            Manifest.permission.RECORD_AUDIO
        )

        if (callType == "video") {
            required.add(Manifest.permission.CAMERA)
        }

        val permissionsGranted = required.all {
            ContextCompat.checkSelfPermission(
                activity,
                it
            ) == PackageManager.PERMISSION_GRANTED
        }

        if (!permissionsGranted) {
            status = "Se necesitan permisos para recuperar la llamada"
            errorMessage =
                "Permite el micrófono y la cámara para volver a conectarte."
            return@LaunchedEffect
        }

        var attempts = 0

        while (
            LiraCallManager.isConnecting() &&
            attempts < 40
        ) {
            delay(500)
            attempts++
        }

        if (LiraCallManager.isConnecting()) {
            status = "La conexión sigue en curso"
            errorMessage =
                "No se pudo recuperar la llamada porque la conexión anterior no terminó."
            return@LaunchedEffect
        }

        restoreCall()
    }

    
    LaunchedEffect(waitingForAcceptance, callId) {
        if (!waitingForAcceptance || callId.isBlank()) {
            return@LaunchedEffect
        }

        var finished = false

        repeat(60) {
            delay(2000)

            if (!waitingForAcceptance || connected) {
                finished = true
                return@LaunchedEffect
            }

            val result = getCallSession(callId)

            result.fold(
                onSuccess = { session ->
                    when (session.status) {
                        "accepted" -> {
                            finished = true
                            connectToSession(session)
                            return@LaunchedEffect
                        }

                        "rejected" -> {
                            finished = true
                            waitingForAcceptance = false
                            status = "Llamada rechazada"
                            errorMessage =
                                "La otra persona rechazó la llamada."
                            clearSavedCall()
                            stopCallService()
                            return@LaunchedEffect
                        }

                        "ended" -> {
                            finished = true
                            waitingForAcceptance = false
                            status = "Llamada finalizada"
                            errorMessage =
                                "La llamada ya no está disponible."
                            clearSavedCall()
                            stopCallService()
                            return@LaunchedEffect
                        }
                    }
                },
                onFailure = {
                    // Un fallo temporal no cancela inmediatamente la llamada.
                }
            )
        }

        if (!finished && waitingForAcceptance) {
            waitingForAcceptance = false
            finishCall("cancel")
        }
    }

    val currentRoom = LiraCallManager.getRoom()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08090B))
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "LIRA",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = if (callType == "video") {
                "Videollamada privada"
            } else {
                "Llamada privada"
            },
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = if (connected) {
                formatDuration(elapsedSeconds)
            } else {
                status
            },
            color = Color.LightGray,
            fontSize = 15.sp
        )

        if (callType == "video") {
            Spacer(modifier = Modifier.height(20.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF17191D))
            ) {
                if (
                    connected &&
                    remoteTrack != null &&
                    currentRoom != null
                ) {
                    VideoTrackView(
                        room = currentRoom,
                        track = remoteTrack!!,
                        mirror = false,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = if (connected) {
                                "Esperando vídeo de la otra persona"
                            } else {
                                "La cámara aparecerá aquí"
                            },
                            color = Color.LightGray,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                if (
                    connected &&
                    cameraEnabled &&
                    localTrack != null &&
                    currentRoom != null
                ) {
                    VideoTrackView(
                        room = currentRoom,
                        track = localTrack!!,
                        mirror = frontCamera,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                            .width(112.dp)
                            .aspectRatio(0.68f)
                            .clip(RoundedCornerShape(16.dp))
                    )
                } else if (connected && !cameraEnabled) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                            .size(112.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF292C32)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cámara apagada",
                                color = Color.White,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.height(36.dp))

            Surface(
                modifier = Modifier.size(150.dp),
                shape = CircleShape,
                color = Color(0xFF25282E)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "L",
                        color = Color.White,
                        fontSize = 64.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(30.dp))
        }

        if (errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = errorMessage,
                color = Color(0xFFFF8585),
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        if (connected) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallControlButton(
                    label = if (microphoneEnabled) {
                        "Micrófono"
                    } else {
                        "Silenciado"
                    },
                    active = microphoneEnabled,
                    enabled = !busy,
                    onClick = { toggleMicrophone() }
                )

                CallControlButton(
                    label = if (speakerEnabled) {
                        "Altavoz"
                    } else {
                        "Auricular"
                    },
                    active = speakerEnabled,
                    enabled = !busy,
                    onClick = { toggleSpeaker() }
                )

                if (callType == "video") {
                    CallControlButton(
                        label = if (cameraEnabled) {
                            "Cámara"
                        } else {
                            "Cámara off"
                        },
                        active = cameraEnabled,
                        enabled = !busy,
                        onClick = { toggleCamera() }
                    )
                }
            }

            if (callType == "video" && cameraEnabled) {
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = { switchCamera() },
                    enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        if (frontCamera) {
                            "Cambiar a cámara trasera"
                        } else {
                            "Cambiar a cámara frontal"
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = { finishCall("end") },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFB3261E),
                    contentColor = Color.White
                )
            ) {
                Text("Finalizar llamada")
            }
        } else if (rejoinRequested) {
            Button(
                onClick = { requestCallPermissions() },
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text("Recuperar llamada")
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = { finishCall("end") },
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Finalizar llamada",
                    color = Color.White
                )
            }
        } else if (outgoing) {
            Button(
                onClick = { requestCallPermissions() },
                enabled = !busy &&
                    !waitingForAcceptance &&
                    conversationId.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text("Iniciar llamada")
            }

            if (waitingForAcceptance) {
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = { finishCall("cancel") },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Cancelar llamada",
                        color = Color.White
                    )
                }
            }
        } else {
            Button(
                onClick = { requestCallPermissions() },
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text("Aceptar llamada")
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = { finishCall("reject") },
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Rechazar",
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun CallControlButton(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            modifier = Modifier.size(68.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (active) {
                    Color(0xFF343840)
                } else {
                    Color(0xFF202329)
                },
                contentColor = Color.White
            )
        ) {
            Text(
                text = if (active) "ON" else "OFF",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun VideoTrackView(
    room: Room,
    track: VideoTrack,
    mirror: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val renderer = remember(room) {
        SurfaceViewRenderer(context)
    }

    AndroidView(
        factory = {
            room.initVideoRenderer(renderer)
            renderer.apply {
                setMirror(mirror)
            }
        },
        modifier = modifier,
        update = {
            it.setMirror(mirror)
        }
    )

    DisposableEffect(track, renderer) {
        track.addRenderer(renderer)

        onDispose {
            track.removeRenderer(renderer)
        }
    }

    DisposableEffect(room, renderer) {
        onDispose {
            renderer.release()
        }
    }
}
