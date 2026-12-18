package com.lira.ai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

private fun createCoverPlayer(
    context: Context,
    url: String,
    muted: Boolean
): ExoPlayer {
    return ExoPlayer.Builder(context).build().apply {
        setMediaItem(MediaItem.fromUri(url))
        repeatMode = Player.REPEAT_MODE_ONE
        volume = if (muted) 0f else 1f
        prepare()
        playWhenReady = true
    }
}

@Composable
fun LiraProfileCoverVideo(
    url: String,
    modifier: Modifier = Modifier,
    playWithAudio: Boolean = true
) {
    val context = LocalContext.current

    var showFullVideo by remember(url) {
        mutableStateOf(false)
    }

    val previewPlayer = remember(
        context,
        url,
        playWithAudio
    ) {
        createCoverPlayer(
            context = context,
            url = url,
            muted = !playWithAudio
        )
    }

    DisposableEffect(previewPlayer) {
        onDispose {
            previewPlayer.release()
        }
    }

    LaunchedEffect(
        showFullVideo,
        playWithAudio
    ) {
        previewPlayer.playWhenReady =
            playWithAudio || !showFullVideo
    }

    AndroidView(
        factory = { viewContext ->
            PlayerView(viewContext).apply {
                useController = false
                resizeMode =
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                player = previewPlayer
            }
        },
        update = { view ->
            view.player = previewPlayer
        },
        modifier = if (playWithAudio) {
            modifier
        } else {
            modifier.clickable {
                showFullVideo = true
            }
        }
    )

    if (!playWithAudio && showFullVideo) {
        val fullPlayer = remember(
            context,
            url
        ) {
            createCoverPlayer(
                context = context,
                url = url,
                muted = false
            )
        }

        DisposableEffect(fullPlayer) {
            onDispose {
                fullPlayer.release()
            }
        }

        Dialog(
            onDismissRequest = {
                showFullVideo = false
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .padding(12.dp)
            ) {
                TextButton(
                    onClick = {
                        showFullVideo = false
                    }
                ) {
                    Text(
                        text = "Cerrar video",
                        color = Color.White
                    )
                }

                AndroidView(
                    factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            useController = true
                            resizeMode =
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            player = fullPlayer
                        }
                    },
                    update = { view ->
                        view.player = fullPlayer
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                )
            }
        }
    }
}
