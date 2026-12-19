
package com.lira.ai

import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL
import kotlin.concurrent.thread

private val FriendsBackground = Color(0xFF090A0D)
private val FriendsSurface = Color(0xFF15171B)
private val FriendsSurfaceRaised = Color(0xFF202329)
private val FriendsSurfaceSelected = Color(0xFF292D35)
private val FriendsWhite = Color(0xFFF4F5F7)
private val FriendsMuted = Color(0xFFA4AAB4)
private val FriendsAccent = Color(0xFF6689E8)
private val FriendsError = Color(0xFFFF7777)
private val FriendsBorder = Color(0xFF30343D)

private enum class FriendsTab(
    val label: String,
    val endpoint: String,
    val emptyTitle: String,
    val emptyDescription: String
) {
    FRIENDS(
        label = "Amigos",
        endpoint = "friends",
        emptyTitle = "Tu comunidad empieza aquí",
        emptyDescription = "Cuando sigas a alguien que también te siga, aparecerá en esta lista."
    ),
    FOLLOWERS(
        label = "Seguidores",
        endpoint = "followers",
        emptyTitle = "Todavía no tienes seguidores",
        emptyDescription = "Cuando alguien comience a seguirte, aparecerá aquí."
    ),
    FOLLOWING(
        label = "Seguidos",
        endpoint = "following",
        emptyTitle = "Todavía no sigues cuentas",
        emptyDescription = "Encuentra personas y proyectos para seguir en LIRA."
    ),
    REQUESTS(
        label = "Solicitudes",
        endpoint = "requests",
        emptyTitle = "No tienes solicitudes pendientes",
        emptyDescription = "Cuando alguien solicite seguir tu cuenta, aparecerá aquí."
    );

    companion object {
        fun from(value: String): FriendsTab {
            return when (value.lowercase()) {
                "followers" -> FOLLOWERS
                "following" -> FOLLOWING
                "requests" -> REQUESTS
                else -> FRIENDS
            }
        }
    }
}

@Composable
fun FriendsScreen(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    initialTab: String = "friends"
) {
    var selectedTab by remember(initialTab) {
        mutableStateOf(FriendsTab.from(initialTab))
    }

    var connections by remember {
        mutableStateOf<List<LiraConnection>>(emptyList())
    }
    var nextCursor by remember {
        mutableStateOf<String?>(null)
    }
    var hasMore by remember {
        mutableStateOf(false)
    }
    var isLoading by remember {
        mutableStateOf(false)
    }
    var isLoadingMore by remember {
        mutableStateOf(false)
    }
    var errorMessage by remember {
        mutableStateOf("")
    }
    var requestVersion by remember {
        mutableIntStateOf(0)
    }
    var followRequests by remember {
        mutableStateOf<List<LiraFollowRequest>>(emptyList())
    }
    var isLoadingRequests by remember {
        mutableStateOf(false)
    }
    var resolvingRequestIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }

    fun loadConnections(reset: Boolean) {
        if (isLoading || isLoadingMore) return

        if (!reset && (!hasMore || nextCursor.isNullOrBlank())) {
            return
        }

        val requestedTab = selectedTab
        val requestedCursor = if (reset) null else nextCursor

        requestVersion++
        val currentRequest = requestVersion

        if (reset) {
            isLoading = true
            isLoadingMore = false
            connections = emptyList()
            nextCursor = null
            hasMore = false
        } else {
            isLoadingMore = true
        }

        errorMessage = ""

        LiraConnectionsApi.getConnections(
            type = requestedTab.endpoint,
            cursor = requestedCursor,
            limit = 50
        ) { result ->
            if (
                currentRequest != requestVersion ||
                selectedTab != requestedTab
            ) {
                return@getConnections
            }

            isLoading = false
            isLoadingMore = false

            result.fold(
                onSuccess = { page ->
                    val combined = if (reset) {
                        page.connections
                    } else {
                        connections + page.connections
                    }

                    connections = combined.distinctBy { it.uid }
                    nextCursor = page.nextCursor
                    hasMore = page.hasMore
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las conexiones."
                }
            )
        }
    }

    fun loadFollowRequests() {
        if (isLoadingRequests) return

        isLoadingRequests = true
        errorMessage = ""

        LiraSocialApi.getFollowRequests { result ->
            isLoadingRequests = false

            result.fold(
                onSuccess = { loadedRequests ->
                    followRequests = loadedRequests
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las solicitudes."
                }
            )
        }
    }

    fun refreshCurrentTab() {
        if (selectedTab == FriendsTab.REQUESTS) {
            loadFollowRequests()
        } else {
            loadConnections(reset = true)
        }
    }

    fun resolveRequest(
        request: LiraFollowRequest,
        accept: Boolean
    ) {
        if (request.uid in resolvingRequestIds) return

        resolvingRequestIds = resolvingRequestIds + request.uid
        errorMessage = ""

        val callback: (Result<Unit>) -> Unit = { result ->
            resolvingRequestIds = resolvingRequestIds - request.uid

            result.fold(
                onSuccess = {
                    followRequests = followRequests.filterNot {
                        it.uid == request.uid
                    }
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: if (accept) {
                            "No se pudo aceptar la solicitud."
                        } else {
                            "No se pudo rechazar la solicitud."
                        }
                }
            )
        }

        if (accept) {
            LiraSocialApi.acceptFollowRequest(
                liraId = request.liraId,
                callback = callback
            )
        } else {
            LiraSocialApi.rejectFollowRequest(
                liraId = request.liraId,
                callback = callback
            )
        }
    }

    LaunchedEffect(selectedTab) {
        requestVersion++
        connections = emptyList()
        followRequests = emptyList()
        nextCursor = null
        hasMore = false
        isLoading = false
        isLoadingMore = false
        isLoadingRequests = false
        errorMessage = ""

        if (selectedTab == FriendsTab.REQUESTS) {
            loadFollowRequests()
        } else {
            loadConnections(reset = true)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = FriendsBackground
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            FriendsTopBar(
                onBack = onBack,
                onRefresh = {
                    refreshCurrentTab()
                },
                refreshing = if (selectedTab == FriendsTab.REQUESTS) {
                    isLoadingRequests
                } else {
                    isLoading || isLoadingMore
                }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = 13.dp,
                        bottom = 12.dp
                    )
            ) {
                Text(
                    text = "TU COMUNIDAD",
                    color = FriendsAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Conexiones",
                    color = FriendsWhite,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Personas que forman parte de tu mundo en LIRA.",
                    color = FriendsMuted,
                    fontSize = 12.sp
                )
            }

            FriendsTabs(
                selectedTab = selectedTab,
                onSelect = { tab ->
                    if (selectedTab != tab) {
                        selectedTab = tab
                    }
                }
            )

            if (errorMessage.isNotBlank()) {
                FriendsErrorPanel(
                    message = errorMessage,
                    title = if (selectedTab == FriendsTab.REQUESTS) {
                        "No se pudieron cargar las solicitudes"
                    } else {
                        "No se pudieron cargar las conexiones"
                    },
                    onRetry = {
                        if (selectedTab == FriendsTab.REQUESTS) {
                            loadFollowRequests()
                        } else if (!isLoading && !isLoadingMore) {
                            loadConnections(reset = true)
                        }
                    }
                )
            }

            if (selectedTab == FriendsTab.REQUESTS) {
                when {
                    isLoadingRequests && followRequests.isEmpty() -> {
                        FriendsLoadingState(
                            label = "Cargando solicitudes..."
                        )
                    }

                    followRequests.isEmpty() && errorMessage.isBlank() -> {
                        FriendsEmptyState(tab = FriendsTab.REQUESTS)
                    }

                    else -> {
                        FriendsFollowRequestsList(
                            requests = followRequests,
                            resolvingRequestIds = resolvingRequestIds,
                            onOpenProfile = onOpenProfile,
                            onAccept = { request ->
                                resolveRequest(
                                    request = request,
                                    accept = true
                                )
                            },
                            onReject = { request ->
                                
                                resolveRequest(
                                    request = request,
                                    accept = false
                                )
                            }
                        )
                    }
                }
            } else {
                AnimatedContent(
                    targetState = Triple(
                        isLoading && connections.isEmpty(),
                        connections.isEmpty(),
                        selectedTab
                    ),
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith
                            fadeOut(tween(120))
                    },
                    label = "friends_content"
                ) { state ->
                    when {
                        state.first -> {
                            FriendsLoadingState()
                        }

                        state.second && errorMessage.isBlank() -> {
                            FriendsEmptyState(tab = state.third)
                        }

                        else -> {
                            FriendsConnectionList(
                                connections = connections,
                                isLoadingMore = isLoadingMore,
                                hasMore = hasMore,
                                onOpenProfile = onOpenProfile,
                                onLoadMore = {
                                    if (!isLoading && !isLoadingMore) {
                                        loadConnections(reset = false)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendsTopBar(
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    refreshing: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = 14.dp,
                vertical = 9.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(FriendsSurface)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "‹",
                color = FriendsWhite,
                fontSize = 30.sp
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = "LIRA",
                color = FriendsWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.sp
            )
            Text(
                text = "COMUNIDAD",
                color = FriendsMuted,
                fontSize = 9.sp,
                letterSpacing = 1.5.sp
            )
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(FriendsSurface)
                .clickable(
                    enabled = !refreshing,
                    onClick = onRefresh
                )
                .padding(
                    horizontal = 13.dp,
                    vertical = 10.dp
                ),
            contentAlignment = Alignment.Center
        ) {
            if (refreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = FriendsAccent,
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = "Actualizar",
                    color = FriendsWhite,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun FriendsTabs(
    selectedTab: FriendsTab,
    onSelect: (FriendsTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = 16.dp,
                vertical = 9.dp
            )
            .clip(RoundedCornerShape(15.dp))
            .background(FriendsSurface)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        FriendsTab.values().forEach { tab ->
            val selected = selectedTab == tab
            val indicatorAlpha by animateFloatAsState(
                targetValue = if (selected) 1f else 0f,
                animationSpec = tween(180),
                label = "tab_indicator"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        if (selected) {
                            FriendsSurfaceSelected
                        } else {
                            Color.Transparent
                        }
                    )
                    .clickable {
                        onSelect(tab)
                    }
                    .padding(
                        horizontal = 3.dp,
                        vertical = 13.dp
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tab.label,
                    color = if (selected) {
                        FriendsWhite
                    } else {
                        FriendsMuted
                    },
                    fontSize = 11.sp,
                    fontWeight = if (selected) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                    modifier = Modifier.alpha(
                        0.78f + indicatorAlpha * 0.22f
                    )
                )
            }
        }
    }
}

@Composable
private fun FriendsFollowRequestsList(
    requests: List<LiraFollowRequest>,
    resolvingRequestIds: Set<String>,
    onOpenProfile: (String) -> Unit,
    onAccept: (LiraFollowRequest) -> Unit,
    onReject: (LiraFollowRequest) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        item {
            Text(
                text = if (requests.size == 1) {
                    "1 solicitud pendiente"
                } else {
                    "${requests.size} solicitudes pendientes"
                },
                color = FriendsMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(
                    start = 4.dp,
                    top = 8.dp,
                    bottom = 3.dp
                )
            )
        }

        items(
            items = requests,
            key = { it.uid }
        ) { request ->
            FriendsFollowRequestCard(
                request = request,
                isResolving = request.uid in resolvingRequestIds,
                onOpenProfile = {
                    onOpenProfile(request.liraId)
                },
                onAccept = {
                    onAccept(request)
                },
                onReject = {
                    onReject(request)
                }
            )
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FriendsFollowRequestCard(
    request: LiraFollowRequest,
    isResolving: Boolean,
    onOpenProfile: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(FriendsSurface)
            .padding(13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConnectionAvatar(
                name = request.displayName,
                liraId = request.liraId,
                photoUrl = request.photoUrl,
                size = 51
            )

            Spacer(modifier = Modifier.width(13.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(onClick = onOpenProfile)
                    .padding(vertical = 5.dp)
            ) {
                Text(
                    text = request.displayName.ifBlank {
                        request.liraId
                    },
                    color = FriendsWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "@${request.liraId.removePrefix("@")}",
                    color = FriendsMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(5.dp))

                Text(
                    text = "Quiere seguirte",
                    color = FriendsAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            TextButton(
                onClick = onOpenProfile
            ) {
                Text(
                    text = "Perfil",
                    color = FriendsMuted,
                    fontSize = 10.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(11.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            TextButton(
                onClick = onReject,
                enabled = !isResolving,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(FriendsSurfaceRaised)
            ) {
                Text(
                    text = "Rechazar",
                    color = if (isResolving) {
                        FriendsMuted
                    } else {
                        FriendsWhite
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            TextButton(
                onClick = onAccept,
                enabled = !isResolving,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(FriendsAccent.copy(alpha = 0.18f))
            ) {
                if (isResolving) {
                    CircularProgressIndicator(
                        color = FriendsAccent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = "Procesando",
                        color = FriendsAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        text = "Aceptar",
                        color = FriendsAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun FriendsConnectionList(
    connections: List<LiraConnection>,
    isLoadingMore: Boolean,
    hasMore: Boolean,
    onOpenProfile: (String) -> Unit,
    onLoadMore: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        item {
            Text(
                text = "${connections.size} conexiones cargadas",
                color = FriendsMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(
                    start = 4.dp,
                    top = 8.dp,
                    bottom = 3.dp
                )
            )
        }

        items(
            items = connections,
            key = { it.uid }
        ) { connection ->
            ConnectionCard(
                connection = connection,
                onClick = {
                    onOpenProfile(connection.liraId)
                }
            )
        }

        if (isLoadingMore) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = FriendsAccent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
        } else if (hasMore) {
            item {
                TextButton(
                    onClick = onLoadMore,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                ) {
                    Text(
                        text = "Mostrar más conexiones",
                        color = FriendsAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ConnectionCard(
    connection: LiraConnection,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(FriendsSurface)
            .clickable(onClick = onClick)
            .padding(
                horizontal = 13.dp,
                vertical = 13.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ConnectionAvatar(
            name = connection.displayName,
            liraId = connection.liraId,
            photoUrl = connection.photoUrl,
            size = 51
        )

        Spacer(modifier = Modifier.width(13.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = connection.displayName.ifBlank {
                    connection.liraId
                },
                color = FriendsWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "@${connection.liraId.removePrefix("@")}",
                color = FriendsMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(7.dp))

            ConnectionRelationLabel(
                isFollower = connection.isFollower,
                isFollowing = connection.isFollowing
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(FriendsSurfaceRaised)
                .padding(
                    horizontal = 11.dp,
                    vertical = 9.dp
                )
        ) {
            Text(
                text = "Ver perfil",
                color = FriendsWhite,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ConnectionRelationLabel(
    isFollower: Boolean,
    isFollowing: Boolean
) {
    val label = when {
        isFollower && isFollowing -> "Amigos"
        isFollowing -> "Siguiendo"
        isFollower -> "Te sigue"
        else -> "Conexión"
    }

    val labelColor = when {
        isFollower && isFollowing -> FriendsAccent
        isFollowing -> FriendsMuted
        isFollower -> FriendsWhite
        else -> FriendsMuted
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(labelColor)
        )

        Text(
            text = label,
            color = labelColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ConnectionAvatar(
    name: String,
    liraId: String,
    photoUrl: String?,
    size: Int
) {
    var bitmap by remember(photoUrl) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }

    LaunchedEffect(photoUrl) {
        bitmap = null

        if (!photoUrl.isNullOrBlank()) {
            val requestedUrl = photoUrl

            thread(
                name = "lira-friends-avatar"
            ) {
                val loaded = try {
                    URL(requestedUrl).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                } catch (_: Exception) {
                    null
                }

                Handler(Looper.getMainLooper()).post {
                    if (photoUrl == requestedUrl) {
                        bitmap = loaded
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(FriendsSurfaceRaised),
        contentAlignment = Alignment.Center
    ) {
        val currentBitmap = bitmap

        if (currentBitmap != null) {
            androidx.compose.foundation.Image(
                bitmap = currentBitmap.asImageBitmap(),
                contentDescription = "Foto de ${name.ifBlank { liraId }}",
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val initial = name
                .firstOrNull()
                ?.uppercase()
                ?: liraId
                    .firstOrNull()
                    ?.uppercase()
                ?: "L"

            Text(
                text = initial,
                color = FriendsWhite,
                fontSize = (size / 2.5).sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun FriendsLoadingState(
    label: String = "Cargando conexiones..."
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(30.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(
                color = FriendsAccent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(30.dp)
            )

            Spacer(modifier = Modifier.height(13.dp))

            Text(
                text = label,
                color = FriendsMuted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun FriendsEmptyState(
    tab: FriendsTab
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(30.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(FriendsSurface),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "L",
                    color = FriendsAccent,
                    fontSize = 35.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = tab.emptyTitle,
                color = FriendsWhite,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = tab.emptyDescription,
                color = FriendsMuted,
                fontSize = 12.sp,
                lineHeight = 19.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@Composable
private fun FriendsErrorPanel(
    message: String,
    title: String = "No se pudieron cargar las conexiones",
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = 17.dp,
                vertical = 9.dp
            )
            .clip(RoundedCornerShape(15.dp))
            .background(FriendsSurface)
            .padding(15.dp)
    ) {
        Text(
            text = title,
            color = FriendsError,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = message,
            color = FriendsMuted,
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(7.dp))

        TextButton(
            onClick = onRetry
        ) {
            Text(
                text = "Intentar nuevamente",
                color = FriendsAccent,
                fontSize = 12.sp
            )
        }
    }
}

