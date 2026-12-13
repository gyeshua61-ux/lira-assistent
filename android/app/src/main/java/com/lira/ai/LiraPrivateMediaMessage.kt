package com.lira.ai

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private val PrivateMediaBackground = Color(0xFF17191D)
private val PrivateMediaText = Color(0xFFB8BDC5)
private val PrivateMediaError = Color(0xFFFF7777)

@Composable
fun LiraPrivateMediaMessage(
    mediaUrl: String,
    contentType: String?,
    modifier: Modifier = Modifier
) {
    val cleanType = contentType
        ?.substringBefore(";")
        ?.trim()
        ?.lowercase()
        .orEmpty()

    when {
        cleanType.startsWith("image/") -> {
            LiraPrivateImageMessage(
                mediaUrl = mediaUrl,
                modifier = modifier
            )
        }

        cleanType.startsWith("video/") -> {
            LiraPrivateVideoMessage(
                mediaUrl = mediaUrl,
                modifier = modifier
            )
        }

        else -> {
            Box(
                modifier = modifier
                    .widthIn(max = 280.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PrivateMediaBackground)
                    .padding(14.dp)
            ) {
                Text(
                    text = "Formato multimedia no compatible.",
                    color = PrivateMediaText,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun LiraPrivateImageMessage(
    mediaUrl: String,
    modifier: Modifier = Modifier
) {
    var image by remember(mediaUrl) {
        mutableStateOf<ImageBitmap?>(null)
    }

    var isLoading by remember(mediaUrl) {
        mutableStateOf(true)
    }

    var hasError by remember(mediaUrl) {
        mutableStateOf(false)
    }

    LaunchedEffect(mediaUrl) {
        isLoading = true
        hasError = false
        image = null

        val result = try {
            withContext(Dispatchers.IO) {
                loadPrivateChatImage(mediaUrl)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        image = result
        hasError = result == null
        isLoading = false
    }

    Box(
        modifier = modifier
            .widthIn(max = 280.dp)
            .heightIn(max = 320.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(PrivateMediaBackground),
        contentAlignment = Alignment.Center
    ) {
        when {
            image != null -> {
                Image(
                    bitmap = image!!,
                    contentDescription = "Imagen enviada en el chat",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    contentScale = ContentScale.Fit
                )
            }

            isLoading -> {
                CircularProgressIndicator(
                    color = PrivateMediaText,
                    modifier = Modifier.padding(28.dp),
                    strokeWidth = 2.dp
                )
            }

            hasError -> {
                Text(
                    text = "No se pudo cargar la imagen.",
                    color = PrivateMediaText,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }
}

private fun loadPrivateChatImage(
    mediaUrl: String
): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }

    withPrivateMediaConnection(mediaUrl) { connection ->
        connection.inputStream.use { stream ->
            BitmapFactory.decodeStream(
                stream,
                null,
                bounds
            )
        }
    }

    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return null
    }

    var sampleSize = 1

    while (
        bounds.outWidth / sampleSize > 1280 ||
        bounds.outHeight / sampleSize > 1280
    ) {
        sampleSize *= 2
    }

    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
    }

    val bitmap = withPrivateMediaConnection(mediaUrl) { connection ->
        connection.inputStream.use { stream ->
            BitmapFactory.decodeStream(
                stream,
                null,
                options
            )
        }
    }

    return bitmap?.asImageBitmap()
}

private fun openPrivateMediaConnection(
    mediaUrl: String
): HttpURLConnection {
    val connection = URL(mediaUrl)
        .openConnection() as HttpURLConnection

    connection.connectTimeout = 15000
    connection.readTimeout = 30000
    connection.requestMethod = "GET"
    connection.instanceFollowRedirects = true

    return connection
}

private inline fun <T> withPrivateMediaConnection(
    mediaUrl: String,
    block: (HttpURLConnection) -> T
): T {
    val connection = openPrivateMediaConnection(mediaUrl)

    return try {
        block(connection)
    } finally {
        connection.disconnect()
    }
}
@Composable
private fun LiraPrivateVideoMessage(
    mediaUrl: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var isLoading by remember(mediaUrl) {
        mutableStateOf(true)
    }

    var playbackError by remember(mediaUrl) {
        mutableStateOf<String?>(null)
    }

    val player = remember(mediaUrl) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = false
        }
    }

    DisposableEffect(player, mediaUrl) {
        val listener = object : Player.Listener {

            override fun onPlaybackStateChanged(
                playbackState: Int
            ) {
                isLoading =
                    playbackState == Player.STATE_BUFFERING ||
                    playbackState == Player.STATE_IDLE
            }

            override fun onPlayerError(
                error: PlaybackException
            ) {
                isLoading = false
                playbackError =
                    "No se pudo reproducir este vídeo."
            }
        }

        player.addListener(listener)

        player.setMediaItem(
            MediaItem.fromUri(Uri.parse(mediaUrl))
        )

        player.prepare()

        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    Box(
        modifier = modifier
            .widthIn(max = 280.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .heightIn(max = 320.dp),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = true
                    controllerAutoShow = true
                    controllerHideOnTouch = false
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                }
            }
        )

        if (isLoading && playbackError == null) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.dp
            )
        }

        if (playbackError != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        PrivateMediaBackground.copy(alpha = 0.94f)
                    )
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = playbackError.orEmpty(),
                    color = PrivateMediaError,
                    fontSize = 12.sp
                )
            }
        }
    }
}
