package com.lira.ai

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL

private val ProfileBackground = Color(0xFF08090B)
private val ProfileWhite = Color(0xFFF0F1F3)
private val ProfileMuted = Color(0xFFAEB3BC)
private val ProfileBorder = Color(0xFF55585F)
private val ProfileError = Color(0xFFFF7777)
private val ProfileSurface = Color(0xFF191B20)

private val profileImageHandler = Handler(Looper.getMainLooper())

@Composable
fun LiraProfileScreen(
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    var displayName by remember { mutableStateOf("") }
    var liraId by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var externalLink by remember { mutableStateOf("") }
    var pronouns by remember { mutableStateOf("") }
    var photoUrl by remember { mutableStateOf<String?>(null) }
    var photoBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    var coverUrl by remember { mutableStateOf<String?>(null) }
    var coverType by remember { mutableStateOf<String?>(null) }
    var coverBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var isUploadingPhoto by remember { mutableStateOf(false) }
    var isUploadingCover by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }

    var errorMessage by remember { mutableStateOf("") }
    var successMessage by remember { mutableStateOf("") }
    var socialStats by remember { mutableStateOf<LiraSocialStats?>(null) }
    var socialError by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        LiraAccountsApi.getProfile { result ->
            result.fold(
                onSuccess = { lookup ->
                    val profile = lookup.profile

                    if (lookup.exists && profile != null) {
                        displayName = profile.displayName
                        liraId = profile.liraId
                        photoUrl = lookup.photoUrl
                        LiraSocialApi.getProfileStats(profile.liraId) { statsResult ->
                            statsResult.fold(
                                onSuccess = { stats ->
                                    socialStats = stats
                                    socialError = ""
                                },
                                onFailure = { error ->
                                    socialError = error.localizedMessage
                                        ?: "No se pudieron cargar las estadísticas."
                                }
                            )
                        }
                    } else {
                        errorMessage =
                            "No se encontró el perfil de esta cuenta."
                    }

                    isLoading = false
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo cargar el perfil."
                    isLoading = false
                }
            )
        }

        LiraProfileDetailsApi.getDetails { result ->
            result.fold(
                onSuccess = { details ->
                    bio = details.bio
                    externalLink = details.externalLink
                    pronouns = details.pronouns
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar los detalles del perfil."
                }
            )
        }

        LiraProfileCoverApi.getCover { result ->
            result.fold(
                onSuccess = { cover ->
                    coverUrl = cover.coverUrl
                    coverType = cover.coverType
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo cargar la portada."
                }
            )
        }
    }

    LaunchedEffect(photoUrl) {
        val imageUrl = photoUrl

        if (imageUrl.isNullOrBlank()) {
            photoBitmap = null
        } else {
            Thread {
                try {
                    val bitmap = URL(imageUrl).openStream().use {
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

    LaunchedEffect(coverUrl, coverType) {
        val imageUrl = coverUrl

        if (imageUrl.isNullOrBlank() || coverType != "image") {
            coverBitmap = null
        } else {
            Thread {
                try {
                    val bitmap = URL(imageUrl).openStream().use {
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
        fun uploadSelectedPhoto(uri: Uri) {
        if (isUploadingPhoto) return
                    isUploadingPhoto = true
        errorMessage = ""
        successMessage = ""

        Thread {
            try {
                val contentType = context.contentResolver.getType(uri)
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
                    ?: throw IllegalArgumentException(
                        "No se pudo identificar el formato de la imagen."
                    )

                val imageBytes = context.contentResolver
                    .openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException(
                        "No se pudo leer la imagen seleccionada."
                    )
                                    LiraAccountsApi.uploadProfilePhoto(
                    imageBytes = imageBytes,
                    contentType = contentType
                ) { result ->
                    isUploadingPhoto = false

                    result.fold(
                        onSuccess = { uploadedUrl ->
                            photoUrl = uploadedUrl
                            successMessage =
                                "Tu fotografía de perfil se actualizó."
                            errorMessage = ""
                        },
                        onFailure = { error ->
                            errorMessage = error.localizedMessage
                                ?: "No se pudo subir la fotografía."
                        }
                    )
                }
            } catch (error: Exception) {
                profileImageHandler.post {
                    isUploadingPhoto = false
                    errorMessage = error.localizedMessage
                        ?: "No se pudo procesar la imagen."
                }
            }
        }.start()
        }
            fun uploadSelectedCover(uri: Uri) {
        if (isUploadingCover) return

        isUploadingCover = true
        errorMessage = ""
        successMessage = ""

        Thread {
            try {
                val contentType = context.contentResolver.getType(uri)
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
                    ?: throw IllegalArgumentException(
                        "No se pudo identificar el formato de la portada."
                    )

                val allowedTypes = setOf(
                    "image/jpeg",
                    "image/png",
                    "image/webp",
                    "video/mp4",
                    "video/quicktime",
                    "video/webm"
                )

                if (contentType !in allowedTypes) {
                    throw IllegalArgumentException(
                        "Formato no permitido. Usa JPG, PNG, WEBP, MP4, MOV o WEBM."
                    )
                }

                val bytes = context.contentResolver
                    .openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException(
                        "No se pudo leer el archivo seleccionado."
                    )

                if (bytes.isEmpty() || bytes.size > 30 * 1024 * 1024) {
                    throw IllegalArgumentException(
                        "El archivo debe tener un tamaño máximo de 30 MB."
                    )
                }

                LiraProfileCoverApi.uploadCover(
                    fileBytes = bytes,
                    contentType = contentType
                ) { result ->
                    isUploadingCover = false

                    result.fold(
                        onSuccess = { cover ->
                            coverUrl = cover.coverUrl
                            coverType = cover.coverType
                            successMessage =
                                "La portada se actualizó correctamente."
                            errorMessage = ""
                        },
                        onFailure = { error ->
                            errorMessage = error.localizedMessage
                                ?: "No se pudo subir la portada."
                        }
                    )
                }
            } catch (error: Exception) {
                profileImageHandler.post {
                    isUploadingCover = false
                    errorMessage = error.localizedMessage
                        ?: "No se pudo procesar la portada."
                }
            }
        }.start()
    }

    val initial = displayName.trim()
        .firstOrNull()
        ?.uppercaseChar()
        ?.toString() ?: "L"
        Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ProfileBackground)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Mi perfil",
                color = ProfileWhite,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.weight(1f))

            TextButton(onClick = onBack) {
                Text("Volver", color = ProfileMuted)
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(ProfileSurface)
        ) {
            when {
                coverType == "image" && coverBitmap != null -> {
                    Image(
                        bitmap = coverBitmap!!,
                        contentDescription = "Portada del perfil",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }

                coverType == "video" && !coverUrl.isNullOrBlank() -> {
                    LiraProfileCoverVideo(
                        url = coverUrl!!,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                else -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Portada del perfil",
                            color = ProfileMuted,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 48.dp)
                    .size(108.dp)
                    .background(ProfileBackground, CircleShape)
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                if (photoBitmap != null) {
                    Image(
                        bitmap = photoBitmap!!,
                        contentDescription = "Fotografía de perfil",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Color(0xFF30333A),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                                            ) {
                        Text(
                            text = initial,
                            color = ProfileWhite,
                            fontSize = 38.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(56.dp))

        LiraProfileImagePicker(
            onImageSelected = { uri ->
                uploadSelectedPhoto(uri)
            },
            enabled = !isLoading && !isUploadingPhoto
        )

        if (isUploadingPhoto) {
            Text(
                text = "Subiendo fotografía...",
                color = ProfileMuted,
                fontSize = 12.sp
            )
        }

        LiraProfileCoverPicker(
            onMediaSelected = { uri ->
                uploadSelectedCover(uri)
            },
            enabled = !isLoading && !isUploadingCover
        )

        if (isUploadingCover) {
            Text(
                text = "Subiendo portada...",
                color = ProfileMuted,
                fontSize = 12.sp
            )
        }
                Spacer(modifier = Modifier.height(18.dp))

        if (isLoading) {
            CircularProgressIndicator(color = ProfileWhite)
        } else {
            Text(
                text = displayName.ifBlank { "Usuario LIRA" },
                color = ProfileWhite,
                fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(5.dp))

            Text(
                text = if (liraId.startsWith("@")) {
                    liraId
                } else {
                    "@$liraId"
                },
                color = ProfileMuted,
                fontSize = 14.sp
            )

            if (bio.isNotBlank()) {
                Text(bio, color = ProfileWhite, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (pronouns.isNotBlank()) {
                Text(pronouns, color = ProfileMuted, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (externalLink.isNotBlank()) {
                Text(externalLink, color = ProfileMuted, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (socialStats != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = socialStats!!.posts.toString(),
                            color = ProfileWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Publicaciones",
                            color = ProfileMuted,
                            fontSize = 12.sp
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = socialStats!!.followers.toString(),
                            color = ProfileWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Seguidores",
                            color = ProfileMuted,
                            fontSize = 12.sp
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = socialStats!!.following.toString(),
                            color = ProfileWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Seguidos",
                            color = ProfileMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            } else if (socialError.isNotBlank()) {
                Text(
                    text = socialError,
                    color = ProfileError,
                    fontSize = 12.sp
                )
            } else {
                Text(
                    text = "Cargando estadísticas...",
                    color = ProfileMuted,
                    fontSize = 12.sp
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        isEditing = true
                        successMessage = ""
                                                errorMessage = ""
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ProfileSurface,
                        contentColor = ProfileWhite
                    )
                ) {
                    Text("Editar perfil")
                }

                Spacer(modifier = Modifier.width(10.dp))

                OutlinedButton(
                    onClick = {
                        val sendIntent = android.content.Intent(
                            android.content.Intent.ACTION_SEND
                        ).apply {
                            type = "text/plain"
                            putExtra(
                                android.content.Intent.EXTRA_TEXT,
                                "Encuéntrame en LIRA: @$liraId"
                            )
                        }

                        context.startActivity(
                            android.content.Intent.createChooser(
                                sendIntent,
                                "Compartir perfil"
                            )
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = ProfileWhite
                    )
                ) {
                    Text("Compartir perfil")
                }
            }
        }
                if (!isLoading && isEditing) {
            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                                value = displayName,
                onValueChange = {
                    displayName = it
                    errorMessage = ""
                    successMessage = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nombre visible") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = profileFieldColors(),
                enabled = !isSaving
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = liraId,
                onValueChange = {
                    liraId = it.replace(" ", "")
                        .removePrefix("@")
                        .lowercase()
                    errorMessage = ""
                    successMessage = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Identificador LIRA") },
                placeholder = { Text("usuario123") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = profileFieldColors(),
                enabled = !isSaving
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "De 3 a 20 caracteres: letras, números o guion bajo.",
                color = ProfileMuted,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(18.dp))

            OutlinedTextField(
                value = bio,
                onValueChange = {
                    bio = it
                    errorMessage = ""
                    successMessage = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Biografía") },
                placeholder = { Text("Cuéntales algo sobre ti") },
                minLines = 3,
                maxLines = 5,
                shape = RoundedCornerShape(12.dp),
                colors = profileFieldColors(),
                enabled = !isSaving
            )

            Text(
                text = "${bio.length}/300 caracteres",
                color = ProfileMuted,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = externalLink,
                onValueChange = {
                    externalLink = it
                    errorMessage = ""
                    successMessage = ""
                },
                                modifier = Modifier.fillMaxWidth(),
                label = { Text("Enlace externo") },
                placeholder = { Text("tiktok.com/@usuario") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = profileFieldColors(),
                enabled = !isSaving
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = pronouns,
                onValueChange = {
                    pronouns = it
                    errorMessage = ""
                    successMessage = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Pronombres") },
                placeholder = { Text("Ej. Otros") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = profileFieldColors(),
                enabled = !isSaving
            )

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = {
                    val cleanName = displayName.trim()
                    val cleanId = liraId.trim().removePrefix("@")

                    when {
                        cleanName.length !in 2..40 -> {
                            errorMessage =
                                "El nombre debe tener entre 2 y 40 caracteres."
                        }

                        !Regex("^[a-zA-Z0-9_]{3,20}$")
                            .matches(cleanId) -> {
                            errorMessage =
                                "El identificador debe tener entre 3 y 20 caracteres."
                        }

                        else -> {
                            isSaving = true
                            errorMessage = ""
                            successMessage = ""

                            LiraProfileDetailsApi.saveDetails(
                                LiraProfileDetails(
                                    bio = bio,
                                    externalLink = externalLink,
                                    pronouns = pronouns
                                )
                            ) { detailsResult ->
                                detailsResult.fold(
                                                                        onSuccess = { savedDetails ->
                                        bio = savedDetails.bio
                                        externalLink = savedDetails.externalLink
                                        pronouns = savedDetails.pronouns

                                        LiraAccountsApi.saveProfile(
                                            liraId = cleanId,
                                            displayName = cleanName
                                        ) { result ->
                                            isSaving = false

                                            result.fold(
                                                onSuccess = { profile ->
                                                    displayName = profile.displayName
                                                    liraId = profile.liraId
                                                    LiraSocialApi.getProfileStats(profile.liraId) { statsResult ->
                                                        statsResult.fold(
                                                            onSuccess = { stats ->
                                                                socialStats = stats
                                                                socialError = ""
                                                            },
                                                            onFailure = { error ->
                                                                socialError = error.localizedMessage
                                                                    ?: "No se pudieron cargar las estadísticas."
                                                            }
                                                        )
                                                    }
                                                    isEditing = false
                                                    successMessage =
                                                        "Tu perfil se actualizó correctamente."
                                                },
                                                onFailure = { error ->
                                                    errorMessage =
                                                        error.localizedMessage
                                                            ?: "No se pudieron guardar los cambios."
                                                }
                                            )
                                        }
                                    },
                                    onFailure = { error ->
                                        isSaving = false
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudieron guardar los detalles del perfil."
                                    }
                                )
                            }
                        }
                    }
                },
                enabled = !isSaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ProfileWhite,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    if (isSaving) "Guardando..." else "Guardar cambios"
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            
            OutlinedButton(
                onClick = {
                    isEditing = false
                    errorMessage = ""
                    successMessage = ""
                },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = ProfileWhite
                )
            ) {
                Text("Cancelar")
            }
        }

        if (!isLoading && !isEditing && liraId.isNotBlank()) {
            Spacer(modifier = Modifier.height(24.dp))
            LiraProfilePostsSection(
                liraId = liraId,
                onStatsChanged = {
                    LiraSocialApi.getProfileStats(liraId) { statsResult ->
                        statsResult.fold(
                            onSuccess = { stats ->
                                socialStats = stats
                                socialError = ""
                            },
                            onFailure = { error ->
                                socialError = error.localizedMessage
                                    ?: "No se pudieron actualizar las estadísticas."
                            }
                        )
                    }
                }
            )
        }

        if (errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = errorMessage,
                color = ProfileError,
                fontSize = 13.sp
            )
        }

        if (successMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = successMessage,
                color = ProfileMuted,
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedButton(
            onClick = onLogout,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = ProfileMuted
            )
        ) {
            Text("Cerrar sesión")
        }
    }
}

@Composable
private fun profileFieldColors() =
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = ProfileWhite,
        unfocusedTextColor = ProfileWhite,
        focusedBorderColor = ProfileWhite,
        unfocusedBorderColor = ProfileBorder,
        focusedLabelColor = ProfileWhite,
        unfocusedLabelColor = ProfileMuted,
        cursorColor = ProfileWhite,
        focusedPlaceholderColor = ProfileMuted,
        unfocusedPlaceholderColor = ProfileMuted
    )
                    
