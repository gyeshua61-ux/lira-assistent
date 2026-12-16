package com.lira.ai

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

private val LiraEditorBackground = Color(0xFF090A0C)
private val LiraEditorSurface = Color(0xFF17191D)
private val LiraEditorText = Color(0xFFF1F2F4)
private val LiraEditorMuted = Color(0xFFA8ADB6)
private val LiraEditorBlue = Color(0xFF4267D5)
private val LiraEditorRed = Color(0xFFE45B65)

private const val LIRA_EDITOR_MAX_DURATION_MS = 5 * 60 * 1000L
private const val LIRA_EDITOR_MIN_CLIP_MS = 1000L

@Composable
fun LiraStickerEditor(
    onBack: () -> Unit = {},
    onExported: (Uri) -> Unit = {}
) {
    val context = LocalContext.current

    var selectedUri by remember {
        mutableStateOf<Uri?>(null)
    }

    var durationMs by remember {
        mutableStateOf(0L)
    }

    var startMs by remember {
        mutableStateOf(0L)
    }

    var endMs by remember {
        mutableStateOf(0L)
    }

    var keepAudio by remember {
        mutableStateOf(true)
    }

    var isExporting by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var exportedUri by remember {
        mutableStateOf<Uri?>(null)
    }

    var transformer by remember {
        mutableStateOf<Transformer?>(null)
    }

    val player = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                val retriever = MediaMetadataRetriever()

                try {
                    retriever.setDataSource(context, uri)

                    val originalDuration = retriever
                        .extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION
                        )
                        ?.toLongOrNull()
                        ?: 0L

                    if (originalDuration < LIRA_EDITOR_MIN_CLIP_MS) {
                        errorMessage = "El vídeo debe durar al menos un segundo."
                        selectedUri = null
                        durationMs = 0L
                    } else {
                        val allowedDuration = minOf(
                            originalDuration,
                            LIRA_EDITOR_MAX_DURATION_MS
                        )

                        selectedUri = uri
                        durationMs = allowedDuration
                        startMs = 0L
                        endMs = allowedDuration
                        exportedUri = null
                        errorMessage = null
                    }
                } finally {
                    retriever.release()
                }
            } catch (error: Exception) {
                selectedUri = null
                durationMs = 0L
                errorMessage = error.localizedMessage
                    ?: "No se pudo leer el vídeo."
            }
        }
    }

    LaunchedEffect(selectedUri) {
        player.stop()
        player.clearMediaItems()

        selectedUri?.let { uri ->
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            player.playWhenReady = true
        }
    }

    LaunchedEffect(keepAudio) {
        player.volume = if (keepAudio) 1f else 0f
    }

    DisposableEffect(player) {
        onDispose {
            transformer?.cancel()
            player.release()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = LiraEditorBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = !isExporting
                ) {
                    Text("Volver")
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "LIRA",
                    color = LiraEditorMuted,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            Text(
                text = "Crear sticker",
                color = LiraEditorText,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "Selecciona un vídeo y prepara el fragmento que quieres convertir en sticker.",
                color = LiraEditorMuted,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LiraEditorSurface,
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedUri != null) {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(230.dp),
                            factory = { viewContext ->
                                PlayerView(viewContext).apply {
                                    player = this@LiraStickerEditor.run {
                                        player
                                    }
                                    useController = true
                                }
                            },
                            update = { view ->
                                view.player = player
                            }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .background(
                                    LiraEditorBackground,
                                    RoundedCornerShape(14.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Aquí aparecerá la vista previa del vídeo",
                                color = LiraEditorMuted,
                                fontSize = 13.sp
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            errorMessage = null
                            picker.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly
                                )
                            )
                        },
                        enabled = !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (selectedUri == null) {
                                "Elegir vídeo de la galería"
                            } else {
                                "Cambiar vídeo"
                            }
                        )
                    }
                }
            }

            if (selectedUri != null) {
                Text(
                    text = "RECORTE DEL VÍDEO",
                    color = LiraEditorMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Inicio: ${liraEditorFormatTime(startMs)}",
                    color = LiraEditorText,
                    fontSize = 14.sp
                )

                Slider(
                    value = startMs.toFloat(),
                    onValueChange = { value ->
                        startMs = value.toLong().coerceIn(
                            0L,
                            (endMs - LIRA_EDITOR_MIN_CLIP_MS).coerceAtLeast(0L)
                        )
                    },
                    valueRange = 0f..(durationMs - LIRA_EDITOR_MIN_CLIP_MS)
                        .coerceAtLeast(0L).toFloat(),
                    enabled = !isExporting
                )

                Text(
                    text = "Final: ${liraEditorFormatTime(endMs)}",
                    color = LiraEditorText,
                    fontSize = 14.sp
                )

                Slider(
                    value = endMs.toFloat(),
                    onValueChange = { value ->
                        endMs = value.toLong().coerceIn(
                            startMs + LIRA_EDITOR_MIN_CLIP_MS,
                            durationMs
                        )
                    },
                    valueRange = (startMs + LIRA_EDITOR_MIN_CLIP_MS)
                        .coerceAtMost(durationMs).toFloat()..durationMs.toFloat(),
                    enabled = !isExporting
                )

                Text(
                    text = "Duración seleccionada: ${
                        liraEditorFormatTime(endMs - startMs)
                    }",
                    color = LiraEditorMuted,
                    fontSize = 12.sp
                )
                                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = LiraEditorSurface,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Conservar sonido",
                                color = LiraEditorText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )

                            Text(
                                text = if (keepAudio) {
                                    "El sticker conservará el audio original."
                                } else {
                                    "El sticker se exportará sin sonido."
                                },
                                color = LiraEditorMuted,
                                fontSize = 12.sp
                            )
                        }

                        Switch(
                            checked = keepAudio,
                            onCheckedChange = { enabled ->
                                keepAudio = enabled
                            },
                            enabled = !isExporting
                        )
                    }
                }

                Text(
                    text = "El inspector admite vídeos de hasta 5 minutos. El archivo exportado se guardará temporalmente antes de enviarlo a moderación.",
                    color = LiraEditorMuted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )

                Button(
                    onClick = {
                        val inputUri = selectedUri ?: return@Button

                        if (endMs - startMs < LIRA_EDITOR_MIN_CLIP_MS) {
                            errorMessage = "Selecciona un fragmento de al menos un segundo."
                            return@Button
                        }

                        isExporting = true
                        errorMessage = null
                        exportedUri = null

                        val outputFile = File(
                            context.cacheDir,
                            "lira-sticker-${System.currentTimeMillis()}.mp4"
                        )

                        val clippingConfiguration =
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(startMs)
                                .setEndPositionMs(endMs)
                                .build()

                        val inputMediaItem = MediaItem.Builder()
                            .setUri(inputUri)
                            .setClippingConfiguration(clippingConfiguration)
                            .build()

                        val editedMediaItem = EditedMediaItem.Builder(
                            inputMediaItem
                        )
                            .setRemoveAudio(!keepAudio)
                            .build()

                        val activeTransformer = Transformer.Builder(context)
                            .addListener(
                                object : Transformer.Listener {

                                    override fun onCompleted(
                                        composition: Composition,
                                        result: ExportResult
                                    ) {
                                        isExporting = false
                                        transformer = null

                                        if (outputFile.exists() &&
                                            outputFile.length() > 0L
                                        ) {
                                            val resultUri = Uri.fromFile(outputFile)

                                            exportedUri = resultUri
                                            onExported(resultUri)
                                        } else {
                                            errorMessage =
                                                "La exportación terminó, pero no se encontró el archivo."
                                        }
                                    }

                                    override fun onError(
                                        composition: Composition,
                                        result: ExportResult,
                                        exception: ExportException
                                    ) {
                                        isExporting = false
                                        transformer = null
                                        outputFile.delete()

                                        errorMessage = exception.localizedMessage
                                            ?: "No se pudo exportar el vídeo."
                                    }
                                }
                            )
                            .build()

                        transformer = activeTransformer

                        try {
                            activeTransformer.start(
                                editedMediaItem,
                                outputFile.absolutePath
                            )
                        } catch (error: Exception) {
                            transformer = null
                            isExporting = false
                            outputFile.delete()

                            errorMessage = error.localizedMessage
                                ?: "No se pudo iniciar la exportación."
                        }
                    },
                    enabled = !isExporting &&
                        selectedUri != null &&
                        endMs - startMs >= LIRA_EDITOR_MIN_CLIP_MS,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LiraEditorBlue,
                        contentColor = Color.White,
                        disabledContainerColor = LiraEditorSurface,
                        disabledContentColor = LiraEditorMuted
                    )
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(19.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )

                        Text("  Exportando vídeo...")
                    } else {
                        Text(
                            text = "Exportar sticker",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (exportedUri != null) {
                Text(
                    text = "Vídeo exportado correctamente. Ya está disponible mediante el callback onExported.",
                    color = Color(0xFF65BD91),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            errorMessage?.let { message ->
                Text(
                    text = message,
                    color = LiraEditorRed,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

private fun liraEditorFormatTime(
    milliseconds: Long
): String {
    val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L

    return "%02d:%02d".format(minutes, seconds)
}
