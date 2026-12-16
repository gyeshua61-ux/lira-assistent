package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val StickerPanelBlack = Color(0xFF08090B)
private val StickerPanelSurface = Color(0xFF17191D)
private val StickerPanelWhite = Color(0xFFF0F1F3)
private val StickerPanelGray = Color(0xFFAEB3BC)
private val StickerPanelMuted = Color(0xFF777D87)
private val StickerPanelBlue = Color(0xFF4267D5)

/**
 * Modelo visual para una pegatina que venga de la futura API de colección.
 * No representa un archivo ficticio: la pantalla recibe únicamente stickers reales.
 */
data class LiraStickerPanelItem(
    val id: String,
    val title: String,
    val symbol: String,
    val isFavorite: Boolean = false,
    val isRecent: Boolean = false,
    val hasAudio: Boolean = false
)

private enum class LiraStickerTab(val title: String) {
    RECENT("Recientes"),
    FAVORITES("Favoritos"),
    MINE("Mis stickers")
}

@Composable
fun LiraStickerPanel(
    stickers: List<LiraStickerPanelItem> = emptyList(),
    onClose: () -> Unit,
    onCreateSticker: () -> Unit,
    onStickerSelected: (LiraStickerPanelItem) -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(LiraStickerTab.RECENT) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }

    val visibleStickers = remember(stickers, selectedTab, searchText) {
        stickers.filter { sticker ->
            val matchesTab = when (selectedTab) {
                LiraStickerTab.RECENT -> sticker.isRecent
                LiraStickerTab.FAVORITES -> sticker.isFavorite
                LiraStickerTab.MINE -> true
            }
            val matchesSearch = searchText.isBlank() ||
                sticker.title.contains(searchText, ignoreCase = true)
            matchesTab && matchesSearch
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = StickerPanelBlack
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 17.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 15.dp, bottom = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PanelAction(
                    symbol = "‹",
                    contentDescription = "Volver",
                    onClick = onClose,
                    symbolSize = 34
                )

                Text(
                    text = "Stickers",
                    color = StickerPanelWhite,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                )

                PanelAction(
                    symbol = "⌕",
                    contentDescription = "Buscar stickers",
                    onClick = { searchVisible = !searchVisible },
                    symbolSize = 28
                )
                PanelAction(
                    symbol = "◷",
                    contentDescription = "Stickers recientes",
                    onClick = { selectedTab = LiraStickerTab.RECENT },
                    symbolSize = 23,
                    selected = selectedTab == LiraStickerTab.RECENT
                )
                PanelAction(
                    symbol = "♡",
                    contentDescription = "Stickers favoritos",
                    onClick = { selectedTab = LiraStickerTab.FAVORITES },
                    symbolSize = 25,
                    selected = selectedTab == LiraStickerTab.FAVORITES
                )
                PanelAction(
                    symbol = "+",
                    contentDescription = "Crear sticker",
                    onClick = onCreateSticker,
                    symbolSize = 27,
                    accent = true
                )
            }

            if (searchVisible) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(StickerPanelSurface)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⌕", color = StickerPanelGray, fontSize = 20.sp)
                    Spacer(Modifier.width(9.dp))
                    BasicTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = StickerPanelWhite,
                            fontSize = 14.sp
                        ),
                        decorationBox = { innerTextField ->
                            Box {
                                if (searchText.isEmpty()) {
                                    Text(
                                        "Buscar en tus stickers",
                                        color = StickerPanelMuted,
                                        fontSize = 13.sp
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )
                    if (searchText.isNotEmpty()) {
                        Text(
                            "×",
                            color = StickerPanelGray,
                            fontSize = 20.sp,
                            modifier = Modifier.clickable { searchText = "" }
                        )
                    }
                }
                Spacer(Modifier.height(13.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiraStickerTab.values().forEach { tab ->
                    Column(
                        modifier = Modifier
                            .clickable { selectedTab = tab }
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = tab.title,
                            color = if (selectedTab == tab) {
                                StickerPanelWhite
                            } else {
                                StickerPanelMuted
                            },
                            fontSize = 13.sp,
                            fontWeight = if (selectedTab == tab) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            }
                        )
                        Spacer(Modifier.height(7.dp))
                        Box(
                            modifier = Modifier
                                .width(if (selectedTab == tab) 24.dp else 8.dp)
                                .height(2.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selectedTab == tab) StickerPanelBlue
                                    else Color.Transparent
                                )
                        )
                    }
                }
            }

            if (visibleStickers.isEmpty()) {
                EmptyStickerCollection(
                    selectedTab = selectedTab,
                    searchText = searchText,
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(top = 7.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    verticalArrangement = Arrangement.spacedBy(17.dp)
                ) {
                    items(
                        items = visibleStickers,
                        key = { it.id }
                    ) { sticker ->
                        StickerGridItem(
                            sticker = sticker,
                            onClick = { onStickerSelected(sticker) }
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 9.dp, bottom = 15.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onCreateSticker),
                color = StickerPanelSurface,
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(StickerPanelBlue),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+", color = Color.White, fontSize = 25.sp)
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp)
                    ) {
                        Text(
                            "Crear o importar stickers",
                            color = StickerPanelWhite,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "Abre el creador de stickers de LIRA",
                            color = StickerPanelGray,
                            fontSize = 11.sp
                        )
                    }
                    Text("›", color = StickerPanelGray, fontSize = 26.sp)
                }
            }
        }
    }
}

@Composable
private fun PanelAction(
    symbol: String,
    contentDescription: String,
    onClick: () -> Unit,
    symbolSize: Int,
    selected: Boolean = false,
    accent: Boolean = false
) {
    val tint = when {
        accent -> Color.White
        selected -> StickerPanelBlue
        else -> StickerPanelGray
    }
    Box(
        modifier = Modifier
            .padding(start = 2.dp)
            .size(34.dp)
            .clip(CircleShape)
            .background(if (accent) StickerPanelBlue else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            color = tint,
            fontSize = symbolSize.sp,
            textAlign = TextAlign.Center,
            fontWeight = if (accent) FontWeight.Medium else FontWeight.Normal
        )
    }
}

@Composable
private fun EmptyStickerCollection(
    selectedTab: LiraStickerTab,
    searchText: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(98.dp)
                .clip(RoundedCornerShape(26.dp, 38.dp, 30.dp, 24.dp))
                .background(StickerPanelSurface)
                .border(
                    width = 1.dp,
                    color = StickerPanelGray.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(26.dp, 38.dp, 30.dp, 24.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text("✦", color = StickerPanelWhite, fontSize = 43.sp)
        }
        Spacer(Modifier.height(19.dp))
        val title = when {
            searchText.isNotBlank() -> "No se encontraron stickers"
            selectedTab == LiraStickerTab.RECENT -> "Aún no hay stickers recientes"
            selectedTab == LiraStickerTab.FAVORITES -> "Aún no tienes favoritos"
            else -> "Tu colección está vacía"
        }
        Text(
            title,
            color = StickerPanelWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(7.dp))
        Text(
            if (searchText.isNotBlank()) {
                "Prueba con otro nombre o elimina la búsqueda."
            } else {
                "Cuando guardes tus stickers, aparecerán aquí con su contorno original."
            },
            color = StickerPanelGray,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center
        )
    }
    }

@Composable
private fun StickerGridItem(
    sticker: LiraStickerPanelItem,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(76.dp)
                .clip(RoundedCornerShape(17.dp, 27.dp, 22.dp, 13.dp))
                .background(StickerPanelSurface)
                .border(
                    width = 1.2.dp,
                    color = StickerPanelWhite.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(17.dp, 27.dp, 22.dp, 13.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = sticker.symbol,
                fontSize = 39.sp
            )
            if (sticker.hasAudio) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC08090B))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(
                        "AUDIO",
                        color = Color.White,
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = sticker.title,
            color = StickerPanelGray,
            fontSize = 10.sp,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}
