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
                                item {
                    HomeNavigationShortcuts(
                        onNavigate = onNavigate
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
        // Sin acceso independiente a Hablar con LIRA.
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
                            comments.addAll(data.comments)
                commentsLoading = false
            }.onFailure { error ->
                commentsError = error.message
                    ?: "No se pudieron cargar los comentarios."
                commentsLoading = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HomeBlack)
            .padding(bottom = 17.dp)
    ) {
                Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HomeAvatar(
                photoUrl = post.photoUrl,
                size = 40.dp
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = post.displayName.ifBlank {
                        "@${post.liraId}"
                    },
                    color = HomeWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "@${post.liraId}",
                    color = HomeGray,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = "•••",
                color = HomeGray,
                fontSize = 19.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        showReport = true
                        reportMessage = ""
                    }
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            )
        }

        if (post.caption.isNotBlank()) {
            Text(
                text = post.caption,
                color = HomeWhite,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 7.dp
                )
            )
        }

        if (post.mediaUrl.isNotBlank()) {
            if (isVideo) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .background(Color.Black)
                        .clickable {
                            openHomeUrl(context, post.mediaUrl)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Text(
                            text = "▶",
                            color = HomeWhite,
                            fontSize = 42.sp
                        )

                        Text(
                            text = "Reproducir video",
                            color = HomeGray,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                HomeRemoteImage(
                    url = post.mediaUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                )
            }
        }
                LiraInstagramActionBar(
            likesText = (
                post.likesCount + if (liked) 1 else 0
            ).toString(),
            isLiked = liked,
            commentsText = post.commentsCount.toString(),
            sharesText = "",
            repostsText = post.repostsCount.toString(),
            isSaved = saved,
            onLike = { onLikeChanged(!liked) },
            onComment = { loadComments() },
            onShare = { shareHomePost(context, post) },
            onRepost = { onRepostChanged(!reposted) },
            onSave = { onSaveChanged(!saved) }
        )

        

        if (post.commentsCount > 0) {
            Text(
                text = "Ver comentarios",
                color = HomeGray,
                fontSize = 12.sp,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 7.dp)
                    .clickable {
                        loadComments()
                    }
            )
        } else {
            Text(
                text = "Sé el primero en comentar",
                color = HomeGray,
                fontSize = 12.sp,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 7.dp)
                    .clickable {
                        loadComments()
                    }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 5.dp)
                .height(1.dp)
                .background(HomeSurface)
        )
    }
    if (showComments) {
        ModalBottomSheet(
            onDismissRequest = {
                if (!sendingComment && !sendingAudioComment) {
                    showComments = false
                }
            },
            containerColor = HomeSurface,
            contentColor = HomeWhite
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(570.dp)
                    .padding(horizontal = 17.dp)
            ) {
                Text(
                    text = "Comentarios",
                    color = HomeWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(
                        top = 5.dp,
                        bottom = 14.dp
                    )
                )

                when {
                    commentsLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = HomeBlue,
                                strokeWidth = 2.dp
                            )
                        }
                    }

                    commentsError.isNotBlank() -> {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = commentsError,
                                color = HomeGray,
                                fontSize = 12.sp
                            )

                            Text(
                                text = "Reintentar",
                                color = HomeBlue,
                                fontSize = 13.sp,
                                modifier = Modifier.clickable {
                                    loadComments()
                                }
                            )
                        }
                    }
                                        comments.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Text(
                                    text = "○",
                                    color = HomeGray,
                                    fontSize = 28.sp
                                )

                                Text(
                                    text = "Todavía no hay comentarios",
                                    color = HomeWhite,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    text = "Inicia la conversación.",
                                    color = HomeGray,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(15.dp)
                        ) {
                            items(
                                items = comments,
                                key = { it.id }
                            ) { comment ->
                                HomeCommentRow(comment = comment)
                            }
                        }
                    }
                }

                if (showVoiceRecorder) {
                    LiraVoiceNoteRecorder(
                        isSending = sendingAudioComment,
                        onCancel = {
                            if (!sendingAudioComment) {
                                showVoiceRecorder = false
                            }
                        },
                        onSend = { audioBytes, durationMs ->
                            sendingAudioComment = true
                            commentsError = ""

                            LiraPostsApi.createPostAudioComment(
                                ownerLiraId = post.liraId,
                                postId = post.id,
                                audioBytes = audioBytes,
                                contentType = "audio/mp4",
                                durationMs = durationMs
                            ) { result ->
                                result.onSuccess { data ->
                                    comments.add(data.comment)
                                    commentsError = ""
                                    showVoiceRecorder = false
                                }.onFailure { error ->
                                    commentsError = error.message
                                        ?: "No se pudo publicar el audio."
                                }

                                sendingAudioComment = false
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    TextField(
                        value = commentText,
                        onValueChange = {
                            if (it.length <= 1000) {
                                commentText = it
                            }
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text("Escribe un comentario…")
                        },
                        shape = RoundedCornerShape(22.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = HomeBlack,
                            unfocusedContainerColor = HomeBlack,
                            focusedTextColor = HomeWhite,
                            unfocusedTextColor = HomeWhite,
                            focusedPlaceholderColor = HomeGray,
                            unfocusedPlaceholderColor = HomeGray,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = HomeBlue
                        )
                    )

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(HomeBlack)
                            .clickable(
                                enabled = !sendingComment &&
                                    !sendingAudioComment &&
                                    !showVoiceRecorder
                            ) {
                                showVoiceRecorder = true
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        HomeVectorIcon(
                            symbol = "mic",
                            color = HomeWhite,
                                                        size = 20.sp
                        )
                    }

                    TextButton(
                        enabled = commentText.isNotBlank() &&
                            !sendingComment &&
                            !sendingAudioComment,
                        onClick = {
                            sendingComment = true
                            commentsError = ""

                            LiraPostsApi.createPostComment(
                                ownerLiraId = post.liraId,
                                postId = post.id,
                                text = commentText
                            ) { result ->
                                result.onSuccess { data ->
                                    comments.add(data.comment)
                                    commentText = ""
                                    commentsError = ""
                                }.onFailure { error ->
                                    commentsError = error.message
                                        ?: "No se pudo publicar el comentario."
                                }

                                sendingComment = false
                            }
                        }
                    ) {
                        Text(
                            text = if (sendingComment || sendingAudioComment) "…" else "Enviar",
                            color = if (
                                commentText.isNotBlank() &&
                                    !sendingComment &&
                                    !sendingAudioComment
                            ) HomeBlue else HomeGray,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        }
            if (showReport) {
        AlertDialog(
            onDismissRequest = {
                if (!sendingReport) {
                    showReport = false
                }
            },
            containerColor = HomeSurface,
            titleContentColor = HomeWhite,
            textContentColor = HomeGray,
            title = {
                Text(
                    text = "Reportar publicación",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        text = "Selecciona el motivo del reporte.",
                        color = HomeGray,
                        fontSize = 12.sp
                    )

                    val reasons = listOf(
                        "spam" to "Spam",
                        "harassment" to "Acoso o intimidación",
                        "inappropriate" to "Contenido inapropiado",
                        "violence" to "Violencia",
                        "false_information" to "Información falsa",
                        "other" to "Otro motivo"
                    )

                    reasons.forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (reportReason == value) {
                                        HomeBlueSoft
                                    } else {
                                        HomeBlack
                                    }
                                )
                                .clickable {
                                    reportReason = value
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (reportReason == value) {
                                    "●"
                                                                    } else {
                                    "○"
                                },
                                color = HomeBlue,
                                modifier = Modifier.padding(end = 9.dp)
                            )

                            Text(
                                text = label,
                                color = HomeWhite,
                                fontSize = 12.sp
                            )
                        }
                    }

                    TextField(
                        value = reportDetails,
                        onValueChange = {
                            if (it.length <= 500) {
                                reportDetails = it
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("Detalles adicionales (opcional)")
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = HomeBlack,
                            unfocusedContainerColor = HomeBlack,
                            focusedTextColor = HomeWhite,
                            unfocusedTextColor = HomeWhite,
                            focusedPlaceholderColor = HomeGray,
                            unfocusedPlaceholderColor = HomeGray,
                            focusedIndicatorColor = HomeBlue,
                            unfocusedIndicatorColor = Color.Transparent
                        )
                    )

                    if (reportMessage.isNotBlank()) {
                        Text(
                            text = reportMessage,
                            color = HomeRed,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !sendingReport,
                    onClick = {
                        sendingReport = true
                        reportMessage = ""

                        LiraPostsApi.reportPost(
                            ownerLiraId = post.liraId,
                            postId = post.id,
                            reason = reportReason,
                            details = reportDetails
                        ) { result ->
                            result.onSuccess { response ->
                                reportMessage = when {
                                    response.reported ->
                                        "Reporte enviado correctamente."

                                    response.alreadyReported ->
                                        "Ya habías reportado esta publicación."

                                    else ->
                                        "No se pudo confirmar el reporte."
                                }

                                if (
                                    response.reported ||
                                    response.alreadyReported
                                ) {
                                    showReport = false
                                }
                            }.onFailure { error ->
                                reportMessage = error.message
                                    ?: "No se pudo enviar el reporte."
                            }

                            sendingReport = false
                        }
                    }
                ) {
                    Text(
                        text = if (sendingReport) {
                            "Enviando…"
                        } else {
                            "Enviar reporte"
                        },
                        color = HomeBlue
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !sendingReport,
                    onClick = { showReport = false }
                ) {
                    Text(
                        text = "Cancelar",
                        color = HomeGray
                    )
                }
            }
        )
    }
}
@Composable
fun LiraInstagramActionBar(
    likesText: String,
    isLiked: Boolean,
    commentsText: String,
    sharesText: String,
    repostsText: String,
    isSaved: Boolean,
    onLike: () -> Unit,
    onComment: () -> Unit,
    onShare: () -> Unit,
    onRepost: () -> Unit,
    onSave: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onLike() }
            ) {
                HomeVectorIcon(
                    symbol = if (isLiked) "like-active" else "like",
                    color = if (isLiked) Color(0xFFFF3B5C) else Color.White,
                    size = 24.sp
                )
                if (likesText.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(likesText, color = Color.White, fontSize = 14.sp)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onComment() }
            ) {
                HomeVectorIcon("comment", Color.White, 23.sp)
                if (commentsText.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(commentsText, color = Color.White, fontSize = 14.sp)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onShare() }
            ) {
                HomeVectorIcon("share", Color.White, 23.sp)
                if (sharesText.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(sharesText, color = Color.White, fontSize = 14.sp)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onRepost() }
            ) {
                HomeVectorIcon("repost", Color.White, 24.sp)
                if (repostsText.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(repostsText, color = Color.White, fontSize = 14.sp)
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Box(
            modifier = Modifier
                .size(30.dp)
                .clickable { onSave() },
            contentAlignment = Alignment.Center
        ) {
            HomeVectorIcon(
                symbol = if (isSaved) "save-active" else "save",
                color = Color.White,
                size = 22.sp
            )
        }
    }
}
@Composable
private fun HomeActionButton(
    symbol: String,
    count: Int? = null,
    color: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .height(32.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HomeVectorIcon(
            symbol = symbol,
            color = color,
            size = 21.sp
        )

        if (count != null) {
            Text(
                text = count.toString(),
                color = color,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp
            )
        }
    }
}


@Composable
private fun HomeCommentRow(
    comment: LiraPostComment
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HomeAvatar(
            photoUrl = comment.photoUrl,
            size = 36.dp
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = comment.displayName.ifBlank {
                    "@${comment.liraId}"
                },
                color = HomeWhite,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )

            if (
                comment.mediaType == "audio" &&
                !comment.mediaUrl.isNullOrBlank()
            ) {
                LiraPostAudioPlayer(
                    mediaUrl = comment.mediaUrl.orEmpty(),
                    durationMs = comment.durationMs ?: 0L
                )
            } else {
                Text(
                    text = comment.text,
                    color = HomeWhite,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }

            Text(
                text = "Responder",
                color = HomeGray,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun HomeAvatar(
    photoUrl: String?,
    size: androidx.compose.ui.unit.Dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(HomeSurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        if (!photoUrl.isNullOrBlank()) {
            HomeRemoteImage(
                url = photoUrl,
                modifier = Modifier.fillMaxSize(),
                circular = true
            )
        } else {
            Text(
                text = "L",
                color = HomeWhite,
                fontSize = (size.value * 0.38f).sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun HomeVectorIcon(
    symbol: String,
    color: Color,
    size: androidx.compose.ui.unit.TextUnit = 22.sp
) {
    androidx.compose.foundation.Canvas(modifier = Modifier.size(size.value.dp)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.085f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val cx = w / 2f
        val cy = h / 2f
               when (symbol) {
            "home" -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.13f, h * 0.47f)
                    lineTo(cx, h * 0.14f)
                    lineTo(w * 0.87f, h * 0.47f)
                    moveTo(w * 0.25f, h * 0.42f)
                    lineTo(w * 0.25f, h * 0.87f)
                    lineTo(w * 0.75f, h * 0.87f)
                    lineTo(w * 0.75f, h * 0.42f)
                    moveTo(w * 0.43f, h * 0.87f)
                    lineTo(w * 0.43f, h * 0.61f)
                    lineTo(w * 0.57f, h * 0.61f)
                    lineTo(w * 0.57f, h * 0.87f)
                }
                drawPath(path, color, style = stroke)
            }
            "search" -> {
                drawCircle(color = color, radius = w * 0.29f, center = androidx.compose.ui.geometry.Offset(w * 0.43f, h * 0.42f), style = stroke)
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.64f, h * 0.64f), androidx.compose.ui.geometry.Offset(w * 0.88f, h * 0.88f), stroke.width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            "messages" -> {
                drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(w * 0.12f, h * 0.16f), size = androidx.compose.ui.geometry.Size(w * 0.76f, h * 0.62f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.18f), style = stroke)
                val tail = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.31f, h * 0.77f)
                    lineTo(w * 0.22f, h * 0.91f)
                    lineTo(w * 0.51f, h * 0.78f)
                }
                drawPath(tail, color, style = stroke)
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.29f, h * 0.39f), androidx.compose.ui.geometry.Offset(w * 0.71f, h * 0.39f), stroke.width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.29f, h * 0.55f), androidx.compose.ui.geometry.Offset(w * 0.58f, h * 0.55f), stroke.width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            "profile" -> {
                drawCircle(color, w * 0.17f, androidx.compose.ui.geometry.Offset(cx, h * 0.32f), style = stroke)
                drawArc(color, 200f, 140f, false, topLeft = androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.48f), size = androidx.compose.ui.geometry.Size(w * 0.74f, h * 0.58f), style = stroke)
            }
            "mic" -> {
                drawRoundRect(
                    color = color,
                    topLeft = androidx.compose.ui.geometry.Offset(
                        w * 0.36f,
                        h * 0.10f
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.28f,
                        h * 0.48f
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                        w * 0.14f
                    ),
                    style = stroke
                )
                drawArc(
                    color = color,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(
                                            w * 0.20f,
                        h * 0.28f
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.60f,
                        h * 0.56f
                    ),
                    style = stroke
                )
                                                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(cx, h * 0.84f),
                    androidx.compose.ui.geometry.Offset(cx, h * 0.94f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.34f, h * 0.94f),
                    androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.94f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "like", "like-active" -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx, h * 0.88f)
                    cubicTo(w * 0.08f, h * 0.48f, w * 0.10f, h * 0.19f, w * 0.34f, h * 0.19f)
                    cubicTo(w * 0.47f, h * 0.19f, cx, h * 0.34f, cx, h * 0.43f)
                    cubicTo(cx, h * 0.34f, w * 0.69f, h * 0.19f, w * 0.82f, h * 0.19f)
                    cubicTo(w * 1.06f, h * 0.19f, w * 0.92f, h * 0.48f, cx, h * 0.88f)
                }
                if (symbol == "like-active") {
                    drawPath(path, color)
                } else {
                    drawPath(path, color, style = stroke)
                }
            }
            "comment" -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.17f, h * 0.18f)
                    quadraticTo(w * 0.08f, h * 0.18f, w * 0.08f, h * 0.30f)
                    lineTo(w * 0.08f, h * 0.68f)
                    quadraticTo(w * 0.08f, h * 0.80f, w * 0.20f, h * 0.80f)
                    lineTo(w * 0.30f, h * 0.80f)
                    lineTo(w * 0.23f, h * 0.94f)
                    lineTo(w * 0.48f, h * 0.80f)
                    lineTo(w * 0.80f, h * 0.80f)
                    quadraticTo(w * 0.92f, h * 0.80f, w * 0.92f, h * 0.68f)
                    lineTo(w * 0.92f, h * 0.30f)
                    quadraticTo(w * 0.92f, h * 0.18f, w * 0.80f, h * 0.18f)
                    close()
                }
                drawPath(path, color, style = stroke)
            }
            "share" -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    lineTo(w * 0.82f, h * 0.16f)
                    lineTo(w * 0.61f, h * 0.87f)
                    lineTo(w * 0.45f, h * 0.57f)
                    close()
                    moveTo(w * 0.45f, h * 0.57f)
                    lineTo(w * 0.82f, h * 0.16f)
                }
                drawPath(path, color, style = stroke)
            }
            "repost" -> {
                drawArc(
                    color,
                    205f,
                    235f,
                    false,
                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.13f),
                    size = androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.72f),
                    style = stroke
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.43f),
                    androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.16f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.16f),
                    androidx.compose.ui.geometry.Offset(w * 0.40f, h * 0.16f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawArc(
                    color,
                    25f,
                    235f,
                    false,
                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.15f, h * 0.15f),
                    size = androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.72f),
                    style = stroke
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.87f, h * 0.57f),
                    androidx.compose.ui.geometry.Offset(w * 0.87f, h * 0.84f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.87f, h * 0.84f),
                    androidx.compose.ui.geometry.Offset(w * 0.60f, h * 0.84f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "save", "save-active" -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.25f, h * 0.12f)
                    lineTo(w * 0.75f, h * 0.12f)
                    lineTo(w * 0.75f, h * 0.90f)
                    lineTo(cx, h * 0.70f)
                    lineTo(w * 0.25f, h * 0.90f)
                    close()
                }
                if (symbol == "save-active") {
                    drawPath(path, color)
                } else {
                    drawPath(path, color, style = stroke)
                }
            }
            "+" -> {
                drawLine(color, androidx.compose.ui.geometry.Offset(cx, h * 0.18f), androidx.compose.ui.geometry.Offset(cx, h * 0.82f), stroke.width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.18f, cy), androidx.compose.ui.geometry.Offset(w * 0.82f, cy), stroke.width, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

private fun shareHomePost(
    context: Context,
    post: LiraPost
) {
    val content = buildString {
        append(
            post.displayName.ifBlank {
                "@${post.liraId}"
            }
        )

        append(" publicó en LIRA:\n\n")

        if (post.caption.isNotBlank()) {
            append(post.caption)
            append("\n\n")
        }

        if (post.mediaUrl.isNotBlank()) {
            append(post.mediaUrl)
        }
    }

    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, content)
    }

    try {
        context.startActivity(
            Intent.createChooser(
                intent,
                "Compartir publicación"
            )
        )
    } catch (_: Exception) {
        // Android no tiene una aplicación disponible para compartir.
    }
}

private fun openHomeUrl(
    context: Context,
    value: String
) {
        if (value.isBlank()) return

    try {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(value)
        )

        context.startActivity(intent)
    } catch (_: Exception) {
        // No se abre el contenido si no existe una aplicación compatible.
    }
}

@Composable
private fun HomeRemoteImage(
    url: String,
    modifier: Modifier = Modifier,
    circular: Boolean = false
) {
    var bitmap by remember(url) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(url) {
        bitmap = if (url.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                try {
                    URL(url).openStream().use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    val imageModifier = if (circular) {
        modifier.clip(CircleShape)
    } else {
        modifier
    }

    val imageBitmap = bitmap

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap.asImageBitmap(),
            contentDescription = "Imagen",
            modifier = imageModifier,
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            modifier = imageModifier
                .background(
                    Brush.linearGradient(
                        listOf(
                            HomeSurfaceElevated,
                            HomeSurface
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "L",
                color = HomeGray.copy(alpha = 0.65f),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
@Composable
private fun HomeBottomBar(
    onNavigate: (String) -> Unit,
    onCreateClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .background(Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(CircleShape)
                .background(Color(0xFF18181C).copy(alpha = 0.88f))
                .border(
                    1.dp,
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.35f),
                            Color.White.copy(alpha = 0.08f)
                        )
                    ),
                    CircleShape
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            HomeBottomItem(
                symbol = "home",
                selected = true,
                description = "Inicio",
                onClick = { onNavigate("home") }
            )

            HomeBottomItem(
                symbol = "search",
                description = "Explorar",
                onClick = { onNavigate("explore") }
            )

            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Color(0xFF3B82F6))
                    .clickable(onClick = onCreateClick),
                contentAlignment = Alignment.Center
            ) {
                HomeVectorIcon(
                    symbol = "+",
                    color = Color.White,
                    size = 26.sp
                )
            }

            HomeBottomItem(
                symbol = "messages",
                description = "Mensajes",
                onClick = { onNavigate("messages") }
            )

            HomeBottomItem(
                symbol = "profile",
                description = "Perfil",
                onClick = { onNavigate("profile") }
            )
        }
    }
}

@Composable
private fun HomeBottomItem(
    symbol: String,
    selected: Boolean = false,
    description: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(
                if (selected) {
                    Color.White.copy(alpha = 0.08f)
                } else {
                    Color.Transparent
                }
            )
            .then(
                if (selected) {
                    Modifier.border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.45f),
                                Color.White.copy(alpha = 0.14f)
                            )
                        ),
                        CircleShape
                    )
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        HomeVectorIcon(
            symbol = symbol,
            color = if (selected) {
                Color(0xFF00E5FF)
            } else {
                Color(0xFFD4D4D8)
            },
            size = 23.sp
        )
    }
}

            
    symbol: String,
    selected: Boolean = false,
    description: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .size(47.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
                if (selected) {
                    HomeBlueSoft
                } else {
                    Color.Transparent
                }
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        HomeVectorIcon(
            symbol = symbol,
            color = if (selected) {
                HomeWhite
            } else {
                HomeGray
            },
            size = 22.sp
        )
    }
}
