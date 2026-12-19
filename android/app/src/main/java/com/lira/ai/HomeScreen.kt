package com.lira.ai

import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import androidx.compose.foundation.background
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URL
import java.time.Instant
import java.util.concurrent.Executors

private val HomeBlack = Color(0xFF000000)
private val HomeSurface = Color(0xFF17191D)
private val HomeWhite = Color(0xFFF0F1F3)
private val HomeGray = Color(0xFFAEB3BC)
private val HomeBlue = Color(0xFF477BDF)

private val homeImageExecutor = Executors.newFixedThreadPool(3)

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
    var showCreateMenu by remember { mutableStateOf(false) }
    var selectedStory by remember { mutableStateOf<LiraStory?>(null) }

    LaunchedEffect(Unit) {
        LiraAccountsApi.getProfile { result ->
            result.onSuccess { profileResult ->
                val profile = profileResult.profile
                if (profileResult.exists && profile != null) {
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
                                        val merged = (posts.toList() + data.posts)
                                            .distinctBy { "${it.liraId}:${it.id}" }
                                            .sortedByDescending {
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
                            likedIds.addAll(data.posts.map { "${it.liraId}:${it.id}" })
                        }
                    }

                    LiraPostsApi.getRepostedPosts(profile.liraId) { result ->
                        result.onSuccess { data ->
                            repostedIds.clear()
                            repostedIds.addAll(data.posts.map { "${it.liraId}:${it.id}" })
                        }
                    }

                    LiraPostsApi.getSavedPosts { result ->
                        result.onSuccess { data ->
                            savedIds.clear()
                            savedIds.addAll(data.posts.map { "${it.liraId}:${it.id}" })
                        }
                    }
                } else {
                    loadError = "No se encontró el perfil de esta cuenta."
                    loading = false
                }
            }.onFailure { error ->
                loadError = error.message ?: "No se pudo cargar el perfil."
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
    }

    val visiblePosts = when (selectedFeed) {
        "Siguiendo" -> posts.filter {
            it.liraId != currentLiraId
        }
        "Proyectos" -> posts.filter {
            it.contentType.equals("project", ignoreCase = true)
        }
        else -> posts.toList()
    }.sortedByDescending { parseHomeDate(it.createdAt) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = HomeBlack
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            HomeTopBar(
                onSearch = { onNavigate("explore") },
                onNotifications = { onNavigate("notifications") }
            )

            HomeQuickNavigation(
                onNavigate = onNavigate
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
                        HomeMessage("Cargando publicaciones…")
                    }
                } else if (loadError.isNotBlank() && posts.isEmpty()) {
                    item {
                        HomeMessage(loadError)
                    }
                } else if (visiblePosts.isEmpty()) {
                    item {
                        HomeMessage("Todavía no hay publicaciones en esta sección.")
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
                                    add = { LiraPostsApi.likePost(post.liraId, post.id, it) },
                                    remove = { LiraPostsApi.unlikePost(post.liraId, post.id, it) }
                                )
                            },
                            onRepostChanged = { active ->
                                updateHomeRelation(
                                    post = post,
                                    active = active,
                                    ids = repostedIds,
                                    add = { LiraPostsApi.repostPost(post.liraId, post.id, it) },
                                    remove = { LiraPostsApi.unrepostPost(post.liraId, post.id, it) }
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

                item { Spacer(modifier = Modifier.height(18.dp)) }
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
@Composable
private fun HomeQuickNavigation(
    onNavigate: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val shortcuts = listOf(
            Triple("▶", "Videos", "videos"),
            Triple("▦", "Proyectos", "projects"),
            Triple("◎", "Comunidades", "group")
        )

        shortcuts.forEach { (symbol, label, destination) ->
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(13.dp))
                    .background(HomeSurface)
                    .clickable {
                        onNavigate(destination)
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = symbol,
                    color = HomeWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Text(
                    text = label,
                    color = HomeGray,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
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
        result.onSuccess {
            if (it.active && key !in ids) ids.add(key)
            if (!it.active) ids.remove(key)
        }
    }
}

private fun updateHomeSave(
    post: LiraPost,
    active: Boolean,
    ids: MutableList<String>
) {
    val key = "${post.liraId}:${post.id}"
    val operation: (((Result<LiraPostSaveResult>) -> Unit) -> Unit) =
        if (active) {
            { callback -> LiraPostsApi.savePost(post.liraId, post.id, callback) }
        } else {
            { callback -> LiraPostsApi.unsavePost(post.liraId, post.id, callback) }
        }

    operation { result ->
        result.onSuccess {
            if (it.saved && key !in ids) ids.add(key)
            if (!it.saved) ids.remove(key)
        }
    }
}

@Composable
private fun HomeMessage(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 45.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            color = HomeGray,
            fontSize = 14.sp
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
                text = "Crear",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CreateOptionCard(
                        title = "Publicación",
                        description = "Fotos y contenido",
                        symbol = "▧",
                        gradient = listOf(
                            Color(0xFFEC4899),
                            Color(0xFF8B5CF6)
                        ),
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect("create") }
                    )
                    CreateOptionCard(
                        title = "Historia",
                        description = "Momentos de 24 h",
                        symbol = "◉",
                        gradient = listOf(
                            Color(0xFFF97316),
                            Color(0xFFEC4899)
                        ),
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect("storyCreate") }
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CreateOptionCard(
                        title = "Video",
                        description = "Contenido audiovisual",
                        symbol = "▶",
                        gradient = listOf(
                            Color(0xFF0891B2),
                            Color(0xFF2563EB)
                        ),
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect("videoCreate") }
                    )
                    CreateOptionCard(
                        title = "Sticker",
                        description = "Crear desde galería",
                        symbol = "✦",
                        gradient = listOf(
                            Color(0xFF7C3AED),
                            Color(0xFFDB2777)
                        ),
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect("stickers") }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar", color = HomeGray)
            }
        }
    )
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
            .height(132.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(Brush.linearGradient(gradient))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = symbol,
                color = Color.White,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Column {
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = description,
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 10.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
@Composable
private fun HomeTopBar(
    onSearch: () -> Unit,
    onNotifications: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onSearch),
            contentAlignment = Alignment.CenterStart
        ) {
            Text("⌕", color = HomeWhite, fontSize = 27.sp)
        }

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "𝑳𝑰𝑹𝑨",
                color = HomeWhite,
                fontSize = 21.sp
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onNotifications),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text("♡", color = HomeWhite, fontSize = 26.sp)
        }
    }
}

@Composable
private fun StoriesSection(
    stories: List<LiraStoryGroup>,
    onOpenStory: (LiraStory) -> Unit,
    onCreateStory: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
        StoryItem(
            name = "Tu historia",
            photoUrl = null,
            isOwn = true,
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
                    onClick = { onOpenStory(latestStory) }
                )
            }
        }
    }
}

@Composable
private fun StoryItem(
    name: String,
    photoUrl: String?,
    isOwn: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(68.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF41444B),
                            Color(0xFF202329)
                        )
                    )
                )
                .padding(3.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(HomeSurface),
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
                        text = if (isOwn) "+" else name.take(1).uppercase(),
                        color = HomeWhite,
                        fontSize = if (isOwn) 30.sp else 21.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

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

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HomeSurface,
        titleContentColor = HomeWhite,
        textContentColor = HomeGray,
        title = {
            Text(
                text = story.displayName.ifBlank {
                    "@${story.ownerLiraId}"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (story.mediaType.startsWith("image")) {
                    HomeRemoteImage(
                        url = story.mediaUrl,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                } else {
                    Text(
                        text = "Historia de video",
                        color = HomeWhite,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(HomeBlack)
                            .clickable {
                                openHomeUrl(context, story.mediaUrl)
                            }
                            .padding(28.dp)
                    )
                }

                if (story.caption.isNotBlank()) {
                    Text(
                        text = story.caption,
                        color = HomeWhite,
                        fontSize = 14.sp
                    )
                }

                Text(
                    text = "${story.viewsCount} visualizaciones",
                    color = HomeGray,
                    fontSize = 12.sp
                )

                TextButton(
                    onClick = {
                        openHomeUrl(context, story.mediaUrl)
                    }
                ) {
                    Text("Abrir contenido", color = HomeBlue)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar", color = HomeWhite)
            }
        }
    )
}

@Composable
private fun FeedSelector(
    selectedFeed: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        listOf("Para ti", "Siguiendo", "Proyectos").forEach { option ->
            Text(
                text = option,
                color = if (selectedFeed == option) HomeWhite else HomeGray,
                fontSize = 15.sp,
                fontWeight = if (selectedFeed == option) {
                    FontWeight.Bold
                } else {
                    FontWeight.Normal
                },
                modifier = Modifier.clickable {
                    onSelect(option)
                }
            )
        }
    }
}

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

    var menuExpanded by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var commentText by remember { mutableStateOf("") }
    var reportReason by remember { mutableStateOf("spam") }
    var reportDetails by remember { mutableStateOf("") }
    var commentsLoading by remember { mutableStateOf(false) }
    var commentsError by remember { mutableStateOf("") }
    var reportMessage by remember { mutableStateOf("") }
    var sendingComment by remember { mutableStateOf(false) }
    var sendingReport by remember { mutableStateOf(false) }

    val comments = remember {
        mutableStateListOf<LiraPostComment>()
    }

    val displayName = post.displayName.ifBlank {
        "@${post.liraId}"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(HomeSurface),
                contentAlignment = Alignment.Center
            ) {
                if (!post.photoUrl.isNullOrBlank()) {
                    HomeRemoteImage(
                        url = post.photoUrl,
                        modifier = Modifier.fillMaxSize(),
                        circular = true
                    )
                } else {
                    Text(
                        text = displayName.take(1).uppercase(),
                        color = HomeWhite,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 11.dp)
            ) {
                Text(
                    text = displayName,
                    color = HomeWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "@${post.liraId}",
                    color = HomeGray,
                    fontSize = 11.sp
                )
            }

            Box {
                Text(
                    text = "•••",
                    color = HomeWhite,
                    fontSize = 22.sp,
                    modifier = Modifier.clickable {
                        menuExpanded = true
                    }
                )

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = HomeSurface
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (saved) "Quitar de guardados"
                                else "Guardar publicación",
                                color = HomeWhite
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onSaveChanged(!saved)
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text(
                                if (reposted) "Quitar reposteo"
                                else "Repostear",
                                color = HomeWhite
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRepostChanged(!reposted)
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text("Compartir", color = HomeWhite)
                        },
                        onClick = {
                            menuExpanded = false
                            shareHomePost(context, post)
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text("Reportar", color = HomeWhite)
                        },
                        onClick = {
                            menuExpanded = false
                            showReport = true
                            reportMessage = ""
                        }
                    )
                }
            }
        }
                                        if (saved) "Quitar de guardados"
                                else "Guardar publicación",
                                color = HomeWhite
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onSaveChanged(!saved)
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text(
                                if (reposted) "Quitar reposteo"
                                else "Repostear",
                                color = HomeWhite
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRepostChanged(!reposted)
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text("Compartir", color = HomeWhite)
                        },
                        onClick = {
                            menuExpanded = false
                            shareHomePost(context, post)
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text("Reportar", color = HomeWhite)
                        },
                        onClick = {
                            menuExpanded = false
                            showReport = true
                            reportMessage = ""
                        }
                    )
                }
            }
        }
                Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF292C32),
                            Color(0xFF101114),
                            Color(0xFF202329)
                        )
                    )
                )
                .clickable {
                    openHomeUrl(context, post.mediaUrl)
                },
            contentAlignment = Alignment.Center
        ) {
            if (post.mediaType.startsWith("image") ||
                post.contentType.startsWith("image")
            ) {
                HomeRemoteImage(
                    url = post.mediaUrl,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "▶",
                        color = HomeWhite,
                        fontSize = 38.sp
                    )
                    Text(
                        text = "Abrir video",
                        color = HomeGray,
                        fontSize = 13.sp
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(19.dp)
        ) {
            Text(
                text = if (liked) "♥" else "♡",
                color = if (liked) {
                    Color(0xFFFF4D67)
                } else {
                    HomeWhite
                },
                fontSize = 28.sp,
                modifier = Modifier.clickable {
                    onLikeChanged(!liked)
                }
            )

            Text(
                text = "○",
                color = HomeWhite,
                fontSize = 25.sp,
                modifier = Modifier.clickable {
                    showComments = true
                    commentsLoading = true
                    commentsError = ""
                    LiraPostsApi.getPostComments(
                        ownerLiraId = post.liraId,
                        postId = post.id
                    ) { result ->
                        result.onSuccess { data ->
                            comments.clear()
                            comments.addAll(data.comments)
                            commentsLoading = false
                        }.onFailure { error ->
                            commentsError = error.message
                                ?: "No se pudieron cargar los comentarios."
                            commentsLoading = false
                        }
                    }
                }
            )

            Text(
                text = "➤",
                color = HomeWhite,
                fontSize = 23.sp,
                modifier = Modifier.clickable {
                    shareHomePost(context, post)
                }
            )

            Text(
                text = if (reposted) "⟳" else "↻",
                color = if (reposted) HomeBlue else HomeWhite,
                fontSize = 25.sp,
                modifier = Modifier.clickable {
                    onRepostChanged(!reposted)
                }
            )

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = if (saved) "▣" else "▢",
                color = if (saved) HomeBlue else HomeWhite,
                fontSize = 25.sp,
                modifier = Modifier.clickable {
                    onSaveChanged(!saved)
                }
            )
        }

        Text(
            text = "${post.likesCount + if (liked) 1 else 0} Me gusta",
            color = HomeWhite,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 17.dp)
        )

        if (post.caption.isNotBlank()) {
            Text(
                text = post.caption,
                color = HomeWhite,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(
                    horizontal = 17.dp,
                    vertical = 7.dp
                )
            )
        }

        Text(
            text = "${post.commentsCount} comentarios",
            color = HomeGray,
            fontSize = 12.sp,
            modifier = Modifier
                .padding(horizontal = 17.dp)
                .clickable {
                    showComments = true
                    commentsLoading = true
                    commentsError = ""
                    LiraPostsApi.getPostComments(
                        post.liraId,
                        post.id
                    ) { result ->
                        result.onSuccess { data ->
                            comments.clear()
                            comments.addAll(data.comments)
                            commentsLoading = false
                        }.onFailure { error ->
                            commentsError = error.message
                                ?: "No se pudieron cargar los comentarios."
                            commentsLoading = false
                        }
                    }
                }
        )
    }

    if (showComments) {
        AlertDialog(
            onDismissRequest = {
                if (!sendingComment) showComments = false
            },
            containerColor = HomeSurface,
            titleContentColor = HomeWhite,
            textContentColor = HomeGray,
            title = {
                Text("Comentarios")
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when {
                        commentsLoading -> {
                            Text("Cargando comentarios…")
                        }
                        commentsError.isNotBlank() -> {
                            Text(
                                text = commentsError,
                                color = Color(0xFFFF7777)
                            )
                        }
                        comments.isEmpty() -> {
                            Text("Todavía no hay comentarios.")
                        }
                    }

                    comments.forEach { comment ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(HomeBlack)
                                .padding(10.dp)
                        ) {
                            Text(
                                text = comment.displayName.ifBlank {
                                    "@${comment.liraId}"
                                },
                                color = HomeWhite,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = comment.text,
                                color = HomeGray,
                                fontSize = 13.sp
                            )
                        }
                    }

                    TextField(
                        value = commentText,
                        onValueChange = {
                            if (it.length <= 1000) commentText = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("Escribe un comentario…")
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
                }
            },
            confirmButton = {
                TextButton(
                    enabled = commentText.isNotBlank() &&
                        !sendingComment,
                    onClick = {
                        sendingComment = true
                        LiraPostsApi.createPostComment(
                            ownerLiraId = post.liraId,
                                                        postId = post.id,
                            text = commentText
                        ) { result ->
                            result.onSuccess { data ->
                                comments.add(data.comment)
                                commentText = ""
                            }.onFailure { error ->
                                commentsError = error.message
                                    ?: "No se pudo publicar el comentario."
                            }
                            sendingComment = false
                        }
                    }
                ) {
                    Text(
                        if (sendingComment) "Enviando…" else "Enviar",
                        color = HomeBlue
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showComments = false }
                ) {
                    Text("Cerrar", color = HomeGray)
                }
            }
        )
    }

    if (showReport) {
        AlertDialog(
            onDismissRequest = {
                if (!sendingReport) showReport = false
            },
            containerColor = HomeSurface,
            titleContentColor = HomeWhite,
            textContentColor = HomeGray,
            title = {
                Text("Reportar publicación")
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Selecciona el motivo del reporte.",
                        color = HomeGray,
                        fontSize = 13.sp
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
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (reportReason == value) {
                                        Color(0xFF252B36)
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
                                text = if (reportReason == value) "●" else "○",
                                color = HomeBlue,
                                modifier = Modifier.padding(end = 9.dp)
                            )
                            Text(
                                text = label,
                                color = HomeWhite,
                                fontSize = 13.sp
                            )
                        }
                    }

                    TextField(
                        value = reportDetails,
                        onValueChange = {
                            if (it.length <= 500) reportDetails = it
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
                            color = Color(0xFFFF7777),
                            fontSize = 12.sp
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
                                reportMessage = if (response.reported) {
                                    "Reporte enviado correctamente."
                                } else if (response.alreadyReported) {
                                    "Ya habías reportado esta publicación."
                                } else {
                                    "No se pudo confirmar el reporte."
                                }

                                if (response.reported ||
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
                        if (sendingReport) "Enviando…" else "Enviar reporte",
                        color = HomeBlue
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showReport = false },
                    enabled = !sendingReport
                ) {
                    Text("Cancelar", color = HomeGray)
                }
            }
        )
    }
}

private fun shareHomePost(
    context: android.content.Context,
    post: LiraPost
) {
    val text = buildString {
        append(post.displayName.ifBlank { "@${post.liraId}" })
        append(" publicó en LIRA:\n\n")
        if (post.caption.isNotBlank()) {
            append(post.caption)
            append("\n\n")
        }
        append(post.mediaUrl)
    }

    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }

    context.startActivity(
        Intent.createChooser(intent, "Compartir publicación")
    )
}

private fun openHomeUrl(
    context: android.content.Context,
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
        // No se abre contenido cuando Android no encuentra una aplicación compatible.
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
        if (url.isNotBlank()) {
            homeImageExecutor.execute {
                try {
                    val loaded = URL(url).openStream().use {
                        BitmapFactory.decodeStream(it)
                    }
                    bitmap = loaded
                } catch (_: Exception) {
                    bitmap = null
                }
            }
        }
    }

    AndroidView(
        modifier = if (circular) {
            modifier.clip(CircleShape)
        } else {
            modifier
        },
        factory = { context ->
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(android.graphics.Color.DKGRAY)
            }
        },
        update = { imageView ->
            imageView.setImageBitmap(bitmap)
        }
    )
}

@Composable
private fun HomeBottomBar(
    onNavigate: (String) -> Unit,
    onCreateClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .background(HomeBlack)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF17191D))
                .padding(horizontal = 5.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomItem("⌂", true) {
                onNavigate("home")
            }

            BottomItem("⌕") {
                onNavigate("explore")
            }

            BottomItem("+") {
                onCreateClick()
            }

            BottomItem("✉") {
                onNavigate("messages")
            }

            BottomItem("◯") {
                onNavigate("profile")
                            }
        }
    }
}

@Composable
private fun BottomItem(
    symbol: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) Color(0xFF30343B)
                else Color.Transparent
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            color = if (selected) HomeWhite else HomeGray,
            fontSize = 25.sp,
            fontWeight = FontWeight.Normal
        )
    }
}
                            
