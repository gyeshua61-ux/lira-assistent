package com.lira.ai

import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import java.net.URL

private val PublicProfileBackground = Color(0xFF08090B)
private val PublicProfileWhite = Color(0xFFF0F1F3)
private val PublicProfileMuted = Color(0xFFAEB3BC)
private val PublicProfileSurface = Color(0xFF191B20)

@Composable
fun LiraPublicProfileScreen(
    liraId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val handler = remember {
        Handler(Looper.getMainLooper())
    }

    var profile by remember(liraId) {
        mutableStateOf<LiraPublicProfile?>(null)
    }
    var photoBitmap by remember {
        mutableStateOf<ImageBitmap?>(null)
    }
    var coverBitmap by remember {
        mutableStateOf<ImageBitmap?>(null)
    }
    var isLoading by remember {
        mutableStateOf(true)
    }
    var errorMessage by remember {
        mutableStateOf("")
    }

    LaunchedEffect(liraId) {
        LiraAccountsApi.getPublicProfile(liraId) { result ->
            result.fold(
                onSuccess = {
                    profile = it
                    isLoading = false
                },
                onFailure = {
                    errorMessage = it.localizedMessage
                        ?: "No se pudo cargar este perfil."
                    isLoading = false
                }
            )
        }
    }

    LaunchedEffect(profile?.photoUrl) {
        val url = profile?.photoUrl

        if (url.isNullOrBlank()) {
            photoBitmap = null
        } else {
            Thread {
                try {
                    val bitmap = URL(url).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    handler.post {
                        photoBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    handler.post {
                        photoBitmap = null
                    }
                }
            }.start()
        }
    }

    LaunchedEffect(profile?.coverUrl, profile?.coverType) {
        val url = profile?.coverUrl

        if (url.isNullOrBlank() || profile?.coverType != "image") {
            coverBitmap = null
        } else {
            Thread {
                try {
                    val bitmap = URL(url).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    handler.post {
                        coverBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    handler.post {
                        coverBitmap = null
                    }
                }
            }.start()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PublicProfileBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(
                    "‹ Volver",
                    color = PublicProfileWhite,
                    fontSize = 17.sp
                )
            }

            Text(
                "Perfil",
                color = PublicProfileWhite,
                fontSize = 20.sp
            )
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = PublicProfileWhite
                )
            }
        } else if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = Color(0xFFFF7777),
                modifier = Modifier.padding(24.dp)
            )
        } else {
            profile?.let { account ->
                              Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .background(PublicProfileSurface)
                ) {
                    when {
                        account.coverType == "video" &&
                            !account.coverUrl.isNullOrBlank() -> {
                            LiraProfileCoverVideo(
                                url = account.coverUrl,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        account.coverType == "image" &&
                            coverBitmap != null -> {
                            Image(
                                bitmap = coverBitmap!!,
                                contentDescription = "Portada del perfil",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }

                        else -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Perfil de LIRA",
                                    color = PublicProfileMuted
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = 52.dp)
                            .size(104.dp)
                            .clip(CircleShape)
                            .background(PublicProfileSurface)
                            .padding(4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (photoBitmap != null) {
                            Image(
                                bitmap = photoBitmap!!,
                                contentDescription = "Foto de perfil",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .background(Color(0xFF30333A)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    account.displayName
                                        .firstOrNull()
                                        ?.uppercase() ?: "L",
                                    color = PublicProfileWhite,
                                    fontSize = 34.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(62.dp))

                Text(
                    text = account.displayName.ifBlank {
                        "Usuario de LIRA"
                    },
                    color = PublicProfileWhite,
                    fontSize = 23.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = account.liraId,
                    color = PublicProfileMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}
