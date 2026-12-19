package com.lira.ai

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
    var showCreateMenu by remember { mutableStateOf(false) }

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

            HomeBottomBar(
                onNavigate = onNavigate,
                onCreateClick = {
                    showCreateMenu = true
                }
            )
        }
    }

    if (showCreateMenu) {
        CreateMenuDialog(
            onDismiss = {
                showCreateMenu = false
            },
            onSelect = { destination ->
                showCreateMenu = false
                onNavigate(destination)
            }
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
        containerColor = Color(0xFF17191D),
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
                        onClick = {
                            onSelect("create")
                        }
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
                        onClick = {
                            onSelect("storyCreate")
                        }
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
                        onClick = {
                            onSelect("videoCreate")
                        }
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
                        onClick = {
                            onSelect("stickers")
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Cerrar",
                    color = HomeGray
                )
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
            .background(
                Brush.linearGradient(gradient)
            )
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
