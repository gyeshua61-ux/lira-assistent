package com.lira.ai

import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL

private val PublicProfileBackground = Color(0xFF08090B)
private val PublicProfileSurface = Color(0xFF191B20)
private val PublicProfileWhite = Color(0xFFF0F1F3)
private val PublicProfileMuted = Color(0xFFAEB3BC)
private val PublicProfileBorder = Color(0xFF55585F)

private val publicProfileImageHandler =
    Handler(Looper.getMainLooper())

@Composable
fun LiraPublicProfileScreen(
    liraId: String,
    onBack: () -> Unit
) {
    var profile by remember(liraId) {
        mutableStateOf<LiraPublicProfile?>(null)
    }
    var photoBitmap by remember(liraId) {
        mutableStateOf<ImageBitmap?>(null)
    }
    var coverBitmap by remember(liraId) {
        mutableStateOf<ImageBitmap?>(null)
    }
    var isLoading by remember(liraId) {
        mutableStateOf(true)
    }
    var errorMessage by remember(liraId) {
        mutableStateOf("")
    }
    var retryKey by remember(liraId) {
        mutableIntStateOf(0)
    }
    var socialStats by remember(liraId) {
        mutableStateOf<LiraSocialStats?>(null)
    }
    var isSocialActionLoading by remember(liraId) {
        mutableStateOf(false)
    }
    var socialError by remember(liraId) {
        mutableStateOf("")
    }

    LaunchedEffect(liraId, retryKey) {
        isLoading = true
        errorMessage = ""
        profile = null

        LiraAccountsApi.getPublicProfile(liraId) { result ->
            result.fold(
                onSuccess = { publicProfile ->
                    profile = publicProfile
                    socialStats = null
                    socialError = ""
                    isLoading = false
                    LiraSocialApi.getProfileStats(publicProfile.liraId) { statsResult ->
                        statsResult.onSuccess { stats ->
                            socialStats = stats
                            socialError = ""
                        }.onFailure { error ->
                            socialError = error.localizedMessage
                                ?: "No se pudieron cargar las estadísticas."
                        }
                    }
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo cargar este perfil."
                    isLoading = false
                }
            )
        }
    }

    LaunchedEffect(profile?.photoUrl) {
        val imageUrl = profile?.photoUrl
        photoBitmap = null

        if (!imageUrl.isNullOrBlank()) {
            Thread {
                try {
                    val bitmap = URL(imageUrl).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    publicProfileImageHandler.post {
                        photoBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    publicProfileImageHandler.post {
                        photoBitmap = null
                    }
                }
            }.start()
        }
    }

    LaunchedEffect(profile?.coverUrl, profile?.coverType) {
        val imageUrl = profile?.coverUrl
        coverBitmap = null

        if (
            !imageUrl.isNullOrBlank() &&
            profile?.coverType == "image"
        ) {
            Thread {
                try {
                    val bitmap = URL(imageUrl).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    publicProfileImageHandler.post {
                        coverBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    publicProfileImageHandler.post {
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
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text(
                    text = "Volver",
                    color = PublicProfileWhite
                )
            }

            Text(
                text = "Perfil",
                color = PublicProfileWhite,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                                    ) {
                    CircularProgressIndicator(
                        color = PublicProfileWhite
                    )
                }
            }

            errorMessage.isNotBlank() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = errorMessage,
                        color = PublicProfileMuted
                    )

                    Spacer(modifier = Modifier.height(18.dp))
                                        Button(
                        onClick = { retryKey++ }
                    ) {
                        Text("Reintentar")
                    }
                }
            }

            profile != null -> {
                val currentProfile = profile!!

                val uriHandler = LocalUriHandler.current
                val externalLinkUri = currentProfile.externalLink.trim().let { value ->
                    if (
                        value.startsWith("https://", ignoreCase = true) ||
                        value.startsWith("http://", ignoreCase = true)
                    ) {
                        value
                    } else {
                                                "https://$value"
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .background(PublicProfileSurface)
                    ) {
                        when {
                            currentProfile.coverType == "video" &&
                                !currentProfile.coverUrl.isNullOrBlank() -> {
                                LiraProfileCoverVideo(
                                    url = currentProfile.coverUrl,
                                    playWithAudio = true,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            currentProfile.coverType == "image" &&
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
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(PublicProfileSurface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "LIRA",
                                        color = PublicProfileMuted,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Medium,
                                        letterSpacing = 4.sp
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .offset(y = (-42).dp)
                                .size(104.dp)
                                .clip(CircleShape)
                                .background(PublicProfileSurface)
                                .border(
                                    width = 3.dp,
                                    color = PublicProfileBackground,
                                    shape = CircleShape
                                ),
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
                                Text(
                                    text = currentProfile.displayName
                                        .firstOrNull()
                                        ?.uppercase() ?: "L",
                                    color = PublicProfileWhite,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.offset(y = (-28).dp)
                        ) {
                            Text(
                                text = currentProfile.displayName
                                    .ifBlank { "Usuario LIRA" },
                                color = PublicProfileWhite,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(modifier = Modifier.height(5.dp))

                            Text(
                                text = currentProfile.liraId,
                                color = PublicProfileMuted,
                                fontSize = 14.sp
                            )

                            if (currentProfile.pronouns.isNotBlank()) {
                                Spacer(modifier = Modifier.height(7.dp))

                                Text(
                                    text = currentProfile.pronouns,
                                    color = PublicProfileMuted,
                                    fontSize = 13.sp
                                )
                            }

                            if (currentProfile.bio.isNotBlank()) {
                                Spacer(modifier = Modifier.height(14.dp))

                                Text(
                                    text = currentProfile.bio,
                                    color = PublicProfileWhite,
                                    fontSize = 14.sp
                                )
                            }

                            if (currentProfile.externalLink.isNotBlank()) {
                                Spacer(modifier = Modifier.height(10.dp))

                                Text(
                                    text = currentProfile.externalLink,
                                    color = Color(0xFFB8C7E0),
                                    fontSize = 14.sp,
                                    modifier = Modifier.clickable {
                                                                                runCatching {
                                            uriHandler.openUri(externalLinkUri)
                                        }
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(28.dp)
                            ) {
                                Column {
                                    Text(
                                        text = socialStats?.followers?.toString() ?: "—",
                                        color = PublicProfileWhite,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Seguidores",
                                        color = PublicProfileMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                Column {
                                    Text(
                                        text = socialStats?.following?.toString() ?: "—",
                                        color = PublicProfileWhite,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Seguidos",
                                        color = PublicProfileMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }

                            if (socialStats == null && socialError.isBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Cargando estadísticas...",
                                    color = PublicProfileMuted,
                                    fontSize = 12.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Button(
                                onClick = {
                                    val currentStats = socialStats ?: return@Button
                                    isSocialActionLoading = true
                                    socialError = ""
                                    val callback: (Result<LiraSocialStats>) -> Unit = { result ->
                                        isSocialActionLoading = false
                                        result.onSuccess { updatedStats ->
                                            socialStats = updatedStats
                                        }.onFailure { error ->
                                            socialError = error.localizedMessage
                                                ?: "No se pudo actualizar el seguimiento."
                                        }
                                    }
                                    if (currentStats.isFollowing) {
                                        LiraSocialApi.unfollow(currentProfile.liraId, callback)
                                    } else {
                                        LiraSocialApi.follow(currentProfile.liraId, callback)
                                    }
                                },
                                enabled = socialStats != null && !isSocialActionLoading,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PublicProfileSurface,
                                    contentColor = PublicProfileWhite
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (isSocialActionLoading) {
                                        "Actualizando..."
                                    } else if (socialStats?.isFollowing == true) {
                                        "Dejar de seguir"
                                    } else {
                                        "Seguir"
                                    }
                                )
                            }

                            if (socialError.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = socialError,
                                    color = PublicProfileMuted,
                                    fontSize = 12.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            HorizontalDivider(
                                color = PublicProfileBorder.copy(alpha = 0.45f)
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            Text(
                                text = "Publicaciones",
                                color = PublicProfileWhite,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = "Todavía no hay publicaciones para mostrar.",
                                color = PublicProfileMuted,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
