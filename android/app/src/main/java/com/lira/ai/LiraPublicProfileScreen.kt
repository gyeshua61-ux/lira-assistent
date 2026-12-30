package com.lira.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LiraModernProfileScreen(
    displayName: String = "prueba",
    username: String = "yeshua_229",
    postsCount: Int = 0,
    followersCount: Int = 0,
    followingCount: Int = 1,
    profileImage: ImageBitmap? = null,
    onBackClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onEditProfileClick: () -> Unit,
    onShareProfileClick: () -> Unit,
    onSelectBottomTab: (Int) -> Unit,
    onCreateClick: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) }

    val coverGradient = Brush.verticalGradient(
        colors = listOf(Color(0xFF26282E), Color(0xFF191A1F))
    )

    val avatarRimGradient = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.35f),
            Color.White.copy(alpha = 0.06f)
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF000000))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 105.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. PORTADA
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .background(coverGradient),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    GalleryPlaceholderIcon(
                        tint = Color(0xFF71717A),
                        sizeDp = 28
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Portada del perfil",
                        color = Color(0xFF71717A),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassBubbleSurface(
                        modifier = Modifier.size(42.dp),
                        shape = CircleShape,
                        onClick = onBackClick
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = "Regresar",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    GlassBubbleSurface(
                        modifier = Modifier.size(42.dp),
                        shape = CircleShape,
                        onClick = onSettingsClick
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Ajustes",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // 2. FOTO REAL CENTRADA CON ARO DE CRISTAL
            Box(
                modifier = Modifier
                    .offset(y = (-48).dp)
                    .size(104.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF000000))
                    .border(
                        width = 1.5.dp,
                        brush = avatarRimGradient,
                        shape = CircleShape
                    )
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF1E2530),
                                Color(0xFF0F131A)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (profileImage != null) {
                    Image(
                        bitmap = profileImage,
                        contentDescription = "Foto de perfil",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Text(
                        text = displayName.firstOrNull()?.uppercase() ?: "L",
                        color = Color(0xFF94A3B8),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }

            // 3. NOMBRE Y USUARIO
            Column(
                modifier = Modifier.offset(y = (-36).dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = displayName,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "@$username",
                    color = Color(0xFFA1A1AA),
                    fontSize = 14.sp
                )
            }

            // 4. BOTONES
            Row(
                modifier = Modifier
                    .offset(y = (-18).dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .clickable { onEditProfileClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Editar perfil",
                        color = Color.Black,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                GlassBubbleSurface(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    onClick = onShareProfileClick
                ) {
                    Text(
                        text = "Compartir perfil",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 5. ESTADÍSTICAS
            Row(
                modifier = Modifier
                    .offset(y = (-4).dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CleanStatItem(postsCount, "Publicaciones")
                CleanStatItem(followersCount, "Seguidores")
                CleanStatItem(followingCount, "Seguidos")
            }

            Spacer(Modifier.height(10.dp))
            Divider(
                color = Color.White.copy(alpha = 0.08f),
                thickness = 1.dp
            )

            // 6. PESTAÑAS
            Row(modifier = Modifier.fillMaxWidth()) {
                ProfileTabButton(
                    selected = selectedTab == 0,
                    label = "Publicaciones",
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f),
                    iconContent = { tint ->
                        GridVectorIcon(tint = tint)
                    }
                )

                ProfileTabButton(
                    selected = selectedTab == 1,
                    label = "Reposteos",
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f),
                    iconContent = { tint ->
                        RepostVectorIcon(tint = tint)
                    }
                )

                ProfileTabButton(
                    selected = selectedTab == 2,
                    label = "Me gusta",
                    onClick = { selectedTab = 2 },
                    modifier = Modifier.weight(1f),
                    iconContent = { tint ->
                        Icon(
                            imageVector = Icons.Rounded.FavoriteBorder,
                            contentDescription = "Me gusta",
                            tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }

            // 7. CUADRÍCULA VISUAL
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .background(Color(0xFF141417)),
                            contentAlignment = Alignment.Center
                        ) {
                            GalleryPlaceholderIcon(
                                tint = Color(0xFF52525B),
                                sizeDp = 24
                            )
                        }
                    }
                }
            }
        }

        // 8. BARRA INFERIOR
        LiquidGlassBottomNav(
            selectedIndex = 3,
            onSelect = onSelectBottomTab,
            onCreateClick = onCreateClick,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun CleanStatItem(
    count: Int,
    label: String
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = count.toString(),
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = Color(0xFFA1A1AA),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ProfileTabButton(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconContent: @Composable (Color) -> Unit
) {
    val tint = if (selected) Color.White else Color(0xFF71717A)

    Column(
        modifier = modifier
            .clickable { onClick() }
            .padding(top = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        iconContent(tint)
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 12.sp,
            fontWeight = if (selected) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            }
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(2.dp)
                .background(
                    if (selected) Color.White else Color.Transparent
                )
        )
    }
}

@Composable
private fun GridVectorIcon(tint: Color) {
    Canvas(modifier = Modifier.size(19.dp)) {
        val stroke = Stroke(
            width = 1.7.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )

        drawRect(
            color = tint,
            topLeft = Offset(size.width * 0.12f, size.height * 0.12f),
            size = Size(size.width * 0.76f, size.height * 0.76f),
            style = stroke
        )

        drawLine(
            color = tint,
            start = Offset(size.width * 0.38f, size.height * 0.12f),
            end = Offset(size.width * 0.38f, size.height * 0.88f),
            strokeWidth = 1.5.dp.toPx()
        )

        drawLine(
            color = tint,
            start = Offset(size.width * 0.62f, size.height * 0.12f),
            end = Offset(size.width * 0.62f, size.height * 0.88f),
            strokeWidth = 1.5.dp.toPx()
        )

        drawLine(
            color = tint,
            start = Offset(size.width * 0.12f, size.height * 0.38f),
            end = Offset(size.width * 0.88f, size.height * 0.38f),
            strokeWidth = 1.5.dp.toPx()
        )

        drawLine(
            color = tint,
            start = Offset(size.width * 0.12f, size.height * 0.62f),
            end = Offset(size.width * 0.88f, size.height * 0.62f),
            strokeWidth = 1.5.dp.toPx()
        )
    }
}

@Composable
private fun RepostVectorIcon(tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = Stroke(
            width = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )

        val path = Path().apply {
            moveTo(size.width * 0.22f, size.height * 0.42f)
            lineTo(size.width * 0.22f, size.height * 0.32f)
            quadraticBezierTo(
                size.width * 0.22f,
                size.height * 0.20f,
                size.width * 0.35f,
                size.height * 0.20f
            )
            lineTo(size.width * 0.78f, size.height * 0.20f)
            moveTo(size.width * 0.66f, size.height * 0.10f)
            lineTo(size.width * 0.80f, size.height * 0.20f)
            lineTo(size.width * 0.66f, size.height * 0.30f)

            moveTo(size.width * 0.78f, size.height * 0.58f)
            lineTo(size.width * 0.78f, size.height * 0.68f)
            quadraticBezierTo(
                size.width * 0.78f,
                size.height * 0.80f,
                size.width * 0.65f,
                size.height * 0.80f
            )
            lineTo(size.width * 0.22f, size.height * 0.80f)
            moveTo(size.width * 0.34f, size.height * 0.70f)
            lineTo(size.width * 0.20f, size.height * 0.80f)
            lineTo(size.width * 0.34f, size.height * 0.90f)
        }

        drawPath(path = path, color = tint, style = stroke)
    }
}

@Composable
private fun GalleryPlaceholderIcon(
    tint: Color,
    sizeDp: Int
) {
    Canvas(modifier = Modifier.size(sizeDp.dp)) {
        val stroke = Stroke(
            width = 1.7.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )

        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.12f, size.height * 0.18f),
            size = Size(size.width * 0.76f, size.height * 0.64f),
            cornerRadius = CornerRadius(3.dp.toPx()),
            style = stroke
        )

        drawCircle(
            color = tint,
            radius = size.width * 0.07f,
            center = Offset(size.width * 0.34f, size.height * 0.38f),
            style = stroke
        )

        val mountain = Path().apply {
            moveTo(size.width * 0.16f, size.height * 0.76f)
            lineTo(size.width * 0.44f, size.height * 0.52f)
            lineTo(size.width * 0.60f, size.height * 0.65f)
            lineTo(size.width * 0.72f, size.height * 0.55f)
            lineTo(size.width * 0.85f, size.height * 0.76f)
        }

        drawPath(
            path = mountain,
            color = tint,
            style = stroke
        )
    }
}
