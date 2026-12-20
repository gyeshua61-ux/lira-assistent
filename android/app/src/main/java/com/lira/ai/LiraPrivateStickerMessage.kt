package com.lira.ai

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

private val LiraStickerMaximumSize = 130.dp
private val LiraStickerCornerRadius = 18.dp

@Composable
fun LiraPrivateStickerMessage(
    mediaUrl: String,
    isPlaying: Boolean = false,
    modifier: Modifier = Modifier,
    commentMode: Boolean = false
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    val stickerSize = (
        configuration.screenWidthDp * 0.32f
    ).dp.coerceAtMost(LiraStickerMaximumSize)

    var playbackError by remember(mediaUrl) {
        mutableStateOf<String?>(null)
    }

    var commentAnimationPlaying by remember(mediaUrl) {
        mutableStateOf(false)
    }

    var commentAudioEnabled by remember(mediaUrl) {
        mutableStateOf(false)
    }

    val stickerPlayer = remember(mediaUrl) {
        ExoPlayer.Builder(context)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                volume = 0f
            }
    }

    DisposableEffect(stickerPlayer, mediaUrl) {
        playbackError = null

        val listener = object : Player.Listener {
            override fun onPlayerError(
                error: PlaybackException
            ) {
                playbackError =
                    "No se pudo reproducir este sticker."
            }
        }

        stickerPlayer.addListener(listener)

        stickerPlayer.setMediaItem(
            MediaItem.fromUri(Uri.parse(mediaUrl))
        )

        stickerPlayer.repeatMode = Player.REPEAT_MODE_ONE
        stickerPlayer.volume = 0f
        stickerPlayer.playWhenReady = false
        stickerPlayer.prepare()

        onDispose {
            stickerPlayer.removeListener(listener)
            stickerPlayer.pause()
            stickerPlayer.release()
        }
    }

    val effectiveIsPlaying = if (commentMode) {
        commentAnimationPlaying
    } else {
        isPlaying
    }

    val effectiveAudioEnabled = if (commentMode) {
        commentAudioEnabled
    } else {
        isPlaying
    }

    LaunchedEffect(
        stickerPlayer,
        effectiveIsPlaying,
        effectiveAudioEnabled
    ) {
        if (effectiveIsPlaying) {
            stickerPlayer.volume = if (
                effectiveAudioEnabled
            ) 1f else 0f

            stickerPlayer.playWhenReady = true
            stickerPlayer.play()
        } else {
            stickerPlayer.pause()
            stickerPlayer.playWhenReady = false
            stickerPlayer.volume = 0f
            stickerPlayer.seekTo(0)
        }
    }

    Box(
        modifier = modifier
            .size(stickerSize)
            .clip(
                RoundedCornerShape(
                    LiraStickerCornerRadius
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (playbackError != null) {
            Text(
                text = playbackError.orEmpty(),
                color = Color(0xFFB8BDC5),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp)
            )
        } else {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (commentMode) {
                            Modifier.clickable {
                                if (commentAnimationPlaying) {
                                    commentAnimationPlaying = false
                                    commentAudioEnabled = false
                                } else {
                                    commentAnimationPlaying = true
                                    commentAudioEnabled = false
                                }
                            }
                        } else {
                            Modifier
                        }
                    ),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        player = stickerPlayer
                        useController = false

                        setResizeMode(
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        )

                        setShutterBackgroundColor(
                            android.graphics.Color.TRANSPARENT
                        )

                        setBackgroundColor(
                            android.graphics.Color.TRANSPARENT
                        )

                        setKeepContentOnPlayerReset(true)
                    }
                },
                update = { view ->
                    if (view.player !== stickerPlayer) {
                        view.player = stickerPlayer
                    }

                    view.useController = false

                    view.setResizeMode(
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    )
                }
            )

            if (commentMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xA6282828))
                        .clickable {
                            commentAudioEnabled =
                                !commentAudioEnabled

                            if (!commentAnimationPlaying) {
                                commentAnimationPlaying = true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    LiraCommentStickerAudioIcon(
                        enabled = commentAudioEnabled,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LiraCommentStickerAudioIcon(
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val scale = size.width / 36f
        val white = Color.White
        val stroke = 2f * scale

        drawCircle(
            color = Color(0xA6282828),
            radius = 18f * scale
        )

        val speaker = Path().apply {
            if (enabled) {
                moveTo(11.5f * scale, 15.5f * scale)
                lineTo(15.5f * scale, 15.5f * scale)
                lineTo(20.5f * scale, 11f * scale)
                lineTo(20.5f * scale, 25f * scale)
                lineTo(15.5f * scale, 20.5f * scale)
                lineTo(11.5f * scale, 20.5f * scale)
                close()
            } else {
                moveTo(10.5f * scale, 15.5f * scale)
                lineTo(14.5f * scale, 15.5f * scale)
                lineTo(19.5f * scale, 11f * scale)
                lineTo(19.5f * scale, 25f * scale)
                lineTo(14.5f * scale, 20.5f * scale)
                lineTo(10.5f * scale, 20.5f * scale)
                close()
            }
        }

        drawPath(
            path = speaker,
            color = white,
            style = Stroke(
                width = stroke,
                join = StrokeJoin.Round
            )
        )

        if (enabled) {
            drawLine(
                color = white,
                start = Offset(
                    23.5f * scale,
                    14.5f * scale
                ),
                end = Offset(
                    23.5f * scale,
                    21.5f * scale
                ),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        } else {
            drawLine(
                color = white,
                start = Offset(
                    22.5f * scale,
                    15.5f * scale
                ),
                end = Offset(
                    23.5f * scale,
                    19.2f * scale
                ),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )

            drawLine(
                color = white,
                start = Offset(
                    10f * scale,
                    10f * scale
                ),
                end = Offset(
                    26f * scale,
                    26f * scale
                ),
                strokeWidth = 2.2f * scale,
                cap = StrokeCap.Round
            )
        }
    }
}
