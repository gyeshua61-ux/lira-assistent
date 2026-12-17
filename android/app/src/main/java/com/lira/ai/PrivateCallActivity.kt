package com.lira.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private val CallBackground = Color(0xFF090A0D)
private val CallSurface = Color(0xFF17191F)
private val CallSurfaceActive = Color(0xFF292D36)
private val CallText = Color(0xFFF4F4F5)
private val CallMutedText = Color(0xFF9A9DA6)
private val CallRed = Color(0xFFE5484D)
private val CallGreen = Color(0xFF28A879)

private data class PrivateCallLaunch(
    val callId: String,
    val callType: String,
    val conversationId: String,
    val outgoing: Boolean,
    val rejoin: Boolean,
    val contactName: String,
    val contactLiraId: String,
    val contactPhotoUrl: String,
    val callAction: String,
    val revision: Int
)

class PrivateCallActivity : ComponentActivity() {

    companion object {
        const val EXTRA_CALL_ID = "call_id"
        const val EXTRA_CALL_TYPE = "call_type"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        const val EXTRA_OUTGOING = "outgoing"
        const val EXTRA_REJOIN = "rejoin_call"
        const val EXTRA_CONTACT_NAME = "contact_name"
        const val EXTRA_CONTACT_LIRA_ID = "contact_lira_id"
        const val EXTRA_CONTACT_PHOTO_URL = "contact_photo_url"
        const val EXTRA_CALL_ACTION = "call_action"
        const val EXTRA_CALLER_NAME = "caller_name"
        const val EXTRA_CALLER_LIRA_ID = "caller_lira_id"
        const val EXTRA_CALLER_PHOTO_URL = "caller_photo_url"
        const val ACTION_ACCEPT = "accept"
        const val ACTION_REJECT = "reject"

        fun createOutgoingIntent(
            context: Context,
            conversationId: String,
            callType: String,
            contactName: String = "",
            contactPhotoUrl: String = "",
            contactLiraId: String = ""
        ): Intent {
            return Intent(
                context,
                PrivateCallActivity::class.java
            ).apply {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_CALL_TYPE, callType)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_CONTACT_PHOTO_URL, contactPhotoUrl)
                putExtra(EXTRA_CONTACT_LIRA_ID, contactLiraId)
                putExtra(EXTRA_OUTGOING, true)
            }
        }

        fun createIncomingIntent(
            context: Context,
            callId: String,
            callType: String,
            callerName: String = "",
            callerLiraId: String = "",
            callerPhotoUrl: String = "",
            callAction: String = ""
        ): Intent {
            return Intent(
                context,
                PrivateCallActivity::class.java
            ).apply {
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CALL_TYPE, callType)
                putExtra(EXTRA_CONTACT_NAME, callerName)
                putExtra(EXTRA_CONTACT_LIRA_ID, callerLiraId)
                putExtra(EXTRA_CONTACT_PHOTO_URL, callerPhotoUrl)
                putExtra(EXTRA_CALL_ACTION, callAction)
                putExtra(EXTRA_OUTGOING, false)
            }
        }
    }

    private lateinit var launchState: MutableState<PrivateCallLaunch>

    private fun readLaunch(
        source: Intent,
        revision: Int
    ): PrivateCallLaunch {
        val type = source.getStringExtra(EXTRA_CALL_TYPE) ?: "audio"

        return PrivateCallLaunch(
            callId = source.getStringExtra(EXTRA_CALL_ID) ?: "",
            callType = if (type == "video") "video" else "audio",
            conversationId =
                source.getStringExtra(EXTRA_CONVERSATION_ID) ?: "",
            outgoing = source.getBooleanExtra(EXTRA_OUTGOING, false),
            rejoin = source.getBooleanExtra(EXTRA_REJOIN, false),
            contactName = source.getStringExtra(EXTRA_CONTACT_NAME)
                ?: source.getStringExtra(EXTRA_CALLER_NAME).orEmpty(),
            contactLiraId = source.getStringExtra(EXTRA_CONTACT_LIRA_ID)
                ?: source.getStringExtra(EXTRA_CALLER_LIRA_ID).orEmpty(),
            contactPhotoUrl = source.getStringExtra(EXTRA_CONTACT_PHOTO_URL)
                ?: source.getStringExtra(EXTRA_CALLER_PHOTO_URL).orEmpty(),
            callAction = source.getStringExtra(EXTRA_CALL_ACTION).orEmpty(),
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
                        rejoinRequested = launch.rejoin,
                        contactName = launch.contactName,
                        contactLiraId = launch.contactLiraId,
                        contactPhotoUrl = launch.contactPhotoUrl,
                        callAction = launch.callAction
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
    rejoinRequested: Boolean,
    contactName: String,
    contactLiraId: String,
    contactPhotoUrl: String,
    callAction: String
) {
    var callId by remember { mutableStateOf(initialCallId) }
    var status by remember {
        mutableStateOf(
            when {
                rejoinRequested -> "Recuperando llamada"
                outgoing -> "Preparando llamada"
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
                phase = if (rejoinRequested) "connecting" else "ringing"
            )
        }
    }

    fun refreshVideoTracks() {
        localTrack = LiraCallManager.getLocalVideoTrack()
        remoteTrack = LiraCallManager.getRemoteVideoTrack()
    }

    DisposableEffect(Unit) {
        val removeListener = LiraCallManager.addVideoTrackListener {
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
            "%02d:%02d:%02d".format(hours, minutes, remaining)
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
        status = "Finalizando llamada"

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

        status = "Conectando llamada"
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
                    cameraEnabled = LiraCallManager.isCameraEnabled()
                    frontCamera = LiraCallManager.isFrontCamera()
                    errorMessage = ""
                    refreshVideoTracks()

                    try {
                        LiraPrivateCallService.start(
                            activity,
                            callId,
                            callType
                        )
                    } catch (_: Exception) {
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
            microphoneEnabled = LiraCallManager.isMicrophoneEnabled()
            cameraEnabled = LiraCallManager.isCameraEnabled()
            frontCamera = LiraCallManager.isFrontCamera()
            speakerEnabled = audioManager.isSpeakerphoneOn
            errorMessage = ""
            refreshVideoTracks()

            try {
                LiraPrivateCallService.start(
                    activity,
                    callId,
                    callType
                )
            } catch (_: Exception) {
                errorMessage =
                    "La llamada continúa conectada, pero no se pudo actualizar la notificación."
            }
            return
        }

        if (LiraCallManager.isConnecting()) {
            status = "Esperando a que termine la conexión"
            errorMessage =
                "La conexión todavía está en curso. Intenta recuperar la pantalla nuevamente."
            return
        }

        busy = true
        status = "Consultando llamada activa"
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
                            errorMessage = "Esta llamada ya terminó."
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
                    errorMessage = error.localizedMessage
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
        status = "Aceptando llamada"

        LiraPrivateCallApi.acceptCall(callId) { result ->
            result.fold(
                onSuccess = { session ->
                    connectToSession(session)
                },
                onFailure = { error ->
                    busy = false
                    status = "No se pudo aceptar"
                    errorMessage = error.localizedMessage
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
        status = "Llamando"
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

                    status = "Esperando respuesta"
                    busy = false
                    waitingForAcceptance = true
                },
                onFailure = { error ->
                    busy = false
                    status = "No se pudo iniciar"
                    errorMessage = error.localizedMessage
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
        } catch (_: Exception) {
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
                    errorMessage = error.localizedMessage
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

    LaunchedEffect(callAction, callId) {
        when (callAction) {
            PrivateCallActivity.ACTION_ACCEPT -> requestCallPermissions()
            PrivateCallActivity.ACTION_REJECT -> finishCall("reject")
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
        Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CallBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = 22.dp,
                    vertical = 20.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "LIRA",
                    color = CallText,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp
                )

                Surface(
                    shape = RoundedCornerShape(50.dp),
                    color = CallSurface
                ) {
                    Text(
                        text = if (callType == "video") {
                            "VIDEOLLAMADA"
                        } else {
                            "LLAMADA DE VOZ"
                        },
                        modifier = Modifier.padding(
                            horizontal = 12.dp,
                            vertical = 7.dp
                        ),
                        color = CallMutedText,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                }
            }

            if (contactName.isNotBlank() || contactLiraId.isNotBlank()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = contactName.ifBlank { "Contacto LIRA" },
                        color = CallText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (contactLiraId.isNotBlank()) {
                        Text(
                            text = "@${contactLiraId.removePrefix("@")}",
                            color = CallMutedText,
                            fontSize = 12.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            } else {
                Spacer(modifier = Modifier.height(20.dp))
            }

            if (callType == "video") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0xFF111318))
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
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            CallAvatar(
                                name = contactName,
                                photoUrl = contactPhotoUrl,
                                size = 112.dp,
                                textSize = 48.sp
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            Text(
                                text = if (connected) {
                                    "Esperando vídeo"
                                } else {
                                    "Videollamada"
                                },
                                color = CallText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(modifier = Modifier.height(7.dp))

                            Text(
                                text = if (connected) {
                                    "La otra persona todavía no transmite vídeo"
                                } else {
                                    status
                                },
                                color = CallMutedText,
                                fontSize = 13.sp,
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
                                .width(108.dp)
                                .aspectRatio(0.68f)
                                .clip(RoundedCornerShape(18.dp))
                        )
                    } else if (connected && !cameraEnabled) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(12.dp)
                                .size(
                                    width = 108.dp,
                                    height = 150.dp
                                ),
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xFF252832)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Cámara apagada",
                                    color = CallMutedText,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp),
                        color = Color(0x99000000),
                        shape = RoundedCornerShape(50.dp)
                    ) {
                        Text(
                            text = if (connected) {
                                formatDuration(elapsedSeconds)
                            } else {
                                status
                            },
                            modifier = Modifier.padding(
                                horizontal = 13.dp,
                                vertical = 8.dp
                            ),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))

                CallAvatar(
                    name = contactName,
                    photoUrl = contactPhotoUrl,
                    size = 154.dp,
                    textSize = 68.sp
                )

                Spacer(modifier = Modifier.height(27.dp))

                Text(
                    text = contactName.ifBlank { "Llamada privada" },
                    color = CallText,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(9.dp))

                Text(
                    text = if (connected) {
                        formatDuration(elapsedSeconds)
                    } else {
                        status
                    },
                    color = CallMutedText,
                    fontSize = 15.sp
                )

                Spacer(modifier = Modifier.weight(1f))
            }

            if (errorMessage.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = errorMessage,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x332D171A))
                        .padding(12.dp),
                    color = Color(0xFFFF9297),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            if (connected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CallControlButton(
                        icon = if (microphoneEnabled) "♩" else "×",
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
                        icon = if (speakerEnabled) "◖" else "◗",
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
                            icon = if (cameraEnabled) "▣" else "×",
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
                    Spacer(modifier = Modifier.height(15.dp))

                    OutlinedButton(
                        onClick = { switchCamera() },
                        enabled = !busy,
                        shape = RoundedCornerShape(50.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = CallText
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            Color(0xFF454954)
                        )
                    ) {
                        Text(
                            text = if (frontCamera) {
                                "↻  Cambiar a cámara trasera"
                            } else {
                                "↻  Cambiar a cámara frontal"
                            },
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                HangUpButton(
                    label = "Finalizar llamada",
                    enabled = !busy,
                    onClick = { finishCall("end") }
                )
            } else {
                CallPendingActions(
                    outgoing = outgoing,
                    rejoinRequested = rejoinRequested,
                    waitingForAcceptance = waitingForAcceptance,
                    busy = busy,
                    callId = callId,
                    conversationId = conversationId,
                    onPrimary = { requestCallPermissions() },
                    onCancel = { finishCall("cancel") },
                    onReject = { finishCall("reject") },
                    onEnd = { finishCall("end") }
                )
            }
        }
    }
}
@Composable
private fun CallAvatar(
    name: String,
    photoUrl: String,
        size: androidx.compose.ui.unit.Dp,
    textSize: androidx.compose.ui.unit.TextUnit
) {
    var avatarBitmap by remember(photoUrl) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }

    LaunchedEffect(photoUrl) {
        avatarBitmap = if (photoUrl.startsWith("https://")) {
            withContext(Dispatchers.IO) {
                try {
                    val connection = URL(photoUrl).openConnection().apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                    }
                    connection.getInputStream().use { stream ->
                        BitmapFactory.decodeStream(stream)?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    null
                }
            }
        } else {
            null
        }
    }

    val initials = name.trim()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .joinToString("")
        .ifBlank { "L" }

    Surface(
        modifier = Modifier.size(size),
        shape = CircleShape,
        color = Color(0xFF282C35)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp)
                .clip(CircleShape)
                .background(Color(0xFF343945)),
            contentAlignment = Alignment.Center
        ) {
            if (avatarBitmap != null) {
                Image(
                    bitmap = avatarBitmap!!,
                    contentDescription = "Foto de $name",
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            } else {
                Text(
                    text = initials,
                    color = Color.White,
                    fontSize = textSize,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun CallControlButton(
    icon: String,
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(64.dp),
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (active) {
                    CallSurfaceActive
                } else {
                    Color(0xFF3A2529)
                },
                contentColor = if (active) {
                    CallText
                } else {
                    Color(0xFFFFA0A4)
                },
                disabledContainerColor = CallSurface,
                disabledContentColor = CallMutedText
            )
        ) {
            Text(
                text = icon,
                fontSize = 25.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = label,
            color = if (enabled) CallMutedText else Color(0xFF666A73),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun HangUpButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp),
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = CallRed,
            contentColor = Color.White,
            disabledContainerColor = Color(0xFF71383B),
            disabledContentColor = Color(0xFFB8A0A1)
        )
    ) {
        Text(
            text = "✕",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun CallPendingActions(
    outgoing: Boolean,
    rejoinRequested: Boolean,
    waitingForAcceptance: Boolean,
    busy: Boolean,
    callId: String,
    conversationId: String,
    onPrimary: () -> Unit,
    onCancel: () -> Unit,
    onReject: () -> Unit,
    onEnd: () -> Unit
) {
    when {
        rejoinRequested -> {
            Button(
                onClick = onPrimary,
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    text = if (busy) {
                        "Recuperando..."
                    } else {
                        "Recuperar llamada"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onEnd,
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = Color(0xFFFFA0A4)
                )
            ) {
                Text("Finalizar llamada")
            }
        }

        outgoing && waitingForAcceptance -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = CallSurface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Esperando respuesta",
                        color = CallText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(5.dp))

                    Text(
                        text = "La llamada se está notificando al contacto.",
                        color = CallMutedText,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            HangUpButton(
                label = "Cancelar llamada",
                enabled = !busy,
                onClick = onCancel
            )
        }

        outgoing -> {
            Button(
                onClick = onPrimary,
                enabled = !busy && conversationId.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    text = if (busy) {
                        "Iniciando..."
                    } else {
                        "Iniciar llamada"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        else -> {
            Button(
                onClick = onPrimary,
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CallGreen,
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = if (busy) {
                        "Aceptando..."
                    } else {
                        "Aceptar llamada"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onReject,
                enabled = !busy && callId.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = Color(0xFFFFA0A4)
                )
            ) {
                Text(
                    text = "Rechazar llamada",
                    fontSize = 14.sp
                )
            }
        }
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
