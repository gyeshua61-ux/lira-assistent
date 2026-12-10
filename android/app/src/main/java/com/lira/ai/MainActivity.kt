package com.lira.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth

private val LiraBackground = Color(0xFF08090B)
private val LiraWhite = Color(0xFFF0F1F3)
private val LiraMuted = Color(0xFFAEB3BC)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            LIRAApp()
        }
    }
}

@Composable
fun LIRAApp() {
    val auth = remember { FirebaseAuth.getInstance() }

    var currentUser by remember {
        mutableStateOf(auth.currentUser)
    }

    var currentScreen by remember {
        mutableStateOf(
            if (auth.currentUser != null) "home" else "splash"
        )
    }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser

            if (firebaseAuth.currentUser != null) {
                if (
                    currentScreen == "splash" ||
                    currentScreen == "welcome" ||
                    currentScreen == "login"
                ) {
                    currentScreen = "home"
                }
            } else {
                if (
                    currentScreen != "splash" &&
                    currentScreen != "welcome" &&
                    currentScreen != "login" &&
                    currentScreen != "register"
                ) {
                    currentScreen = "welcome"
                }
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
                .windowInsetsPadding(WindowInsets.safeDrawing),
            color = LiraBackground
        ) {
            when (currentScreen) {
                "splash" -> SplashScreen {
                    currentScreen =
                        if (currentUser != null) "home" else "welcome"
                }

                "welcome" -> WelcomeScreen(
                    onLogin = { currentScreen = "login" },
                    onRegister = { currentScreen = "register" }
                )

                "login" -> AuthScreen(
                    auth = auth,
                    isRegister = false,
                    onBack = { currentScreen = "welcome" },
                    onAuthSuccess = { currentScreen = "home" }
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
                    onAuthSuccess = { currentScreen = "home" }
                )

                "home" -> HomeScreen(
                    onNavigate = { destination ->
                        when (destination) {
                            "messages" -> currentScreen = "messages"
                            "home" -> currentScreen = "home"
                            "explore" -> currentScreen = "explore"
                            "create" -> currentScreen = "create"
                            "profile" -> currentScreen = "profile"
                            "group" -> currentScreen = "group"
                        }
                    }
                )

                "messages" -> PrivateChatsScreen(
                    onBack = { currentScreen = "home" },
                    onOpenGroups = { currentScreen = "group" }
                )

                "group" -> GroupScreen(
                    onBack = { currentScreen = "home" },
                    onOpenProjects = { currentScreen = "projects" }
                )

                "explore" -> PlaceholderScreen(
                    title = "Explorar",
                    onBack = { currentScreen = "home" }
                )

                "create" -> PlaceholderScreen(
                    title = "Crear publicación",
                    onBack = { currentScreen = "home" }
                )

                "profile" -> ProfileScreen(
                    email = currentUser?.email ?: "Cuenta LIRA",
                    onLogout = {
                        auth.signOut()
                        currentScreen = "welcome"
                    },
                    onBack = { currentScreen = "home" }
                )

                "projects" -> PlaceholderScreen(
                    title = "Proyectos",
                    onBack = { currentScreen = "group" }
                )

                else -> {
                    currentScreen =
                        if (currentUser != null) "home" else "welcome"
                }
            }
        }
    }
}

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val logoAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        logoAlpha.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 1800)
        )

        kotlinx.coroutines.delay(1200)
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
            modifier = Modifier.alpha(logoAlpha.value),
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
            .padding(horizontal = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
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
            Text(
                text = "Crear cuenta",
                fontSize = 16.sp
            )
        }

        Spacer(modifier = Modifier.height(42.dp))

        Text(
            text = "Bienvenido a LIRA",
            color = LiraMuted,
            fontSize = 12.sp
        )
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

    val title = if (isRegister) "Crear cuenta" else "Iniciar sesión"

    val buttonText = when {
        isLoading -> "Un momento..."
        accountCreated -> "Reintentar registro"
        isRegister -> "Crear mi cuenta"
        else -> "Entrar a LIRA"
    }

    fun saveLiraProfile() {
        val user = auth.currentUser

        if (user == null) {
            isLoading = false
            errorMessage = "No se encontró la sesión de Firebase."
            return
        }

        isLoading = true
        errorMessage = ""

        LiraAccountsApi.saveProfile(
            liraId = liraId.trim(),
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
                    errorMessage = error.localizedMessage
                        ?: "No se pudo guardar tu perfil. Puedes intentarlo nuevamente."
                }
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LiraBackground)
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "LIRA",
            color = LiraWhite,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 5.sp
        )

        Spacer(modifier = Modifier.height(32.dp))

        Text(
            text = title,
            color = LiraWhite,
            fontSize = 25.sp,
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
                    liraId = it
                        .replace(" ", "")
                        .lowercase()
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

        Spacer(modifier = Modifier.height(14.dp))

        if (errorMessage.isNotBlank()) {
            Text(
                text = errorMessage,
                color = Color(0xFFFF7777),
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
                val cleanLiraId = liraId.trim().removePrefix("@")

                when {
                    isRegister && cleanName.length !in 2..40 -> {
                        errorMessage =
                            "El nombre debe tener entre 2 y 40 caracteres."
                    }

                    isRegister &&
                        !Regex("^[a-zA-Z0-9_]{3,20}$")
                            .matches(cleanLiraId) -> {
                        errorMessage =
                            "El identificador debe tener entre 3 y 20 caracteres. Usa letras, números o guion bajo."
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
            Text(text = buttonText)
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

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = if (isRegister) {
                "Tu cuenta se creará con Firebase y tu identificador se registrará en LIRA."
            } else {
                "Inicia sesión para entrar a tu espacio LIRA."
            },
            color = LiraMuted,
            fontSize = 12.sp
        )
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
    unfocusedBorderColor = Color(0xFF555555),
    focusedLabelColor = LiraWhite,
    unfocusedLabelColor = LiraMuted,
    cursorColor = LiraWhite
)
