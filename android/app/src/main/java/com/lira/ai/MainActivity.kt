
package com.lira.ai

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging

data class LiraPlaylistIncomingRequest(
    val audioUris: List<Uri> = emptyList(),
    val sharedText: String? = null,
    val oauthProvider: String? = null,
    val oauthResult: String? = null
)

object LiraPlaylistIntentBridge {
    var pendingRequest by mutableStateOf<LiraPlaylistIncomingRequest?>(null)
    fun publish(request: LiraPlaylistIncomingRequest) { pendingRequest = request }
    fun consume() { pendingRequest = null }
}

private val LiraBackground = Color(0xFF08090B)
private val LiraWhite = Color(0xFFF0F1F3)
private val LiraMuted = Color(0xFFAEB3BC)
private val LiraBorder = Color(0xFF55585F)
private val LiraError = Color(0xFFFF7777)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        setContent { LIRAApp() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(source: Intent?) {
        if (source == null) return
        val callbackUri = source.data
        if (source.action == Intent.ACTION_VIEW && callbackUri != null &&
            callbackUri.scheme == "lira" && callbackUri.host == "playlist" &&
            callbackUri.path == "/music/callback") {
            val provider = callbackUri.getQueryParameter("provider")?.lowercase()
            val result = callbackUri.getQueryParameter("result")?.lowercase()
            if (provider in setOf("spotify", "soundcloud") &&
                result in setOf("success", "denied", "error")) {
                LiraPlaylistIntentBridge.publish(
                    LiraPlaylistIncomingRequest(oauthProvider = provider, oauthResult = result)
                )
            }
            return
        }

        val audioUris = mutableListOf<Uri>()
        var sharedText: String? = null
        when (source.action) {
            Intent.ACTION_SEND -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                    source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    source.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                if (uri != null && uri.scheme == "content") audioUris.add(uri)
                sharedText = source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= 33) {
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    source.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                uris.orEmpty().forEach { uri ->
                    if (uri.scheme == "content" && uri !in audioUris) audioUris.add(uri)
                }
            }
            else -> return
        }
        if (audioUris.isEmpty() && sharedText.isNullOrBlank()) return
        LiraPlaylistIntentBridge.publish(
            LiraPlaylistIncomingRequest(
                audioUris = audioUris.distinct(),
                sharedText = sharedText?.trim()?.takeIf { it.isNotBlank() }
            )
        )
    }
}

@Composable
fun LIRAApp() {
    val auth = remember { FirebaseAuth.getInstance() }
    val context = LocalContext.current

    var currentUser by remember {
        mutableStateOf(auth.currentUser)
    }

    var currentScreen by remember {
        mutableStateOf(
            if (auth.currentUser != null) {
                "checkingProfile"
            } else {
                "splash"
            }
        )
    }

    val pendingPlaylistRequest = LiraPlaylistIntentBridge.pendingRequest
    LaunchedEffect(pendingPlaylistRequest, currentUser?.uid, currentScreen) {
        if (pendingPlaylistRequest != null && currentUser != null && currentScreen == "home") {
            currentScreen = "playlist"
        }
    }

    var selectedPublicLiraId by remember {
        mutableStateOf("")
    }

    var pendingConversationRecipientLiraId by remember {
        mutableStateOf("")
    }

    var publicProfileReturnScreen by remember {
        mutableStateOf("explore")
    }

    var friendsInitialTab by remember {
        mutableStateOf("friends")
    }

    var profileCheckAttempt by remember {
        mutableStateOf(0)
    }

    var notificationPermissionRequestedForUser by rememberSaveable {
        mutableStateOf("")
    }

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->
            // El permiso es opcional para continuar usando LIRA.
            // Si se deniega, el usuario puede habilitarlo
            // posteriormente desde los ajustes de Android.
        }

    LaunchedEffect(currentScreen, currentUser?.uid) {
        val userId = currentUser?.uid

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            currentScreen == "home" &&
            !userId.isNullOrBlank() &&
            notificationPermissionRequestedForUser != userId
        ) {
            notificationPermissionRequestedForUser = userId

            val permissionGranted =
                context.checkSelfPermission(
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED

            if (!permissionGranted) {
                notificationPermissionLauncher.launch(
                    Manifest.permission.POST_NOTIFICATIONS
                )
            }
        }
    }

    LaunchedEffect(currentUser?.uid) {
        val userId = currentUser?.uid

        if (!userId.isNullOrBlank()) {
            FirebaseMessaging.getInstance().token
                .addOnCompleteListener { task ->
                    if (!task.isSuccessful) {
                        Log.w(
                            "LIRA_FCM",
                            "No se pudo obtener el token FCM.",
                            task.exception
                        )
                        return@addOnCompleteListener
                    }

                    val token = task.result

                    if (
                        token.isNullOrBlank() ||
                        FirebaseAuth.getInstance().currentUser?.uid != userId
                    ) {
                        return@addOnCompleteListener
                    }

                    LiraPrivateCallApi.registerDevice(token) { result ->
                        result.onFailure { error ->
                            Log.w(
                                "LIRA_FCM",
                                "No se pudo registrar el dispositivo para llamadas.",
                                error
                            )
                        }
                    }
                }
        }
    }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser

            if (firebaseAuth.currentUser == null) {
                if (
                    currentScreen != "splash" &&
                    currentScreen != "welcome" &&
                    currentScreen != "login" &&
                    currentScreen != "register"
                ) {
                    currentScreen = "welcome"
                }
            } else if (
                currentScreen == "splash" ||
                currentScreen == "welcome" ||
                currentScreen == "login"
            ) {
                currentScreen = "checkingProfile"
            }
        }

        auth.addAuthStateListener(listener)

        onDispose {
            auth.removeAuthStateListener(listener)
        }
    }

    MaterialTheme {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    androidx.compose.foundation.layout.WindowInsets.safeDrawing
                ),
            color = LiraBackground
        ) {
            when (currentScreen) {
                "splash" -> SplashScreen {
                    currentScreen = if (currentUser != null) {
                        "checkingProfile"
                    } else {
                        "welcome"
                    }
                }

                "welcome" -> WelcomeScreen(
                    onLogin = { currentScreen = "login" },
                    onRegister = { currentScreen = "register" }
                )

                "login" -> AuthScreen(
                    auth = auth,
                    isRegister = false,
                    onBack = { currentScreen = "welcome" },
                    onAuthSuccess = {
                        currentScreen = "checkingProfile"
                    }
                )

                "register" -> AuthScreen(
                    auth = auth,
                    isRegister = true,
                    onBack = {
                        if (auth.currentUser != null) {
                            auth.signOut()
                        }
                        currentScreen = "welcome"
                    },
                    onAuthSuccess = {
                        currentScreen = "checkingProfile"
                    }
                )

                "checkingProfile" -> ProfileCheckScreen(
                    attempt = profileCheckAttempt,
                    onProfileFound = {
                        currentScreen = "home"
                    },
                    onProfileMissing = {
                        currentScreen = "completeProfile"
                    },
                    onError = {
                        currentScreen = "profileCheckError"
                    }
                )

                "profileCheckError" -> ProfileCheckErrorScreen(
                    onRetry = {
                        profileCheckAttempt++
                        currentScreen = "checkingProfile"
                    },
                    onLogout = {
                        auth.signOut()
                        currentScreen = "welcome"
                    }
                )

                "completeProfile" -> CompleteProfileScreen(
                    email = currentUser?.email ?: "",
                    onProfileSaved = {
                        currentScreen = "home"
                    },
                    onLogout = {
                        auth.signOut()
                        currentScreen = "welcome"
                    }
                )

                "home" -> HomeScreen(
                    onNavigate = { destination ->
                        when (destination) {
                            "messages" -> currentScreen = "messages"
                            "home" -> currentScreen = "home"
                            "explore" -> currentScreen = "explore"
                            "create" -> currentScreen = "create"
                            "stickers" -> currentScreen = "stickers"
                            "storyCreate" -> currentScreen = "storyCreate"
                                                        "videoCreate" -> currentScreen = "videoCreate"
                            "videos" -> currentScreen = "videos"
                            "projects" -> currentScreen = "projects"
                            "notifications" -> currentScreen = "notifications"
                            "profile" -> currentScreen = "profile"
                                                        "group" -> currentScreen = "group"
                            "voice" -> currentScreen = "voice"
                            "playlist" -> currentScreen = "playlist"
                        }
                    }
                )

                            "voice" -> LiraVoiceConversationScreen(
                    onBack = { currentScreen = "home" }
                )

                "playlist" -> LiraPlaylistScreen(
                    onBack = { currentScreen = "home" }
                )

                "messages" -> PrivateChatsScreen(
                    initialRecipientLiraId = pendingConversationRecipientLiraId,
                    onInitialRecipientHandled = {
                        pendingConversationRecipientLiraId = ""
                    },
                    onBack = { currentScreen = "home" },
                    onOpenGroups = { currentScreen = "group" },
                    onOpenProfile = { liraId ->
                        selectedPublicLiraId = liraId
                        publicProfileReturnScreen = "messages"
                        currentScreen = "publicProfile"
                    }
                )

                "group" -> GroupScreen(
                    onBack = { currentScreen = "home" },
                    onOpenProjects = { currentScreen = "projects" }
                )

                "explore" -> ExploreScreen(
                    onBack = { currentScreen = "home" },
                    onOpenProfile = { liraId ->
                        selectedPublicLiraId = liraId
                        publicProfileReturnScreen = "explore"
                        currentScreen = "publicProfile"
                    }
                )

                "create" -> CreateScreen(
                    onBack = { currentScreen = "home" }
                )

                "stickers" -> StickerScreen(
                    onBack = { currentScreen = "home" }
                )

                "storyCreate" -> StoryCreateScreen(
                    onBack = { currentScreen = "home" }
                )

                "videoCreate" -> VideoCreateScreen(
                    onBack = { currentScreen = "home" }
                )

                "videos" -> VideosScreen(
                    onBack = { currentScreen = "home" }
                )

                "projects" -> ProjectsScreen(
                    onBack = { currentScreen = "home" }
                )

                "notifications" -> NotificationsScreen(
                    onBack = { currentScreen = "home" }
                )

                "profile" -> ProfileScreen(
                    onBack = { currentScreen = "home" }
                )

                "publicProfile" -> PublicProfileScreen(
                    liraId = selectedPublicLiraId,
                    onBack = { currentScreen = publicProfileReturnScreen }
                )
            }
        }
    }
}

                )

                "storyCreate" -> LiraStoryCreateScreen(
                    onBack = { currentScreen = "home" },
                    onStoryPublished = { _ -> currentScreen = "home" }
                                    )

                "videoCreate" -> LiraPostMediaEditor(
                    onBack = { currentScreen = "home" },
                    onPostPublished = { _ -> currentScreen = "home" },
                    videoOnly = true
                )
                                "profile" -> LiraProfileScreen(
                    onLogout = {
                        auth.signOut()
                        currentScreen = "welcome"
                    },
                    onBack = { currentScreen = "home" },
                    onOpenConnections = { tab ->
                        friendsInitialTab = tab
                        currentScreen = "friends"
                    }
                )

                "friends" -> FriendsScreen(
                    initialTab = friendsInitialTab,
                    onBack = {
                        currentScreen = "profile"
                        friendsInitialTab = "friends"
                    },
                    onOpenProfile = { liraId ->
                        selectedPublicLiraId = liraId
                        publicProfileReturnScreen = "friends"
                        currentScreen = "publicProfile"
                    }
                )

                else -> {
                    currentScreen = if (currentUser != null) {
                        "checkingProfile"
                    } else {
                        "welcome"
                    }
                }
            }
        }
    }
}

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1800)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "LIRA",
            color = LiraWhite,
            fontSize = 38.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 6.sp
        )
    }
}

@Composable
fun WelcomeScreen(
    onLogin: () -> Unit,
    onRegister: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Spacer(modifier = Modifier.height(90.dp))

        Text(
            text = "LIRA",
            color = LiraWhite,
            fontSize = 42.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 7.sp
        )

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "Tu espacio. Tu inteligencia. Tu mundo.",
            color = LiraMuted,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(64.dp))

        Button(
            onClick = onLogin,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = LiraWhite,
                contentColor = Color.Black
            )
        ) {
            Text(
                text = "Iniciar sesión",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedButton(
            onClick = onRegister,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Crear cuenta", fontSize = 16.sp)
        }

        Spacer(modifier = Modifier.height(42.dp))

        Text(
            text = "Bienvenido a LIRA",
            color = LiraMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(40.dp))
    }
}

@Composable
fun ProfileCheckScreen(
    attempt: Int,
    onProfileFound: () -> Unit,
    onProfileMissing: () -> Unit,
    onError: () -> Unit
) {
    var checked by remember(attempt) {
        mutableStateOf(false)
    }

    LaunchedEffect(attempt) {
        LiraAccountsApi.getProfile { result ->
            if (checked) return@getProfile
            checked = true

            result.fold(
                onSuccess = { lookup ->
                    val hasProfile =
                        lookup.exists &&
                        lookup.profile?.displayName?.isNotBlank() == true

                    if (hasProfile) {
                        onProfileFound()
                    } else {
                        onProfileMissing()
                    }
                },
                onFailure = {
                    onError()
                }
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "LIRA",
                color = LiraWhite,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 5.sp
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Comprobando tu cuenta...",
                color = LiraMuted,
                fontSize = 14.sp
            )
        }
            }
}


@Composable
fun ProfileCheckErrorScreen(
    onRetry: () -> Unit,
    onLogout: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "No pudimos verificar tu perfil",
            color = LiraWhite,
            fontSize = 23.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Comprueba tu conexión e inténtalo nuevamente. Tu sesión sigue protegida.",
            color = LiraMuted,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(28.dp))

        Button(
            onClick = onRetry,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = LiraWhite,
                contentColor = Color.Black
            )
        ) {
            Text("Reintentar")
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedButton(
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Cerrar sesión")
        }
    }
}

@Composable
fun CompleteProfileScreen(
    email: String,
    onProfileSaved: () -> Unit,
    onLogout: () -> Unit
) {
    var displayName by remember { mutableStateOf("") }
    var liraId by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Spacer(modifier = Modifier.height(60.dp))

        Text(
            text = "Completa tu perfil",
            color = LiraWhite,
            fontSize = 26.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Tu cuenta ya existe. Solo falta registrar tus datos de LIRA.",
            color = LiraMuted,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = email,
            color = LiraMuted,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = displayName,
            onValueChange = {
                displayName = it
                errorMessage = ""
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Nombre visible") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors(),
            enabled = !isLoading
        )

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedTextField(
            value = liraId,
            onValueChange = {
                liraId = it.replace(" ", "").lowercase()
                errorMessage = ""
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Identificador LIRA") },
            placeholder = { Text("@usuario123") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors(),
            enabled = !isLoading
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Usa de 3 a 20 caracteres: letras, números o guion bajo.",
            color = LiraMuted,
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(18.dp))

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = LiraError,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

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
                        isLoading = true
                        errorMessage = ""

                        LiraAccountsApi.saveProfile(
                            liraId = cleanId,
                            displayName = cleanName
                        ) { result ->
                            isLoading = false

                            result.fold(
                                onSuccess = {
                                    onProfileSaved()
                                },
                                onFailure = { error ->
                                    errorMessage =
                                        error.localizedMessage
                                            ?: "No se pudo guardar tu perfil."
                                                                    }
                            )
                        }
                    }
                }
            },
                        enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = LiraWhite,
                contentColor = Color.Black
            )
        ) {
            Text(if (isLoading) "Guardando..." else "Guardar perfil")
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedButton(
            onClick = onLogout,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Cerrar sesión")
        }
        Spacer(modifier = Modifier.height(50.dp))
    }
}

@Composable
fun AuthScreen(
    auth: FirebaseAuth,
    isRegister: Boolean,
    onBack: () -> Unit,
    onAuthSuccess: () -> Unit
) {
    var displayName by remember { mutableStateOf("") }
    var liraId by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var accountCreated by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var showPasswordRecovery by remember { mutableStateOf(false) }

    if (showPasswordRecovery) {
        PasswordRecoveryScreen(
            auth = auth,
            initialEmail = email,
            onBack = {
                showPasswordRecovery = false
                errorMessage = ""
            }
        )
        return
    }

    fun saveLiraProfile() {
        if (auth.currentUser == null) {
            isLoading = false
            errorMessage = "No se encontró la sesión de Firebase."
            return
        }

        isLoading = true
        errorMessage = ""

        LiraAccountsApi.saveProfile(
            liraId = liraId.trim().removePrefix("@"),
            displayName = displayName.trim()
        ) { result ->
            isLoading = false

            result.fold(
                onSuccess = {
                    accountCreated = false
                    onAuthSuccess()
                },
                onFailure = { error ->
                    accountCreated = true
                    errorMessage =
                        error.localizedMessage
                            ?: "No se pudo guardar tu perfil. Inténtalo nuevamente."
                }
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(65.dp))

        // Espacio reservado para el futuro logo oficial de LIRA.
                Spacer(modifier = Modifier.height(80.dp))

        Text(
            text = if (isRegister) "Crear cuenta" else "Iniciar sesión",
            color = LiraWhite,
            fontSize = 26.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(24.dp))

        if (isRegister) {
            OutlinedTextField(
                value = displayName,
                onValueChange = {
                    displayName = it
                    errorMessage = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nombre visible") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = authFieldColors(),
                enabled = !isLoading && !accountCreated
            )

            Spacer(modifier = Modifier.height(14.dp))
                        OutlinedTextField(
                value = liraId,
                onValueChange = {
                    liraId = it.replace(" ", "").lowercase()
                    errorMessage = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Identificador LIRA") },
                placeholder = { Text("@usuario123") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = authFieldColors(),
                enabled = !isLoading && !accountCreated
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Usa de 3 a 20 caracteres: letras, números o guion bajo.",
                color = LiraMuted,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(14.dp))
        }

        OutlinedTextField(
            value = email,
            onValueChange = {
                email = it
                errorMessage = ""
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Correo electrónico") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors(),
            enabled = !isLoading && !accountCreated
        )

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedTextField(
            value = password,
            onValueChange = {
                password = it
                errorMessage = ""
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Contraseña") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors(),
            enabled = !isLoading && !accountCreated
        )

        if (!isRegister && !accountCreated) {
            TextButton(
                onClick = {
                    showPasswordRecovery = true
                    errorMessage = ""
                },
                enabled = !isLoading,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(
                    text = "¿Olvidaste tu contraseña?",
                    color = LiraMuted,
                    fontSize = 13.sp
                )
            }
        } else {
            Spacer(modifier = Modifier.height(14.dp))
        }

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = LiraError,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(12.dp))
        }

        Button(
            onClick = {
                if (accountCreated) {
                    saveLiraProfile()
                    return@Button
                }

                val cleanEmail = email.trim()
                val cleanName = displayName.trim()
                val cleanId = liraId.trim().removePrefix("@")

                when {
                    isRegister && cleanName.length !in 2..40 -> {
                        errorMessage =
                            "El nombre debe tener entre 2 y 40 caracteres."
                    }

                    isRegister &&
                        !Regex("^[a-zA-Z0-9_]{3,20}$").matches(cleanId) -> {
                        errorMessage =
                            "El identificador debe tener entre 3 y 20 caracteres."
                    }

                    cleanEmail.isBlank() -> {
                        errorMessage = "Escribe tu correo electrónico."
                    }

                    !android.util.Patterns.EMAIL_ADDRESS
                        .matcher(cleanEmail).matches() -> {
                        errorMessage = "El correo electrónico no es válido."
                    }

                    password.isBlank() -> {
                        errorMessage = "Escribe tu contraseña."
                    }

                    isRegister && password.length < 6 -> {
                        errorMessage =
                            "La contraseña debe tener al menos 6 caracteres."
                    }

                    else -> {
                        isLoading = true
                        errorMessage = ""

                        val task = if (isRegister) {
                            auth.createUserWithEmailAndPassword(
                                cleanEmail,
                                password
                            )
                        } else {
                            auth.signInWithEmailAndPassword(
                                cleanEmail,
                                password
                            )
                        }

                        task.addOnCompleteListener { result ->
                            if (!result.isSuccessful) {
                                isLoading = false
                                errorMessage =
                                    result.exception?.localizedMessage
                                        ?: "No se pudo completar la autenticación."
                                return@addOnCompleteListener
                            }

                            if (isRegister) {
                                saveLiraProfile()
                            } else {
                                isLoading = false
                                onAuthSuccess()
                            }
                        }
                    }
                }
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = LiraWhite,
                contentColor = Color.Black
            )
        ) {
            val buttonText = when {
                isLoading -> "Un momento..."
                accountCreated -> "Reintentar registro"
                isRegister -> "Crear mi cuenta"
                else -> "Iniciar sesión"
            }

            Text(
                text = buttonText,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        OutlinedButton(
            onClick = onBack,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Volver")
        }

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = if (isRegister) {
                "Tu cuenta se creará con Firebase y tu identificador se registrará en LIRA."
            } else {
                "Inicia sesión para entrar a tu espacio LIRA."
            },
            color = LiraMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(50.dp))
    }
}

@Composable
fun PasswordRecoveryScreen(
    auth: FirebaseAuth,
    initialEmail: String,
    onBack: () -> Unit
) {
    var email by remember { mutableStateOf(initialEmail) }
    var isLoading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var emailSent by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Spacer(modifier = Modifier.height(60.dp))

        // Espacio reservado para el futuro logo oficial de LIRA.
        Spacer(modifier = Modifier.height(76.dp))

        Text(
            text = "Recuperar contraseña",
            color = LiraWhite,
            fontSize = 25.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Escribe el correo electrónico con el que creaste tu cuenta. Te enviaremos un enlace seguro para crear una contraseña nueva.",
            color = LiraMuted,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(24.dp))

        OutlinedTextField(
            value = email,
            onValueChange = {
                email = it
                message = ""
                errorMessage = ""
                emailSent = false
            },
            modifier = Modifier.fillMaxWidth(),
                        label = { Text("Correo electrónico") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors(),
            enabled = !isLoading && !emailSent
        )

        Spacer(modifier = Modifier.height(18.dp))

        if (message.isNotBlank()) {
            Text(
                text = message,
                color = LiraMuted,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = LiraError,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (!emailSent) {
            Button(
                onClick = {
                    val cleanEmail = email.trim()
                    when {
                        cleanEmail.isBlank() -> {
                                                        errorMessage =
                                "Escribe el correo electrónico de tu cuenta."
                        }

                        !android.util.Patterns.EMAIL_ADDRESS
                            .matcher(cleanEmail).matches() -> {
                            errorMessage =
                                "El correo electrónico no es válido."
                        }

                        else -> {
                            isLoading = true
                            errorMessage = ""
                            message = ""

                            auth.sendPasswordResetEmail(cleanEmail)
                                .addOnCompleteListener { task ->
                                    isLoading = false

                                    if (task.isSuccessful) {
                                        emailSent = true
                                        message =
                                            "Si existe una cuenta con ese correo, recibirás un mensaje con las instrucciones para restablecer tu contraseña. Revisa también la carpeta de spam."
                                    } else {
                                        errorMessage =
                                            "No se pudo enviar el correo. Comprueba tu conexión e inténtalo nuevamente."
                                    }
                                }
                        }
                    }
                },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LiraWhite,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    if (isLoading) "Enviando..." else "Enviar correo"
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedButton(
            onClick = onBack,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Volver al inicio de sesión")
        }

        Spacer(modifier = Modifier.height(50.dp))
    }
}

                message = ""
                errorMessage = ""
                emailSent = false
            },
            modifier = Modifier.fillMaxWidth(),
                        label = { Text("Correo electrónico") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors(),
            enabled = !isLoading && !emailSent
        )

        Spacer(modifier = Modifier.height(18.dp))

        if (message.isNotBlank()) {
            Text(
                text = message,
                color = LiraMuted,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = LiraError,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (!emailSent) {
            Button(
                onClick = {
                    val cleanEmail = email.trim()
                    when {
                        cleanEmail.isBlank() -> {
                                                        errorMessage =
                                "Escribe el correo electrónico de tu cuenta."
                        }

                        !android.util.Patterns.EMAIL_ADDRESS
                            .matcher(cleanEmail).matches() -> {
                            errorMessage =
                                "El correo electrónico no es válido."
                        }

                        else -> {
                            isLoading = true
                            errorMessage = ""
                            message = ""

                            auth.sendPasswordResetEmail(cleanEmail)
                                .addOnCompleteListener { task ->
                                    isLoading = false

                                    if (task.isSuccessful) {
                                        emailSent = true
                                        message =
                                            "Si existe una cuenta con ese correo, recibirás un mensaje con las instrucciones para restablecer tu contraseña. Revisa también la carpeta de spam."
                                    } else {
                                        errorMessage =
                                            "No se pudo enviar el correo. Comprueba tu conexión e inténtalo nuevamente."
                                    }
                                }
                        }
                    }
                },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LiraWhite,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    if (isLoading) "Enviando..." else "Enviar correo"
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedButton(
            onClick = onBack,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Volver al inicio de sesión")
        }

        Spacer(modifier = Modifier.height(50.dp))
    }
}

@Composable
fun ProfileScreen(
    email: String,
    onLogout: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Mi perfil",
            color = LiraWhite,
            fontSize = 27.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Cuenta de LIRA",
            color = LiraMuted,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = email,
            color = LiraWhite,
            fontSize = 15.sp
        )

        Spacer(modifier = Modifier.height(36.dp))

        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Volver")
        }

        Spacer(modifier = Modifier.height(14.dp))

        Button(
            onClick = onLogout,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF292B30),
                contentColor = LiraWhite
            )
        ) {
            Text("Cerrar sesión")
        }
    }
}

@Composable
fun PlaceholderScreen(
    title: String,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = LiraWhite,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Este apartado se desarrollará en su siguiente etapa.",
            color = LiraMuted,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(28.dp))

        OutlinedButton(
            onClick = onBack,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = LiraWhite
            )
        ) {
            Text("Volver")
        }
    }
}

@Composable
fun authFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = LiraWhite,
    unfocusedTextColor = LiraWhite,
    focusedBorderColor = LiraWhite,
    unfocusedBorderColor = LiraBorder,
    focusedLabelColor = LiraWhite,
    unfocusedLabelColor = LiraMuted,
    cursorColor = LiraWhite,
    focusedPlaceholderColor = LiraMuted,
    unfocusedPlaceholderColor = LiraMuted

)
@Composable
fun LiraNotificationsScreen(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    var notifications by remember {
        mutableStateOf<List<LiraNotificationItem>>(emptyList())
    }

    var filterType by remember {
        mutableStateOf("all")
    }

    var unreadOnly by remember {
        mutableStateOf(false)
    }

    var unreadCount by remember {
        mutableStateOf(0)
    }

    var nextCursor by remember {
        mutableStateOf<String?>(null)
    }

    var hasMore by remember {
        mutableStateOf(false)
    }

    var isLoading by remember {
        mutableStateOf(true)
    }

    var isLoadingMore by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    var refreshKey by remember {
        mutableStateOf(0)
    }

    LaunchedEffect(filterType, unreadOnly, refreshKey) {
        isLoading = true
        errorMessage = ""
        notifications = emptyList()
        nextCursor = null
        hasMore = false

        LiraNotificationsApi.getNotifications(
            type = filterType,
            unreadOnly = unreadOnly
        ) { result ->
            result.fold(
                onSuccess = { page ->
                    notifications = page.notifications
                    nextCursor = page.pagination.nextCursor
                    hasMore = page.pagination.hasMore
                    isLoading = false
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las notificaciones."
                    isLoading = false
                }
            )
        }

        LiraNotificationsApi.getUnreadCount { result ->
            result.onSuccess { count ->
                unreadCount = count.unreadCount
            }
        }
    }

    fun refreshUnreadCount() {
        LiraNotificationsApi.getUnreadCount { result ->
            result.onSuccess { count ->
                unreadCount = count.unreadCount
            }
        }
    }

    fun markNotificationAsRead(
        notification: LiraNotificationItem
            ) {
        if (notification.isRead) return

        val callback: (Result<LiraNotificationMutation>) -> Unit =
            { result ->
                result.onSuccess {
                    notifications = notifications.map { current ->
                        val sameNotification =
                            current.id == notification.id

                        val sameGroup =
                            !notification.groupKey.isNullOrBlank() &&
                                current.groupKey == notification.groupKey

                        if (sameNotification || sameGroup) {
                            current.copy(
                                isRead = true,
                                unreadCount = 0
                            )
                        } else {
                            current
                        }
                    }

                    refreshUnreadCount()
                }
            }

        if (
            notification.type == "like" &&
            !notification.groupKey.isNullOrBlank()
        ) {
            LiraNotificationsApi.markLikeGroupAsRead(
                notification.groupKey,
                callback
            )
        } else {
            LiraNotificationsApi.markAsRead(
                notification.id,
                callback
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        TextButton(onClick = onBack) {
            Text(
                text = "‹ Volver",
                color = LiraWhite,
                fontSize = 15.sp
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Notificaciones",
            color = LiraWhite,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = "$unreadCount sin leer",
            color = LiraMuted,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(14.dp))

        TextButton(
            enabled = unreadCount > 0,
            onClick = {
                LiraNotificationsApi.markAllAsRead { result ->
                    result.onSuccess {
                        notifications = notifications.map { notification ->
                            notification.copy(
                                isRead = true,
                                unreadCount = 0
                            )
                        }
                        unreadCount = 0
                    }.onFailure { error ->
                        errorMessage = error.localizedMessage
                            ?: "No se pudieron marcar como leídas."
                                            }
                }
            }
        ) {
            Text(
                "Marcar todas como leídas",
                                color = if (unreadCount > 0) {
                    LiraWhite
                } else {
                    LiraMuted
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Filtrar por tipo",
            color = LiraMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )

        val filters = listOf(
            "all" to "Todas",
            "follow" to "Seguidores",
            "follow_request" to "Solicitudes",
            "like" to "Me gusta",
            "comment" to "Me gusta",
            "reply" to "Respuestas",
            "mention" to "Menciones"
        )

        filters.forEach { (value, label) ->
            TextButton(
                onClick = {
                    if (filterType != value) {
                        filterType = value
                    }
                }
            ) {
                Text(
                    text = if (filterType == value) {
                        "●  $label"
                    } else {
                        "○  $label"
                    },
                    color = if (filterType == value) {
                        LiraWhite
                    } else {
                        LiraMuted
                    }
                )
            }
        }

        TextButton(
            onClick = {
                unreadOnly = !unreadOnly
            }
        ) {
            Text(
                text = if (unreadOnly) {
                    "✓  Mostrando solo no leídas"
                } else {
                    "Mostrar solo no leídas"
                },
                color = LiraWhite
            )
        }

        TextButton(
            onClick = {
                refreshKey++
            }
        ) {
            Text("Actualizar", color = LiraWhite)
        }

        Spacer(modifier = Modifier.height(12.dp))

        when {
            isLoading -> {
                Text(
                    "Cargando notificaciones...",
                    color = LiraMuted,
                    fontSize = 14.sp
                )
            }

            errorMessage.isNotBlank() && notifications.isEmpty() -> {
                Text(
                    errorMessage,
                    color = LiraError,
                    fontSize = 13.sp
                )
            }

            notifications.isEmpty() -> {
                Text(
                    "No tienes notificaciones en esta sección.",
                    color = LiraMuted,
                    fontSize = 14.sp
                )
            }

            else -> {
                notifications.forEach { notification ->
                    val primaryActor =
                        notification.actor
                            ?: notification.actors.firstOrNull()

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        color = if (notification.isRead) {
                            Color(0xFF15171B)
                        } else {
                            Color(0xFF202329)
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Text(
                                text = when (notification.type) {
                                    "follow" -> "Nuevo seguidor"
                                    "follow_request" -> "Solicitud de seguimiento"
                                    "like" -> "Me gusta"
                                    "comment" -> "Nuevo comentario"
                                    "reply" -> "Nueva respuesta"
                                    "mention" -> "Mención"
                                    else -> "Actividad"
                                },
                                color = LiraWhite,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(modifier = Modifier.height(5.dp))

                            if (primaryActor != null) {
                                Text(
                                    text = primaryActor.displayName.ifBlank {
                                        "@${primaryActor.liraId}"
                                    },
                                    color = LiraWhite,
                                    fontSize = 13.sp
                                )
                            }

                            if (notification.message.isNotBlank()) {
                                Text(
                                    text = notification.message,
                                    color = LiraMuted,
                                    fontSize = 12.sp
                                )
                            }

                            notification.createdAt?.let { date ->
                                Text(
                                    text = date.replace("T", " ").take(16),
                                    color = LiraMuted,
                                    fontSize = 10.sp
                                )
                            }

                            if (
                                primaryActor != null &&
                                primaryActor.liraId.isNotBlank()
                            ) {
                                TextButton(
                                    onClick = {
                                        markNotificationAsRead(notification)
                                        onOpenProfile(primaryActor.liraId)
                                    }
                                ) {
                                    Text(
                                        "Ver perfil",
                                        color = LiraWhite
                                    )
                                }
                            }

                            if (!notification.isRead) {
                                TextButton(
                                    onClick = {
                                        markNotificationAsRead(notification)
                                    }
                                ) {
                                    Text(
                                        "Marcar como leída",
                                        color = LiraMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (errorMessage.isNotBlank() && notifications.isNotEmpty()) {
            Text(
                                text = errorMessage,
                color = LiraError,
                fontSize = 12.sp
            )
        }
        
                        }
                        unreadCount = 0
                    }.onFailure { error ->
                        errorMessage = error.localizedMessage
                            ?: "No se pudieron marcar como leídas."
                                            }
                }
            }
        ) {
            Text(
                "Marcar todas como leídas",
                                color = if (unreadCount > 0) {
                    LiraWhite
                } else {
                    LiraMuted
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Filtrar por tipo",
            color = LiraMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )

        val filters = listOf(
            "all" to "Todas",
            "follow" to "Seguidores",
            "follow_request" to "Solicitudes",
            "like" to "Me gusta",
            "comment" to "Me gusta",
            "reply" to "Respuestas",
            "mention" to "Menciones"
        )

        filters.forEach { (value, label) ->
            TextButton(
                onClick = {
                    if (filterType != value) {
                        filterType = value
                    }
                }
            ) {
                Text(
                    text = if (filterType == value) {
                        "●  $label"
                    } else {
                        "○  $label"
                    },
                    color = if (filterType == value) {
                        LiraWhite
                    } else {
                        LiraMuted
                    }
                )
            }
        }

        TextButton(
            onClick = {
                unreadOnly = !unreadOnly
            }
        ) {
            Text(
                text = if (unreadOnly) {
                    "✓  Mostrando solo no leídas"
                } else {
                    "Mostrar solo no leídas"
                },
                color = LiraWhite
            )
        }

        TextButton(
            onClick = {
                refreshKey++
            }
        ) {
            Text("Actualizar", color = LiraWhite)
        }

        Spacer(modifier = Modifier.height(12.dp))

        when {
            isLoading -> {
                Text(
                    "Cargando notificaciones...",
                    color = LiraMuted,
                    fontSize = 14.sp
                )
            }

            errorMessage.isNotBlank() && notifications.isEmpty() -> {
                Text(
                    errorMessage,
                    color = LiraError,
                    fontSize = 13.sp
                )
            }

            notifications.isEmpty() -> {
                Text(
                    "No tienes notificaciones en esta sección.",
                    color = LiraMuted,
                    fontSize = 14.sp
                )
            }

            else -> {
                notifications.forEach { notification ->
                    val primaryActor =
                        notification.actor
                            ?: notification.actors.firstOrNull()

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        color = if (notification.isRead) {
                            Color(0xFF15171B)
                        } else {
                            Color(0xFF202329)
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Text(
                                text = when (notification.type) {
                                    "follow" -> "Nuevo seguidor"
                                    "follow_request" -> "Solicitud de seguimiento"
                                    "like" -> "Me gusta"
                                    "comment" -> "Nuevo comentario"
                                    "reply" -> "Nueva respuesta"
                                    "mention" -> "Mención"
                                    else -> "Actividad"
                                },
                                color = LiraWhite,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(modifier = Modifier.height(5.dp))

                            if (primaryActor != null) {
                                Text(
                                    text = primaryActor.displayName.ifBlank {
                                        "@${primaryActor.liraId}"
                                    },
                                    color = LiraWhite,
                                    fontSize = 13.sp
                                )
                            }

                            if (notification.message.isNotBlank()) {
                                Text(
                                    text = notification.message,
                                    color = LiraMuted,
                                    fontSize = 12.sp
                                )
                            }

                            notification.createdAt?.let { date ->
                                Text(
                                    text = date.replace("T", " ").take(16),
                                    color = LiraMuted,
                                    fontSize = 10.sp
                                )
                            }

                            if (
                                primaryActor != null &&
                                primaryActor.liraId.isNotBlank()
                            ) {
                                TextButton(
                                    onClick = {
                                        markNotificationAsRead(notification)
                                        onOpenProfile(primaryActor.liraId)
                                    }
                                ) {
                                    Text(
                                        "Ver perfil",
                                        color = LiraWhite
                                    )
                                }
                            }

                            if (!notification.isRead) {
                                TextButton(
                                    onClick = {
                                        markNotificationAsRead(notification)
                                    }
                                ) {
                                    Text(
                                        "Marcar como leída",
                                        color = LiraMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (errorMessage.isNotBlank() && notifications.isNotEmpty()) {
            Text(
                                text = errorMessage,
                color = LiraError,
                fontSize = 12.sp
            )
        }

        if (hasMore && !isLoading) {
            TextButton(
                enabled = !isLoadingMore,
                onClick = {
                    val cursor = nextCursor

                    if (!cursor.isNullOrBlank()) {
                        isLoadingMore = true

                        LiraNotificationsApi.getNotifications(
                            type = filterType,
                            unreadOnly = unreadOnly,
                            cursor = cursor
                        ) { result ->
                            result.fold(
                                onSuccess = { page ->
                                    notifications = (
                                        notifications + page.notifications
                                    ).distinctBy { it.id }

                                    nextCursor =
                                        page.pagination.nextCursor

                                    hasMore = page.pagination.hasMore
                                    isLoadingMore = false
                                },
                                onFailure = { error ->
                                    errorMessage =
                                        error.localizedMessage
                                            ?: "No se pudieron cargar más notificaciones."
                                    isLoadingMore = false
                                }
                            )
                        }
                    }
                }
            ) {
                Text(
                    if (isLoadingMore) {
                        "Cargando..."
                    } else {
                        "Cargar más"
                    },
                    color = LiraWhite
                )
            }
        }

        Spacer(modifier = Modifier.height(30.dp))
    }
}
