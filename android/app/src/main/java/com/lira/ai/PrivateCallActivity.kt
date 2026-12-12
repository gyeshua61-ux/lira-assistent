package com.lira.ai

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class PrivateCallActivity : ComponentActivity() {

    companion object {
        const val EXTRA_CALL_ID = "call_id"
        const val EXTRA_CALL_TYPE = "call_type"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val callId = intent.getStringExtra(EXTRA_CALL_ID) ?: ""
        val callType = intent.getStringExtra(EXTRA_CALL_TYPE) ?: "audio"

        setContent {
            MaterialTheme {
                PrivateCallScreen(
                    activity = this,
                    callId = callId,
                    callType = callType
                )
            }
        }
    }
}

@Composable
private fun PrivateCallScreen(
    activity: Activity,
    callId: String,
    callType: String
) {
    var status by remember { mutableStateOf("Llamada entrante") }
    var busy by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var microphoneEnabled by remember { mutableStateOf(true) }
    var cameraEnabled by remember {
        mutableStateOf(callType == "video")
    }
    var errorMessage by remember { mutableStateOf("") }

    fun finishCall(action: String) {
        if (busy) return

        busy = true

        LiraCallManager.disconnect {
            LiraPrivateCallApi.endCall(
                callId = callId,
                action = action
            ) {
                activity.finish()
            }
        }
    }

    fun cleanupAcceptedCall(message: String) {
        status = "No se pudo conectar"
        errorMessage = message
        connected = false
        busy = true

        LiraCallManager.disconnect {
            LiraPrivateCallApi.endCall(
                callId = callId,
                action = "end"
            ) {
                busy = false
            }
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
                busy = false
                return@rememberLauncherForActivityResult
            }

            busy = true
            errorMessage = ""
            status = "Conectando llamada..."

            LiraPrivateCallApi.acceptCall(callId) { result ->

                result.fold(
                    onSuccess = { session ->

                        val serverUrl = session.serverUrl
                        val token = session.participantToken

                        if (
                            serverUrl.isNullOrBlank() ||
                            token.isNullOrBlank()
                        ) {
                            cleanupAcceptedCall(
                                "El servidor no proporcionó los datos de conexión."
                            )
                            return@fold
                        }

                        LiraCallManager.connect(
                            context = activity,
                            serverUrl = serverUrl,
                            participantToken = token,
                            callType = callType
                        ) { connectionResult ->

                            connectionResult.fold(
                                onSuccess = {
                                    connected = true
                                    busy = false
                                    status = "Llamada conectada"
                                    errorMessage = ""
                                },
                                onFailure = { error ->
                                    cleanupAcceptedCall(
                                        error.localizedMessage
                                            ?: "No se pudo conectar la llamada."
                                    )
                                }
                            )
                        }
                    },
                    onFailure = { error ->
                        busy = false
                        errorMessage =
                            error.localizedMessage
                                ?: "No se pudo aceptar la llamada."
                        status = "No se pudo aceptar"
                    }
                )
            }
        }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08090B))
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {

        Text(
            text = "LIRA",
            color = Color.White,
            fontSize = 32.sp
        )

        Spacer(modifier = Modifier.height(45.dp))

        Text(
            text = if (callType == "video") {
                "Videollamada privada"
            } else {
                "Llamada privada"
            },
            color = Color.White,
            fontSize = 23.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = status,
            color = Color.LightGray,
            fontSize = 15.sp
        )

        if (errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = errorMessage,
                color = Color(0xFFFF7777),
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(45.dp))

        if (!connected) {

            Button(
                onClick = {
                    if (callId.isBlank()) {
                        errorMessage = "La llamada no es válida."
                        return@Button
                    }

                    val permissions = mutableListOf(
                        android.Manifest.permission.RECORD_AUDIO
                    )

                    if (callType == "video") {
                        permissions.add(
                            android.Manifest.permission.CAMERA
                        )
                    }

                    permissionLauncher.launch(
                        permissions.toTypedArray()
                    )
                },
                enabled = !busy && callId.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text("Aceptar llamada")
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = {
                    finishCall("reject")
                },
                enabled = !busy && callId.isNotBlank()
            ) {
                Text(
                    "Rechazar",
                    color = Color.White
                )
            }

        } else {

            Button(
                onClick = {
                    val newValue = !microphoneEnabled

                    LiraCallManager.setMicrophoneEnabled(
                        newValue
                    ) { result ->
                        result.fold(
                            onSuccess = {
                                microphoneEnabled = newValue
                            },
                            onFailure = {
                                errorMessage =
                                    "No se pudo cambiar el micrófono."
                            }
                        )
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.DarkGray
                )
            ) {
                Text(
                    if (microphoneEnabled) {
                        "Silenciar micrófono"
                    } else {
                        "Activar micrófono"
                    },
                    color = Color.White
                )
            }

            if (callType == "video") {
                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = {
                        val newValue = !cameraEnabled

                        LiraCallManager.setCameraEnabled(
                            newValue
                        ) { result ->
                            result.fold(
                                onSuccess = {
                                    cameraEnabled = newValue
                                },
                                onFailure = {
                                    errorMessage =
                                        "No se pudo cambiar la cámara."
                                }
                            )
                        }
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.DarkGray
                    )
                ) {
                    Text(
                        if (cameraEnabled) {
                            "Apagar cámara"
                        } else {
                            "Activar cámara"
                        },
                        color = Color.White
                    )
                }
            }

            Spacer(modifier = Modifier.height(25.dp))

            Button(
                onClick = {
                    finishCall("end")
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFB3261E)
                )
            ) {
                Text("Finalizar llamada")
            }
        }
    }
}
