package com.lira.ai

import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL

private val ProfileBackground = Color(0xFF08090B)
private val ProfileSurface = Color(0xFF191B20)
private val ProfileWhite = Color(0xFFF0F1F3)
private val ProfileMuted = Color(0xFFAEB3BC)
private val ProfileBorder = Color(0xFF55585F)

private val profileImageHandler = Handler(Looper.getMainLooper())

private enum class ProfileTab(val label: String) {
    PUBLICATIONS("Publicaciones"),
    REPOSTS("Reposteos"),
    LIKES("Me gusta")
}

@Composable
fun LiraPublicProfileScreen(
    liraId: String,
    onBack: () -> Unit,
    onMessage: (String) -> Unit = {}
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
    var isLoading by remember(liraId) { mutableStateOf(true) }
    var errorMessage by remember(liraId) { mutableStateOf("") }
    var retryKey by remember(liraId) { mutableIntStateOf(0) }

    var socialStats by remember(liraId) {
        mutableStateOf<LiraSocialStats?>(null)
    }
    var isSocialActionLoading by remember(liraId) {
        mutableStateOf(false)
    }
    var socialError by remember(liraId) { mutableStateOf("") }
    var isOwnProfile by remember(liraId) { mutableStateOf(false) }

    var selectedTab by remember(liraId) {
        mutableStateOf(ProfileTab.PUBLICATIONS)
    }
    var posts by remember(liraId) { mutableStateOf<List<LiraPost>>(emptyList()) }
    var isPostsLoading by remember(liraId) { mutableStateOf(true) }
    var postsError by remember(liraId) { mutableStateOf("") }
    var postsRetryKey by remember(liraId) { mutableIntStateOf(0) }
    var postsRequestId by remember { mutableIntStateOf(0) }

    var followRequests by remember(liraId) {
        mutableStateOf<List<LiraFollowRequest>>(emptyList())
    }
    var isFollowRequestsLoading by remember(liraId) { mutableStateOf(false) }
    var followRequestsError by remember(liraId) { mutableStateOf("") }
    var followRequestsRetryKey by remember(liraId) { mutableIntStateOf(0) }
    var activeFollowRequestId by remember(liraId) {
        mutableStateOf<String?>(null)
    }

    LaunchedEffect(liraId, retryKey) {
        isLoading = true
        errorMessage = ""
        profile = null
        photoBitmap = null
        coverBitmap = null
        socialStats = null
        socialError = ""
        posts = emptyList()
        isPostsLoading = true
        postsError = ""
        isOwnProfile = false
        followRequests = emptyList()

        LiraAccountsApi.getProfile { result ->
            result.onSuccess { ownProfile ->
                isOwnProfile = ownProfile.profile?.liraId
                    ?.equals(liraId.trim().removePrefix("@"), ignoreCase = true) == true
            }
        }

        LiraAccountsApi.getPublicProfile(liraId) { result ->
            result.fold(
                onSuccess = { loadedProfile ->
                    profile = loadedProfile
                    isLoading = false

                    LiraSocialApi.getProfileStats(loadedProfile.liraId) { statsResult ->
                        statsResult.fold(
                            onSuccess = {
                                socialStats = it
                                socialError = ""
                            },
                            onFailure = {
                                socialError = it.localizedMessage
                                    ?: "No se pudieron cargar las estadísticas."
                            }
                        )
                    }
                },
                onFailure = {
                    errorMessage = it.localizedMessage
                        ?: "No se pudo cargar este perfil."
                    isLoading = false
                }
            )
        }
    }

    LaunchedEffect(isOwnProfile, followRequestsRetryKey) {
        if (!isOwnProfile) {
            followRequests = emptyList()
            isFollowRequestsLoading = false
            followRequestsError = ""
            return@LaunchedEffect
        }

        isFollowRequestsLoading = true
        followRequestsError = ""

        LiraSocialApi.getFollowRequests { result ->
            result.fold(
                onSuccess = {
                    followRequests = it
                    isFollowRequestsLoading = false
                    followRequestsError = ""
                },
                onFailure = {
                    isFollowRequestsLoading = false
                    followRequestsError = it.localizedMessage
                        ?: "No se pudieron cargar las solicitudes."
                }
            )
        }
    }

    LaunchedEffect(profile?.photoUrl) {
        val url = profile?.photoUrl
        photoBitmap = null

        if (!url.isNullOrBlank()) {
            Thread {
                try {
                    val bitmap = URL(url).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    profileImageHandler.post {
                        photoBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    profileImageHandler.post { photoBitmap = null }
                }
            }.start()
        }
    }

    LaunchedEffect(profile?.coverUrl, profile?.coverType) {
        val url = profile?.coverUrl
        coverBitmap = null

        if (!url.isNullOrBlank() && profile?.coverType == "image") {
            Thread {
                try {
                    val bitmap = URL(url).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    profileImageHandler.post {
                        coverBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    profileImageHandler.post { coverBitmap = null }
                }
            }.start()
        }
    }

    LaunchedEffect(profile?.liraId, selectedTab, postsRetryKey, isOwnProfile) {
        val currentId = profile?.liraId ?: return@LaunchedEffect

        postsRequestId++
        val requestId = postsRequestId
        val requestedTab = selectedTab

        posts = emptyList()
        isPostsLoading = true
        postsError = ""

        if (requestedTab != ProfileTab.PUBLICATIONS && !isOwnProfile) {
            isPostsLoading = false
            postsError = "Esta sección es privada y solo puede verla el propietario."
            return@LaunchedEffect
        }

        val callback: (Result<LiraPostsResult>) -> Unit = { result ->
            if (requestId == postsRequestId) {
                result.fold(
                    onSuccess = {
                        posts = it.posts
                        isPostsLoading = false
                        postsError = ""
                    },
                    onFailure = {
                        isPostsLoading = false
                        postsError = it.localizedMessage
                            ?: "No se pudo cargar esta sección."
                    }
                )
            }
        }

        when (requestedTab) {
            ProfileTab.PUBLICATIONS ->
                LiraPostsApi.getProfilePosts(currentId, callback)
            ProfileTab.REPOSTS ->
                LiraPostsApi.getRepostedPosts(currentId, callback)
            ProfileTab.LIKES ->
                LiraPostsApi.getLikedPosts(currentId, callback)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ProfileBackground)
    ) {
        when {
            isLoading -> {
                Box(Modifier.fillMaxSize()) {
                    ProfileCover(
                        coverType = null,
                        coverUrl = null,
                        coverBitmap = null,
                        photoBitmap = null,
                        displayName = "",
                        showAvatar = false,
                        onBack = onBack
                    )
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = ProfileWhite
                    )
                }
            }

            errorMessage.isNotBlank() -> {
                Box(Modifier.fillMaxSize()) {
                    ProfileCover(
                        coverType = null,
                        coverUrl = null,
                        coverBitmap = null,
                        photoBitmap = null,
                        displayName = "",
                        showAvatar = false,
                        onBack = onBack
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(errorMessage, color = ProfileMuted, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { retryKey++ }) {
                            Text("Reintentar")
                        }
                    }
                }
            }

            profile != null -> {
                val current = profile!!
                val uriHandler = LocalUriHandler.current
                val externalLink = current.externalLink.trim().let {
                    if (it.startsWith("https://", true) ||
                        it.startsWith("http://", true)
                    ) it else "https://$it"
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    ProfileCover(
                        coverType = current.coverType,
                        coverUrl = current.coverUrl,
                        coverBitmap = coverBitmap,
                        photoBitmap = photoBitmap,
                        displayName = current.displayName,
                        showAvatar = true,
                        onBack = onBack
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        Spacer(Modifier.height(58.dp))

                        Text(
                            text = current.displayName.ifBlank { "Usuario LIRA" },
                            modifier = Modifier.fillMaxWidth(),
                            color = ProfileWhite,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(5.dp))

                        Text(
                            text = "@${current.liraId.removePrefix("@")}",
                            modifier = Modifier.fillMaxWidth(),
                            color = ProfileMuted,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )

                        if (current.pronouns.isNotBlank()) {
                            Spacer(Modifier.height(9.dp))
                            Text(
                                current.pronouns,
                                modifier = Modifier.fillMaxWidth(),
                                color = ProfileMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (current.bio.isNotBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                current.bio,
                                modifier = Modifier.fillMaxWidth(),
                                color = ProfileWhite,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (current.externalLink.isNotBlank()) {
                            Spacer(Modifier.height(9.dp))
                            Text(
                                current.externalLink,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        runCatching { uriHandler.openUri(externalLink) }
                                    },
                                color = Color(0xFFB8C7E0),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(Modifier.height(24.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            ProfileStat(socialStats?.posts?.toString() ?: "—", "Publicaciones")
                            ProfileStat(socialStats?.followers?.toString() ?: "—", "Seguidores")
                            ProfileStat(socialStats?.following?.toString() ?: "—", "Seguidos")
                        }

                        if (socialStats == null && socialError.isBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Cargando estadísticas...",
                                modifier = Modifier.fillMaxWidth(),
                                color = ProfileMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (isOwnProfile) {
                            Spacer(Modifier.height(22.dp))
                            FollowRequestsPanel(
                                requests = followRequests,
                                isLoading = isFollowRequestsLoading,
                                error = followRequestsError,
                                activeRequestId = activeFollowRequestId,
                                onRetry = { followRequestsRetryKey++ },
                                onAccept = { request ->
                                    if (activeFollowRequestId == null) {
                                        activeFollowRequestId = request.uid
                                        LiraSocialApi.acceptFollowRequest(request.liraId) { result ->
                                            activeFollowRequestId = null
                                            result.fold(
                                                onSuccess = {
                                                    followRequests = followRequests.filterNot {
                                                        it.uid == request.uid
                                                    }
                                                    LiraSocialApi.getProfileStats(current.liraId) {
                                                        it.onSuccess { stats -> socialStats = stats }
                                                    }
                                                },
                                                onFailure = {
                                                    followRequestsError = it.localizedMessage
                                                        ?: "No se pudo aceptar la solicitud."
                                                }
                                            )
                                        }
                                    }
                                },
                                onReject = { request ->
                                    if (activeFollowRequestId == null) {
                                        activeFollowRequestId = request.uid
                                        LiraSocialApi.rejectFollowRequest(request.liraId) { result ->
                                            activeFollowRequestId = null
                                            result.fold(
                                                onSuccess = {
                                                    followRequests = followRequests.filterNot {
                                                        it.uid == request.uid
                                                    }
                                                },
                                                onFailure = {
                                                    followRequestsError = it.localizedMessage
                                                        ?: "No se pudo rechazar la solicitud."
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                        } else {
                            Spacer(Modifier.height(22.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp),
                                    enabled = socialStats != null && !isSocialActionLoading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (
                                            socialStats?.isFollowing == true ||
                                            socialStats?.requestPending == true
                                        ) ProfileSurface else ProfileWhite,
                                        contentColor = if (
                                            socialStats?.isFollowing == true ||
                                            socialStats?.requestPending == true
                                        ) ProfileWhite else ProfileBackground
                                    ),
                                    shape = RoundedCornerShape(13.dp),
                                    onClick = {
                                        val stats = socialStats ?: return@Button
                                        isSocialActionLoading = true
                                        socialError = ""

                                        val callback: (Result<LiraSocialStats>) -> Unit = {
                                            isSocialActionLoading = false
                                            it.fold(
                                                onSuccess = { updated -> socialStats = updated },
                                                onFailure = { error ->
                                                    socialError = error.localizedMessage
                                                        ?: "No se pudo actualizar el seguimiento."
                                                }
                                            )
                                        }

                                        if (stats.isFollowing || stats.requestPending) {
                                            LiraSocialApi.unfollow(current.liraId, callback)
                                        } else {
                                            LiraSocialApi.follow(current.liraId, callback)
                                        }
                                    }
                                ) {
                                    Text(
                                        when {
                                            isSocialActionLoading -> "Actualizando..."
                                            socialStats?.requestPending == true -> "Solicitado"
                                            socialStats?.isFollowing == true -> "Siguiendo"
                                            else -> "Seguir"
                                        },
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                OutlinedButton(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp),
                                    onClick = { onMessage(current.liraId) },
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        ProfileBorder
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = ProfileWhite
                                    ),
                                    shape = RoundedCornerShape(13.dp)
                                ) {
                                    Text("Mensaje", fontWeight = FontWeight.SemiBold)
                                }
                            }

                            if (socialError.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text(socialError, color = ProfileMuted, fontSize = 12.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(24.dp))

                    ProfileTabs(
                        selected = selectedTab,
                        onSelect = { selectedTab = it }
                    )

                    when {
                        isPostsLoading -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 35.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = ProfileWhite,
                                    strokeWidth = 2.dp
                                )
                            }
                        }

                        postsError.isNotBlank() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    postsError,
                                    color = ProfileMuted,
                                    textAlign = TextAlign.Center
                                )
                                TextButton(onClick = { postsRetryKey++ }) {
                                    Text("Reintentar", color = ProfileWhite)
                                }
                            }
                        }

                        posts.isEmpty() -> {
                            Text(
                                when (selectedTab) {
                                    ProfileTab.PUBLICATIONS -> "Todavía no hay publicaciones."
                                    ProfileTab.REPOSTS -> "Todavía no hay reposteos."
                                    ProfileTab.LIKES -> "Todavía no hay Me gusta."
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(30.dp),
                                color = ProfileMuted,
                                textAlign = TextAlign.Center
                            )
                        }

                        else -> ProfilePostsGrid(posts)
                    }

                    Spacer(Modifier.height(30.dp))
                }
            }
        }
    }
}

@Composable
private fun ProfileCover(
    coverType: String?,
    coverUrl: String?,
    coverBitmap: ImageBitmap?,
    photoBitmap: ImageBitmap?,
    displayName: String,
    showAvatar: Boolean,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF26282E), Color(0xFF191A1F))
                )
            )
    ) {
        when {
            coverType == "video" && !coverUrl.isNullOrBlank() -> {
                LiraProfileCoverVideo(
                    url = coverUrl,
                    playWithAudio = true,
                    modifier = Modifier.fillMaxSize()
                )
            }

            coverType == "image" && coverBitmap != null -> {
                Image(
                    bitmap = coverBitmap,
                    contentDescription = "Portada del perfil",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }

            else -> {
                Text(
                    "Portada del perfil",
                    modifier = Modifier.align(Alignment.Center),
                    color = Color(0xFF71717A),
                    fontSize = 13.sp
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Start
        ) {
            GlassProfileButton(
                modifier = Modifier.size(42.dp),
                onClick = onBack
            ) {
                Text("‹", color = Color.White, fontSize = 32.sp)
            }
        }

        if (showAvatar) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 55.dp)
                    .size(112.dp)
                    .clip(CircleShape)
                    .background(Color.Black)
                    .border(
                        1.5.dp,
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.38f),
                                Color.White.copy(alpha = 0.08f)
                            )
                        ),
                        CircleShape
                    )
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(ProfileSurface),
                contentAlignment = Alignment.Center
            ) {
                if (photoBitmap != null) {
                    Image(
                        bitmap = photoBitmap,
                        contentDescription = "Foto de perfil",
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Text(
                        displayName.firstOrNull()?.uppercase() ?: "L",
                        color = ProfileWhite,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassProfileButton(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0xAA303238))
            .border(1.dp, Color.White.copy(alpha = 0.13f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun ProfileStat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            color = ProfileWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(label, color = ProfileMuted, fontSize = 12.sp)
    }
}

@Composable
private fun ProfileTabs(
    selected: ProfileTab,
    onSelect: (ProfileTab) -> Unit
) {
    HorizontalDivider(color = ProfileBorder.copy(alpha = 0.4f))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileTab.values().forEach { tab ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(tab) }
                    .padding(top = 13.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    tab.label,
                    color = if (selected == tab) ProfileWhite else ProfileMuted,
                    fontSize = 13.sp,
                    fontWeight = if (selected == tab) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                    maxLines = 1
                )
                Spacer(Modifier.height(11.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(
                            if (selected == tab) ProfileWhite else Color.Transparent
                        )
                )
            }
        }
    }

    HorizontalDivider(color = ProfileBorder.copy(alpha = 0.3f))
}

@Composable
private fun FollowRequestsPanel(
    requests: List<LiraFollowRequest>,
    isLoading: Boolean,
    error: String,
    activeRequestId: String?,
    onRetry: () -> Unit,
    onAccept: (LiraFollowRequest) -> Unit,
    onReject: (LiraFollowRequest) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(ProfileSurface)
            .border(
                1.dp,
                ProfileBorder.copy(alpha = 0.4f),
                RoundedCornerShape(17.dp)
            )
            .padding(15.dp)
    ) {
        Text(
            "Solicitudes de seguimiento",
            color = ProfileWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "${requests.size} solicitudes pendientes",
            color = ProfileMuted,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(12.dp))

        when {
            isLoading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = ProfileWhite,
                    strokeWidth = 2.dp
                )
            }

            error.isNotBlank() -> {
                Text(error, color = ProfileMuted, fontSize = 12.sp)
                TextButton(onClick = onRetry) {
                    Text("Reintentar", color = ProfileWhite)
                }
            }

            requests.isEmpty() -> {
                Text(
                    "No tienes solicitudes pendientes.",
                    color = ProfileMuted,
                    fontSize = 13.sp
                )
            }

            else -> {
                requests.forEach { request ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                request.displayName.ifBlank { "Usuario LIRA" },
                                color = ProfileWhite,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "@${request.liraId.removePrefix("@")}",
                                color = ProfileMuted,
                                fontSize = 12.sp
                            )
                        }

                        if (activeRequestId == request.uid) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = ProfileWhite,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Column {
                                TextButton(
                                    enabled = activeRequestId == null,
                                    onClick = { onAccept(request) }
                                ) {
                                    Text("Aceptar", color = ProfileWhite)
                                }
                                TextButton(
                                    enabled = activeRequestId == null,
                                    onClick = { onReject(request) }
                                ) {
                                    Text("Rechazar", color = ProfileMuted)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = ProfileBorder.copy(alpha = 0.25f))
                }
            }
        }
    }
}

@Composable
private fun ProfilePostsGrid(posts: List<LiraPost>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        posts.chunked(3).forEach { rowPosts ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                rowPosts.forEach { post ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .background(ProfileSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (post.mediaType.equals("video", ignoreCase = true)) {
                            LiraProfileCoverVideo(
                                url = post.mediaUrl,
                                playWithAudio = false,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            ProfilePostImage(
                                url = post.mediaUrl,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                repeat(3 - rowPosts.size) {
                    Spacer(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfilePostImage(
    url: String,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url) {
        bitmap = null
        failed = false

        Thread {
            try {
                val connection = URL(url).openConnection().apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    useCaches = true
                }
                val loaded = connection.getInputStream().use {
                    BitmapFactory.decodeStream(it)
                }
                profileImageHandler.post {
                    bitmap = loaded?.asImageBitmap()
                    failed = loaded == null
                }
            } catch (_: Exception) {
                profileImageHandler.post {
                    bitmap = null
                    failed = true
                }
            }
        }.start()
    }

    Box(
        modifier = modifier.background(ProfileSurface),
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> {
                Image(
                    bitmap = bitmap!!,
                    contentDescription = "Imagen de publicación",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }

            failed -> {
                Text(
                    "No se pudo cargar",
                    color = ProfileMuted,
                    fontSize = 10.sp
                )
            }

            else -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = ProfileMuted,
                    strokeWidth = 2.dp
                )
            }
        }
    }
}              
