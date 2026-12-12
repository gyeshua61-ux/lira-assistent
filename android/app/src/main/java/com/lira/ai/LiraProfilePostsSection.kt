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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL

private val PostsWhite = Color(0xFFF0F1F3)
private val PostsMuted = Color(0xFFAEB3BC)
private val PostsSurface = Color(0xFF191B20)
private val postsMainHandler = Handler(Looper.getMainLooper())

@Composable
fun LiraProfilePostsSection(
    liraId: String,
    onStatsChanged: () -> Unit
) {
    val context = LocalContext.current
    var posts by remember(liraId) { mutableStateOf<List<LiraPost>>(emptyList()) }
    var isLoading by remember(liraId) { mutableStateOf(true) }
    var isUploading by remember { mutableStateOf(false) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedType by remember { mutableStateOf("") }
    var caption by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var refreshKey by remember(liraId) { mutableIntStateOf(0) }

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
            errorMessage = ""
        }
    }

    LaunchedEffect(liraId, refreshKey) {
        isLoading = true
        LiraPostsApi.getProfilePosts(liraId) { result ->
            result.fold(
                onSuccess = { response ->
                    posts = response.posts
                    isLoading = false
                    errorMessage = ""
                },
                onFailure = { error ->
                    isLoading = false
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las publicaciones."
                }
            )
        }
    }

    fun publishSelectedMedia() {
        val uri = selectedUri ?: return
        if (isUploading) return

        if (selectedType.isBlank()) {
            errorMessage = "No se pudo identificar el formato del archivo."
            return
        }

        isUploading = true
        errorMessage = ""

        Thread {
            try {
                val bytes = context.contentResolver.openInputStream(uri)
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
                                refreshKey++
                                onStatsChanged()
                            },
                            onFailure = { error ->
                                errorMessage = error.localizedMessage
                                    ?: "No se pudo publicar el contenido."
                            }
                        )
                    }
                }
            } catch (error: Exception) {
                postsMainHandler.post {
                    isUploading = false
                    errorMessage = error.localizedMessage
                        ?: "No se pudo procesar el archivo."
                }
            }
        }.start()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        HorizontalDivider(color = PostsMuted.copy(alpha = 0.35f))
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Crear publicación",
            color = PostsWhite,
            fontSize = 18.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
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
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                if (selectedUri == null) "Seleccionar foto o video"
                else "Cambiar archivo seleccionado"
            )
        }

        if (selectedUri != null) {
            Text(
                text = "Archivo seleccionado: ${selectedUri?.lastPathSegment ?: "Multimedia"}",
                color = PostsMuted,
                fontSize = 12.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = caption,
            onValueChange = {
                if (it.length <= 2200) caption = it
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Descripción") },
            placeholder = { Text("Escribe algo sobre esta publicación") },
            minLines = 2,
            maxLines = 5,
            enabled = !isUploading,
            shape = RoundedCornerShape(12.dp)
        )
        Text(
            text = "${caption.length}/2200",
            color = PostsMuted,
            fontSize = 11.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { publishSelectedMedia() },
                      enabled = selectedUri != null && !isUploading,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PostsWhite,
                contentColor = Color.Black
            )
        ) {
            Text(if (isUploading) "Publicando..." else "Publicar")
        }

        if (errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(errorMessage, color = Color(0xFFFF7777), fontSize = 12.sp)
        }

        Spacer(modifier = Modifier.height(26.dp))
        Text(
            text = "Mis publicaciones",
            color = PostsWhite,
            fontSize = 18.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        when {
            isLoading -> {
                CircularProgressIndicator(color = PostsWhite)
            }
            posts.isEmpty() -> {
                Text(
                    text = "Todavía no has publicado fotos ni videos.",
                    color = PostsMuted,
                    fontSize = 13.sp
                )
            }
            else -> {
                posts.forEach { post ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (post.mediaType == "video") {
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
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = post.caption,
                                color = PostsWhite,
                                fontSize = 14.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LiraPostImage(
    url: String,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(url) {
        Thread {
            try {
                val loaded = URL(url).openStream().use {
                    BitmapFactory.decodeStream(it)
                }
                postsMainHandler.post {
                    bitmap = loaded?.asImageBitmap()
                }
            } catch (_: Exception) {
                postsMainHandler.post { bitmap = null }
            }
        }.start()
    }

    Box(
        modifier = modifier.background(PostsSurface),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = "Imagen de publicación",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text("Cargando imagen...", color = PostsMuted, fontSize = 12.sp)
        }
    }
}
