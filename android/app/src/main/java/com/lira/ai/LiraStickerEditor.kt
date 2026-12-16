
package com.lira.ai

import android.content.Context
import android.media.MediaMetadataRetriever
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val LIRA_EDITOR_MAX_DURATION_MS = 5 * 60 * 1000L
private const val LIRA_EDITOR_MIN_CLIP_MS = 1000L

@OptIn(UnstableApi::class)
@Composable
fun LiraStickerEditor(
    onBack: () -> Unit,
    onExported: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var durationMs by remember { mutableStateOf(0L) }
    var startMs by remember { mutableFloatStateOf(0f) }
    var endMs by remember { mutableFloatStateOf(0f) }
    var includeAudio by remember { mutableStateOf(true) }
    var loadingVideo by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var activeTransformer by remember { mutableStateOf<Transformer?>(null) }

    val exoPlayer = remember(context, selectedUri) {
        selectedUri?.let { uri ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
                playWhenReady = false
            }
        }
    }

    LaunchedEffect(exoPlayer, includeAudio) {
        exoPlayer?.volume = if (includeAudio) 1f else 0f
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer?.release()
        }
    }

    val transformerForDisposal = rememberUpdatedState(activeTransformer)

    DisposableEffect(Unit) {
        onDispose {
            transformerForDisposal.value?.cancel()
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            loadingVideo = true
            selectedUri = null
            durationMs = 0L
            startMs = 0f
            endMs = 0f
            errorMessage = null

            scope.launch {
                val measuredDuration = withContext(Dispatchers.IO) {
                    readVideoDuration(context, uri)
                }

                if (measuredDuration >= LIRA_EDITOR_MIN_CLIP_MS) {
                    val usableDuration = measuredDuration.coerceAtMost(
                        LIRA_EDITOR_MAX_DURATION_MS
                    )

                    durationMs = usableDuration
                    startMs = 0f
                    endMs = usableDuration.toFloat()
                    selectedUri = uri

                    if (measuredDuration > LIRA_EDITOR_MAX_DURATION_MS) {
                        errorMessage =
                            "El recorte de este creador llega hasta 05:00."
                    }
                } else {
                    errorMessage =
                        "El vídeo debe durar al menos un segundo."
                }

                loadingVideo = false
            }
        }
    }

    val maxStart = (durationMs - LIRA_EDITOR_MIN_CLIP_MS)
        .coerceAtLeast(0L)
        .toFloat()

    val minEnd = (startMs.toLong() + LIRA_EDITOR_MIN_CLIP_MS)
        .coerceAtMost(durationMs)
        .toFloat()

    val selectedDuration = (
        endMs.toLong() - startMs.toLong()
    ).coerceAtLeast(0L)

    fun exportVideo() {
        val inputUri = selectedUri ?: return

        if (selectedDuration < LIRA_EDITOR_MIN_CLIP_MS) {
            errorMessage = "Selecciona al menos un segundo de vídeo."
            return
        }

        if (exporting) return

        exporting = true
        errorMessage = null

        val outputFile = File(
            context.cacheDir,
            "lira_sticker_${System.currentTimeMillis()}.mp4"
        )

        val clippingConfiguration =
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs.toLong())
                .setEndPositionMs(endMs.toLong())
                .build()

        val mediaItem = MediaItem.Builder()
            .setUri(inputUri)
            .setClippingConfiguration(clippingConfiguration)
            .build()

        val editedMediaItem = EditedMediaItem.Builder(mediaItem)
            .setRemoveAudio(!includeAudio)
            .build()

        val transformer = Transformer.Builder(context)
            .addListener(
                object : Transformer.Listener {
                    override fun onCompleted(
                        composition: Composition,
                        exportResult: ExportResult
                    ) {
                        activeTransformer = null
                        exporting = false

                        if (outputFile.exists() && outputFile.length() > 0L) {
                            onExported(Uri.fromFile(outputFile))
                        } else {
                            outputFile.delete()
                            errorMessage =
                                "La exportación terminó sin generar un archivo válido."
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        activeTransformer = null
                        exporting = false
                        outputFile.delete()

                        errorMessage = "Error al exportar: ${
                            exportException.localizedMessage
                                ?: "error desconocido"
                        }"
                    }
                }
            )
            .build()

        activeTransformer = transformer

        try {
            transformer.start(
                editedMediaItem,
                outputFile.absolutePath
            )
        } catch (exception: Exception) {
            activeTransformer = null
            exporting = false
            outputFile.delete()

            errorMessage = "No se pudo iniciar la exportación: ${
                exception.localizedMessage ?: "error desconocido"
            }"
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF101114)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = !exporting
                ) {
                    Text("Volver")
                }

                Spacer(modifier = Modifier.width(12.dp))

                Text(
                    text = "Crear sticker",
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "Selecciona un vídeo de tu galería y prepara el sticker.",
                color = Color(0xFFB9BBC2),
                fontSize = 14.sp
            )

            Button(
                onClick = {
                    videoPicker.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.VideoOnly
                        )
                    )
                },
                enabled = !exporting && !loadingVideo,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF315FE8)
                )
            ) {
                Text(
                    if (selectedUri == null) {
                        "Elegir vídeo"
                    } else {
                        "Cambiar vídeo"
                    }
                )
            }

            if (loadingVideo) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    color = Color(0xFF4775FF)
                )
            }

            if (selectedUri != null && exoPlayer != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .background(
                            Color.Black,
                            RoundedCornerShape(18.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                player = exoPlayer
                                useController = true
                                setShowBuffering(
                                    PlayerView.SHOW_BUFFERING_WHEN_PLAYING
                                )
                            }
                        },
                        update = { view ->
                            view.player = exoPlayer
                        }
                    )
                }

                Text(
                    text = "Duración disponible: ${formatEditorTime(durationMs)}",
                    color = Color.White,
                    fontWeight = FontWeight.Medium
                )

                if (durationMs > LIRA_EDITOR_MIN_CLIP_MS) {
                    Text(
                        text = "Inicio: ${formatEditorTime(startMs.toLong())}",
                        color = Color(0xFFD5D6DC)
                    )

                    Slider(
                        value = startMs.coerceIn(0f, maxStart),
                        onValueChange = { value ->
                            startMs = value
                                .coerceAtMost(
                                    endMs - LIRA_EDITOR_MIN_CLIP_MS.toFloat()
                                )
                                .coerceAtLeast(0f)
                        },
                        valueRange = 0f..maxStart,
                        enabled = !exporting
                    )

                    Text(
                        text = "Final: ${formatEditorTime(endMs.toLong())}",
                        color = Color(0xFFD5D6DC)
                    )

                    if (minEnd < durationMs.toFloat()) {
                        Slider(
                            value = endMs.coerceIn(
                                minEnd,
                                durationMs.toFloat()
                            ),
                            onValueChange = { value ->
                                endMs = value
                                    .coerceAtLeast(
                                        startMs +
                                            LIRA_EDITOR_MIN_CLIP_MS.toFloat()
                                    )
                                    .coerceAtMost(durationMs.toFloat())
                            },
                            valueRange = minEnd..durationMs.toFloat(),
                            enabled = !exporting
                        )
                    }
                } else {
                    Text(
                        text = "Este vídeo dura un segundo. Se utilizará completo.",
                        color = Color(0xFFD5D6DC),
                        fontSize = 13.sp
                    )
                }

                Text(
                    text = "Duración seleccionada: ${
                        formatEditorTime(selectedDuration)
                    }",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Incluir sonido",
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )

                        Text(
                            text = if (includeAudio) {
                                "El sticker conservará el audio."
                            } else {
                                "El sticker se exportará sin audio."
                            },
                            color = Color(0xFFB9BBC2),
                            fontSize = 12.sp
                        )
                    }

                    Switch(
                        checked = includeAudio,
                        onCheckedChange = { enabled ->
                            includeAudio = enabled
                        },
                        enabled = !exporting
                    )
                }

                Button(
                    onClick = { exportVideo() },
                    enabled = !exporting &&
                        selectedDuration >= LIRA_EDITOR_MIN_CLIP_MS,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF315FE8)
                    )
                ) {
                    Text("Exportar sticker")
                }
            }

            if (exporting) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Color(0xFF4775FF)
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    Text(
                        text = "Preparando sticker...",
                        color = Color.White
                    )
                }
            }

            errorMessage?.let { message ->
                Text(
                    text = message,
                    color = Color(0xFFFF7777),
                    fontSize = 13.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

private fun readVideoDuration(
    context: Context,
    uri: Uri
): Long {
    val retriever = MediaMetadataRetriever()

    return try {
        retriever.setDataSource(context, uri)

        val rawDuration = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_DURATION
        )

        rawDuration?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {
            // El recurso ya no necesita liberación.
        }
    }
}

private fun formatEditorTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L

    return String.format(
        Locale.getDefault(),
        "%02d:%02d",
        minutes,
        seconds
    )
}
