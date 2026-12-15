
package com.lira.ai

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color

private val StickerBlack = Color(0xFF090A0C)
private val StickerSurface = Color(0xFF17191D)
private val StickerWhite = Color(0xFFF1F2F4)
private val StickerGray = Color(0xFFA8ADB6)
private val StickerAccent = Color(0xFF4267D5)
private val StickerRed = Color(0xFFE45B65)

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

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            job = null
            errorMessage = null
            infoMessage = "Vídeo seleccionado. Puedes enviarlo a revisión."
        }
    }

    val busy = isUploading || isRefreshing || isDeleting

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = StickerBlack
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "‹",
                    color = StickerWhite,
                    fontSize = 34.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(StickerSurface)
                        .padding(horizontal = 13.dp, vertical = 2.dp)
                )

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

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "Convierte un vídeo en un sticker",
                color = StickerWhite,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Selecciona un vídeo de tu galería. LIRA lo enviará al sistema de inspección y moderación antes de permitir su uso.",
                color = StickerGray,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(22.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = StickerSurface,
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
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
                            selectedUri.toString()
                        },
                        color = StickerWhite,
                        fontSize = 13.sp,
                        maxLines = 3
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
                        Text("Seleccionar vídeo")
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Formatos: MP4, MOV, WEBM, 3GP y MKV. Tamaño máximo: 100 MB. Duración admitida por el inspector: hasta 5 minutos.",
                color = StickerGray,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(18.dp))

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
                            infoMessage = when (receivedJob.state) {
                                "APPROVED" ->
                                    "Vídeo aprobado en la inspección. Todavía no es un sticker publicado."

                                "PENDING_REVIEW" ->
                                    "El vídeo necesita una revisión adicional."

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
                    Text(
                        text = "  Enviando vídeo...",
                        fontSize = 14.sp
                    )
                } else {
                    Text(
                        text = "Enviar a moderación",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (job != null) {
                Spacer(modifier = Modifier.height(22.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = StickerSurface,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(17.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        Text(
                            text = "ESTADO DEL TRABAJO",
                            color = StickerGray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = job?.let {
                                readableStickerState(it.state)
                            } ?: "",
                            color = StickerWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Text(
                            text = "ID: ${job?.id.orEmpty()}",
                            color = StickerGray,
                            fontSize = 11.sp
                        )

                        job?.error?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = it,
                                color = StickerRed,
                                fontSize = 12.sp
                            )
                        }

                        Text(
                            text = if (job?.published == true) {
                                "Publicado"
                            } else {
                                "No publicado: falta la generación y liberación del sticker."
                            },
                            color = StickerGray,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )

                        OutlinedButton(
                            onClick = {
                                val currentJob = job ?: return@OutlinedButton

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
                                val currentJob = job ?: return@OutlinedButton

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

            errorMessage?.let {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = it,
                    color = StickerRed,
                    fontSize = 13.sp
                )
            }

            infoMessage?.let {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = it,
                    color = StickerGray,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            Spacer(modifier = Modifier.weight(1f))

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
        "INSPECTING" -> "Inspeccionando vídeo"
        "MODERATING" -> "En moderación"
        "APPROVED" -> "Aprobado"
        "PENDING_REVIEW" -> "Pendiente de revisión"
        "REJECTED" -> "Rechazado"
        "FAILED" -> "Procesamiento fallido"
        "DELETED" -> "Eliminado"
        else -> "Estado: $state"
    }
}
