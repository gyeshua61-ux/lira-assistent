package com.lira.ai

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL
import kotlin.math.cos
import kotlin.math.sin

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
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenConnections: (String) -> Unit = {}
) {
    val context = LocalContext.current

    var displayName by remember { mutableStateOf("") }
    var liraId by remember { mutableStateOf("") }
    var originalLiraId by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var externalLink by remember { mutableStateOf("") }
    var pronouns by remember { mutableStateOf("") }

    var photoUrl by remember { mutableStateOf<String?>(null) }
    var photoBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var coverUrl by remember { mutableStateOf<String?>(null) }
    var coverType by remember { mutableStateOf<String?>(null) }
    var coverBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var isDetailsLoading by remember { mutableStateOf(true) }
    var isDetailsLoadFailed by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isUploadingPhoto by remember { mutableStateOf(false) }
    var isUploadingCover by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var isPrivateAccount by remember { mutableStateOf(false) }
    var isPrivacyLoaded by remember { mutableStateOf(false) }
    var isPrivacySaving by remember { mutableStateOf(false) }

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
                        originalLiraId = profile.liraId
                        photoUrl = lookup.photoUrl
                        isPrivateAccount = lookup.isPrivate
                        isPrivacyLoaded = true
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
                        errorMessage = "No se encontró el perfil de esta cuenta."
                    }
                    isLoading = false
                },
                onFailure = { error ->
                    isPrivacyLoaded = false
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
                    isDetailsLoading = false
                    isDetailsLoadFailed = false
                },
                onFailure = { error ->
                    isDetailsLoading = false
                    isDetailsLoadFailed = true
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
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
                    ?: throw IllegalArgumentException(
                        "No se pudo identificar el formato de la imagen."
                    )
                val imageBytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() }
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
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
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
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() }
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

    val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "L"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ProfileBackground)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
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
                        modifier = Modifier
                            .fillMaxSize()
                            .background(ProfileSurface),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "LIRA",
                            color = ProfileMuted,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 5.sp
                        )
                    }
                }
            }

            ProfileTopAction(
                description = "Volver a la pantalla principal",
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 10.dp),
                isSettings = false
            )
            ProfileTopAction(
                description = "Configuración",
                onClick = onOpenSettings,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 10.dp, top = 10.dp),
                isSettings = true
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 56.dp)
                    .size(112.dp)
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
                            .background(Color(0xFF30333A), CircleShape),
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
                Spacer(modifier = Modifier.height(60.dp))

        if (isLoading || isDetailsLoading) {
            Spacer(modifier = Modifier.height(25.dp))
            CircularProgressIndicator(color = ProfileWhite)
            Spacer(modifier = Modifier.height(25.dp))
        } else {

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = displayName.ifBlank { "Usuario LIRA" },
                    color = ProfileWhite,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = if (liraId.startsWith("@")) liraId else "@$liraId",
                    color = ProfileMuted,
                    fontSize = 14.sp
                )
                if (bio.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(bio, color = ProfileWhite, fontSize = 14.sp)
                }
                if (pronouns.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(pronouns, color = ProfileMuted, fontSize = 12.sp)
                                    }
                if (externalLink.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(externalLink, color = Color(0xFFB8C7E0), fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(24.dp))
                ProfileStatistics(
                    stats = socialStats,
                    error = socialError,
                    onOpenConnections = onOpenConnections
                )
                Spacer(modifier = Modifier.height(22.dp))
                if (!isEditing && !isDetailsLoadFailed) {
                    ProfileActionButtons(
                        onEdit = {
                            isEditing = true
                            errorMessage = ""
                            successMessage = ""
                        },
                        onShare = {
                            val sendIntent = android.content.Intent(
                                android.content.Intent.ACTION_SEND
                            ).apply {
                                type = "text/plain"
                                putExtra(
                                    android.content.Intent.EXTRA_TEXT,
                                    "Encuéntrame en LIRA: @${liraId.removePrefix("@")}"
                                )
                            }
                            context.startActivity(
                                android.content.Intent.createChooser(
                                    sendIntent,
                                    "Compartir perfil"
                                )
                            )
                        }
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    ProfilePrivacySection(
                        isPrivate = isPrivateAccount,
                        isLoaded = isPrivacyLoaded,
                        isSaving = isPrivacySaving,
                        onPrivacyChange = { requestedValue ->
                            if (isPrivacyLoaded && !isPrivacySaving) {
                                isPrivacySaving = true
                                errorMessage = ""
                                successMessage = ""
                                LiraAccountsApi.updateAccountPrivacy(requestedValue) { privacyResult ->
                                    isPrivacySaving = false
                                    privacyResult.fold(
                                        onSuccess = { confirmedValue ->
                                            isPrivateAccount = confirmedValue
                                            successMessage = if (confirmedValue) {
                                                "Tu cuenta ahora es privada."
                                            } else {
                                                "Tu cuenta ahora es pública."
                                            }
                                            errorMessage = ""
                                        },
                                        onFailure = { error ->
                                            errorMessage = error.localizedMessage
                                                ?: "No se pudo actualizar la privacidad de la cuenta."
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
            }
        }

        if (!isLoading && !isDetailsLoading && !isDetailsLoadFailed && isEditing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(22.dp))
                Text(
                    text = "Fotografía y portada",
                    color = ProfileWhite,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.Start)
                )
                Spacer(modifier = Modifier.height(12.dp))
                LiraProfileImagePicker(
                    onImageSelected = { uri -> uploadSelectedPhoto(uri) },
                    enabled = !isUploadingPhoto && !isSaving
                )
                if (isUploadingPhoto) {
                    Text(
                        text = "Actualizando fotografía...",
                        color = ProfileMuted,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                LiraProfileCoverPicker(
                    onMediaSelected = { uri -> uploadSelectedCover(uri) },
                    enabled = !isUploadingCover && !isSaving
                )
                if (isUploadingCover) {
                    Text(
                        text = "Actualizando portada...",
                        color = ProfileMuted,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(22.dp))
                Text(
                    text = "Información del perfil",
                    color = ProfileWhite,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.Start)
                )
                Spacer(modifier = Modifier.height(12.dp))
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
                    text = "El identificador actual no se puede cambiar desde esta pantalla.",
                    color = ProfileMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.Start)
                )
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = bio,
                    onValueChange = {
                        if (it.length <= 300) {
                            bio = it
                            errorMessage = ""
                            successMessage = ""
                        }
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
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.End)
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
                Spacer(modifier = Modifier.height(22.dp))
                Button(
                    onClick = {
                                              val cleanName = displayName.trim()
                        val cleanId = liraId.trim().removePrefix("@")
                        when {
                            isDetailsLoadFailed || isDetailsLoading -> {
                                errorMessage = "No se pudieron verificar todos los datos del perfil. Vuelve a abrir el perfil antes de guardar."
                            }
                            !cleanId.equals(originalLiraId.trim().removePrefix("@"), ignoreCase = true) -> {
                                errorMessage = "El identificador actual no se puede cambiar desde esta pantalla."
                            }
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
                                                        LiraSocialApi.getProfileStats(
                                                            profile.liraId
                                                        ) { statsResult ->
                                                            statsResult.fold(
                                                                onSuccess = { stats ->
                                                                    socialStats = stats
                                                                    socialError = ""
                                                                },
                                                                onFailure = { error ->
                                                                    socialError =
                                                                        error.localizedMessage
                                                                            ?: "No se pudieron actualizar las estadísticas."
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
                    enabled = !isSaving && !isUploadingPhoto && !isUploadingCover && !isDetailsLoading && !isDetailsLoadFailed,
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
                        if (isSaving) "Guardando..." else "Guardar cambios",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        isEditing = false
                        liraId = originalLiraId
                        errorMessage = ""
                        successMessage = ""
                    },
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = ProfileWhite
                    )
                ) {
                    Text("Cancelar")
                }
            }
        }

        if (!isLoading && !isEditing && liraId.isNotBlank()) {
            Spacer(modifier = Modifier.height(28.dp))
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
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
        if (successMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = successMessage,
                color = ProfileMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        TextButton(
            onClick = onLogout,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
            colors = ButtonDefaults.textButtonColors(
                contentColor = ProfileMuted
            )
        ) {
            Text("Cerrar sesión")
        }
    }
}

@Composable
private fun ProfilePrivacySection(
    isPrivate: Boolean,
    isLoaded: Boolean,
    isSaving: Boolean,
    onPrivacyChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ProfileSurface)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Text(
            text = "Privacidad de la cuenta",
            color = ProfileWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (isPrivate) {
                "Solo las personas que apruebes podrán seguirte y ver tus publicaciones privadas."
            } else {
                "Cualquier persona podrá encontrar tu perfil y ver tus publicaciones públicas."
            },
            color = ProfileMuted,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isPrivate) "Cuenta privada" else "Cuenta pública",
                    color = ProfileWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = when {
                        !isLoaded -> "No se pudo verificar el estado de privacidad."
                        isSaving -> "Guardando cambio..."
                        else -> "Puedes cambiar esta opción cuando quieras."
                    },
                    color = if (isLoaded) ProfileMuted else ProfileError,
                    fontSize = 11.sp
                                    )
            }
            Switch(
                checked = isPrivate,
                onCheckedChange = onPrivacyChange,
                enabled = isLoaded && !isSaving
            )
        }
    }
}

@Composable
private fun ProfileStatistics(
    stats: LiraSocialStats?,
    error: String,
    onOpenConnections: (String) -> Unit
) {
    if (stats == null) {
        Text(
                        text = error.ifBlank { "Cargando estadísticas..." },
            color = if (error.isBlank()) ProfileMuted else ProfileError,
            fontSize = 12.sp
        )
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileStatisticItem(stats.posts, "Publicaciones")
        ProfileStatisticItem(
            value = stats.followers,
            label = "Seguidores",
            onClick = { onOpenConnections("followers") }
        )
        ProfileStatisticItem(
            value = stats.following,
            label = "Seguidos",
            onClick = { onOpenConnections("following") }
        )
    }
}

@Composable
private fun ProfileStatisticItem(

    value: Int,
    label: String,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = if (onClick != null) {
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        } else {
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = value.toString(),
            color = ProfileWhite,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            color = ProfileMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ProfileActionButtons(
    onEdit: () -> Unit,
    onShare: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onEdit,
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ProfileSurface,
                contentColor = ProfileWhite
            )
        ) {
            Text("Editar perfil", fontWeight = FontWeight.SemiBold)
        }
        OutlinedButton(
            onClick = onShare,
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = ProfileWhite
            )
        ) {
            Text("Compartir perfil", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ProfileTopAction(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSettings: Boolean
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        if (isSettings) {
            Canvas(modifier = Modifier.size(20.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val stroke = 1.6.dp.toPx()
                val outerRadius = size.minDimension * 0.27f
                val toothStart = size.minDimension * 0.37f
                val toothEnd = size.minDimension * 0.47f
                drawCircle(
                    color = Color.White,
                    radius = outerRadius,
                    center = center,
                    style = Stroke(width = stroke)
                )
                drawCircle(
                    color = Color.White,
                    radius = outerRadius * 0.34f,
                    center = center,
                    style = Stroke(width = stroke)
                )
                repeat(8) { index ->
                    val angle = Math.PI * 2.0 * index / 8.0
                    val start = Offset(
                        center.x + cos(angle).toFloat() * toothStart,
                        center.y + sin(angle).toFloat() * toothStart
                    )
                    val end = Offset(
                        center.x + cos(angle).toFloat() * toothEnd,
                        center.y + sin(angle).toFloat() * toothEnd
                    )
                    drawLine(
                        color = Color.White,
                        start = start,
                        end = end,
                        strokeWidth = stroke
                    )
                }
            }
        } else {
            Canvas(modifier = Modifier.size(22.dp)) {
                val path = Path().apply {
                    moveTo(size.width * 0.72f, size.height * 0.15f)
                    lineTo(size.width * 0.25f, size.height * 0.50f)
                    lineTo(size.width * 0.72f, size.height * 0.85f)
                }
                drawPath(
                    path = path,
                    color = Color.White,
                    style = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.27f, size.height * 0.50f),
                    end = Offset(size.width * 0.94f, size.height * 0.50f),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
private fun profileFieldColors() = OutlinedTextFieldDefaults.colors(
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
