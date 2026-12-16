package com.lira.ai

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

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

    var drafts by remember {
        mutableStateOf<List<LiraStickerJob>>(emptyList())
    }

    var isLoadingDrafts by remember {
        mutableStateOf(false)
    }

    var isLoadingMore by remember {
        mutableStateOf(false)
    }

    var isUploading by remember {
        mutableStateOf(false)
    }

    var deletingIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }

    var hasMore by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var infoMessage by remember {
        mutableStateOf<String?>(null)
    }

    val busy = isUploading ||
        isLoadingDrafts ||
        isLoadingMore ||
        deletingIds.isNotEmpty()

    /*
     * Carga la colección privada del usuario.
     * La paginación utiliza el número de elementos ya cargados.
     */
    fun loadDrafts(loadMore: Boolean = false) {
        if (isLoadingDrafts || isLoadingMore) return
        if (loadMore && !hasMore) return

        val requestedOffset = if (loadMore) drafts.size else 0

        if (loadMore) {
            isLoadingMore = true
        } else {
            isLoadingDrafts = true
        }

        errorMessage = null

        LiraStickerApi.listDrafts(
            limit = 50,
            offset = requestedOffset
        ) { result ->

            isLoadingDrafts = false
            isLoadingMore = false

            result.onSuccess { page ->
                drafts = if (loadMore) {
                    val knownIds = drafts.map { it.id }.toSet()
                    drafts + page.items.filterNot { it.id in knownIds }
                } else {
                    page.items
                }

                hasMore = page.hasMore
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudo cargar Mis stickers."
            }
        }
    }

    /*
     * Sube el vídeo exportado como borrador privado.
     * No existe ninguna llamada a moderación.
     */
    fun uploadExportedVideo(uri: Uri) {
        if (isUploading) return

        errorMessage = null
        infoMessage = "Guardando en Mis stickers..."
        isUploading = true

        LiraStickerApi.uploadDraft(
            contentResolver = context.contentResolver,
            uri = uri
        ) { result ->

            isUploading = false

            result.onSuccess { draft ->
                infoMessage = if (draft.state == "DRAFT") {
                    "Sticker guardado en tu colección privada."
                } else {
                    "El archivo se guardó. Estado: ${draft.state}."
                }

                loadDrafts()
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudo guardar el sticker."
                infoMessage = null
            }
        }
    }

    /*
     * Elimina solamente el borrador seleccionado.
     * El backend comprueba la propiedad del usuario.
     */
    fun deleteDraft(jobId: String) {
        if (jobId in deletingIds) return

        deletingIds = deletingIds + jobId
        errorMessage = null

        LiraStickerApi.deleteJob(jobId) { result ->

            deletingIds = deletingIds - jobId

            result.onSuccess {
                drafts = drafts.filterNot { draft ->
                    draft.id == jobId
                }
                infoMessage = "Sticker eliminado de tu colección."
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudo eliminar el sticker."
            }
        }
    }

    LaunchedEffect(Unit) {
        loadDrafts()
    }

    if (showEditor) {
        LiraStickerEditor(
            onBack = {
                showEditor = false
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
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = 19.dp,
                vertical = 13.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(StickerSurface)
                            .clickable(
                                enabled = !busy,
                                onClick = onBack
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "‹",
                            color = StickerWhite,
                            fontSize = 31.sp
                        )
                    }

                    Text(
                        text = "Crear stickers",
                        color = StickerWhite,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 13.dp)
                    )

                    Text(
                        text = "LIRA",
                        color = StickerGray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            item {
                Column(
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = "Convierte un vídeo en un sticker",
                        color = StickerWhite,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Selecciona un vídeo de tu galería, ajusta el fragmento y decide si quieres conservar su sonido.",
                        color = StickerGray,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    )
                }
            }

            item {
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
                            text = "CREADOR DE STICKERS",
                            color = StickerGray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = "Prepara tu vídeo antes de guardarlo.",
                            color = StickerWhite,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Text(
                            text = "Puedes recortar el vídeo, previsualizarlo y exportarlo con audio o sin audio.",
                            color = StickerGray,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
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
                                .height(51.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StickerAccent,
                                contentColor = Color.White
                            )
                        ) {
                            Text(
                                text = "Crear sticker",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Text(
                            text = "Formatos: MP4, MOV, WEBM, 3GP y MKV. Tamaño máximo de subida: 100 MB.",
                            color = StickerGray,
                            fontSize = 11.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
                        item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Mis stickers",
                            color = StickerWhite,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Text(
                            text = "${drafts.size} elementos cargados",
                            color = StickerGray,
                            fontSize = 11.sp
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            loadDrafts()
                        },
                        enabled = !busy
                    ) {
                        Text(
                            text = "Actualizar",
                            color = StickerWhite,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            if (isLoadingDrafts && drafts.isEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 25.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = StickerAccent,
                            strokeWidth = 2.dp
                        )

                        Text(
                            text = "  Cargando tu colección...",
                            color = StickerGray,
                            fontSize = 12.sp
                        )
                    }
                }
            } else if (drafts.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = StickerSurface,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Text(
                                text = "✦",
                                color = StickerWhite,
                                fontSize = 35.sp
                            )

                            Text(
                                text = "Tu colección está vacía",
                                color = StickerWhite,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Text(
                                text = "Los vídeos que guardes aparecerán aquí.",
                                color = StickerGray,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            items(
                items = drafts,
                key = { it.id }
            ) { draft ->
                StickerDraftCard(
                    draft = draft,
                    isDeleting = draft.id in deletingIds,
                    onDelete = {
                        deleteDraft(draft.id)
                    }
                )
            }

            if (hasMore) {
                item {
                    OutlinedButton(
                        onClick = {
                            loadDrafts(loadMore = true)
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isLoadingMore) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text("  Cargando...")
                        } else {
                            Text("Cargar más stickers")
                        }
                    }
                }
            }

            if (isUploading) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = StickerAccent,
                            strokeWidth = 2.dp
                        )

                        Text(
                            text = "  Guardando sticker...",
                            color = StickerGray,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            infoMessage?.let { message ->
                item {
                    Text(
                        text = message,
                        color = StickerGreen,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }

            errorMessage?.let { message ->
                item {
                    Text(
                        text = message,
                        color = StickerRed,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StickerDraftCard(
    draft: LiraStickerJob,
    isDeleting: Boolean,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = StickerSurface,
        shape = RoundedCornerShape(17.dp)
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(StickerBlack),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "▶",
                        color = StickerWhite,
                        fontSize = 17.sp
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 11.dp)
                ) {
                    Text(
                        text = "Sticker de vídeo",
                        color = StickerWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = stickerStateLabel(draft.state),
                        color = StickerGreen,
                        fontSize = 11.sp
                    )
                }

                Text(
                    text = formatStickerSize(draft.sizeBytes),
                    color = StickerGray,
                    fontSize = 10.sp
                )
            }

            Text(
                text = "ID: ${draft.id}",
                color = StickerGray,
                fontSize = 10.sp
            )

            Text(
                text = "Creado: ${formatStickerDate(draft.createdAt)}",
                color = StickerGray,
                fontSize = 10.sp
            )

            draft.error
                ?.takeIf { it.isNotBlank() }
                ?.let { message ->
                    Text(
                        text = message,
                        color = StickerRed,
                        fontSize = 11.sp
                    )
                }

            OutlinedButton(
                onClick = onDelete,
                enabled = !isDeleting,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = StickerRed,
                        strokeWidth = 2.dp
                    )

                    Text(
                        text = "  Eliminando...",
                        color = StickerRed
                    )
                } else {
                    Text(
                        text = "Eliminar sticker",
                        color = StickerRed
                    )
                }
            }
        }
    }
}

private fun stickerStateLabel(state: String): String {
    return when (state.uppercase()) {
        "DRAFT" -> "Guardado en privado"
        "DELETING" -> "Eliminación en curso"
        "DELETED" -> "Eliminado"
        else -> "Disponible en tu colección"
    }
}

private fun formatStickerSize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(
            Locale.getDefault(),
            "%.1f MB",
            bytes / (1024.0 * 1024.0)
        )

        bytes >= 1024L -> String.format(
            Locale.getDefault(),
            "%.1f KB",
            bytes / 1024.0
        )

        else -> "$bytes B"
    }
}

private fun formatStickerDate(value: String?): String {
    if (value.isNullOrBlank()) return "No disponible"
    return value.replace("T", " ").take(16)
}
