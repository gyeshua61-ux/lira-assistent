package com.lira.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val GitHubPanelBlack = Color(0xFF08090B)
private val GitHubPanelGraphite = Color(0xFF17191D)
private val GitHubPanelWhite = Color(0xFFF0F1F3)
private val GitHubPanelMuted = Color(0xFFAEB3BC)
private val GitHubPanelError = Color(0xFFFF7777)
private val GitHubPanelSuccess = Color(0xFF9BC9A7)

@Composable
fun GitHubConnectionPanel(
    refreshKey: Int = 0
) {
    val context = LocalContext.current
    val application = context.applicationContext as? Application

    var status by remember {
        mutableStateOf<LiraGitHubStatus?>(null)
    }

    var isLoading by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var isDisconnecting by remember { mutableStateOf(false) }

    var showDisconnectConfirmation by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember { mutableStateOf("") }
    var noticeMessage by remember { mutableStateOf("") }

    fun refreshStatus() {
        if (isLoading) return

        isLoading = true
        errorMessage = ""

        LiraGitHubApi.getStatus { result ->
            isLoading = false

            result.fold(
                onSuccess = { currentStatus ->
                    status = currentStatus
                    errorMessage = ""
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo consultar GitHub."
                }
            )
        }
    }

    LaunchedEffect(refreshKey) {
        refreshStatus()
    }

    DisposableEffect(application) {
        if (application == null) {
            onDispose { }
        } else {
            val lifecycleCallbacks =
                object : Application.ActivityLifecycleCallbacks {

                    override fun onActivityCreated(
                        activity: Activity,
                        savedInstanceState: Bundle?
                    ) = Unit

                    override fun onActivityStarted(
                        activity: Activity
                    ) = Unit

                    override fun onActivityResumed(
                        activity: Activity
                    ) {
                        if (
                            activity.javaClass.name ==
                            "com.lira.ai.MainActivity"
                        ) {
                            refreshStatus()
                        }
                    }

                    override fun onActivityPaused(
                        activity: Activity
                    ) = Unit

                    override fun onActivityStopped(
                        activity: Activity
                    ) = Unit

                    override fun onActivitySaveInstanceState(
                        activity: Activity,
                        outState: Bundle
                    ) = Unit

                    override fun onActivityDestroyed(
                        activity: Activity
                    ) = Unit
                }

            application.registerActivityLifecycleCallbacks(
                lifecycleCallbacks
            )

            onDispose {
                application.unregisterActivityLifecycleCallbacks(
                    lifecycleCallbacks
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "GITHUB + LIRA",
            color = GitHubPanelWhite,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "Vincula tu cuenta de GitHub para conectar tus repositorios y colaborar desde las comunidades de LIRA.",
            color = GitHubPanelMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    GitHubPanelGraphite,
                    RoundedCornerShape(15.dp)
                )
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "ESTADO DE LA CUENTA",
                color = GitHubPanelMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )

            when {
                isLoading && status == null -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.height(18.dp),
                            color = GitHubPanelWhite,
                            strokeWidth = 2.dp
                        )

                        Text(
                            text = "Consultando conexión...",
                            color = GitHubPanelMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                status?.connected == true -> {
                    Text(
                        text = "Cuenta conectada",
                        color = GitHubPanelSuccess,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = status?.account?.let { "@$it" }
                            ?: "Cuenta GitHub autorizada",
                        color = GitHubPanelWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )

                    Text(
                        text = "La autorización se administra mediante GitHub. LIRA no solicita tu contraseña.",
                        color = GitHubPanelMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }

                status?.connected == false -> {
                    Text(
                        text = "Cuenta no conectada",
                        color = GitHubPanelMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = "Conecta tu cuenta para habilitar la integración de GitHub.",
                        color = GitHubPanelMuted,
                        fontSize = 12.sp
                    )
                }

                else -> {
                    Text(
                        text = "Estado pendiente de consulta",
                        color = GitHubPanelMuted,
                        fontSize = 13.sp
                    )
                }
            }
        }

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = GitHubPanelError,
                fontSize = 12.sp
            )
        }

        if (noticeMessage.isNotBlank()) {
            Text(
                text = noticeMessage,
                color = GitHubPanelMuted,
                fontSize = 12.sp
            )
        }

        if (status?.connected == true) {
            OutlinedButton(
                onClick = {
                    showDisconnectConfirmation = true
                },
                enabled = !isDisconnecting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(49.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = GitHubPanelWhite
                )
            ) {
                Text(
                    if (isDisconnecting) {
                        "Desconectando..."
                    } else {
                        "Desconectar GitHub"
                    }
                )
            }
        } else {
            Button(
                onClick = {
                    isConnecting = true
                    errorMessage = ""
                    noticeMessage = ""

                    LiraGitHubApi.startConnection { result ->
                        isConnecting = false

                        result.fold(
                            onSuccess = { installUrl ->
                                try {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(installUrl)
                                    )
                                    context.startActivity(intent)
                                } catch (error: Exception) {
                                    errorMessage =
                                        "No se pudo abrir GitHub en este dispositivo."
                                }
                            },
                            onFailure = { error ->
                                errorMessage =
                                    error.localizedMessage
                                        ?: "No se pudo iniciar la conexión."
                            }
                        )
                    }
                },
                enabled = !isConnecting && !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(51.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GitHubPanelWhite,
                    contentColor = GitHubPanelBlack
                )
            ) {
                Text(
                    if (isConnecting) {
                        "Preparando conexión..."
                    } else {
                        "Conectar cuenta GitHub"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        TextButton(
            onClick = {
                noticeMessage = ""
                refreshStatus()
            },
            enabled = !isLoading && !isConnecting && !isDisconnecting,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (isLoading) "Actualizando..." else "Actualizar estado",
                color = GitHubPanelMuted
            )
        }

        Text(
            text = "Al conectar, GitHub abrirá su página oficial para que revises y aceptes los permisos de la aplicación.",
            color = GitHubPanelMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }

    if (showDisconnectConfirmation) {
        AlertDialog(
            onDismissRequest = {
                showDisconnectConfirmation = false
            },
            containerColor = GitHubPanelGraphite,
            title = {
                Text(
                    text = "Desconectar GitHub",
                    color = GitHubPanelWhite
                )
            },
            text = {
                Text(
                    text = "¿Quieres quitar la conexión de GitHub de tu cuenta LIRA?",
                    color = GitHubPanelMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisconnectConfirmation = false
                        isDisconnecting = true
                        errorMessage = ""
                        noticeMessage = ""

                        LiraGitHubApi.disconnect { result ->
                            isDisconnecting = false

                            result.fold(
                                onSuccess = {
                                    status = LiraGitHubStatus(
                                        connected = false,
                                        account = null,
                                        connectedAt = null
                                    )
                                    noticeMessage =
                                        "La cuenta GitHub se desconectó."
                                },
                                onFailure = { error ->
                                    errorMessage =
                                        error.localizedMessage
                                            ?: "No se pudo desconectar GitHub."
                                }
                            )
                        }
                    }
                ) {
                    Text(
                        text = "Desconectar",
                        color = GitHubPanelWhite
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDisconnectConfirmation = false
                    }
                ) {
                    Text(
                        text = "Cancelar",
                        color = GitHubPanelMuted
                    )
                }
            }
        )
    }
}
