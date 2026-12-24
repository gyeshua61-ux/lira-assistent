package com.lira.ai

import android.net.Uri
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
        mutableStateOf(emptyList<LiraVoiceProfile>())
    }
    var activeVoiceId by remember {
        mutableStateOf<String?>(null)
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
        mutableStateOf<LiraVoiceProfile?>(null)
    }

    fun showStatus(
        message: String,
        isError: Boolean = false
    ) {
        statusMessage = message
        statusIsError = isError
    }

    fun refreshVoices() {
        isLoading = true

        Thread {
            val loaded = manager.listVoices()
            val active = manager.getActiveVoice()

            mainHandler.post {
                profiles = loaded
                activeVoiceId = active?.id
                isLoading = false
            }
        }.start()
    }

    val importLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->

            if (uri == null) {
                showStatus("No se seleccionó ningún archivo.")
            } else {
                isImporting = true
                showStatus("Importando paquete de voz...")

                Thread {
                    try {
                        val imported = manager.importVoicePackage(uri)
                        val loaded = manager.listVoices()
                        val active = manager.getActiveVoice()

                        mainHandler.post {
                            profiles = loaded
                            activeVoiceId = active?.id
                            isImporting = false

                            showStatus(
                                "Voz importada correctamente: ${imported.name}"
                            )
                        }
                    } catch (error: Exception) {
                        mainHandler.post {
                            isImporting = false
                            showStatus(
                                error.localizedMessage
                                    ?: "No se pudo importar la voz.",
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
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(
                    "← Volver",
                    color = VoiceStudioWhite
                )
            }

            Spacer(Modifier.weight(1f))

            Text(
                "LIRA LIVE",
                color = VoiceStudioSilver,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        HorizontalDivider(
            color = VoiceStudioBorder
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 24.dp, bottom = 36.dp)
        ) {
            Text(
                "Estudio de voz",
                color = VoiceStudioWhite,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(8.dp))

            Text(
                "Administra las voces locales que LIRA puede utilizar en el dispositivo.",
                color = VoiceStudioSilver,
                fontSize = 14.sp
            )

            Spacer(Modifier.height(24.dp))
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
                                "＋",
                                color = VoiceStudioWhite,
                                fontSize = 25.sp
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "Importar voz local",
                                color = VoiceStudioWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(Modifier.height(3.dp))

                            Text(
                                "Selecciona un paquete compatible desde tu teléfono.",
                                color = VoiceStudioMuted,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))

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
                            contentColor = VoiceStudioBackground
                        )
                    ) {
                        Text(
                            if (isImporting) {
                                "Importando..."
                            } else {
                                "Seleccionar paquete de voz"
                            }
                        )
                    }

                    if (isImporting) {
                        Spacer(Modifier.height(14.dp))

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

                            Spacer(Modifier.width(10.dp))

                            Text(
                                "Validando archivos...",
                                color = VoiceStudioSilver,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            if (statusMessage.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = VoiceStudioSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (statusIsError) {
                            VoiceStudioError
                        } else {
                            VoiceStudioBorder
                        }
                    )
                ) {
                    Text(
                        statusMessage,
                        modifier = Modifier.padding(14.dp),
                        color = if (statusIsError) {
                            VoiceStudioError
                        } else {
                            VoiceStudioSilver
                        },
                        fontSize = 13.sp
                    )
                }

                Spacer(Modifier.height(22.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Mis voces",
                        color = VoiceStudioWhite,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(4.dp))

                    Text(
                        "${profiles.size} voces instaladas",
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
                        "Actualizar",
                        color = VoiceStudioSilver
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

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
                                "Todavía no hay voces importadas",
                                color = VoiceStudioWhite,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "Cuando importes un paquete compatible, aparecerá aquí.",
                                color = VoiceStudioMuted,
                                fontSize = 12.sp,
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
                                    VoiceStudioSilver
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
                                            profile.name
                                                .firstOrNull()
                                                ?.uppercase()
                                                ?: "L",
                                            color = VoiceStudioWhite,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Spacer(Modifier.width(12.dp))

                                    Column(
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            profile.name,
                                            color = VoiceStudioWhite,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )

                                        Spacer(Modifier.height(4.dp))

                                        Text(
                                            "${profile.language} · Sherpa-ONNX Supertonic 3",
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
                                                "Activa",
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

                                Spacer(Modifier.height(16.dp))

                                if (!isActive) {
                                    Button(
                                        onClick = {
                                            Thread {
                                                val success =
                                                    manager.setActiveVoice(
                                                        profile.id
                                                    )

                                                val active =
                                                    manager.getActiveVoice()

                                                mainHandler.post {
                                                    activeVoiceId = active?.id

                                                    showStatus(
                                                        if (success) {
                                                            "Voz seleccionada: ${profile.name}"
                                                        } else {
                                                            "No se pudo activar esta voz."
                                                        },
                                                        !success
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

                                Spacer(Modifier.height(6.dp))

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

            Spacer(Modifier.height(12.dp))

            HorizontalDivider(
                color = VoiceStudioBorder
            )

            Spacer(Modifier.height(16.dp))

            Text(
                "Compatibilidad de voces",
                color = VoiceStudioWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(Modifier.height(8.dp))

            Text(
                "El importador acepta paquetes de LIRA con lira-voice.json y voice.bin para Sherpa-ONNX Supertonic 3. No importa directamente audios, voces de ElevenLabs ni modelos de otros motores.",
                color = VoiceStudioMuted,
                fontSize = 12.sp
            )
        }
    }

    voiceToDelete?.let { selectedProfile ->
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

                            val loaded = manager.listVoices()
                            val active = manager.getActiveVoice()

                            mainHandler.post {
                                profiles = loaded
                                activeVoiceId = active?.id

                                showStatus(
                                    if (removed) {
                                        "Voz eliminada."
                                    } else {
                                        "No se pudo eliminar la voz."
                                    },
                                    !removed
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
