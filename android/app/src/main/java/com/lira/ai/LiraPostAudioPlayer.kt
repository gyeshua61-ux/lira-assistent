package com.lira.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val PostAudioBackground = Color(0xFF262626)
private val PostAudioBorder = Color(0xFF363636)
private val PostAudioWhite = Color(0xFFF4F5F7)
private val PostAudioMuted = Color(0xFF858990)
private val PostAudioTrack = Color(0xFF62666E)
private val PostAudioButton = Color(0xFF41444A)

private const val POST_AUDIO_BAR_COUNT = 13

/**
 * Mantiene un único reproductor de comentarios activo.
 * Al iniciar otro audio, pausa el anterior.
 */
private object LiraPostAudioPlaybackController {
    private var activePlayer: MediaPlayer? = null

    fun activate(player: MediaPlayer) {
        if (activePlayer !== player) {
            try {
                activePlayer?.pause()
            } catch (_: Exception) {
            }
        }

        activePlayer = player
    }

    fun release(player: MediaPlayer) {
        if (activePlayer === player) {
            activePlayer = null
        }
    }
}

@Composable
fun LiraPostAudioPlayer(
    mediaUrl: String,
    durationMs: Long,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var player by remember(mediaUrl) {
        mutableStateOf<MediaPlayer?>(null)
    }
    var isReady by remember(mediaUrl) {
        mutableStateOf(false)
    }
    var isPlaying by remember(mediaUrl) {
        mutableStateOf(false)
    }
    var isLoading by remember(mediaUrl) {
        mutableStateOf(false)
    }
    var positionMs by remember(mediaUrl) {
        mutableStateOf(0L)
    }
    var actualDurationMs by remember(mediaUrl) {
        mutableStateOf(durationMs.coerceAtLeast(0L))
    }
    var errorMessage by remember(mediaUrl) {
        mutableStateOf("")
    }

    fun releasePlayer() {
        val current = player

        if (current != null) {
            LiraPostAudioPlaybackController.release(current)

            try {
                current.release()
            } catch (_: Exception) {
            }
        }

        player = null
        isReady = false
        isPlaying = false
        isLoading = false
        positionMs = 0L
    }

    fun startPlayback() {
        if (mediaUrl.isBlank() || isLoading) return

        val current = player

        if (current != null && isReady) {
            try {
                if (isPlaying) {
                    current.pause()
                    positionMs = current.currentPosition.toLong()
                    isPlaying = false
                } else {
                    if (current.currentPosition >= current.duration) {
                        current.seekTo(0)
                        positionMs = 0L
                    }

                    LiraPostAudioPlaybackController.activate(current)
                    current.start()
                    isPlaying = true
                }
            } catch (_: Exception) {
                errorMessage = "No se pudo reproducir el audio."
                releasePlayer()
            }

            return
        }

        releasePlayer()
        errorMessage = ""

        try {
            val newPlayer = MediaPlayer()
            player = newPlayer

            newPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(
                        AudioAttributes.CONTENT_TYPE_SPEECH
                    )
                    .build()
            )

            newPlayer.setDataSource(
                context,
                Uri.parse(mediaUrl)
            )

            newPlayer.setOnPreparedListener { prepared ->
                actualDurationMs = prepared.duration.toLong()
                    .coerceAtLeast(0L)

                isReady = true
                isLoading = false

                LiraPostAudioPlaybackController.activate(prepared)
                prepared.start()
                isPlaying = true
            }

            newPlayer.setOnCompletionListener { completed ->
                LiraPostAudioPlaybackController.release(completed)

                isPlaying = false
                positionMs = 0L

                try {
                    completed.seekTo(0)
                } catch (_: Exception) {
                }
            }

            newPlayer.setOnErrorListener { _, _, _ ->
                errorMessage = "No se pudo reproducir el audio."
                releasePlayer()
                true
            }

            isLoading = true
            newPlayer.prepareAsync()
        } catch (error: Exception) {
            errorMessage = error.localizedMessage
                ?: "No se pudo abrir el audio."

            releasePlayer()
        }
    }

    LaunchedEffect(isPlaying, mediaUrl) {
        while (isPlaying) {
            val current = player ?: break

            try {
                positionMs = current.currentPosition.toLong()

                if (!current.isPlaying) {
                    isPlaying = false
                    break
                }
            } catch (_: Exception) {
                isPlaying = false
                break
            }

            delay(100)
        }
    }

    DisposableEffect(mediaUrl) {
        onDispose {
            releasePlayer()
        }
    }

    val totalDuration = actualDurationMs
        .takeIf { it > 0L }
        ?: durationMs.coerceAtLeast(0L)

    val remainingMs = if (isPlaying || positionMs > 0L) {
        (totalDuration - positionMs).coerceAtLeast(0L)
    } else {
        totalDuration
    }

    val progress = if (totalDuration > 0L) {
        (positionMs.toFloat() / totalDuration.toFloat())
            .coerceIn(0f, 1f)
    } else {
        0f
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PostAudioBackground)
            .padding(
                horizontal = 12.dp,
                vertical = 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(PostAudioButton)
                .clickable(
                    enabled = mediaUrl.isNotBlank()
                ) {
                    startPlayback()
                },
            contentAlignment = Alignment.Center
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(17.dp),
                    color = PostAudioWhite,
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = if (isPlaying) "Ⅱ" else "▶",
                    color = PostAudioWhite,
                    fontSize = if (isPlaying) 17.sp else 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        PostAudioWaveform(
            progress = progress,
            modifier = Modifier
                .weight(1f)
                .height(30.dp)
        )

        Text(
            text = formatPostAudioTime(remainingMs),
            color = PostAudioMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }

    if (errorMessage.isNotBlank()) {
        Text(
            text = errorMessage,
            color = Color(0xFFFF7777),
            fontSize = 10.sp,
            modifier = Modifier.padding(
                start = 8.dp,
                top = 4.dp
            )
        )
    }
}

@Composable
private fun PostAudioWaveform(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val barHeights = remember {
        listOf(
            0.35f, 0.62f, 0.88f, 0.48f,
            0.73f, 1.00f, 0.56f, 0.82f,
            0.43f, 0.94f, 0.65f, 0.38f,
            0.72f
        )
    }

    Canvas(modifier = modifier) {
        val barWidth = size.width / 25f
        val gap = barWidth * 0.92f
        val totalWidth =
            POST_AUDIO_BAR_COUNT * barWidth +
            (POST_AUDIO_BAR_COUNT - 1) * gap

        val startX = (size.width - totalWidth) / 2f
        val centerY = size.height / 2f
        val maxHeight = size.height * 0.88f

        barHeights.forEachIndexed { index, heightFactor ->
            val x = startX + index * (barWidth + gap)
            val barHeight = maxHeight * heightFactor
            val fraction = index.toFloat() /
                POST_AUDIO_BAR_COUNT.toFloat()

            drawLine(
                color = if (fraction <= progress) {
                    PostAudioWhite
                } else {
                    PostAudioTrack
                },
                start = Offset(
                    x = x + barWidth / 2f,
                    y = centerY - barHeight / 2f
                ),
                end = Offset(
                    x = x + barWidth / 2f,
                    y = centerY + barHeight / 2f
                ),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun formatPostAudioTime(
    milliseconds: Long
): String {
    val totalSeconds = (milliseconds / 1000L)
        .coerceAtLeast(0L)

    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L

    return "%d:%02d".format(minutes, seconds)
}
