package com.lira.ai

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import java.time.Instant

private val HomeBlack = Color(0xFF090A0D)
private val HomeSurface = Color(0xFF15171C)
private val HomeSurfaceElevated = Color(0xFF20232A)
private val HomeWhite = Color(0xFFF4F5F7)
private val HomeGray = Color(0xFF9DA3AE)
private val HomeBlue = Color(0xFF477BDF)
private val HomeBlueSoft = Color(0xFF172641)
private val HomeRed = Color(0xFFFF536C)

@Composable
fun HomeScreen(
    onNavigate: (String) -> Unit = {}
) {
    val context = LocalContext.current

    val posts = remember { mutableStateListOf<LiraPost>() }
    val stories = remember { mutableStateListOf<LiraStoryGroup>() }
    val likedIds = remember { mutableStateListOf<String>() }
    val repostedIds = remember { mutableStateListOf<String>() }
    val savedIds = remember { mutableStateListOf<String>() }

    var selectedFeed by remember { mutableStateOf("Para ti") }
    var currentLiraId by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf("") }
    var unreadNotifications by remember { mutableStateOf(0) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var selectedStory by remember { mutableStateOf<LiraStory?>(null) }

    LaunchedEffect(Unit) {
        LiraAccountsApi.getProfile { profileResult ->
            profileResult.onSuccess { lookup ->
                val profile = lookup.profile

                if (!lookup.exists || profile == null) {
                    loadError = "No se encontró el perfil de esta cuenta."
                    loading = false
                    return@onSuccess
                }

                currentLiraId = profile.liraId

                LiraPostsApi.getProfilePosts(profile.liraId) { ownResult ->
                    ownResult.onSuccess { data ->
                        posts.clear()
                        posts.addAll(data.posts)
                        loading = false
                    }.onFailure { error ->
                        loadError = error.message
                            ?: "No se pudieron cargar las publicaciones."
                        loading = false
                    }
                }

                LiraConnectionsApi.getConnections(
                    type = "following",
                    limit = 100
                ) { connectionsResult ->
                    connectionsResult.onSuccess { page ->
                        page.connections.forEach { connection ->
                            LiraPostsApi.getProfilePosts(
                                connection.liraId
                            ) { followedResult ->
                                followedResult.onSuccess { data ->
                                    val merged = (
                                        posts.toList() + data.posts
                                    ).distinctBy {
                                        "${it.liraId}:${it.id}"
                                    }.sortedByDescending {
                                        parseHomeDate(it.createdAt)
                                    }

                                    posts.clear()
                                    posts.addAll(merged)
                                }
                            }
                        }
                    }
                }

                LiraPostsApi.getLikedPosts(profile.liraId) { result ->
                    result.onSuccess { data ->
                        likedIds.clear()
                        likedIds.addAll(
                            data.posts.map { "${it.liraId}:${it.id}" }
                        )
                    }
                }

                LiraPostsApi.getRepostedPosts(profile.liraId) { result ->
                    result.onSuccess { data ->
                        repostedIds.clear()
                        repostedIds.addAll(
                            data.posts.map { "${it.liraId}:${it.id}" }
                        )
                    }
                }

                LiraPostsApi.getSavedPosts { result ->
                    result.onSuccess { data ->
                        savedIds.clear()
                        savedIds.addAll(
                            data.posts.map { "${it.liraId}:${it.id}" }
                        )
                    }
                }
            }.onFailure { error ->
                loadError = error.message
                    ?: "No se pudo cargar el perfil."
                loading = false
            }
        }

        LiraStoriesApi.getFeed { result ->
            result.onSuccess { data ->
                stories.clear()
                stories.addAll(
                    data.groups.sortedByDescending { group ->
                        group.stories.maxOfOrNull {
                            parseHomeDate(it.createdAt)
                        } ?: 0L
                    }
                )
            }
        }

        LiraNotificationsApi.getUnreadCount { result ->
            result.onSuccess { count ->
                unreadNotifications = count.unreadCount
            }
        }
    }

    val visiblePosts = when (selectedFeed) {
        "Siguiendo" -> posts.filter {
            it.liraId != currentLiraId
        }

        "Proyectos" -> posts.filter {
            it.contentType.equals("project", ignoreCase = true)
        }

        else -> posts.toList()
    }.sortedByDescending {
        parseHomeDate(it.createdAt)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = HomeBlack
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            HomeTopBar(
                unreadCount = unreadNotifications,
                onSearch = { onNavigate("explore") },
                onNotifications = { onNavigate("notifications") }
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                item {
                    StoriesSection(
                        stories = stories,
                        onOpenStory = { story ->
                            selectedStory = story

                            LiraStoriesApi.registerView(
                                storyId = story.id,
                                ownerUid = story.ownerUid
                            ) { }
                        },
                        onCreateStory = {
                            onNavigate("storyCreate")
                        }
                    )
                }

                item {
                    FeedSelector(
                        selectedFeed = selectedFeed,
                        onSelect = { selectedFeed = it }
                    )
                }

                if (loading && posts.isEmpty()) {
                    item {
                        HomeLoadingState()
                    }
                } else if (loadError.isNotBlank() && posts.isEmpty()) {
                    item {
                        HomeMessage(loadError)
                    }
                } else if (visiblePosts.isEmpty()) {
                    item {
                        HomeEmptyFeed(
                            selectedFeed = selectedFeed,
                            onExplore = { onNavigate("explore") }
                        )
                    }
                } else {
                    items(
                        items = visiblePosts,
                        key = { "${it.liraId}:${it.id}" }
                    ) { post ->
                        PostCard(
                            post = post,
                            liked = "${post.liraId}:${post.id}" in likedIds,
                            reposted = "${post.liraId}:${post.id}" in repostedIds,
                            saved = "${post.liraId}:${post.id}" in savedIds,
                            onLikeChanged = { active ->
                                updateHomeRelation(
                                    post = post,
                                    active = active,
                                    ids = likedIds,
                                    add = {
                                        LiraPostsApi.likePost(
                                            post.liraId,
                                            post.id,
                                            it
                                        )
                                    },
                                    remove = {
                                        LiraPostsApi.unlikePost(
                                            post.liraId,
                                            post.id,
                                            it
                                        )
                                    }
                                )
                            },
                            onRepostChanged = { active ->
                                updateHomeRelation(
                                    post = post,
                                    active = active,
                                    ids = repostedIds,
                                    add = {
                                        LiraPostsApi.repostPost(
                                            post.liraId,
                                            post.id,
                                            it
                                        )
                                    },
                                    remove = {
                                        LiraPostsApi.unrepostPost(
                                            post.liraId,
                                            post.id,
                                            it
                                        )
                                    }
                                )
                            },
                            onSaveChanged = { active ->
                                updateHomeSave(
                                    post = post,
                                    active = active,
                                    ids = savedIds
                                )
                            }
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(20.dp))
                }
            }

            HomeBottomBar(
                onNavigate = onNavigate,
                onCreateClick = { showCreateMenu = true }
            )
        }
    }
        if (showCreateMenu) {
        CreateMenuDialog(
            onDismiss = { showCreateMenu = false },
            onSelect = { destination ->
                showCreateMenu = false
                onNavigate(destination)
            }
        )
    }

    selectedStory?.let { story ->
        StoryViewerDialog(
            story = story,
            onDismiss = { selectedStory = null }
        )
    }
}

private fun parseHomeDate(value: String?): Long {
    if (value.isNullOrBlank()) return 0L

    return try {
        Instant.parse(value).toEpochMilli()
    } catch (_: Exception) {
        0L
    }
}

private fun updateHomeRelation(
    post: LiraPost,
    active: Boolean,
    ids: MutableList<String>,
    add: ((Result<LiraPostRelationResult>) -> Unit) -> Unit,
    remove: ((Result<LiraPostRelationResult>) -> Unit) -> Unit
) {
    val key = "${post.liraId}:${post.id}"
    val operation = if (active) add else remove

    operation { result ->
        result.onSuccess { response ->
            if (response.active && key !in ids) {
                ids.add(key)
            }

            if (!response.active) {
                ids.remove(key)
            }
        }
    }
}

private fun updateHomeSave(
    post: LiraPost,
    active: Boolean,
    ids: MutableList<String>
) {
    val key = "${post.liraId}:${post.id}"

    val operation:
        (((Result<LiraPostSaveResult>) -> Unit) -> Unit) =
            if (active) {
            { callback ->
                LiraPostsApi.savePost(
                    post.liraId,
                    post.id,
                    callback
                )
            }
        } else {
            { callback ->
                LiraPostsApi.unsavePost(
                    post.liraId,
                    post.id,
                    callback
                )
            }
        }

    operation { result ->
        result.onSuccess { response ->
            if (response.saved && key !in ids) {
                ids.add(key)
            }

            if (!response.saved) {
                ids.remove(key)
            }
        }
    }
}

@Composable
private fun HomeLoadingState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(27.dp),
            color = HomeBlue,
            strokeWidth = 2.dp
        )

        Text(
            text = "Cargando publicaciones",
            color = HomeGray,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun HomeMessage(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 25.dp, vertical = 42.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            color = HomeGray,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun HomeEmptyFeed(
    selectedFeed: String,
    onExplore: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "✦",
            color = HomeBlue,
            fontSize = 31.sp
        )

        Text(
            text = when (selectedFeed) {
                "Siguiendo" -> "Todavía no hay publicaciones nuevas"
                "Proyectos" -> "Aún no hay proyectos para mostrar"
                else -> "Tu inicio está listo para comenzar"
            },
            color = HomeWhite,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = "Explora LIRA y encuentra cuentas y contenido.",
            color = HomeGray,
            fontSize = 12.sp
        )

        Text(
            text = "Explorar",
            color = HomeBlue,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(HomeBlueSoft)
                .clickable(onClick = onExplore)
                .padding(horizontal = 20.dp, vertical = 9.dp)
        )
    }
}
@Composable
private fun HomeNavigationShortcuts(
    onNavigate: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        HomeShortcut(
            symbol = "▶",
            title = "Videos",
            subtitle = "Ver contenido",
            onClick = { onNavigate("videos") }
        )

        HomeShortcut(
            symbol = "▦",
            title = "Proyectos",
            subtitle = "Ideas y trabajo",
            onClick = { onNavigate("projects") }
        )

        HomeShortcut(
            symbol = "◎",
            title = "Comunidades",
            subtitle = "Grupos LIRA",
            onClick = { onNavigate("group") }
        )
    }
}

@Composable
private fun HomeShortcut(
    symbol: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(15.dp))
            .background(HomeSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(35.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(HomeBlueSoft),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = symbol,
                color = HomeWhite,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = HomeWhite,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = subtitle,
                color = HomeGray,
                fontSize = 10.sp
            )
        }
    }
    }

@Composable
private fun HomeTopBar(
    unreadCount: Int,
    onSearch: () -> Unit,
    onNotifications: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HomeBlack)
            .padding(horizontal = 17.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "⌕",
                color = HomeWhite,
                fontSize = 29.sp,
                modifier = Modifier.clickable(onClick = onSearch)
            )
        }

        Box(
            modifier = Modifier.weight(2f),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "𝙇𝙞𝙧𝙖",
                color = HomeWhite,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onNotifications),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "♡",
                    color = HomeWhite,
                    fontSize = 28.sp
                )

                if (unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(HomeRed)
                            .border(
                                width = 1.dp,
                                color = HomeBlack,
                                shape = CircleShape
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun StoriesSection(
    stories: List<LiraStoryGroup>,
    onOpenStory: (LiraStory) -> Unit,
    onCreateStory: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 9.dp, bottom = 11.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Historias",
                color = HomeWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = "Ver todas",
                color = HomeGray,
                fontSize = 11.sp
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 15.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(15.dp)
        ) {
            StoryItem(
                name = "Tu historia",
                photoUrl = null,
                isOwn = true,
                hasStory = false,
                onClick = onCreateStory
            )

            stories.forEach { group ->
                val latestStory = group.stories.maxByOrNull {
                    parseHomeDate(it.createdAt)
                }

                if (latestStory != null) {
                    StoryItem(
                        name = group.account.displayName.ifBlank {
                            "@${group.account.liraId}"
                        },
                        photoUrl = group.account.photoUrl,
                        isOwn = false,
                        hasStory = true,
                        onClick = {
                            onOpenStory(latestStory)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryItem(
    name: String,
    photoUrl: String?,
    isOwn: Boolean,
    hasStory: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(66.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier.size(62.dp),
            contentAlignment = Alignment.Center
        ) {
            if (hasStory) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF477BDF),
                                    Color(0xFF8A56D9),
                                    Color(0xFFE45D89)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(HomeBlack),
                        contentAlignment = Alignment.Center
                    ) {
                        HomeAvatar(
                            photoUrl = photoUrl,
                            size = 50.dp
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(HomeSurfaceElevated),
                                        contentAlignment = Alignment.Center
                ) {
                    HomeAvatar(
                        photoUrl = photoUrl,
                        size = 52.dp
                    )
                }
            }

            if (isOwn) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(21.dp)
                        .clip(CircleShape)
                        .background(HomeBlue)
                        .border(
                            width = 2.dp,
                            color = HomeBlack,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "+",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Text(
            text = name,
            color = HomeGray,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
@Composable
private fun StoryViewerDialog(
    story: LiraStory,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isVideo = story.mediaType.contains(
        "video",
        ignoreCase = true
    ) || story.contentType.contains(
        "video",
        ignoreCase = true
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HomeSurface,
        titleContentColor = HomeWhite,
        textContentColor = HomeGray,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeAvatar(
                    photoUrl = story.photoUrl,
                    size = 37.dp
                )

                Column {
                    Text(
                        text = story.displayName.ifBlank {
                            "@${story.ownerLiraId}"
                        },
                        color = HomeWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = "Historia",
                        color = HomeGray,
                        fontSize = 10.sp
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isVideo) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(17.dp))
                                                        .background(Color.Black)
                            .clickable {
                                openHomeUrl(context, story.mediaUrl)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "▶",
                                color = HomeWhite,
                                fontSize = 42.sp
                            )

                            Text(
                                text = "Abrir video",
                                color = HomeGray,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    HomeRemoteImage(
                        url = story.mediaUrl,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(17.dp))
                    )
                }

                if (story.caption.isNotBlank()) {
                    Text(
                        text = story.caption,
                        color = HomeWhite,
                        fontSize = 13.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Cerrar",
                    color = HomeBlue
                )
            }
        }
    )
}

@Composable
private fun FeedSelector(
    selectedFeed: String,
    onSelect: (String) -> Unit
) {
    val options = listOf(
        "Para ti",
        "Siguiendo",
        "Proyectos"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HomeBlack)
            .padding(top = 8.dp, bottom = 7.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEach { option ->
                Column(
                    modifier = Modifier
                        .clickable {
                            onSelect(option)
                        }
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = option,
                        color = if (selectedFeed == option) {
                            HomeWhite
                        } else {
                            HomeGray
                        },
                        fontSize = 13.sp,
                        fontWeight = if (selectedFeed == option) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Medium
                        }
                    )

                    Spacer(modifier = Modifier.height(7.dp))

                    Box(
                        modifier = Modifier
                            .width(25.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(
                                if (selectedFeed == option) {
                                    HomeBlue
                                } else {
                                    Color.Transparent
                                }
                            )
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(HomeSurface)
        )
    }
}

@Composable
private fun CreateMenuDialog(
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HomeSurface,
        titleContentColor = HomeWhite,
        textContentColor = HomeGray,
        title = {
            Text(
                text = "Crear en LIRA",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    CreateOptionCard(title = "Publicación", description = "Fotos y contenido", symbol = "▧", gradient = listOf(Color(0xFF8B5CF6), Color(0xFF477BDF)), modifier = Modifier.weight(1f), onClick = { onSelect("create") })
                    CreateOptionCard(title = "Historia", description = "Momentos de 24 h", symbol = "◉", gradient = listOf(Color(0xFFEC4899), Color(0xFFF97316)), modifier = Modifier.weight(1f), onClick = { onSelect("storyCreate") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    CreateOptionCard(title = "Video", description = "Contenido audiovisual", symbol = "▶", gradient = listOf(Color(0xFF0891B2), Color(0xFF2563EB)), modifier = Modifier.weight(1f), onClick = { onSelect("videoCreate") })
                    CreateOptionCard(title = "Sticker", description = "Crear desde galería", symbol = "✦", gradient = listOf(Color(0xFF7C3AED), Color(0xFFDB2777)), modifier = Modifier.weight(1f), onClick = { onSelect("stickers") })
                }
                Text(text = "EXPLORAR LIRA", color = HomeGray, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CreateShortcutCard(title = "Videos", symbol = "▶", modifier = Modifier.weight(1f), onClick = { onSelect("videos") })
                    CreateShortcutCard(title = "Proyectos", symbol = "◇", modifier = Modifier.weight(1f), onClick = { onSelect("projects") })
                    CreateShortcutCard(title = "Comunidades", symbol = "◎", modifier = Modifier.weight(1f), onClick = { onSelect("group") })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "Cerrar", color = HomeGray)
            }
        }
    )
}

@Composable
private fun CreateShortcutCard(
    title: String,
    symbol: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .height(76.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(HomeSurfaceElevated)
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(15.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(text = symbol, color = HomeBlue, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(text = title, color = HomeWhite, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CreateOptionCard(
    title: String,
    description: String,
    symbol: String,
    gradient: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .height(126.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(Brush.linearGradient(gradient))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.19f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = symbol,
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = description,
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PostCard(
    post: LiraPost,
    liked: Boolean,
    reposted: Boolean,
    saved: Boolean,
    onLikeChanged: (Boolean) -> Unit,
    onRepostChanged: (Boolean) -> Unit,
    onSaveChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current

    val comments = remember(post.id) {
        mutableStateListOf<LiraPostComment>()
    }

    var showComments by remember { mutableStateOf(false) }
    var commentsLoading by remember { mutableStateOf(false) }
    var commentsError by remember { mutableStateOf("") }
    var commentText by remember { mutableStateOf("") }
    var sendingComment by remember { mutableStateOf(false) }
    var showVoiceRecorder by remember { mutableStateOf(false) }
    var sendingAudioComment by remember { mutableStateOf(false) }

    var showReport by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("spam") }
    var reportDetails by remember { mutableStateOf("") }
    var reportMessage by remember { mutableStateOf("") }
    var sendingReport by remember { mutableStateOf(false) }

    val isVideo = post.mediaType.contains(
        "video",
        ignoreCase = true
    ) || post.contentType.contains(
        "video",
        ignoreCase = true
    )

    fun loadComments() {
        showComments = true
        commentsLoading = true
        commentsError = ""
        comments.clear()

        LiraPostsApi.getPostComments(
            ownerLiraId = post.liraId,
            postId = post.id
        ) { result ->
            result.onSuccess { data ->
                
