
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
    var currentScreen by remember { mutableStateOf("splash") }

    MaterialTheme {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            color = LiraBackground
        ) {
            when (currentScreen) {
                "splash" -> SplashScreen {
                    currentScreen = "welcome"
                }

                "welcome" -> WelcomeScreen(
                    onLogin = { currentScreen = "login" },
                    onRegister = { currentScreen = "register" }
                )

                "login" -> AuthScreen(
                    title = "Iniciar sesión",
                    buttonText = "Entrar a vista previa",
                    onBack = { currentScreen = "welcome" },
                    onContinue = { currentScreen = "home" }
                )

                "register" -> AuthScreen(
                    title = "Crear cuenta",
                    buttonText = "Continuar a vista previa",
                    onBack = { currentScreen = "welcome" },
                    onContinue = { currentScreen = "home" }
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
                    onBack = { currentScreen = "home" }
                )

                "group" -> GroupScreen(
                    onBack = { currentScreen = "home" },
                    onOpenProjects = {
                        currentScreen = "projects"
                    }
                )

                "explore" -> PlaceholderScreen(
                    title = "Explorar",
                    onBack = { currentScreen = "home" }
                )

                "create" -> PlaceholderScreen(
                    title = "Crear publicación",
                    onBack = { currentScreen = "home" }
                )

                "profile" -> PlaceholderScreen(
                    title = "Mi perfil",
                    onBack = { currentScreen = "home" }
                )

                "projects" -> PlaceholderScreen(
                    title = "Proyectos",
                    onBack = { currentScreen = "group" }
                )

                else -> {
                    currentScreen = "welcome"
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
    title: String,
    buttonText: String,
    onBack: () -> Unit,
    onContinue: () -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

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

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Correo electrónico") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors()
        )

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Contraseña") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(12.dp),
            colors = authFieldColors()
        )

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = onContinue,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = LiraWhite,
                contentColor = Color.Black
            )
        ) {
            Text(buttonText)
        }

        Spacer(modifier = Modifier.height(18.dp))

        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = "Volver",
                color = LiraWhite
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Modo de vista previa. La autenticación real se integrará posteriormente.",
            color = LiraMuted,
            fontSize = 12.sp
        )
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

        OutlinedButton(onClick = onBack) {
            Text("Volver", color = LiraWhite)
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
