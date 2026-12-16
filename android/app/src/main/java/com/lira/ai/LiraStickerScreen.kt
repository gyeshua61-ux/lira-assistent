package com.lira.ai

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val StickerBlack = Color(0xFF090A0C)
private val StickerSurface = Color(0xFF17191D)
private val StickerWhite = Color(0xFFF1F2F4)
private val StickerGray = Color(0xFFA8ADB6)
private val StickerAccent = Color(0xFF4267D5)
private val StickerRed = Color(0xFFE45B65)
private val StickerGreen = Color(0xFF65BD91)

@Composable
fun LiraStickerScreen(
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current

    var selectedUri by remember {
        mutableStateOf<Uri?>(null)
    }
    var job by remember {
        mutableStateOf<LiraStickerJob?>(null)
    }
    var isUploading by remember {
        mutableStateOf(false)
    }
    var isRefreshing by remember {
        mutableStateOf(false)
    }
    var isDeleting by remember {
        mutableStateOf(false)
    }
    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }
    var infoMessage by remember {
        mutableStateOf<String?>(null)
    }

    val busy = isUploading || isRefreshing || isDeleting

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            job = null
            errorMessage = null
            infoMessage = "Vídeo seleccionado. Ya puedes enviarlo a moderación."
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = StickerBlack
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(StickerSurface)
                        .clickable(enabled = !busy) {
                            onBack()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "‹",
                        color = StickerWhite,
                        fontSize = 32.sp
                    )
                }

                Text(
                    text = "Crear stickers",
                    color = StickerWhite,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 14.dp)
                )

                Text(
                    text = "LIRA",
                    color = StickerGray,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(25.dp))

            Text(
                text = "Convierte un vídeo en un sticker",
                color = StickerWhite,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(9.dp))

            Text(
                text = "Selecciona un vídeo de tu galería. Antes de poder utilizarlo como sticker, LIRA lo enviará al sistema de inspección y moderación.",
                color = StickerGray,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = StickerSurface,
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Text(
                        text = "ARCHIVO DE VÍDEO",
                        color = StickerGray,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = if (selectedUri == null) {
                            "Todavía no has seleccionado un vídeo."
                        } else {
                            "Vídeo seleccionado de tu galería."
                        },
                        color = StickerWhite,
                        fontSize = 14.sp
                    )

                    OutlinedButton(
                        onClick = {
                            errorMessage = null
                            infoMessage = null

                            picker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly
                                )
                            )
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = if (selectedUri == null) {
                                "Seleccionar vídeo"
                            } else {
                                "Cambiar vídeo"
                            }
                        )
                    }

                    if (selectedUri != null) {
                        Text(
                            text = "El archivo está seleccionado y listo para enviarse.",
                            color = StickerGreen,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Formatos admitidos: MP4, MOV, WEBM, 3GP y MKV. Tamaño máximo de subida: 100 MB. Duración admitida por el inspector: hasta 5 minutos.",
                color = StickerGray,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = {
                    val uri = selectedUri ?: return@Button

                    isUploading = true
                    errorMessage = null
                    infoMessage = "Enviando vídeo a moderación..."

                    LiraStickerApi.uploadVideo(
                        contentResolver = context.contentResolver,
                        uri = uri
                    ) { result ->
                        isUploading = false

                        result.onSuccess { receivedJob ->
                            job = receivedJob
                            infoMessage = when (
                                receivedJob.state.uppercase()
                            ) {
                                "APPROVED" ->
                                    "El vídeo superó la moderación. Todavía falta generar el sticker."

                                "PENDING_REVIEW" ->
                                    "El vídeo quedó pendiente de revisión."

                                "REJECTED" ->
                                    "El vídeo fue rechazado por moderación."

                                "FAILED" ->
                                    "El procesamiento del vídeo falló."

                                else ->
                                    "El servidor recibió el trabajo. Consulta su estado."
                            }
                        }.onFailure { error ->
                            errorMessage = error.localizedMessage
                                ?: "No se pudo enviar el vídeo."
                            infoMessage = null
                        }
                    }
                },
                enabled = selectedUri != null && !busy && job == null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = StickerAccent,
                    contentColor = Color.White,
                    disabledContainerColor = StickerSurface,
                    disabledContentColor = StickerGray
                )
            ) {
                if (isUploading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(19.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Text("  Enviando vídeo...")
                } else {
                    Text(
                        text = "Enviar a moderación",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
                        if (job != null) {
                val currentJob = job!!

                Spacer(modifier = Modifier.height(22.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = StickerSurface,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(17.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "ESTADO DEL TRABAJO",
                            color = StickerGray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = readableStickerState(currentJob.state),
                            color = StickerWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Text(
                            text = "ID: ${currentJob.id}",
                            color = StickerGray,
                            fontSize = 11.sp
                        )

                        currentJob.moderation
                            ?.takeIf { it.isNotBlank() }
                            ?.let { moderation ->
                                Text(
                                    text = "Moderación: $moderation",
                                    color = StickerGray,
                                    fontSize = 12.sp
                                )
                            }

                        currentJob.error
                            ?.takeIf { it.isNotBlank() }
                            ?.let { message ->
                                Text(
                                    text = message,
                                    color = StickerRed,
                                    fontSize = 12.sp
                                )
                            }

                        Text(
                            text = if (currentJob.published) {
                                "Sticker publicado."
                            } else {
                                "Todavía no publicado. La aprobación no genera ni publica automáticamente el sticker."
                            },
                            color = StickerGray,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )

                        OutlinedButton(
                            onClick = {
                                isRefreshing = true
                                errorMessage = null

                                LiraStickerApi.getJob(currentJob.id) { result ->
                                    isRefreshing = false

                                    result.onSuccess { refreshed ->
                                        job = refreshed
                                        infoMessage = "Estado actualizado."
                                    }.onFailure { error ->
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudo consultar el estado."
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(17.dp),
                                    strokeWidth = 2.dp
                                )
                                Text("  Consultando...")
                            } else {
                                Text("Actualizar estado")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                isDeleting = true
                                errorMessage = null

                                LiraStickerApi.deleteJob(currentJob.id) { result ->
                                    isDeleting = false

                                    result.onSuccess {
                                        job = null
                                        selectedUri = null
                                        infoMessage = "Trabajo eliminado."
                                    }.onFailure { error ->
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudo eliminar el trabajo."
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = StickerRed
                            )
                        ) {
                            if (isDeleting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(17.dp),
                                    strokeWidth = 2.dp,
                                    color = StickerRed
                                )
                                Text("  Eliminando...")
                            } else {
                                Text("Eliminar trabajo")
                            }
                        }
                    }
                }
            }

            errorMessage?.let { message ->
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = message,
                    color = StickerRed,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            infoMessage?.let { message ->
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = message,
                    color = StickerGray,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            Spacer(modifier = Modifier.height(25.dp))

            Text(
                text = "La aprobación de moderación no publica automáticamente el sticker.",
                color = StickerGray,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            )
        }
    }
}

private fun readableStickerState(state: String): String {
    return when (state.uppercase()) {
        "RECEIVED" -> "Vídeo recibido"
        "QUARANTINED" -> "Vídeo en cuarentena"
        "INSPECTING" -> "Inspeccionando vídeo"
        "INSPECTED" -> "Inspección completada"
        "MODERATING" -> "En moderación"
        "APPROVED" -> "Aprobado"
        "PENDING_REVIEW" -> "Pendiente de revisión"
        "REJECTED" -> "Rechazado"
        "FAILED" -> "Procesamiento fallido"
        "EXPIRED" -> "Trabajo caducado"
        "DELETING" -> "Eliminando trabajo"
        "DELETED" -> "Trabajo eliminado"
        else -> "Estado: $state"
    }
}
