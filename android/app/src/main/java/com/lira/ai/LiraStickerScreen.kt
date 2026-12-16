package com.lira.ai

import android.net.Uri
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

    var showEditor by remember {
        mutableStateOf(false)
    }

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

    var isModerating by remember {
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

    val busy = isUploading || isRefreshing || isModerating || isDeleting

    /*
     * Primero guarda el vídeo como borrador privado.
     * La moderación solo comienza después de recibir el ID persistido.
     */
    fun uploadExportedVideo(uri: Uri) {
        selectedUri = uri
        job = null
        errorMessage = null
        infoMessage = "Guardando en Mis stickers..."
        isUploading = true

        LiraStickerApi.uploadDraft(
            contentResolver = context.contentResolver,
            uri = uri
        ) { result ->
            isUploading = false

            result.onSuccess { draft ->
                job = draft
                infoMessage = if (draft.state == "DRAFT") {
                    "Guardado en Mis stickers. El borrador sigue privado hasta que inicies la moderación."
                } else {
                    "El servidor guardó el trabajo con un estado inesperado: ${draft.state}."
                }
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudo guardar el borrador."
                infoMessage = null
            }
        }
    }

    fun moderateSavedDraft() {
        val draft = job ?: return
        if (draft.state != "DRAFT" || busy) return

        errorMessage = null
        infoMessage = "Iniciando inspección y moderación..."
        isModerating = true

        LiraStickerApi.startModeration(draft.id) { result ->
            isModerating = false

            result.onSuccess { moderatedJob ->
                job = moderatedJob
                infoMessage = when (moderatedJob.state.uppercase()) {
                    "APPROVED" ->
                        "Aprobado. El sticker permanece privado; todavía no se ha enviado ni publicado."
                    "PENDING_REVIEW" ->
                        "En revisión. Sigue privado y no se puede enviar."
                    "REJECTED" ->
                        "Rechazado. No se puede distribuir."
                    "FAILED" ->
                        "La inspección o moderación falló. El borrador no se ha publicado."
                    else ->
                        "Estado recibido: ${moderatedJob.state}."
                }
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudo iniciar la moderación."
                infoMessage = null
            }
        }
    }

    /*
     * Cuando el editor está abierto, ocupa toda
     * la pantalla del creador de stickers.
     */
    if (showEditor) {
        LiraStickerEditor(
            onBack = {
                if (!busy) {
                    showEditor = false
                }
            },
            onExported = { exportedUri ->
                showEditor = false
                uploadExportedVideo(exportedUri)
            }
        )

        return
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = StickerBlack
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = 20.dp,
                    vertical = 12.dp
                )
        ) {

            // ENCABEZADO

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

            // INTRODUCCIÓN

            Text(
                text = "Convierte un vídeo en un sticker",
                color = StickerWhite,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(9.dp))

            Text(
                text = "Selecciona un vídeo de tu galería, ajusta el fragmento que quieres utilizar y decide si conservar su sonido.",
                color = StickerGray,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(24.dp))

            // ACCESO AL EDITOR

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
                        text = "CREADOR DE STICKERS",
                        color = StickerGray,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = if (selectedUri == null) {
                            "Crea tu sticker a partir de un vídeo."
                        } else {
                            "Ya hay un vídeo exportado para moderación."
                        },
                        color = StickerWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )

                    Text(
                        text = "Podrás ajustar el inicio y el final del vídeo, previsualizarlo y activar o desactivar el sonido antes de exportarlo.",
                        color = StickerGray,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )

                    Button(
                        onClick = {
                            errorMessage = null
                            infoMessage = null
                            showEditor = true
                        },
                        enabled = !busy,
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
                        Text(
                            text = if (selectedUri == null) {
                                "Crear sticker"
                            } else {
                                "Editar otro vídeo"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (selectedUri != null) {
                        Text(
                            text = "Vídeo exportado seleccionado.",
                            color = StickerGreen,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Formatos admitidos: MP4, MOV, WEBM, 3GP y MKV. Tamaño máximo de subida: 100 MB. Duración máxima del recorte: 5 minutos.",
                color = StickerGray,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(20.dp))

            // BORRADOR PRIVADO Y MODERACIÓN

            if (isUploading) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(19.dp),
                        color = StickerAccent,
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = "  Guardando borrador privado...",
                        color = StickerGray,
                        fontSize = 13.sp
                    )
                }
            }

            if (job?.state == "DRAFT") {
                Button(
                    onClick = { moderateSavedDraft() },
                    enabled = !busy,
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
                    if (isModerating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(19.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Text("  Moderando...")
                    } else {
                        Text(
                            text = "Iniciar moderación",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // ESTADO DEL TRABAJO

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
                            text = "MIS STICKERS · BORRADOR PRIVADO",
                            color = StickerGray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = readableStickerState(
                                currentJob.state
                            ),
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

                        // ACTUALIZAR ESTADO

                        OutlinedButton(
                            onClick = {
                                isRefreshing = true
                                errorMessage = null

                                LiraStickerApi.getJob(
                                    currentJob.id
                                ) { result ->

                                    isRefreshing = false

                                    result.onSuccess { refreshed ->
                                        job = refreshed
                                        infoMessage = "Estado actualizado."
                                    }.onFailure { error ->
                                        errorMessage =
                                            error.localizedMessage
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

                        // ELIMINAR TRABAJO

                        OutlinedButton(
                            onClick = {
                                isDeleting = true
                                errorMessage = null

                                LiraStickerApi.deleteJob(
                                    currentJob.id
                                ) { result ->

                                    isDeleting = false

                                    result.onSuccess {
                                        job = null
                                        selectedUri = null
                                        infoMessage = "Trabajo eliminado."
                                    }.onFailure { error ->
                                        errorMessage =
                                            error.localizedMessage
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

            // MENSAJES DE ERROR

            errorMessage?.let { message ->

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = message,
                    color = StickerRed,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            // MENSAJES INFORMATIVOS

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
                text = "Los borradores son privados. Los stickers pendientes de revisión o rechazados no se pueden distribuir. La aprobación tampoco publica ni envía automáticamente.",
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

private fun readableStickerState(
    state: String
): String {
    return when (state.uppercase()) {
        "RECEIVED" -> "Vídeo recibido"
        "DRAFT" -> "Guardado en Mis stickers · Privado"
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
