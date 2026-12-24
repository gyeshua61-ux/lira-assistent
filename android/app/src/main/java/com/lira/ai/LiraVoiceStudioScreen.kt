package com.lira.ai

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import java.io.IOException

private val VoiceStudioBackground = Color(0xFF090A0D)
private val VoiceStudioSurface = Color(0xFF17191D)
private val VoiceStudioBorder = Color(0xFF30343C)
private val VoiceStudioWhite = Color(0xFFF0F1F3)
private val VoiceStudioSilver = Color(0xFFAEB3BC)
private val VoiceStudioMuted = Color(0xFF777D87)
private val VoiceStudioError = Color(0xFFE4777D)

@Composable
fun LiraVoiceStudioScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember(context) {
        LiraVoiceModelManager(context)
    }
    val mainHandler = remember {
        Handler(Looper.getMainLooper())
    }

    var profiles by remember {
        mutableStateOf(manager.listVoices())
    }

    var activeVoiceId by remember {
        mutableStateOf(manager.getActiveVoice()?.id)
    }

    var isLoading by remember {
        mutableStateOf(true)
    }

    var isImporting by remember {
        mutableStateOf(false)
    }

    var statusMessage by remember {
        mutableStateOf("")
    }

    var statusIsError by remember {
        mutableStateOf(false)
    }

    var voiceToDelete by remember {
        mutableStateOf(profiles.firstOrNull())
    }

    fun refreshVoices() {
        isLoading = true

        Thread {
            val loadedProfiles = manager.listVoices()
            val activeProfile = manager.getActiveVoice()

            mainHandler.post {
                profiles = loadedProfiles
                activeVoiceId = activeProfile?.id
                isLoading = false
            }
        }.start()
    }

    fun showStatus(
        message: String,
        isError: Boolean = false
    ) {
        statusMessage = message
        statusIsError = isError
    }

    val importLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->

            if (uri == null) {
                showStatus("No se seleccionó ningún archivo.")
            } else {
                isImporting = true
                showStatus("Importando y validando el paquete de voz...")

                Thread {
                    try {
                        val result = manager.importVoicePackage(uri)
                        val loadedProfiles = manager.listVoices()
                        val activeProfile = manager.getActiveVoice()

                        mainHandler.post {
                            profiles = loadedProfiles
                            activeVoiceId = activeProfile?.id
                            isImporting = false

                            showStatus(
                                result.message,
                                !result.success
                            )
                        }
                    } catch (exception: Exception) {
                        mainHandler.post {
                            isImporting = false
                            showStatus(
                                exception.message
                                    ?: "No se pudo importar el paquete.",
                                true
                            )
                        }
                    }
                }.start()
            }
        }
            LaunchedEffect(Unit) {
        refreshVoices()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoiceStudioBackground)
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 18.dp,
                    vertical = 14.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onBack
            ) {
                Text(
                    text = "← Volver",
                    color = VoiceStudioWhite,
                    fontSize = 14.sp
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = "LIRA LIVE",
                color = VoiceStudioSilver,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        HorizontalDivider(
            color = VoiceStudioBorder.copy(alpha = 0.55f)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 24.dp, bottom = 36.dp)
        ) {

            Text(
                text = "Estudio de voz",
                color = VoiceStudioWhite,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Administra las voces locales que LIRA puede utilizar en el dispositivo.",
                color = VoiceStudioSilver,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = VoiceStudioSurface,
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    VoiceStudioBorder
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp)
                ) {

                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(
                                    VoiceStudioBorder,
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "＋",
                                color = VoiceStudioWhite,
                                fontSize = 25.sp
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Importar voz local",
                                color = VoiceStudioWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(modifier = Modifier.height(3.dp))

                            Text(
                                text = "Selecciona un paquete compatible desde tu teléfono.",
                                color = VoiceStudioMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Button(
                        onClick = {
                            importLauncher.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream"
                                )
                            )
                        },
                        enabled = !isImporting,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VoiceStudioWhite,
                            contentColor = VoiceStudioBackground,
                            disabledContainerColor = VoiceStudioBorder,
                            disabledContentColor = VoiceStudioMuted
                        )
                    ) {
                        Text(
                            text = if (isImporting) {
                                "Importando..."
                            } else {
                                "Seleccionar paquete de voz"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (isImporting) {
                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = VoiceStudioWhite,
                                strokeWidth = 2.dp
                            )

                            Spacer(modifier = Modifier.width(10.dp))

                            Text(
                                text = "Validando archivos...",
                                color = VoiceStudioSilver,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (statusMessage.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = VoiceStudioSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (statusIsError) {
                            VoiceStudioError.copy(alpha = 0.55f)
                        } else {
                            VoiceStudioBorder
                        }
                    )
                ) {
                    Text(
                        text = statusMessage,
                        modifier = Modifier.padding(14.dp),
                        color = if (statusIsError) {
                            VoiceStudioError
                        } else {
                            VoiceStudioSilver
                        },
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Mis voces",
                        color = VoiceStudioWhite,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "${profiles.size} voces instaladas",
                        color = VoiceStudioMuted,
                        fontSize = 12.sp
                    )
                }

                TextButton(
                    onClick = {
                        refreshVoices()
                    },
                    enabled = !isLoading && !isImporting
                ) {
                    Text(
                        text = "Actualizar",
                        color = VoiceStudioSilver
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = VoiceStudioWhite,
                            strokeWidth = 2.dp
                        )
                    }
                }

                profiles.isEmpty() -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = VoiceStudioSurface,
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            VoiceStudioBorder
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Todavía no hay voces importadas",
                                color = VoiceStudioWhite,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = "Cuando importes un paquete compatible, aparecerá aquí.",
                                color = VoiceStudioMuted,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                                else -> {
                    profiles.forEach { profile ->

                        val isActive = profile.id == activeVoiceId

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            color = VoiceStudioSurface,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (isActive) {
                                    VoiceStudioSilver.copy(alpha = 0.7f)
                                } else {
                                    VoiceStudioBorder
                                }
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp)
                            ) {

                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .background(
                                                VoiceStudioBorder,
                                                CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = profile.name
                                                .firstOrNull()
                                                ?.uppercase()
                                                ?: "L",
                                            color = VoiceStudioWhite,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(12.dp))

                                    Column(
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = profile.name,
                                            color = VoiceStudioWhite,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )

                                        Spacer(modifier = Modifier.height(4.dp))

                                        Text(
                                            text = "${profile.language} · Sherpa-ONNX Supertonic 3",
                                            color = VoiceStudioMuted,
                                            fontSize = 11.sp
                                        )
                                    }

                                    if (isActive) {
                                        Surface(
                                            color = VoiceStudioBorder,
                                            shape = RoundedCornerShape(20.dp)
                                        ) {
                                            Text(
                                                text = "Activa",
                                                modifier = Modifier.padding(
                                                    horizontal = 10.dp,
                                                    vertical = 5.dp
                                                ),
                                                color = VoiceStudioWhite,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                if (!isActive) {
                                    Button(
                                        onClick = {
                                            Thread {
                                                val success = manager.setActiveVoice(
                                                    profile.id
                                                )

                                                val activeProfile =
                                                    manager.getActiveVoice()

                                                mainHandler.post {
                                                    activeVoiceId =
                                                        activeProfile?.id

                                                    showStatus(
                                                        if (success) {
                                                            "Voz seleccionada: ${profile.name}"
                                                        } else {
                                                            "No se pudo activar esta voz.",
                                                            true
                                                        }
                                                    )
                                                }
                                            }.start()
                                        },
                                        enabled = !isImporting,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = VoiceStudioWhite,
                                            contentColor = VoiceStudioBackground
                                        )
                                    ) {
                                        Text("Usar esta voz")
                                    }
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                OutlinedButton(
                                    onClick = {
                                        voiceToDelete = profile
                                    },
                                    enabled = !isImporting,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = VoiceStudioSilver
                                    )
                                ) {
                                    Text("Eliminar voz")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            HorizontalDivider(
                color = VoiceStudioBorder.copy(alpha = 0.55f)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Compatibilidad de voces",
                color = VoiceStudioWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "El importador acepta paquetes de LIRA con lira-voice.json y voice.bin para Sherpa-ONNX Supertonic 3. No importa directamente audios, voces de ElevenLabs ni modelos de otros motores.",
                color = VoiceStudioMuted,
                fontSize = 12.sp,
                lineHeight = 19.sp
            )
        }
    }

    if (voiceToDelete != null) {
        val selectedProfile = voiceToDelete!!

        AlertDialog(
            onDismissRequest = {
                voiceToDelete = null
            },
            containerColor = VoiceStudioSurface,
            titleContentColor = VoiceStudioWhite,
            textContentColor = VoiceStudioSilver,
            title = {
                Text("Eliminar voz")
            },
            text = {
                Text(
                    "¿Quieres eliminar permanentemente \"${selectedProfile.name}\" de este dispositivo?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        voiceToDelete = null

                        Thread {
                            val removed = manager.removeVoice(
                                selectedProfile.id
                            )

                            val loadedProfiles = manager.listVoices()
                            val activeProfile = manager.getActiveVoice()

                            mainHandler.post {
                                profiles = loadedProfiles
                                activeVoiceId = activeProfile?.id

                                showStatus(
                                    if (removed) {
                                        "Voz eliminada."
                                    } else {
                                        "No se pudo eliminar la voz.",
                                        true
                                    }
                                )
                            }
                        }.start()
                    }
                ) {
                    Text(
                        "Eliminar",
                        color = VoiceStudioError
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        voiceToDelete = null
                    }
                ) {
                    Text(
                        "Cancelar",
                        color = VoiceStudioSilver
                    )
                }
            }
        )
    }
}
