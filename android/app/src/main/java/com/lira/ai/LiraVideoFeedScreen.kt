package com.lira.ai

import androidx.compose.foundation.background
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
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

private const val VIDEO_FEED_MAX_ACCOUNTS = 10
private const val VIDEO_FEED_FOLLOWING_LIMIT = 6
private const val VIDEO_FEED_RECOMMENDED_LIMIT = 12

private val VideoFeedBackground = Color(0xFF050505)
private val VideoFeedText = Color(0xFFF5F5F5)
private val VideoFeedMuted = Color(0xFFB6B6B6)
private val VideoFeedAccent = Color(0xFF8EACF2)
private val VideoFeedError = Color(0xFFFF8585)

private data class LiraVideoFeedEntry(
    val post: LiraPost,
    val isLiked: Boolean = false,
    val isReposted: Boolean = false
)

private fun normalizeVideoFeedLiraId(value: String): String? {
    val normalized = value.trim().removePrefix("@").lowercase()
    return normalized.takeIf {
        Regex("^[a-z0-9_]{3,20}$").matches(it)
    }
}

private fun videoFeedPostKey(post: LiraPost): String {
    return "${post.liraId.trim().lowercase()}_${post.id.trim()}"
}

private fun isVideoFeedVideo(post: LiraPost): Boolean {
    val mediaType = post.mediaType.trim().lowercase()
    val contentType = post.contentType.trim().lowercase()
    return (
        mediaType == "video" ||
            mediaType.startsWith("video/") ||
            contentType.startsWith("video/")
        ) && post.mediaUrl.startsWith("https://")
}

/**
 * Carga publicaciones de video de la cuenta actual, cuentas seguidas y
 * recomendaciones públicas. El backend actual no expone un endpoint global
 * de feed; por eso esta pantalla no simula un ranking global.
 */
private fun loadLiraVideoFeed(
    callback: (Result<Pair<String, List<LiraVideoFeedEntry>>>) -> Unit
) {
    LiraAccountsApi.getProfile { profileResult ->
        profileResult.fold(
            onFailure = { error ->
                callback(Result.failure(error))
            },
            onSuccess = { lookup ->
                val currentLiraId = normalizeVideoFeedLiraId(
                    lookup.profile?.liraId.orEmpty()
                )

                if (!lookup.exists || currentLiraId == null) {
                    callback(
                        Result.failure(
                            IllegalStateException(
                                "No se encontró el perfil LIRA de esta cuenta."
                            )
                        )
                    )
                    return@fold
                }

                val accountIds = linkedSetOf(currentLiraId)

                LiraConnectionsApi.getConnections(
                    type = "following",
                    limit = 50
                ) { followingResult ->
                    followingResult.getOrNull()
                        ?.connections
                        ?.asSequence()
                        ?.mapNotNull { normalizeVideoFeedLiraId(it.liraId) }
                        ?.filter { it != currentLiraId }
                        ?.take(VIDEO_FEED_FOLLOWING_LIMIT)
                        ?.forEach { accountIds.add(it) }

                    LiraAccountsApi.getRecommendedAccounts(
                        limit = VIDEO_FEED_RECOMMENDED_LIMIT
                    ) { recommendationsResult ->
                        recommendationsResult.getOrNull()
                            ?.asSequence()
                            ?.mapNotNull {
                                normalizeVideoFeedLiraId(it.liraId)
                            }
                            ?.filter { it !in accountIds }
                            ?.forEach { recommendedId ->
                                if (accountIds.size < VIDEO_FEED_MAX_ACCOUNTS) {
                                    accountIds.add(recommendedId)
                                }
                            }

                        loadVideoPostsForAccounts(
                            accountIds = accountIds.toList(),
                            index = 0,
                            collectedPosts = mutableListOf()
                        ) { postsResult ->
                            postsResult.fold(
                                onFailure = { error ->
                                    callback(Result.failure(error))
                                },
                                onSuccess = { posts ->
                                    loadVideoFeedRelations(
                                        currentLiraId = currentLiraId,
                                        posts = posts
                                    ) { entries ->
                                        callback(
                                            Result.success(
                                                currentLiraId to entries
                                            )
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        )
    }
}

private fun loadVideoPostsForAccounts(
    accountIds: List<String>,
    index: Int,
    collectedPosts: MutableList<LiraPost>,
    callback: (Result<List<LiraPost>>) -> Unit
) {
    if (index >= accountIds.size) {
        val uniquePosts = collectedPosts
            .distinctBy(::videoFeedPostKey)
            .sortedByDescending { it.createdAt.orEmpty() }

        callback(Result.success(uniquePosts))
        return
    }

    val accountId = accountIds[index]
    LiraPostsApi.getProfilePosts(accountId) { postsResult ->
        postsResult.getOrNull()
            ?.posts
            ?.asSequence()
            ?.filter(::isVideoFeedVideo)
            ?.forEach(collectedPosts::add)

        // Continúa aunque un perfil no esté disponible o sea privado.
        loadVideoPostsForAccounts(
            accountIds = accountIds,
            index = index + 1,
            collectedPosts = collectedPosts,
            callback = callback
        )
    }
}

private fun loadVideoFeedRelations(
    currentLiraId: String,
    posts: List<LiraPost>,
    callback: (List<LiraVideoFeedEntry>) -> Unit
) {
    LiraPostsApi.getLikedPosts(currentLiraId) { likedResult ->
        val likedKeys = likedResult.getOrNull()
            ?.posts
            ?.mapTo(mutableSetOf(), ::videoFeedPostKey)
            ?: emptySet()

        LiraPostsApi.getRepostedPosts(currentLiraId) { repostedResult ->
            val repostedKeys = repostedResult.getOrNull()
                ?.posts
                ?.mapTo(mutableSetOf(), ::videoFeedPostKey)
                ?: emptySet()

            callback(
                posts.map { post ->
                    val key = videoFeedPostKey(post)
                    LiraVideoFeedEntry(
                        post = post,
                        isLiked = key in likedKeys,
                        isReposted = key in repostedKeys
                    )
                }
            )
        }
    }
}

@Composable
fun LiraVideoFeedScreen(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    var feed by remember { mutableStateOf<List<LiraVideoFeedEntry>>(emptyList()) }
    var currentLiraId by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isRequestInProgress by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf("") }
    var actionError by remember { mutableStateOf("") }
    var busyActions by remember { mutableStateOf<Set<String>>(emptySet()) }

    val loadFeed: () -> Unit = {
        if (!isRequestInProgress) {
            isRequestInProgress = true
            if (feed.isEmpty()) {
                isLoading = true
            } else {
                isRefreshing = true
            }
            loadError = ""
            actionError = ""

            loadLiraVideoFeed { result ->
                result.fold(
                    onSuccess = { loaded ->
                        currentLiraId = loaded.first
                        feed = loaded.second
                        loadError = ""
                        isLoading = false
                        isRefreshing = false
                        isRequestInProgress = false
                    },
                    onFailure = { error ->
                        loadError = error.localizedMessage
                            ?: "No se pudieron cargar los videos."
                        if (feed.isNotEmpty()) {
                            actionError = loadError
                        }
                        isLoading = false
                        isRefreshing = false
                        isRequestInProgress = false
                    }
                )
            }
        }
    }

    val updateRelation: (LiraVideoFeedEntry, Boolean) -> Unit = { entry, isLike ->
        val post = entry.post
        val postKey = videoFeedPostKey(post)
        val actionKey = "$postKey:${if (isLike) "like" else "repost"}"

        if (actionKey !in busyActions && currentLiraId.isNotBlank()) {
            busyActions = busyActions + actionKey
            actionError = ""

            val callback: (Result<LiraPostRelationResult>) -> Unit = { result ->
                busyActions = busyActions - actionKey
                result.fold(
                    onSuccess = { relation ->
                        feed = feed.map { currentEntry ->
                            if (videoFeedPostKey(currentEntry.post) != postKey) {
                                currentEntry
                            } else if (isLike) {
                                currentEntry.copy(
                                    isLiked = relation.active,
                                    post = currentEntry.post.copy(
                                        likesCount = relation.count
                                    )
                                )
                            } else {
                                currentEntry.copy(
                                    isReposted = relation.active,
                                    post = currentEntry.post.copy(
                                        repostsCount = relation.count
                                    )
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        actionError = error.localizedMessage
                            ?: "No se pudo guardar la interacción."
                    }
                )
            }

            if (isLike) {
                if (entry.isLiked) {
                    LiraPostsApi.unlikePost(post.liraId, post.id, callback)
                } else {
                    LiraPostsApi.likePost(post.liraId, post.id, callback)
                }
            } else {
                if (entry.isReposted) {
                    LiraPostsApi.unrepostPost(post.liraId, post.id, callback)
                } else {
                    LiraPostsApi.repostPost(post.liraId, post.id, callback)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        loadFeed()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = VideoFeedBackground
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                isLoading -> {
                    VideoFeedLoadingState()
                }

                feed.isEmpty() && loadError.isNotBlank() -> {
                    VideoFeedMessageState(
                        title = "No se pudieron cargar los videos",
                        message = loadError,
                        actionLabel = "Reintentar",
                        onAction = loadFeed
                    )
                }

                feed.isEmpty() -> {
                    VideoFeedMessageState(
                        title = "Todavía no hay videos",
                        message = "Los videos de tu cuenta, de las cuentas que sigues y de las recomendaciones aparecerán aquí.",
                        actionLabel = "Actualizar",
                        onAction = loadFeed
                    )
                }

                else -> {
                    val pagerState = rememberPagerState(
                        initialPage = 0,
                        pageCount = { feed.size }
                    )

                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        key = { page ->
                            videoFeedPostKey(feed[page].post)
                        }
                    ) { page ->
                        val entry = feed[page]
                        VideoFeedPage(
                            entry = entry,
                            isActive = pagerState.currentPage == page,
                            isLikeBusy = "${videoFeedPostKey(entry.post)}:like" in busyActions,
                            isRepostBusy = "${videoFeedPostKey(entry.post)}:repost" in busyActions,
                            onOpenProfile = onOpenProfile,
                            onLike = { updateRelation(entry, true) },
                            onRepost = { updateRelation(entry, false) }
                        )
                    }
                }
            }

            VideoFeedTopBar(
                isRefreshing = isRefreshing || isLoading || isRequestInProgress,
                onBack = onBack,
                onRefresh = loadFeed,
                modifier = Modifier.align(Alignment.TopCenter)
            )

            if (actionError.isNotBlank()) {
                Text(
                    text = actionError,
                    color = VideoFeedError,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                        .background(
                            Color(0xDD202020),
                            RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }
    }
}
@Composable
private fun VideoFeedTopBar(
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0x99000000))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onBack) {
            Text(
                text = "‹",
                color = VideoFeedText,
                fontSize = 32.sp,
                fontWeight = FontWeight.Light
            )
        }

        Text(
            text = "Videos",
            color = VideoFeedText,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )

        TextButton(
            onClick = onRefresh,
            enabled = !isRefreshing
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = VideoFeedAccent,
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = "↻",
                    color = VideoFeedText,
                    fontSize = 24.sp
                )
            }
        }
    }
}

@Composable
private fun VideoFeedLoadingState() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VideoFeedBackground),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = VideoFeedAccent,
                strokeWidth = 3.dp
            )
            Text(
                text = "Cargando videos...",
                color = VideoFeedMuted,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 14.dp)
            )
        }
    }
}

@Composable
private fun VideoFeedMessageState(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VideoFeedBackground)
            .padding(horizontal = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = title,
            color = VideoFeedText,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = message,
            color = VideoFeedMuted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.padding(top = 10.dp)
        )
        Button(
            onClick = onAction,
            modifier = Modifier.padding(top = 20.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF354D78),
                contentColor = Color.White
            )
        ) {
            Text(actionLabel)
        }
    }
}

@Composable
private fun VideoFeedPage(
    entry: LiraVideoFeedEntry,
    isActive: Boolean,
    isLikeBusy: Boolean,
    isRepostBusy: Boolean,
    onOpenProfile: (String) -> Unit,
    onLike: () -> Unit,
    onRepost: () -> Unit
) {
    val context = LocalContext.current
    val post = entry.post

    val player = remember(post.mediaUrl) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(post.mediaUrl))
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 1f
            playWhenReady = false
        }
    }

    LaunchedEffect(isActive, player) {
        if (isActive && player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        player.playWhenReady = isActive
    }

    DisposableEffect(player) {
        onDispose {
            player.release()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
            },
            update = { playerView ->
                if (playerView.player !== player) {
                    playerView.player = player
                }
            }
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color(0xAA000000))
                .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    TextButton(
                        onClick = { onOpenProfile(post.liraId) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 0.dp,
                            vertical = 2.dp
                        )
                    ) {
                        Text(
                            text = "@${post.liraId.removePrefix("@")}",
                            color = VideoFeedText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (post.displayName.isNotBlank()) {
                        Text(
                            text = post.displayName,
                            color = VideoFeedMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (post.caption.isNotBlank()) {
                        Text(
                            text = post.caption,
                            color = VideoFeedText,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    VideoFeedAction(
                        symbol = if (entry.isLiked) "♥" else "♡",
                        count = post.likesCount,
                        selected = entry.isLiked,
                        enabled = !isLikeBusy,
                        onClick = onLike
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    VideoFeedAction(
                        symbol = "↻",
                        count = post.repostsCount,
                        selected = entry.isReposted,
                        enabled = !isRepostBusy,
                        onClick = onRepost
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoFeedAction(
    symbol: String,
    count: Int,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 4.dp,
            vertical = 2.dp
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = symbol,
                color = if (selected) VideoFeedAccent else VideoFeedText,
                fontSize = 30.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = count.toString(),
                color = VideoFeedText,
                fontSize = 11.sp
            )
        }
    }
}
