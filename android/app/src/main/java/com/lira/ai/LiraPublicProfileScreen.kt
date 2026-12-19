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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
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

private enum class PublicProfilePostsTab(
    val label: String
) {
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
    var selectedPostsTab by remember(liraId) {
        mutableStateOf(PublicProfilePostsTab.PUBLICATIONS)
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
        followRequestsError = ""
        isFollowRequestsLoading = false

        LiraAccountsApi.getProfile { ownResult ->
            ownResult.onSuccess { ownProfile ->
                isOwnProfile = ownProfile.profile?.liraId
                    ?.equals(
                        liraId.trim().removePrefix("@"),
                        ignoreCase = true
                    ) == true
            }
        }

        LiraAccountsApi.getPublicProfile(liraId) { result ->
            result.fold(
                onSuccess = { publicProfile ->
                    profile = publicProfile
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
                onSuccess = { requests ->
                    followRequests = requests
                    isFollowRequestsLoading = false
                    followRequestsError = ""
                },
                onFailure = { error ->
                    isFollowRequestsLoading = false
                    followRequestsError = error.localizedMessage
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

    LaunchedEffect(
        profile?.liraId,
        selectedPostsTab,
        postsRetryKey,
        isOwnProfile
    ) {
        val currentLiraId = profile?.liraId
            ?: return@LaunchedEffect

        postsRequestId += 1
        val requestId = postsRequestId
        val requestedTab = selectedPostsTab

        posts = emptyList()
        isPostsLoading = true
        postsError = ""

        if (
            requestedTab != PublicProfilePostsTab.PUBLICATIONS &&
            !isOwnProfile
        ) {
            isPostsLoading = false
            postsError = "Esta sección es privada y solo puede verla el propietario de la cuenta."
            return@LaunchedEffect
        }

        val callback: (Result<LiraPostsResult>) -> Unit = { result ->
            if (requestId == postsRequestId) {
                result.fold(
                    onSuccess = { response ->
                        posts = response.posts
                        isPostsLoading = false
                        postsError = ""
                    },
                    onFailure = { error ->
                        isPostsLoading = false
                        postsError = error.localizedMessage
                            ?: "No se pudo cargar esta sección."
                    }
                )
            }
        }

        when (requestedTab) {
            PublicProfilePostsTab.PUBLICATIONS -> {
                LiraPostsApi.getProfilePosts(currentLiraId, callback)
            }

            PublicProfilePostsTab.REPOSTS -> {
                LiraPostsApi.getRepostedPosts(currentLiraId, callback)
            }

            PublicProfilePostsTab.LIKES -> {
                LiraPostsApi.getLikedPosts(currentLiraId, callback)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PublicProfileBackground)
    ) {
        when {
            isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize()
                ) {
                    PublicProfileHeader(
                        coverType = null,
                        coverUrl = null,
                        coverBitmap = null,
                        onBack = onBack
                    )
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = PublicProfileWhite
                    )
                                    }
            }

            errorMessage.isNotBlank() -> {
                Box(
                    modifier = Modifier.fillMaxSize()
                ) {
                    PublicProfileHeader(
                        coverType = null,
                        coverUrl = null,
                        coverBitmap = null,
                        onBack = onBack
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.Center)
                            .padding(horizontal = 28.dp),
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
                    PublicProfileHeader(
                        coverType = currentProfile.coverType,
                        coverUrl = currentProfile.coverUrl,
                        coverBitmap = coverBitmap,
                        onBack = onBack,
                        photoBitmap = photoBitmap,
                        displayName = currentProfile.displayName,
                        showAvatar = true
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp)
                    ) {
                        Spacer(modifier = Modifier.height(60.dp))

                        Text(
                            text = currentProfile.displayName
                                .ifBlank { "Usuario LIRA" },
                            modifier = Modifier.fillMaxWidth(),
                            color = PublicProfileWhite,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(5.dp))

                        Text(
                            text = "@${currentProfile.liraId.removePrefix("@")}",
                            modifier = Modifier.fillMaxWidth(),
                            color = PublicProfileMuted,
                            fontSize = 15.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )

                        if (currentProfile.pronouns.isNotBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = currentProfile.pronouns,
                                modifier = Modifier.fillMaxWidth(),
                                color = PublicProfileMuted,
                                fontSize = 13.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }

                        if (currentProfile.bio.isNotBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = currentProfile.bio,
                                modifier = Modifier.fillMaxWidth(),
                                color = PublicProfileWhite,
                                fontSize = 14.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }

                        if (currentProfile.externalLink.isNotBlank()) {
                            Spacer(modifier = Modifier.height(9.dp))
                            Text(
                                text = currentProfile.externalLink,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        runCatching {
                                            uriHandler.openUri(externalLinkUri)
                                        }
                                    },
                                color = Color(0xFFB8C7E0),
                                fontSize = 14.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = socialStats?.posts?.toString() ?: "—",
                                    color = PublicProfileWhite,
                                    fontSize = 23.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Publicaciones",
                                    color = PublicProfileMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = socialStats?.followers?.toString() ?: "—",
                                    color = PublicProfileWhite,
                                    fontSize = 23.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Seguidores",
                                    color = PublicProfileMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = socialStats?.following?.toString() ?: "—",
                                    color = PublicProfileWhite,
                                    fontSize = 23.sp,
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
                                modifier = Modifier.fillMaxWidth(),
                                color = PublicProfileMuted,
                                fontSize = 12.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }

                        if (isOwnProfile) {
                            Spacer(modifier = Modifier.height(24.dp))

                            PublicProfileFollowRequestsSection(
                                requests = followRequests,
                                isLoading = isFollowRequestsLoading,
                                error = followRequestsError,
                                activeRequestId = activeFollowRequestId,
                                onRetry = {
                                    followRequestsRetryKey++
                                },
                                onAccept = { request ->
                                    if (activeFollowRequestId != null) {
                                        return@PublicProfileFollowRequestsSection
                                    }

                                    activeFollowRequestId = request.uid
                                    followRequestsError = ""

                                    LiraSocialApi.acceptFollowRequest(
                                        request.liraId
                                    ) { result ->
                                        activeFollowRequestId = null

                                        result.fold(
                                            onSuccess = {
                                                followRequests = followRequests
                                                    .filterNot {
                                                        it.uid == request.uid
                                                    }

                                                LiraSocialApi.getProfileStats(
                                                    currentProfile.liraId
                                                ) { statsResult ->
                                                    statsResult.onSuccess {
                                                        socialStats = it
                                                    }
                                                }
                                            },
                                            onFailure = { error ->
                                                followRequestsError =
                                                    error.localizedMessage
                                                        ?: "No se pudo aceptar la solicitud."
                                            }
                                        )
                                    }
                                },
                                onReject = { request ->
                                    if (activeFollowRequestId != null) {
                                        return@PublicProfileFollowRequestsSection
                                    }

                                    activeFollowRequestId = request.uid
                                    followRequestsError = ""

                                    LiraSocialApi.rejectFollowRequest(
                                        request.liraId
                                    ) { result ->
                                        activeFollowRequestId = null

                                        result.fold(
                                            onSuccess = {
                                                followRequests = followRequests
                                                    .filterNot {
                                                        it.uid == request.uid
                                                    }
                                            },
                                            onFailure = { error ->
                                                followRequestsError =
                                                    error.localizedMessage
                                                        ?: "No se pudo rechazar la solicitud."
                                            }
                                        )
                                    }
                                }
                            )
                        }

                        if (!isOwnProfile) {
                            Spacer(modifier = Modifier.height(18.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val currentStats = socialStats
                                            ?: return@Button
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

                                        if (
                                            currentStats.isFollowing ||
                                            currentStats.requestPending
                                        ) {
                                            LiraSocialApi.unfollow(
                                                currentProfile.liraId,
                                                callback
                                            )
                                        } else {
                                            LiraSocialApi.follow(
                                                currentProfile.liraId,
                                                callback
                                            )
                                        }
                                    },
                                    enabled = socialStats != null &&
                                        !isSocialActionLoading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (
                                            socialStats?.isFollowing == true ||
                                            socialStats?.requestPending == true
                                        ) {
                                            PublicProfileSurface
                                        } else {
                                            PublicProfileWhite
                                        },
                                        contentColor = if (
                                            socialStats?.isFollowing == true ||
                                            socialStats?.requestPending == true
                                        ) {
                                            PublicProfileWhite
                                        } else {
                                            PublicProfileBackground
                                        },
                                        disabledContainerColor = PublicProfileSurface,
                                        disabledContentColor = PublicProfileMuted
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = if (isSocialActionLoading) {
                                            "Actualizando..."
                                        } else if (socialStats?.requestPending == true) {
                                            "Solicitado"
                                        } else if (socialStats?.isFollowing == true) {
                                            "Siguiendo"
                                        } else {
                                            "Seguir"
                                        },
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        onMessage(currentProfile.liraId)
                                    },
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        PublicProfileBorder
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = PublicProfileWhite
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = "Mensaje",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            if (socialError.isNotBlank()) {
                                Spacer(modifier = Modifier.height(7.dp))
                                Text(
                                    text = socialError,
                                    color = PublicProfileMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    PublicProfilePostsTabs(
                        selectedTab = selectedPostsTab,
                        onSelect = { selectedPostsTab = it }
                    )

                    when {
                        isPostsLoading -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 34.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = PublicProfileWhite,
                                    strokeWidth = 2.dp
                                )
                            }
                        }

                        postsError.isNotBlank() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = postsError,
                                    color = PublicProfileMuted,
                                    fontSize = 13.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(
                                    onClick = { postsRetryKey++ }
                                ) {
                                    Text(
                                        text = "Reintentar",
                                        color = PublicProfileWhite
                                    )
                                }
                            }
                        }

                        posts.isEmpty() -> {
                            Text(
                                text = when (selectedPostsTab) {
                                    PublicProfilePostsTab.PUBLICATIONS ->
                                        "Todavía no hay publicaciones para mostrar."
                                    PublicProfilePostsTab.REPOSTS ->
                                        "Todavía no hay publicaciones reposteadas."
                                    PublicProfilePostsTab.LIKES ->
                                        "Todavía no hay publicaciones marcadas con Me gusta."
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 34.dp),
                                color = PublicProfileMuted,
                                fontSize = 13.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }

                        else -> {
                            PublicProfilePostsGrid(posts = posts)
                        }
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun PublicProfileFollowRequestsSection(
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
            .background(
                color = PublicProfileSurface,
                shape = RoundedCornerShape(18.dp)
            )
            .border(
                width = 1.dp,
                color = PublicProfileBorder.copy(alpha = 0.38f),
                shape = RoundedCornerShape(18.dp)
            )
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "Solicitudes de seguimiento",
                    color = PublicProfileWhite,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = when (requests.size) {
                        0 -> "Gestiona quién puede seguir tu cuenta."
                        1 -> "1 solicitud pendiente."
                        else -> "${requests.size} solicitudes pendientes."
                    },
                    color = PublicProfileMuted,
                    fontSize = 12.sp
                )
            }

            if (requests.isNotEmpty()) {
                Surface(
                    color = PublicProfileWhite,
                    shape = CircleShape
                ) {
                    Text(
                        text = requests.size.toString(),
                        modifier = Modifier.padding(
                            horizontal = 10.dp,
                            vertical = 5.dp
                        ),
                        color = PublicProfileBackground,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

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
                        modifier = Modifier.size(20.dp),
                        color = PublicProfileWhite,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Cargando solicitudes...",
                        color = PublicProfileMuted,
                        fontSize = 13.sp
                    )
                }
            }

            error.isNotBlank() -> {
                Text(
                    text = error,
                    color = PublicProfileMuted,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = onRetry
                ) {
                    Text(
                        text = "Volver a intentar",
                        color = PublicProfileWhite
                    )
                }
            }

            requests.isEmpty() -> {
                Text(
                    text = "No tienes solicitudes pendientes.",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    color = PublicProfileMuted,
                    fontSize = 13.sp
                )
            }

            else -> {
                requests.forEachIndexed { index, request ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = PublicProfileBorder.copy(alpha = 0.32f)
                        )
                    }

                    PublicProfileFollowRequestItem(
                        request = request,
                        isProcessing = activeRequestId == request.uid,
                        isAnotherRequestProcessing =
                            activeRequestId != null &&
                                activeRequestId != request.uid,
                        onAccept = { onAccept(request) },
                        onReject = { onReject(request) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PublicProfileFollowRequestItem(
    request: LiraFollowRequest,
    isProcessing: Boolean,
    isAnotherRequestProcessing: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(44.dp).background(Color(0xFF30343C), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = request.displayName.ifBlank { request.liraId }.firstOrNull()?.uppercase() ?: "L",
                color = PublicProfileWhite,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = request.displayName.ifBlank { "Usuario LIRA" },
                color = PublicProfileWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "@${request.liraId.removePrefix("@")}",
                color = PublicProfileMuted,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
                if (isProcessing) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = PublicProfileWhite,
                strokeWidth = 2.dp
            )
        } else {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = onAccept,
                    enabled = !isAnotherRequestProcessing,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PublicProfileWhite,
                        contentColor = PublicProfileBackground,
                        disabledContainerColor = PublicProfileSurface,
                        disabledContentColor = PublicProfileMuted
                    ),
                    shape = RoundedCornerShape(9.dp)
                ) {
                    Text("Aceptar", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onReject,
                    enabled = !isAnotherRequestProcessing,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, PublicProfileBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = PublicProfileWhite,
                        disabledContentColor = PublicProfileMuted
                    ),
                    shape = RoundedCornerShape(9.dp)
                ) {
                    Text("Rechazar", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PublicProfileHeader(
    coverType: String?,
    coverUrl: String?,
    coverBitmap: ImageBitmap?,
    onBack: () -> Unit,
    photoBitmap: ImageBitmap? = null,
    displayName: String = "",
    showAvatar: Boolean = false
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(250.dp)
            .background(PublicProfileSurface)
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
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PublicProfileSurface),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Portada del perfil",
                        color = PublicProfileMuted,
                        fontSize = 16.sp
                    )
                }
            }
        }

        if (showAvatar) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 56.dp)
                    .size(112.dp)
                    .background(PublicProfileBackground, CircleShape)
                    .padding(4.dp),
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
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(PublicProfileSurface, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = displayName.firstOrNull()?.uppercase() ?: "L",
                            color = PublicProfileWhite,
                            fontSize = 38.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .padding(start = 16.dp, top = 14.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color(0xAA303238))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "←",
                color = PublicProfileWhite,
                fontSize = 27.sp,
                fontWeight = FontWeight.Normal
            )
        }
    }
}

@Composable
private fun PublicProfilePostsTabs(
    selectedTab: PublicProfilePostsTab,
    onSelect: (PublicProfilePostsTab) -> Unit
) {
    HorizontalDivider(
        color = PublicProfileBorder.copy(alpha = 0.42f)
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PublicProfileTabButton(
            label = PublicProfilePostsTab.PUBLICATIONS.label,
            selected = selectedTab == PublicProfilePostsTab.PUBLICATIONS,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(PublicProfilePostsTab.PUBLICATIONS) }
        )
        PublicProfileTabButton(
            label = PublicProfilePostsTab.REPOSTS.label,
            selected = selectedTab == PublicProfilePostsTab.REPOSTS,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(PublicProfilePostsTab.REPOSTS) }
        )
        PublicProfileTabButton(
            label = PublicProfilePostsTab.LIKES.label,
            selected = selectedTab == PublicProfilePostsTab.LIKES,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(PublicProfilePostsTab.LIKES) }
        )
    }

    HorizontalDivider(
        color = PublicProfileBorder.copy(alpha = 0.32f)
    )
}

@Composable
private fun PublicProfileTabButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = if (selected) PublicProfileWhite else PublicProfileMuted,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(
                    color = if (selected) {
                        PublicProfileWhite
                    } else {
                        Color.Transparent
                    },
                    shape = RoundedCornerShape(2.dp)
                )
        )
    }
}

@Composable
private fun PublicProfilePostsGrid(
    posts: List<LiraPost>
) {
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
                            .background(PublicProfileSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (post.mediaType.equals("video", ignoreCase = true)) {
                            LiraProfileCoverVideo(
                                url = post.mediaUrl,
                                playWithAudio = false,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            PublicProfilePostImage(
                                url = post.mediaUrl,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PublicProfilePostImage(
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
                publicProfileImageHandler.post {
                    bitmap = loaded?.asImageBitmap()
                    failed = loaded == null
                }
            } catch (_: Exception) {
                publicProfileImageHandler.post {
                    bitmap = null
                    failed = true
                }
            }
        }.start()
    }

    Box(
        modifier = modifier.background(PublicProfileSurface),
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
                    text = "No se pudo cargar",
                    color = PublicProfileMuted,
                    fontSize = 11.sp
                )
            }

            else -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = PublicProfileMuted,
                    strokeWidth = 2.dp
                )
            }
        }
    }
}
