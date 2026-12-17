package com.lira.ai

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

private val LiraStickerMessageSize = 116.dp

@Composable
fun LiraPrivateStickerMessage(
    mediaUrl: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var playbackError by remember(mediaUrl) {
        mutableStateOf<String?>(null)
    }

    val stickerPlayer = remember(mediaUrl) {
        ExoPlayer.Builder(context)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = true
                volume = 1f
            }
    }

    DisposableEffect(stickerPlayer, mediaUrl) {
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
        stickerPlayer.playWhenReady = true
        stickerPlayer.prepare()
        stickerPlayer.play()

        onDispose {
            stickerPlayer.removeListener(listener)
            stickerPlayer.release()
        }
    }

    Box(
        modifier = modifier
            .widthIn(max = LiraStickerMessageSize)
            .size(LiraStickerMessageSize),
        contentAlignment = Alignment.Center
    ) {
        if (playbackError != null) {
            Text(
                text = playbackError.orEmpty(),
                color = Color(0xFFB8BDC5),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(5.dp)
            )
        } else {
            AndroidView(
                modifier = Modifier.size(LiraStickerMessageSize),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        player = stickerPlayer
                        useController = false

                        setResizeMode(
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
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
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    )
                }
            )
        }
    }
}
