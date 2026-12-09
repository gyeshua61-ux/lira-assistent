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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
                item { FeedSelector() }

                items(
                    listOf(
                        FeedPost(
                            username = "Comunidad LIRA",
                            time = "Hace 12 minutos",
                            description = "Bienvenidos al espacio de LIRA. Comparte tus ideas, proyectos y descubre lo que está creando la comunidad.",
                            likes = "128",
                            comments = "24",
                            mediaLabel = "Publicación de la comunidad"
                        ),
                        FeedPost(
                            username = "Proyectos",
                            time = "Hace 35 minutos",
                            description = "Un nuevo proyecto comienza con una idea. Muéstrale al mundo lo que estás construyendo.",
                            likes = "86",
                            comments = "17",
                            mediaLabel = "Vista previa del proyecto"
                        )
                    )
                ) { post ->
                    PostCard(post = post)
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
                fontSize = 21.sp,
                fontWeight = FontWeight.Normal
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
private fun FeedSelector() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Text(
            text = "Para ti",
            color = HomeWhite,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "Siguiendo",
            color = HomeGray,
            fontSize = 15.sp
        )

        Text(
            text = "Proyectos",
            color = HomeGray,
            fontSize = 15.sp
        )
    }
}

private data class FeedPost(
    val username: String,
    val time: String,
    val description: String,
    val likes: String,
    val comments: String,
    val mediaLabel: String
)

@Composable
private fun PostCard(post: FeedPost) {
    var liked by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }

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

            Text(
                text = "•••",
                color = HomeWhite,
                fontSize = 20.sp
            )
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
                fontSize = 25.sp
            )

            Text(
                text = "➤",
                color = HomeWhite,
                fontSize = 23.sp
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
            text = "Ver los ${post.comments} comentarios",
            color = HomeGray,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 17.dp)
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
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BottomItem("⌂", "Inicio", true) {
            onNavigate("home")
        }
        BottomItem("⌕", "Explorar") {
            onNavigate("explore")
        }
        BottomItem("+", "Crear") {
            onNavigate("create")
        }
        BottomItem("✉", "Mensajes") {
            onNavigate("messages")
        }
        BottomItem("○", "Perfil") {
            onNavigate("profile")
        }
    }
}

@Composable
private fun BottomItem(
    symbol: String,
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = symbol,
            color = if (selected) HomeWhite else HomeGray,
            fontSize = 23.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = label,
            color = if (selected) HomeWhite else HomeGray,
            fontSize = 9.sp
        )
    }
}
