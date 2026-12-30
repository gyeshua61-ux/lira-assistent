package com.lira.ai

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL

private val ProfileBackground = Color(0xFF000000)
private val ProfileSurface = Color(0xFF191B20)
private val ProfileWhite = Color(0xFFF0F1F3)
private val ProfileMuted = Color(0xFFA1A1AA)
private val ProfileBorder = Color(0xFF55585F)
private val ProfileAccent = Color(0xFF94A3B8)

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
    onMessage: (String) -> Unit = {},
    onSettingsClick: () -> Unit = onBack,
    onEditProfileClick: () -> Unit = onBack,
    onSelectBottomTab: (Int) -> Unit = { index ->
        if (index != 3) onBack()
    },
    onCreateClick: () -> Unit = onBack
) {
    val context = LocalContext.current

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
    var isOwnProfile by remember(liraId) {
        mutableStateOf(false)
    }

    var selectedTab by remember(liraId) {
        mutableStateOf(ProfileTab.PUBLICATIONS)
    }
    var posts by remember(liraId) {
        mutableStateOf<List<LiraPost>>(emptyList())
    }
    var isPostsLoading by remember(liraId) {
        mutableStateOf(true)
    }
    var postsError by remember(liraId) {
        mutableStateOf("")
    }
    var postsRetryKey by remember(liraId) {
        mutableIntStateOf(0)
    }
    var postsRequestId by remember {
        mutableIntStateOf(0)
    }

    var followRequests by remember(liraId) {
        mutableStateOf<List<LiraFollowRequest>>(emptyList())
    }
    var isFollowRequestsLoading by remember(liraId) {
        mutableStateOf(false)
    }
    var followRequestsError by remember(liraId) {
        mutableStateOf("")
    }
    var followRequestsRetryKey by remember(liraId) {
        mutableIntStateOf(0)
    }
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
                    ?.equals(
                        liraId.trim().removePrefix("@"),
                        ignoreCase = true
                    ) == true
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
        val imageUrl = profile?.photoUrl
        photoBitmap = null

        if (!imageUrl.isNullOrBlank()) {
            Thread {
                try {
                    val connection = URL(imageUrl).openConnection().apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                        useCaches = true
                    }

                    val bitmap = connection.getInputStream().use {
                        BitmapFactory.decodeStream(it)
                    }

                    profileImageHandler.post {
                        photoBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    profileImageHandler.post {
                        photoBitmap = null
                    }
                }
            }.start()
        }
    }

    LaunchedEffect(profile?.coverUrl, profile?.coverType) {
        val imageUrl = profile?.coverUrl
        coverBitmap = null

        if (!imageUrl.isNullOrBlank() && profile?.coverType == "image") {
            Thread {
                try {
                    val connection = URL(imageUrl).openConnection().apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                        useCaches = true
                    }

                    val bitmap = connection.getInputStream().use {
                        BitmapFactory.decodeStream(it)
                    }

                    profileImageHandler.post {
                        coverBitmap = bitmap?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    profileImageHandler.post {
                        coverBitmap = null
                    }
                }
            }.start()
        }
    }

    LaunchedEffect(
        profile?.liraId,
        selectedTab,
        postsRetryKey,
        isOwnProfile
    ) {
        val currentId = profile?.liraId ?: return@LaunchedEffect

        postsRequestId++
        val requestId = postsRequestId
        val requestedTab = selectedTab

        posts = emptyList()
        isPostsLoading = true
        postsError = ""

        if (
            requestedTab != ProfileTab.PUBLICATIONS &&
            !isOwnProfile
        ) {
            isPostsLoading = false
            postsError =
                "Esta sección es privada y solo puede verla el propietario."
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
        val shareProfile: () -> Unit = {
        val currentId = profile?.liraId.orEmpty()
            .removePrefix("@")

        val shareText =
            "Mira el perfil @$currentId en LIRA."

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }

        runCatching {
            context.startActivity(
                Intent.createChooser(
                    shareIntent,
                    "Compartir perfil"
                )
            )
        }
    }

    val uriHandler = LocalUriHandler.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ProfileBackground)
    ) {
        when {
            isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize()
                ) {
                    ProfileCover(
                        coverType = null,
                        coverUrl = null,
                        coverBitmap = null,
                        photoBitmap = null,
                        displayName = "",
                        showAvatar = false,
                        onBack = onBack,
                        onSettings = onSettingsClick
                    )

                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = ProfileWhite
                    )
                }
            }

            errorMessage.isNotBlank() -> {
                Box(
                    modifier = Modifier.fillMaxSize()
                ) {
                    ProfileCover(
                        coverType = null,
                        coverUrl = null,
                        coverBitmap = null,
                        photoBitmap = null,
                        displayName = "",
                        showAvatar = false,
                        onBack = onBack,
                        onSettings = onSettingsClick
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = errorMessage,
                            color = ProfileMuted,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(18.dp))

                        Button(
                            onClick = { retryKey++ },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ProfileWhite,
                                contentColor = ProfileBackground
                            )
                        ) {
                            Text("Reintentar")
                        }
                    }
                }
            }

            profile != null -> {
                val current = profile!!

                val externalLink = current.externalLink.trim().let {
                    if (
                        it.startsWith("https://", true) ||
                        it.startsWith("http://", true)
                    ) {
                        it
                    } else {
                        "https://$it"
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 112.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ProfileCover(
                        coverType = current.coverType,
                        coverUrl = current.coverUrl,
                        coverBitmap = coverBitmap,
                        photoBitmap = photoBitmap,
                        displayName = current.displayName,
                        showAvatar = true,
                        onBack = onBack,
                        onSettings = onSettingsClick
                    )

                    Spacer(Modifier.height(50.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = current.displayName.ifBlank {
                                "Usuario LIRA"
                            },
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Spacer(Modifier.height(4.dp))

                        Text(
                            text = "@${current.liraId.removePrefix("@")}",
                            color = ProfileMuted,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )

                        if (current.pronouns.isNotBlank()) {
                            Spacer(Modifier.height(7.dp))

                            Text(
                                text = current.pronouns,
                                color = ProfileMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (current.bio.isNotBlank()) {
                            Spacer(Modifier.height(12.dp))

                            Text(
                                text = current.bio,
                                modifier = Modifier.fillMaxWidth(),
                                color = ProfileWhite,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (current.externalLink.isNotBlank()) {
                            Spacer(Modifier.height(9.dp))

                            Text(
                                text = current.externalLink,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        runCatching {
                                            uriHandler.openUri(externalLink)
                                        }
                                    },
                                color = Color(0xFFB8C7E0),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(Modifier.height(20.dp))

                        if (isOwnProfile) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ProfileActionButton(
                                    text = "Editar perfil",
                                    primary = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp),
                                    onClick = onEditProfileClick
                                )

                                ProfileActionButton(
                                    text = "Compartir perfil",
                                    primary = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp),
                                    onClick = shareProfile
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ProfileActionButton(
                                    text = when {
                                        isSocialActionLoading -> "Actualizando..."
                                        socialStats?.requestPending == true -> "Solicitado"
                                        socialStats?.isFollowing == true -> "Siguiendo"
                                        else -> "Seguir"
                                    },
                                    primary = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp),
                                    enabled = socialStats != null &&
                                        !isSocialActionLoading,
                                    onClick = {
                                        val stats = socialStats
                                            ?: return@ProfileActionButton

                                        isSocialActionLoading = true
                                        socialError = ""

                                        val callback:
                                            (Result<LiraSocialStats>) -> Unit = {
                                            isSocialActionLoading = false

                                            it.fold(
                                                onSuccess = { updated ->
                                                    socialStats = updated
                                                },
                                                onFailure = { error ->
                                                    socialError =
                                                        error.localizedMessage
                                                            ?: "No se pudo actualizar el seguimiento."
                                                }
                                            )
                                        }

                                        if (
                                            stats.isFollowing ||
                                            stats.requestPending
                                        ) {
                                            LiraSocialApi.unfollow(
                                                current.liraId,
                                                callback
                                            )
                                        } else {
                                            LiraSocialApi.follow(
                                                current.liraId,
                                                callback
                                            )
                                        }
                                    }
                                )

                                ProfileActionButton(
                                    text = "Mensaje",
                                    primary = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp),
                                    onClick = {
                                        onMessage(current.liraId)
                                    }
                                )

                                GlassBubbleSurface(
                                    modifier = Modifier.size(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = shareProfile
                                ) {
                                    ProfileVectorIcon(
                                        type = "share",
                                        tint = Color.White,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            if (socialError.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))

                                Text(
                                    text = socialError,
                                    color = ProfileMuted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        Spacer(Modifier.height(22.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CleanStatItem(
                                count = socialStats?.posts?.toString() ?: "—",
                                label = "Publicaciones"
                            )

                            CleanStatItem(
                                count = socialStats?.followers?.toString() ?: "—",
                                label = "Seguidores"
                            )

                            CleanStatItem(
                                count = socialStats?.following?.toString() ?: "—",
                                label = "Seguidos"
                            )
                        }

                        if (
                            socialStats == null &&
                            socialError.isBlank()
                        ) {
                            Spacer(Modifier.height(6.dp))

                            Text(
                                text = "Cargando estadísticas...",
                                color = ProfileMuted,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (isOwnProfile) {
                            Spacer(Modifier.height(18.dp))

                            FollowRequestsPanel(
                                requests = followRequests,
                                isLoading = isFollowRequestsLoading,
                                error = followRequestsError,
                                activeRequestId = activeFollowRequestId,
                                onRetry = {
                                    followRequestsRetryKey++
                                },
                                onAccept = { request ->
                                    if (activeFollowRequestId == null) {
                                        activeFollowRequestId = request.uid

                                        LiraSocialApi.acceptFollowRequest(
                                            request.liraId
                                        ) { result ->
                                            activeFollowRequestId = null

                                            result.fold(
                                                onSuccess = {
                                                    followRequests =
                                                        followRequests.filterNot {
                                                            it.uid == request.uid
                                                        }

                                                    LiraSocialApi.getProfileStats(
                                                        current.liraId
                                                    ) { statsResult ->
                                                        statsResult.onSuccess {
                                                            socialStats = it
                                                        }
                                                    }
                                                },
                                                onFailure = {
                                                    followRequestsError =
                                                        it.localizedMessage
                                                            ?: "No se pudo aceptar la solicitud."
                                                }
                                            )
                                        }
                                    }
                                },
                                onReject = { request ->
                                    if (activeFollowRequestId == null) {
                                        activeFollowRequestId = request.uid

                                        LiraSocialApi.rejectFollowRequest(
                                            request.liraId
                                        ) { result ->
                                            activeFollowRequestId = null

                                            result.fold(
                                                onSuccess = {
                                                    followRequests =
                                                        followRequests.filterNot {
                                                            it.uid == request.uid
                                                        }
                                                },
                                                onFailure = {
                                                    followRequestsError =
                                                        it.localizedMessage
                                                            ?: "No se pudo rechazar la solicitud."
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    ProfileTabs(
                        selected = selectedTab,
                        onSelect = {
                            selectedTab = it
                        }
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
                                    text = postsError,
                                    color = ProfileMuted,
                                    textAlign = TextAlign.Center
                                )

                                TextButton(
                                    onClick = { postsRetryKey++ }
                                ) {
                                    Text(
                                        text = "Reintentar",
                                        color = ProfileWhite
                                    )
                                }
                            }
                        }

                        posts.isEmpty() -> {
                            Text(
                                text = when (selectedTab) {
                                    ProfileTab.PUBLICATIONS ->
                                        "Todavía no hay publicaciones para mostrar."

                                    ProfileTab.REPOSTS ->
                                        "Todavía no hay publicaciones reposteadas."

                                    ProfileTab.LIKES ->
                                        "Todavía no hay publicaciones marcadas con Me gusta."
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 34.dp),
                                color = ProfileMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        else -> {
                            ProfilePostsGrid(posts = posts)
                        }
                    }

                    Spacer(Modifier.height(30.dp))
                }
            }
        }

        LiquidGlassBottomNav(
            selectedIndex = 3,
            onSelect = onSelectBottomTab,
            onCreateClick = onCreateClick,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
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
    onBack: () -> Unit,
    onSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF26282E),
                        Color(0xFF191A1F)
                    )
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
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    GalleryPlaceholderIcon(
                        tint = Color(0xFF71717A),
                        sizeDp = 28
                    )

                    Spacer(Modifier.height(6.dp))

                    Text(
                        text = "Portada del perfil",
                        color = Color(0xFF71717A),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(
                    horizontal = 16.dp,
                    vertical = 14.dp
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassBubbleSurface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                onClick = onBack
            ) {
                ProfileVectorIcon(
                    type = "back",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }

            GlassBubbleSurface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                onClick = onSettings
            ) {
                ProfileVectorIcon(
                    type = "settings",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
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
                    .padding(4.dp)
                    .border(
                        width = 1.5.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.38f),
                                Color.White.copy(alpha = 0.08f)
                            )
                        ),
                        shape = CircleShape
                    )
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF1E2530),
                                Color(0xFF0F131A)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (photoBitmap != null) {
                    Image(
                        bitmap = photoBitmap,
                        contentDescription = "Foto de perfil",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Text(
                        text = displayName.firstOrNull()
                            ?.uppercase() ?: "L",
                        color = ProfileAccent,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassBubbleSurface(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xCC454A54),
                        Color(0xAA202329)
                    )
                ),
                shape
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.16f),
                shape = shape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun ProfileActionButton(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                color = if (primary) {
                    Color.White
                } else {
                    Color(0xFF252830)
                },
                shape = shape
            )
            .border(
                width = if (primary) 0.dp else 1.dp,
                color = Color.White.copy(alpha = 0.16f),
                shape = shape
            )
            .clickable(
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (primary) {
                Color.Black
            } else {
                Color.White
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun CleanStatItem(
    count: String,
    label: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = count,
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(2.dp))

        Text(
            text = label,
            color = ProfileMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ProfileTabs(
    selected: ProfileTab,
    onSelect: (ProfileTab) -> Unit
) {
    HorizontalDivider(
        color = Color.White.copy(alpha = 0.08f),
        thickness = 1.dp
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileTab.values().forEach { tab ->
            val isSelected = selected == tab

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable {
                        onSelect(tab)
                    }
                    .padding(top = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (tab) {
                    ProfileTab.PUBLICATIONS -> {
                        ProfileVectorIcon(
                            type = "grid",
                            tint = if (isSelected) {
                                Color.White
                            } else {
                                Color(0xFF71717A)
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    ProfileTab.REPOSTS -> {
                        ProfileVectorIcon(
                            type = "repost",
                            tint = if (isSelected) {
                                Color.White
                            } else {
                                Color(0xFF71717A)
                            },
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    ProfileTab.LIKES -> {
                        ProfileVectorIcon(
                            type = "heart",
                            tint = if (isSelected) {
                                Color.White
                            } else {
                                Color(0xFF71717A)
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Text(
                    text = tab.label,
                    color = if (isSelected) {
                        Color.White
                    } else {
                        Color(0xFF71717A)
                    },
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                    maxLines = 1
                )

                Spacer(Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(2.dp)
                        .background(
                            color = if (isSelected) {
                                Color.White
                            } else {
                                Color.Transparent
                            },
                            shape = RoundedCornerShape(2.dp)
                        )
                )
            }
        }
    }

    HorizontalDivider(
        color = Color.White.copy(alpha = 0.06f),
        thickness = 1.dp
    )
}

@Composable
private fun ProfileVectorIcon(
    type: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.8.dp.toPx()

        val lineStyle = Stroke(
            width = strokeWidth,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round
        )

        val w = size.width
        val h = size.height

        when (type) {
            "grid" -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.10f),
                    size = Size(w * 0.80f, h * 0.80f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                    style = lineStyle
                )

                drawLine(
                    tint,
                    Offset(w * 0.37f, h * 0.10f),
                    Offset(w * 0.37f, h * 0.90f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.63f, h * 0.10f),
                    Offset(w * 0.63f, h * 0.90f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.10f, h * 0.37f),
                    Offset(w * 0.90f, h * 0.37f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.10f, h * 0.63f),
                    Offset(w * 0.90f, h * 0.63f),
                    strokeWidth
                )
            }

            "repost" -> {
                val path = Path().apply {
                    moveTo(w * 0.22f, h * 0.42f)
                    lineTo(w * 0.22f, h * 0.32f)
                    quadraticTo(
                        w * 0.22f,
                        h * 0.20f,
                        w * 0.36f,
                        h * 0.20f
                    )
                    lineTo(w * 0.78f, h * 0.20f)

                    moveTo(w * 0.66f, h * 0.08f)
                    lineTo(w * 0.80f, h * 0.20f)
                    lineTo(w * 0.66f, h * 0.32f)

                    moveTo(w * 0.78f, h * 0.58f)
                    lineTo(w * 0.78f, h * 0.68f)
                    quadraticTo(
                        w * 0.78f,
                        h * 0.80f,
                        w * 0.64f,
                        h * 0.80f
                    )
                    lineTo(w * 0.22f, h * 0.80f)

                    moveTo(w * 0.34f, h * 0.68f)
                    lineTo(w * 0.20f, h * 0.80f)
                    lineTo(w * 0.34f, h * 0.92f)
                }

                drawPath(
                    path = path,
                    color = tint,
                    style = lineStyle
                )
            }

            "heart" -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.88f)
                    cubicTo(
                        w * 0.40f, h * 0.78f,
                        w * 0.10f, h * 0.55f,
                        w * 0.10f, h * 0.34f
                    )
                    cubicTo(
                        w * 0.10f, h * 0.08f,
                        w * 0.42f, h * 0.05f,
                        w * 0.50f, h * 0.30f
                    )
                    cubicTo(
                        w * 0.58f, h * 0.05f,
                        w * 0.90f, h * 0.08f,
                        w * 0.90f, h * 0.34f
                    )
                    cubicTo(
                        w * 0.90f, h * 0.55f,
                        w * 0.60f, h * 0.78f,
                        w * 0.50f, h * 0.88f
                    )
                }

                drawPath(
                    path = path,
                    color = tint,
                    style = lineStyle
                )
            }

            "back" -> {
                drawLine(
                    tint,
                    Offset(w * 0.78f, h * 0.50f),
                    Offset(w * 0.20f, h * 0.50f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.20f, h * 0.50f),
                    Offset(w * 0.48f, h * 0.22f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.20f, h * 0.50f),
                    Offset(w * 0.48f, h * 0.78f),
                    strokeWidth
                )
            }

            "settings" -> {
                drawCircle(
                    color = tint,
                    radius = w * 0.32f,
                    style = lineStyle
                )

                drawCircle(
                    color = tint,
                    radius = w * 0.10f
                )

                val points = listOf(
                    Offset(w * 0.50f, h * 0.02f) to Offset(w * 0.50f, h * 0.18f),
                    Offset(w * 0.50f, h * 0.82f) to Offset(w * 0.50f, h * 0.98f),
                    Offset(w * 0.02f, h * 0.50f) to Offset(w * 0.18f, h * 0.50f),
                    Offset(w * 0.82f, h * 0.50f) to Offset(w * 0.98f, h * 0.50f),
                    Offset(w * 0.16f, h * 0.16f) to Offset(w * 0.28f, h * 0.28f),
                    Offset(w * 0.72f, h * 0.72f) to Offset(w * 0.84f, h * 0.84f),
                    Offset(w * 0.72f, h * 0.28f) to Offset(w * 0.84f, h * 0.16f),
                    Offset(w * 0.16f, h * 0.84f) to Offset(w * 0.28f, h * 0.72f)
                )

                points.forEach { (start, end) ->
                    drawLine(
                        color = tint,
                        start = start,
                        end = end,
                        strokeWidth = strokeWidth
                    )
                }
            }

            "share" -> {
                drawLine(
                    tint,
                    Offset(w * 0.27f, h * 0.50f),
                    Offset(w * 0.72f, h * 0.25f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.27f, h * 0.50f),
                    Offset(w * 0.72f, h * 0.75f),
                    strokeWidth
                )

                drawCircle(
                    color = tint,
                    radius = w * 0.13f,
                    center = Offset(w * 0.22f, h * 0.50f),
                    style = lineStyle
                )

                drawCircle(
                    color = tint,
                    radius = w * 0.13f,
                    center = Offset(w * 0.78f, h * 0.22f),
                    style = lineStyle
                )

                drawCircle(
                    color = tint,
                    radius = w * 0.13f,
                    center = Offset(w * 0.78f, h * 0.78f),
                    style = lineStyle
                )
            }

            "home" -> {
                val path = Path().apply {
                    moveTo(w * 0.10f, h * 0.46f)
                    lineTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.90f, h * 0.46f)
                    lineTo(w * 0.82f, h * 0.46f)
                    lineTo(w * 0.82f, h * 0.88f)
                    lineTo(w * 0.56f, h * 0.88f)
                    lineTo(w * 0.56f, h * 0.62f)
                    lineTo(w * 0.40f, h * 0.62f)
                    lineTo(w * 0.40f, h * 0.88f)
                    lineTo(w * 0.18f, h * 0.88f)
                    lineTo(w * 0.18f, h * 0.46f)
                    close()
                }

                drawPath(
                    path = path,
                    color = tint,
                    style = lineStyle
                )
            }

            "search" -> {
                drawCircle(
                    color = tint,
                    radius = w * 0.29f,
                    center = Offset(w * 0.43f, h * 0.42f),
                    style = lineStyle
                )

                drawLine(
                    tint,
                    Offset(w * 0.63f, h * 0.64f),
                    Offset(w * 0.88f, h * 0.89f),
                    strokeWidth
                )
            }

            "message" -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.12f),
                    size = Size(w * 0.80f, h * 0.65f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = lineStyle
                )

                val tail = Path().apply {
                    moveTo(w * 0.28f, h * 0.77f)
                    lineTo(w * 0.22f, h * 0.92f)
                    lineTo(w * 0.48f, h * 0.77f)
                }

                drawPath(
                    path = tail,
                    color = tint,
                    style = lineStyle
                )

                drawLine(
                    tint,
                    Offset(w * 0.25f, h * 0.35f),
                    Offset(w * 0.75f, h * 0.35f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.25f, h * 0.53f),
                    Offset(w * 0.62f, h * 0.53f),
                    strokeWidth
                )
            }

            "plus" -> {
                drawLine(
                    tint,
                    Offset(w * 0.50f, h * 0.15f),
                    Offset(w * 0.50f, h * 0.85f),
                    strokeWidth
                )

                drawLine(
                    tint,
                    Offset(w * 0.15f, h * 0.50f),
                    Offset(w * 0.85f, h * 0.50f),
                    strokeWidth
                )
            }
        }
    }
}
@Composable
private fun GalleryPlaceholderIcon(
    tint: Color,
    sizeDp: Int
) {
    Canvas(
        modifier = Modifier.size(sizeDp.dp)
    ) {
        val stroke = Stroke(
            width = 1.7.dp.toPx(),
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round
        )

        drawRoundRect(
            color = tint,
            topLeft = Offset(
                size.width * 0.12f,
                size.height * 0.18f
            ),
            size = Size(
                size.width * 0.76f,
                size.height * 0.64f
            ),
            cornerRadius = CornerRadius(3.dp.toPx()),
            style = stroke
        )

        drawCircle(
            color = tint,
            radius = size.width * 0.07f,
            center = Offset(
                size.width * 0.34f,
                size.height * 0.38f
            ),
            style = stroke
        )

        val mountain = Path().apply {
            moveTo(
                size.width * 0.16f,
                size.height * 0.76f
            )
            lineTo(
                size.width * 0.44f,
                size.height * 0.52f
            )
            lineTo(
                size.width * 0.60f,
                size.height * 0.65f
            )
            lineTo(
                size.width * 0.72f,
                size.height * 0.55f
            )
            lineTo(
                size.width * 0.85f,
                size.height * 0.76f
            )
        }

        drawPath(
            path = mountain,
            color = tint,
            style = stroke
        )
    }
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
                width = 1.dp,
                color = ProfileBorder.copy(alpha = 0.4f),
                shape = RoundedCornerShape(17.dp)
            )
            .padding(15.dp)
    ) {
        Text(
            text = "Solicitudes de seguimiento",
            color = ProfileWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(5.dp))

        Text(
            text = when (requests.size) {
                0 -> "Gestiona quién puede seguir tu cuenta."
                1 -> "1 solicitud pendiente."
                else -> "${requests.size} solicitudes pendientes."
            },
            color = ProfileMuted,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(12.dp))

        when {
            isLoading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = ProfileWhite,
                        strokeWidth = 2.dp
                    )

                    Spacer(Modifier.width(10.dp))

                    Text(
                        text = "Cargando solicitudes...",
                        color = ProfileMuted,
                        fontSize = 12.sp
                    )
                }
            }

            error.isNotBlank() -> {
                Text(
                    text = error,
                    color = ProfileMuted,
                    fontSize = 12.sp
                )

                TextButton(
                    onClick = onRetry
                ) {
                    Text(
                        text = "Reintentar",
                        color = ProfileWhite
                    )
                }
            }

            requests.isEmpty() -> {
                Text(
                    text = "No tienes solicitudes pendientes.",
                    color = ProfileMuted,
                    fontSize = 13.sp
                )
            }

            else -> {
                requests.forEachIndexed { index, request ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = ProfileBorder.copy(alpha = 0.25f),
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF30343C)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = request.displayName
                                    .ifBlank { request.liraId }
                                    .firstOrNull()
                                    ?.uppercase() ?: "L",
                                color = ProfileWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(Modifier.width(10.dp))

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = request.displayName.ifBlank {
                                    "Usuario LIRA"
                                },
                                color = ProfileWhite,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )

                            Text(
                                text = "@${request.liraId.removePrefix("@")}",
                                color = ProfileMuted,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }

                        if (activeRequestId == request.uid) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = ProfileWhite,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Column(
                                horizontalAlignment = Alignment.End
                            ) {
                                TextButton(
                                    enabled = activeRequestId == null,
                                    onClick = {
                                        onAccept(request)
                                    },
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp,
                                        vertical = 2.dp
                                    )
                                ) {
                                    Text(
                                        text = "Aceptar",
                                        color = ProfileWhite,
                                        fontSize = 12.sp
                                    )
                                }

                                TextButton(
                                    enabled = activeRequestId == null,
                                    onClick = {
                                        onReject(request)
                                    },
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp,
                                        vertical = 2.dp
                                    )
                                ) {
                                    Text(
                                        text = "Rechazar",
                                        color = ProfileMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfilePostsGrid(
    posts: List<LiraPost>
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        posts.chunked(3).forEach { rowPosts ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                rowPosts.forEach { post ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .background(ProfileSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (
                            post.mediaType.equals(
                                "video",
                                ignoreCase = true
                            )
                        ) {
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
    var bitmap by remember(url) {
        mutableStateOf<ImageBitmap?>(null)
    }

    var failed by remember(url) {
        mutableStateOf(false)
    }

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
                GalleryPlaceholderIcon(
                    tint = ProfileMuted,
                    sizeDp = 24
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

@Composable
private fun LiquidGlassBottomNav(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onCreateClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = 16.dp,
                vertical = 12.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp)
                .clip(RoundedCornerShape(25.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xEE282C34),
                            Color(0xEE17191F),
                            Color(0xEE282C34)
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(25.dp)
                )
                .padding(horizontal = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProfileBottomNavItem(
                index = 0,
                selectedIndex = selectedIndex,
                icon = "home",
                label = "Inicio",
                modifier = Modifier.weight(1f),
                onClick = onSelect
            )

            ProfileBottomNavItem(
                index = 1,
                selectedIndex = selectedIndex,
                icon = "search",
                label = "Explorar",
                modifier = Modifier.weight(1f),
                onClick = onSelect
            )

            GlassBubbleSurface(
                modifier = Modifier.size(43.dp),
                shape = RoundedCornerShape(15.dp),
                onClick = onCreateClick
            ) {
                ProfileVectorIcon(
                    type = "plus",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }

            ProfileBottomNavItem(
                index = 2,
                selectedIndex = selectedIndex,
                icon = "message",
                label = "Mensajes",
                modifier = Modifier.weight(1f),
                onClick = onSelect
            )

            ProfileBottomNavItem(
                index = 3,
                selectedIndex = selectedIndex,
                icon = "heart",
                label = "Perfil",
                modifier = Modifier.weight(1f),
                onClick = onSelect
            )
        }
    }
}

@Composable
private fun ProfileBottomNavItem(
    index: Int,
    selectedIndex: Int,
    icon: String,
    label: String,
    modifier: Modifier = Modifier,
    onClick: (Int) -> Unit
) {
    val selected = index == selectedIndex

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .clickable {
                onClick(index)
            }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ProfileVectorIcon(
            type = icon,
            tint = if (selected) {
                Color.White
            } else {
                Color(0xFF858A94)
            },
            modifier = Modifier.size(19.dp)
        )

        Spacer(Modifier.height(3.dp))

        Text(
            text = label,
            color = if (selected) {
                Color.White
            } else {
                Color(0xFF858A94)
            },
            fontSize = 9.sp,
            fontWeight = if (selected) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            },
            maxLines = 1
        )
    }
}            
