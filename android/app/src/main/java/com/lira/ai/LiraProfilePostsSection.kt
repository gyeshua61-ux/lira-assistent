
package com.lira.ai

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL

private val PostsWhite = Color(0xFFF0F1F3)
private val PostsMuted = Color(0xFFAEB3BC)
private val PostsSurface = Color(0xFF191B20)
private val PostsSurfaceRaised = Color(0xFF22252B)
private val postsMainHandler = Handler(Looper.getMainLooper())

private enum class ProfilePostsTab(
    val label: String
) {
    PUBLICATIONS("Publicaciones"),
    REPOSTS("Reposteos"),
    LIKES("Me gusta")
}

@Composable
fun LiraProfilePostsSection(
    liraId: String,
    onStatsChanged: () -> Unit
) {
    val context = LocalContext.current

    var selectedTab by remember(liraId) {
        mutableStateOf(ProfilePostsTab.PUBLICATIONS)
    }

    var posts by remember(liraId) {
        mutableStateOf<List<LiraPost>>(emptyList())
    }

    var total by remember(liraId) {
        mutableIntStateOf(0)
    }

    var isLoading by remember(liraId) {
        mutableStateOf(true)
    }

    var isUploading by remember {
        mutableStateOf(false)
    }

    var selectedUri by remember {
        mutableStateOf<Uri?>(null)
    }

    var selectedType by remember {
        mutableStateOf("")
    }

    var caption by remember {
        mutableStateOf("")
    }

    var uploadError by remember {
        mutableStateOf("")
    }

    var listError by remember {
        mutableStateOf("")
    }

    var refreshKey by remember(liraId) {
        mutableIntStateOf(0)
    }

    var activeRequestId by remember(liraId) {
        mutableIntStateOf(0)
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            selectedType = context.contentResolver.getType(uri)
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase()
                .orEmpty()

            uploadError = ""
        }
    }

    LaunchedEffect(
        liraId,
        selectedTab,
        refreshKey
    ) {
        activeRequestId += 1

        val requestId = activeRequestId
        val requestedTab = selectedTab

        isLoading = true
        listError = ""

        val callback: (Result<LiraPostsResult>) -> Unit = { result ->
            if (requestId == activeRequestId) {
                result.fold(
                    onSuccess = { response ->
                        posts = response.posts
                        total = response.total
                        isLoading = false
                        listError = ""
                    },
                    onFailure = { error ->
                        isLoading = false
                        listError = error.localizedMessage
                            ?: "No se pudo cargar esta sección."
                    }
                )
            }
        }

        when (requestedTab) {
            ProfilePostsTab.PUBLICATIONS -> {
                LiraPostsApi.getProfilePosts(
                    liraId,
                    callback
                )
            }

            ProfilePostsTab.REPOSTS -> {
                LiraPostsApi.getRepostedPosts(
                    liraId,
                    callback
                )
            }

            ProfilePostsTab.LIKES -> {
                LiraPostsApi.getLikedPosts(
                    liraId,
                    callback
                )
            }
        }
    }

    fun publishSelectedMedia() {
        val uri = selectedUri ?: return

        if (isUploading) return

        if (selectedType.isBlank()) {
            uploadError = "No se pudo identificar el formato del archivo."
            return
        }

        isUploading = true
        uploadError = ""

        Thread {
            try {
                val bytes = context.contentResolver
                    .openInputStream(uri)
                    ?.use { it.readBytes() }
                    ?: throw IllegalArgumentException(
                        "No se pudo leer el archivo seleccionado."
                    )

                LiraPostsApi.createPost(
                    fileBytes = bytes,
                    contentType = selectedType,
                    caption = caption
                ) { result ->
                    postsMainHandler.post {
                        isUploading = false

                        result.fold(
                            onSuccess = {
                                selectedUri = null
                                selectedType = ""
                                caption = ""
                                selectedTab = ProfilePostsTab.PUBLICATIONS
                                refreshKey += 1
                                uploadError = ""
                                onStatsChanged()
                            },
                            onFailure = { error ->
                                uploadError = error.localizedMessage
                                    ?: "No se pudo publicar el contenido."
                            }
                        )
                    }
                }
            } catch (error: Exception) {
                postsMainHandler.post {
                    isUploading = false
                    uploadError = error.localizedMessage
                        ?: "No se pudo procesar el archivo."
                }
            }
        }.start()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        HorizontalDivider(
            color = PostsMuted.copy(alpha = 0.28f)
        )

        Spacer(
            modifier = Modifier.height(22.dp)
        )

        Text(
            text = "Crear publicación",
            color = PostsWhite,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(
            modifier = Modifier.height(12.dp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = PostsSurface
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Text(
                    text = "Comparte algo nuevo",
                    color = PostsWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )

                Spacer(
                    modifier = Modifier.height(12.dp)
                )

                OutlinedButton(
                    onClick = {
                        mediaPicker.launch(
                            PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageAndVideo
                            )
                        )
                    },
                    enabled = !isUploading,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = PostsWhite
                    )
                ) {
                    Text(
                        if (selectedUri == null) {
                            "Seleccionar foto o video"
                        } else {
                            "Cambiar archivo seleccionado"
                        }
                    )
                }

                if (selectedUri != null) {
                    Spacer(
                        modifier = Modifier.height(8.dp)
                    )

                    Surface(
                        color = PostsSurfaceRaised,
                        shape = RoundedCornerShape(9.dp)
                    ) {
                        Text(
                            text = selectedUri?.lastPathSegment
                                ?: "Archivo multimedia seleccionado",
                            color = PostsMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(
                                horizontal = 10.dp,
                                vertical = 8.dp
                            )
                        )
                    }
                }

                Spacer(
                    modifier = Modifier.height(12.dp)
                )

                OutlinedTextField(
                    value = caption,
                    onValueChange = {
                        if (it.length <= 2200) {
                            caption = it
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text("Descripción")
                    },
                    placeholder = {
                        Text("Escribe algo sobre esta publicación")
                    },
                    minLines = 2,
                    maxLines = 5,
                    enabled = !isUploading,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = PostsWhite,
                        unfocusedTextColor = PostsWhite,
                        focusedBorderColor = PostsWhite.copy(alpha = 0.65f),
                        unfocusedBorderColor = PostsMuted.copy(alpha = 0.30f),
                        focusedLabelColor = PostsWhite,
                        unfocusedLabelColor = PostsMuted,
                        cursorColor = PostsWhite
                    )
                )

                Spacer(
                    modifier = Modifier.height(6.dp)
                )

                Text(
                    text = "${caption.length}/2200",
                    color = PostsMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.End)
                )

                if (uploadError.isNotBlank()) {
                    Spacer(
                        modifier = Modifier.height(8.dp)
                    )

                    Text(
                        text = uploadError,
                        color = Color(0xFFFF7777),
                        fontSize = 12.sp
                    )
                }

                Spacer(
                    modifier = Modifier.height(12.dp)
                )

                Button(
                    onClick = {
                        publishSelectedMedia()
                    },
                    enabled = selectedUri != null && !isUploading,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PostsWhite,
                        contentColor = Color.Black,
                        disabledContainerColor = PostsMuted.copy(alpha = 0.20f),
                        disabledContentColor = PostsMuted
                    )
                ) {
                    Text(
                        text = if (isUploading) {
                            "Publicando..."
                        } else {
                            "Publicar"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(
            modifier = Modifier.height(28.dp)
        )
        
        Text(
            text = "Tu actividad",
            color = PostsWhite,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(
            modifier = Modifier.height(10.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PostsTabButton(
                label = ProfilePostsTab.PUBLICATIONS.label,
                selected = selectedTab == ProfilePostsTab.PUBLICATIONS,
                modifier = Modifier.weight(1f)
            ) {
                selectedTab = ProfilePostsTab.PUBLICATIONS
            }

            PostsTabButton(
                label = ProfilePostsTab.REPOSTS.label,
                selected = selectedTab == ProfilePostsTab.REPOSTS,
                modifier = Modifier.weight(1f)
            ) {
                selectedTab = ProfilePostsTab.REPOSTS
            }

            PostsTabButton(
                label = ProfilePostsTab.LIKES.label,
                selected = selectedTab == ProfilePostsTab.LIKES,
                modifier = Modifier.weight(1f)
            ) {
                selectedTab = ProfilePostsTab.LIKES
            }
        }

        HorizontalDivider(
            color = PostsMuted.copy(alpha = 0.22f)
        )

        Spacer(
            modifier = Modifier.height(14.dp)
        )

        if (!isLoading && listError.isBlank()) {
            Text(
                text = "$total elementos",
                color = PostsMuted,
                fontSize = 12.sp
            )

            Spacer(
                modifier = Modifier.height(12.dp)
            )
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 34.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = PostsWhite,
                        strokeWidth = 2.dp
                    )
                }
            }

            listError.isNotBlank() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = listError,
                        color = PostsMuted,
                        fontSize = 13.sp
                    )

                    Spacer(
                        modifier = Modifier.height(10.dp)
                    )

                    TextButton(
                        onClick = {
                            refreshKey += 1
                        }
                    ) {
                        Text(
                            text = "Reintentar",
                            color = PostsWhite
                        )
                    }
                }
            }

            posts.isEmpty() -> {
                EmptyPostsTab(
                    tab = selectedTab
                )
            }

            else -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    posts.forEach { post ->
                        ProfilePostCard(
                            post = post
                        )
                    }
                }
            }
        }

        Spacer(
            modifier = Modifier.height(28.dp)
        )
    }
}

@Composable
private fun PostsTabButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(
                horizontal = 2.dp,
                vertical = 10.dp
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = if (selected) PostsWhite else PostsMuted,
            fontSize = 12.sp,
            fontWeight = if (selected) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            },
            maxLines = 1
        )

        Spacer(
            modifier = Modifier.height(10.dp)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    color = if (selected) {
                        PostsWhite
                    } else {
                        Color.Transparent
                    },
                    shape = RoundedCornerShape(2.dp)
                )
        )
    }
}

@Composable
private fun EmptyPostsTab(
    tab: ProfilePostsTab
) {
    val message = when (tab) {
        ProfilePostsTab.PUBLICATIONS ->
            "Todavía no has publicado fotos ni videos."

        ProfilePostsTab.REPOSTS ->
            "Todavía no tienes publicaciones reposteadas."

        ProfilePostsTab.LIKES ->
            "Todavía no tienes publicaciones marcadas con Me gusta."
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = message,
            color = PostsMuted,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun ProfilePostCard(
    post: LiraPost
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = PostsSurface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = post.displayName.ifBlank {
                        post.liraId
                    },
                    color = PostsWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(
                    modifier = Modifier.height(2.dp)
                )

                Text(
                    text = "@${post.liraId.removePrefix("@")}",
                    color = PostsMuted,
                    fontSize = 12.sp
                )
            }

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            if (post.mediaType.equals("video", ignoreCase = true)) {
                LiraProfileCoverVideo(
                    url = post.mediaUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                )
            } else {
                LiraPostImage(
                    url = post.mediaUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                )
            }

            if (post.caption.isNotBlank()) {
                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                Text(
                    text = post.caption,
                    color = PostsWhite,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            HorizontalDivider(
                color = PostsMuted.copy(alpha = 0.18f)
            )

            Spacer(
                modifier = Modifier.height(10.dp)
            )

            Text(
                text = "Me gusta ${post.likesCount}   ·   Reposteos ${post.repostsCount}",
                color = PostsMuted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun LiraPostImage(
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
                val loaded = URL(url).openStream().use {
                    BitmapFactory.decodeStream(it)
                }

                postsMainHandler.post {
                    bitmap = loaded?.asImageBitmap()
                    failed = loaded == null
                }
            } catch (_: Exception) {
                postsMainHandler.post {
                    bitmap = null
                    failed = true
                }
            }
        }.start()
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(PostsSurfaceRaised),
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
                    text = "No se pudo cargar la imagen",
                    color = PostsMuted,
                    fontSize = 12.sp
                )
            }

            else -> {
                CircularProgressIndicator(
                    color = PostsMuted,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}


