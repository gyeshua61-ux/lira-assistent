package com.lira.ai

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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

private val ProfileBackground = Color(0xFF08090B)
private val ProfileWhite = Color(0xFFF0F1F3)
private val ProfileMuted = Color(0xFFAEB3BC)
private val ProfileBorder = Color(0xFF55585F)
private val ProfileError = Color(0xFFFF7777)
private val ProfileSurface = Color(0xFF191B20)

private val profileImageHandler =
    Handler(Looper.getMainLooper())

@Composable
fun LiraProfileScreen(
    email: String,
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    var displayName by remember { mutableStateOf("") }
    var liraId by remember { mutableStateOf("") }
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

    LaunchedEffect(Unit) {
        LiraAccountsApi.getProfile { result ->
            result.fold(
                onSuccess = { lookup ->
                    val profile = lookup.profile
                    if (lookup.exists && profile != null) {
                        displayName = profile.displayName
                        liraId = profile.liraId
                        photoUrl = lookup.photoUrl
                    } else {
                        errorMessage = "No se encontró el perfil de esta cuenta."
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
                    profileImageHandler.post { photoBitmap = null }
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
                    profileImageHandler.post { coverBitmap = null }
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
                    ?.substringBefore(';')?.trim()?.lowercase()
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
                            successMessage = "Tu fotografía de perfil se actualizó."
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
                    ?.substringBefore(';')?.trim()?.lowercase()
                    ?: throw IllegalArgumentException(
                        "No se pudo identificar el formato de la portada."
                    )

                val allowedTypes = setOf(
                    "image/jpeg", "image/png", "image/webp",
                    "video/mp4", "video/quicktime", "video/webm"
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

                if (contentType.startsWith("video/")) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        val duration = retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION
                        )?.toLongOrNull()
                            ?: throw IllegalArgumentException(
                                "No se pudo comprobar la duración del video."
                            )

                        if (duration <= 0 || duration > 6000) {
                            throw IllegalArgumentException(
                                "El video de portada no puede superar los 6 segundos."
                            )
                        }
                    } finally {
                        retriever.release()
                    }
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
                            successMessage = "La portada se actualizó correctamente."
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
        .firstOrNull()?.uppercaseChar()?.toString() ?: "L"
        Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ProfileBackground)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Mi perfil",
            color = ProfileWhite,
            fontSize = 27.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(22.dp))

        // Portada horizontal del perfil.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(ProfileSurface),
            contentAlignment = Alignment.Center
        ) {
            if (coverType == "image" && coverBitmap != null) {
                Image(
                    bitmap = coverBitmap!!,
                    contentDescription = "Portada del perfil",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else if (coverType == "video") {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "▶",
                        color = ProfileWhite,
                        fontSize = 27.sp
                    )
                    Text(
                        text = "Video de portada guardado",
                        color = ProfileMuted,
                        fontSize = 12.sp
                    )
                }
            } else {
                Text(
                    text = "Tu portada",
                    color = ProfileMuted,
                    fontSize = 14.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LiraProfileCoverPicker(
            onMediaSelected = { uri ->
                uploadSelectedCover(uri)
            },
            enabled = !isLoading && !isUploadingCover
        )

        if (isUploadingCover) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Subiendo portada...",
                color = ProfileMuted,
                fontSize = 12.sp
            )
        }

        Text(
            text = "Imagen o video de hasta 6 segundos. Máximo 30 MB.",
            color = ProfileMuted,
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(22.dp))

        // Fotografía de perfil.
        Box(
            modifier = Modifier.size(104.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(100.dp)
                    .background(ProfileSurface, CircleShape)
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
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LiraProfileImagePicker(
            onImageSelected = { uri ->
                uploadSelectedPhoto(uri)
            },
            enabled = !isLoading && !isUploadingPhoto
        )

        if (isUploadingPhoto) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Subiendo fotografía...",
                color = ProfileMuted,
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(18.dp))
                if (isLoading) {
            Text(
                text = "Cargando perfil...",
                color = ProfileMuted,
                fontSize = 14.sp
            )
        } else {
            Text(
                text = displayName.ifBlank { "Usuario LIRA" },
                color = ProfileWhite,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(5.dp))

            Text(
                text = if (liraId.startsWith("@")) liraId else "@$liraId",
                color = ProfileMuted,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = email,
                color = ProfileMuted,
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(30.dp))

        if (!isLoading && isEditing) {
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
                        .removePrefix("@").lowercase()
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

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = {
                    val cleanName = displayName.trim()
                    val cleanId = liraId.trim().removePrefix("@")

                    when {
                        cleanName.length !in 2..40 -> {
                            errorMessage =
                                "El nombre debe tener entre 2 y 40 caracteres."
                        }

                        !Regex("^[a-zA-Z0-9_]{3,20}$").matches(cleanId) -> {
                            errorMessage =
                                "El identificador debe tener entre 3 y 20 caracteres."
                        }

                        else -> {
                            isSaving = true
                            errorMessage = ""
                            successMessage = ""

                            LiraAccountsApi.saveProfile(
                                liraId = cleanId,
                                displayName = cleanName
                            ) { result ->
                                isSaving = false
                                result.fold(
                                    onSuccess = { profile ->
                                        displayName = profile.displayName
                                        liraId = profile.liraId
                                        isEditing = false
                                        successMessage =
                                            "Tu perfil se actualizó correctamente."
                                    },
                                    onFailure = { error ->
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudieron guardar los cambios."
                                    }
                                )
                            }
                        }
                    }
                },
                enabled = !isSaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ProfileWhite,
                    contentColor = Color.Black
                )
            ) {
                Text(if (isSaving) "Guardando..." else "Guardar cambios")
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
        } else if (!isLoading && errorMessage.isBlank()) {
            Button(
                onClick = {
                    isEditing = true
                    successMessage = ""
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ProfileSurface,
                    contentColor = ProfileWhite
                )
            ) {
                Text("Editar perfil")
            }
        }

        if (errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = errorMessage,
                color = ProfileError,
                fontSize = 13.sp
            )
        }

        if (successMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = successMessage,
                color = ProfileMuted,
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = ProfileWhite
            )
        ) {
            Text("Volver")
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onLogout,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF292B30),
                contentColor = ProfileWhite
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
