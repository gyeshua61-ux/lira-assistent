package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val HomeBlack = Color(0xFF000000)
private val HomeSurface = Color(0xFF17191D)
private val HomeWhite = Color(0xFFF0F1F3)
private val HomeGray = Color(0xFFAEB3BC)

@Composable
fun HomeScreen(
    onNavigate: (String) -> Unit = {}
) {
    var selectedFeed by remember { mutableStateOf("Para ti") }

    val posts = listOf(
        FeedPost(
            username = "Comunidad LIRA",
            time = "Hace 12 minutos",
            description = "Bienvenidos al espacio de LIRA. Comparte tus ideas, proyectos y descubre lo que está creando la comunidad.",
            likes = "128",
            comments = "24",
            mediaLabel = "Publicación de la comunidad",
            category = "general",
            isFollowing = true
        ),
        FeedPost(
            username = "Proyectos",
            time = "Hace 35 minutos",
            description = "Un nuevo proyecto comienza con una idea. Muéstrale al mundo lo que estás construyendo.",
            likes = "86",
            comments = "17",
            mediaLabel = "Vista previa del proyecto",
            category = "project",
            isFollowing = false
        )
    )

    val visiblePosts = when (selectedFeed) {
        "Siguiendo" -> posts.filter { it.isFollowing }
        "Proyectos" -> posts.filter { it.category == "project" }
        else -> posts
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = HomeBlack
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            HomeTopBar()

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                item { StoriesSection() }

                item {
                    FeedSelector(
                        selectedFeed = selectedFeed,
                        onSelect = { selectedFeed = it }
                    )
                }

                if (visiblePosts.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 55.dp, horizontal = 25.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Todavía no hay publicaciones en esta sección.",
                                color = HomeGray,
                                fontSize = 14.sp
                            )
                        }
                    }
                } else {
                    items(visiblePosts) { post ->
                        PostCard(post = post)
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }

            HomeBottomBar(onNavigate = onNavigate)
        }
    }
}

@Composable
private fun HomeTopBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.weight(1f),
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
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text("♡", color = HomeWhite, fontSize = 26.sp)
        }
    }
}
@Composable
private fun StoriesSection() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        StoryItem("Tu historia", true)
        StoryItem("Comunidad")
        StoryItem("Diseño")
        StoryItem("Tecnología")
        StoryItem("Proyectos")
        StoryItem("Creadores")
    }
}

@Composable
private fun StoryItem(
    name: String,
    isOwn: Boolean = false
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(66.dp)
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF41444B),
                            Color(0xFF202329)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isOwn) "+" else name.take(1),
                color = HomeWhite,
                fontSize = if (isOwn) 30.sp else 21.sp,
                fontWeight = FontWeight.Medium
            )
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
        modifier = Modifier.width(66.dp)
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF41444B),
                            Color(0xFF202329)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isOwn) "+" else name.take(1),
                color = HomeWhite,
                fontSize = if (isOwn) 30.sp else 21.sp,
                fontWeight = FontWeight.Medium
            )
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

private data class FeedPost(
    val username: String,
    val time: String,
    val description: String,
    val likes: String,
    val comments: String,
    val mediaLabel: String,
    val category: String = "general",
    val isFollowing: Boolean = false
)

@Composable
private fun PostCard(post: FeedPost) {
    var liked by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var commentText by remember { mutableStateOf("") }

    val commentsList = remember {
        mutableStateListOf<String>()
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
                Text(
                    text = post.username.take(1),
                    color = HomeWhite,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 11.dp)
            ) {
                Text(
                    text = post.username,
                    color = HomeWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = post.time,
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
                    onDismissRequest = {
                        menuExpanded = false
                    },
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
                            saved = !saved
                            menuExpanded = false
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text("Compartir", color = HomeWhite)
                        },
                        onClick = {
                            menuExpanded = false
                            showShare = true
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text("Reportar", color = HomeWhite)
                        },
                        onClick = {
                            menuExpanded = false
                            showReport = true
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
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = post.mediaLabel,
                color = Color(0xFF999FA9),
                fontSize = 14.sp
            )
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
                color = if (liked) Color(0xFFFF4D67) else HomeWhite,
                fontSize = 28.sp,
                modifier = Modifier.clickable {
                    liked = !liked
                }
            )

            Text(
                text = "○",
                color = HomeWhite,
                fontSize = 25.sp,
                modifier = Modifier.clickable {
                    showComments = true
                }
            )

            Text(
                text = "➤",
                color = HomeWhite,
                fontSize = 23.sp,
                modifier = Modifier.clickable {
                    showShare = true
                }
            )

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = if (saved) "▣" else "▢",
                color = HomeWhite,
                fontSize = 25.sp,
                modifier = Modifier.clickable {
                    saved = !saved
                }
            )
        }

        Text(
            text = "${post.likes}${if (liked) " + 1" else ""} Me gusta",
            color = HomeWhite,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 17.dp)
        )

        Text(
            text = post.description,
            color = HomeWhite,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(
                horizontal = 17.dp,
                vertical = 7.dp
            )
        )

        Text(
            text = "Ver los ${
                (post.comments.toIntOrNull() ?: 0) + commentsList.size
            } comentarios",
            color = HomeGray,
            fontSize = 12.sp,
            modifier = Modifier
                .padding(horizontal = 17.dp)
                .clickable {
                    showComments = true
                }
        )
    }

    if (showComments) {
        AlertDialog(
            onDismissRequest = {
                showComments = false
            },
            containerColor = HomeSurface,
            titleContentColor = HomeWhite,
            textContentColor = HomeWhite,
            title = {
                Text("Comentarios")
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (commentsList.isEmpty()) {
                        Text(
                            text = "Todavía no hay comentarios nuevos. Sé el primero en participar.",
                            color = HomeGray,
                            fontSize = 13.sp
                        )
                    } else {
                        commentsList.forEach { comment ->
                            Text(
                                text = comment,
                                color = HomeWhite,
                                fontSize = 13.sp
                            )
                        }
                    }

                    TextField(
                        value = commentText,
                        onValueChange = {
                            commentText = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("Escribe un comentario...")
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = HomeBlack,
                            unfocusedContainerColor = HomeBlack,
                            focusedTextColor = HomeWhite,
                            unfocusedTextColor = HomeWhite,
                            focusedIndicatorColor = HomeGray,
                            unfocusedIndicatorColor = HomeGray,
                            focusedPlaceholderColor = HomeGray,
                            unfocusedPlaceholderColor = HomeGray
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (commentText.isNotBlank()) {
                            commentsList.add(commentText.trim())
                            commentText = ""
                        }
                    }
                ) {
                    Text("Publicar", color = HomeWhite)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showComments = false
                    }
                ) {
                    Text("Cerrar", color = HomeGray)
                }
            }
        )
    }

    if (showShare) {
        AlertDialog(
            onDismissRequest = {
                showShare = false
            },
            containerColor = HomeSurface,
            titleContentColor = HomeWhite,
            textContentColor = HomeGray,
            title = {
                Text("Compartir publicación")
            },
            text = {
                Text(
                    "La función de compartir estará disponible cuando conectemos las publicaciones y sus enlaces al sistema de LIRA."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showShare = false
                    }
                ) {
                    Text("Entendido", color = HomeWhite)
                }
            }
        )
    }

    if (showReport) {
        AlertDialog(
            onDismissRequest = {
                showReport = false
            },
            containerColor = HomeSurface,
            titleContentColor = HomeWhite,
            textContentColor = HomeGray,
                        title = {
                Text("Reportar publicación")
            },
            text = {
                Text(
                    "La opción de reportar se conectará al sistema de moderación de LIRA. Por ahora este reporte no se enviará."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReport = false
                    }
                ) {
                    Text("Entendido", color = HomeWhite)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showReport = false
                    }
                ) {
                    Text("Cancelar", color = HomeGray)
                }
            }
        )
    }
}

@Composable
private fun HomeBottomBar(
    onNavigate: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HomeBlack)
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(34.dp))
            .background(Color(0xFF15171B))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BottomItem("home", "Inicio", selected = true) { onNavigate("home") }
        BottomItem("explore", "Explorar") { onNavigate("explore") }
        BottomItem("create", "Crear", isCreate = true) { onNavigate("create") }
        BottomItem("messages", "Mensajes") { onNavigate("messages") }
        BottomItem("profile", "Perfil") { onNavigate("profile") }
    }
}

@Composable
private fun BottomItem(
    icon: String,
    label: String,
    selected: Boolean = false,
    isCreate: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(28.dp))
            .background(if (selected) Color(0xFF24272D) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        BottomBarIcon(
            icon = icon,
            color = if (selected || isCreate) HomeWhite else Color(0xFFD0D3D9),
            modifier = Modifier.size(if (isCreate) 29.dp else 27.dp)
        )
    }
}

@Composable
private fun BottomBarIcon(
    icon: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.085f
        val style = Stroke(
            width = stroke,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round
        )

        when (icon) {
            "home" -> {
                val house = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.10f, h * 0.47f)
                    lineTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.90f, h * 0.47f)
                    lineTo(w * 0.82f, h * 0.55f)
                    lineTo(w * 0.76f, h * 0.49f)
                    lineTo(w * 0.76f, h * 0.88f)
                    quadraticTo(w * 0.76f, h * 0.94f, w * 0.70f, h * 0.94f)
                    lineTo(w * 0.30f, h * 0.94f)
                    quadraticTo(w * 0.24f, h * 0.94f, w * 0.24f, h * 0.88f)
                    lineTo(w * 0.24f, h * 0.49f)
                    lineTo(w * 0.18f, h * 0.55f)
                    close()
                }
                drawPath(house, color)
                drawRoundRect(
                    color = Color(0xFF24272D),
                    topLeft = Offset(w * 0.42f, h * 0.60f),
                    size = androidx.compose.ui.geometry.Size(w * 0.16f, h * 0.34f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.08f)
                )
            }

            "explore" -> {
                drawCircle(
                    color = color,
                    radius = w * 0.31f,
                    center = Offset(w * 0.43f, h * 0.43f),
                    style = style
                )
                drawLine(
                    color,
                    Offset(w * 0.66f, h * 0.66f),
                    Offset(w * 0.91f, h * 0.91f),
                    stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }

            "create" -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.12f, h * 0.12f),
                    size = androidx.compose.ui.geometry.Size(w * 0.76f, h * 0.76f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.23f),
                    style = style
                )
                drawLine(
                    color,
                    Offset(w * 0.50f, h * 0.29f),
                    Offset(w * 0.50f, h * 0.71f),
                    stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    Offset(w * 0.29f, h * 0.50f),
                    Offset(w * 0.71f, h * 0.50f),
                    stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }

            "messages" -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.10f, h * 0.16f),
                    size = androidx.compose.ui.geometry.Size(w * 0.80f, h * 0.62f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.18f),
                    style = style
                )
                val tail = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.29f, h * 0.77f)
                    lineTo(w * 0.22f, h * 0.91f)
                    lineTo(w * 0.48f, h * 0.78f)
                }
                drawPath(tail, color, style = style)
                drawLine(
                    color,
                    Offset(w * 0.29f, h * 0.38f),
                    Offset(w * 0.70f, h * 0.38f),
                    stroke * 0.75f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    Offset(w * 0.29f, h * 0.55f),
                    Offset(w * 0.59f, h * 0.55f),
                    stroke * 0.75f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }

            "profile" -> {
                drawCircle(
                    color = color,
                    radius = w * 0.19f,
                    center = Offset(w * 0.50f, h * 0.31f),
                    style = style
                )
                val shoulders = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.15f, h * 0.88f)
                                        cubicTo(
                        w * 0.17f, h * 0.64f,
                        w * 0.34f, h * 0.57f,
                        w * 0.50f, h * 0.57f
                    )
                    cubicTo(
                        w * 0.66f, h * 0.57f,
                        w * 0.83f, h * 0.64f,
                        w * 0.85f, h * 0.88f
                    )
                }
                drawPath(shoulders, color, style = style)
            }
        }
    }
}
