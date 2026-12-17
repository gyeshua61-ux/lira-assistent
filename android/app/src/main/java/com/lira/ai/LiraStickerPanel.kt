package com.lira.ai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import java.util.Locale

private val StickerPanelBlack = Color(0xFF08090B)
private val StickerPanelSurface = Color(0xFF17191D)
private val StickerPanelWhite = Color(0xFFF0F1F3)
private val StickerPanelGray = Color(0xFFAEB3BC)
private val StickerPanelMuted = Color(0xFF777D87)
private val StickerPanelBlue = Color(0xFF4267D5)
private val StickerPanelRed = Color(0xFFE46B75)

private const val STICKER_PANEL_PREFERENCES = "lira_sticker_panel_preferences"
private const val RECENT_STICKER_LIMIT = 20
private const val STICKER_PAGE_SIZE = 100

/**
 * Elemento real del selector. El ID corresponde al borrador guardado en la API.
 * La colección no inventa stickers: se construye con los registros del servidor.
 */
data class LiraStickerPanelItem(
    val id: String,
    val title: String,
    val symbol: String,
    val isFavorite: Boolean = false,
    val isRecent: Boolean = false,
    val hasAudio: Boolean = false,
    val sizeLabel: String = "",
    val isReceived: Boolean = false
)

private enum class LiraStickerTab(val title: String) {
    RECENT("Recientes"),
    FAVORITES("Favoritos"),
    SAVED("Guardados"),
    MINE("Mis stickers")
}

@Composable
fun LiraStickerPanel(
    stickers: List<LiraStickerPanelItem> = emptyList(),
    onClose: () -> Unit,
    onCreateSticker: () -> Unit,
    onStickerSelected: (LiraStickerPanelItem) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val currentUserId = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val favoriteStorageKey = remember(currentUserId) {
        "favorites_${currentUserId.ifBlank { "local" }}"
    }
    val preferences = remember(context) {
        context.getSharedPreferences(
            STICKER_PANEL_PREFERENCES,
            Context.MODE_PRIVATE
        )
    }

    var favoriteIds by remember(currentUserId) {
        mutableStateOf(
            preferences.getStringSet(favoriteStorageKey, mutableSetOf<String>())
                ?.toSet()
                .orEmpty()
        )
    }

    var collectionItems by remember {
        mutableStateOf(stickers)
    }
    var isLoadingCollection by remember {
        mutableStateOf(false)
    }
    var collectionError by remember {
        mutableStateOf<String?>(null)
    }

    var selectedTab by remember { mutableStateOf(LiraStickerTab.RECENT) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }

    fun loadSavedStickerItems(): List<LiraStickerPanelItem> {
        return LiraSavedStickerStore
            .load(context, currentUserId)
            .map { savedSticker ->
                LiraStickerPanelItem(
                    id = savedSticker.id,
                    title = "Sticker guardado",
                    symbol = "▶",
                    isFavorite = savedSticker.id in favoriteIds,
                    isRecent = false,
                    hasAudio = false,
                    sizeLabel = "",
                    isReceived = true
                )
            }
    }

    /*
     * La API devuelve los borradores privados ordenados del más nuevo al más
     * antiguo. Los stickers recibidos se leen del almacenamiento local y
     * aparecen en la pestaña Guardados.
     */
    fun loadStickerCollection() {
        if (isLoadingCollection) return

        isLoadingCollection = true
        collectionError = null

        LiraStickerApi.listDrafts(
            limit = STICKER_PAGE_SIZE,
            offset = 0
        ) { result ->
            isLoadingCollection = false

            result.onSuccess { page ->
                val storedFavorites = preferences
                    .getStringSet(favoriteStorageKey, mutableSetOf<String>())
                    ?.toSet()
                    .orEmpty()

                favoriteIds = storedFavorites

                val ownStickers = page.items
                    .filter { draft ->
                        draft.state.uppercase(Locale.ROOT) !in setOf(
                            "DELETED",
                            "DELETING"
                        )
                    }
                    .sortedByDescending { draft ->
                        draft.createdAt.orEmpty()
                    }
                    .mapIndexed { index, draft ->
                        LiraStickerPanelItem(
                            id = draft.id,
                            title = "Sticker",
                            symbol = "✦",
                            isFavorite = draft.id in storedFavorites,
                            isRecent = index < RECENT_STICKER_LIMIT,
                            hasAudio = false,
                            sizeLabel = formatStickerSize(draft.sizeBytes)
                        )
                    }

                collectionItems = ownStickers + loadSavedStickerItems()
            }.onFailure { error ->
                collectionItems = loadSavedStickerItems()
                collectionError = error.localizedMessage
                    ?.takeIf { it.isNotBlank() }
                    ?: "No se pudo cargar tu colección de stickers."
            }
        }
    }

    fun toggleFavorite(stickerId: String) {
        val updatedFavorites = if (stickerId in favoriteIds) {
            favoriteIds - stickerId
        } else {
            favoriteIds + stickerId
        }

        favoriteIds = updatedFavorites

        preferences.edit()
            .putStringSet(
                favoriteStorageKey,
                updatedFavorites.toMutableSet()
            )
            .apply()

        collectionItems = collectionItems.map { sticker ->
            if (sticker.id == stickerId) {
                sticker.copy(isFavorite = stickerId in updatedFavorites)
            } else {
                sticker
            }
        }
    }

    LaunchedEffect(currentUserId) {
        loadStickerCollection()
    }

    val visibleStickers = remember(
        collectionItems,
        selectedTab,
        searchText
    ) {
        collectionItems.filter { sticker ->
            val matchesTab = when (selectedTab) {
                LiraStickerTab.RECENT -> sticker.isRecent
                LiraStickerTab.FAVORITES -> sticker.isFavorite
                LiraStickerTab.SAVED -> sticker.isReceived
                LiraStickerTab.MINE -> !sticker.isReceived
            }
            val matchesSearch = searchText.isBlank() ||
                sticker.title.contains(searchText, ignoreCase = true)
            matchesTab && matchesSearch
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 370.dp, max = 520.dp),
        color = StickerPanelBlack,
        shape = RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 24.dp
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Stickers",
                    color = StickerPanelWhite,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )

                PanelAction(
                    symbol = "⌕",
                    contentDescription = "Buscar stickers",
                    onClick = { searchVisible = !searchVisible },
                    symbolSize = 27
                )

                PanelAction(
                    symbol = "↻",
                    contentDescription = "Actualizar colección",
                    onClick = { loadStickerCollection() },
                    symbolSize = 22
                )

                PanelAction(
                    symbol = "×",
                    contentDescription = "Cerrar panel",
                    onClick = onClose,
                    symbolSize = 25
                )
            }

            if (searchVisible) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(StickerPanelSurface)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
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
                            modifier = Modifier.clickable {
                                searchText = ""
                            }
                        )
                    }
                }
                Spacer(Modifier.height(9.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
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
                            fontSize = 12.sp,
                            fontWeight = if (selectedTab == tab) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            }
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .width(if (selectedTab == tab) 23.dp else 7.dp)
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

            if (isLoadingCollection && collectionItems.isEmpty()) {
                StickerCollectionLoading(
                    modifier = Modifier.weight(1f)
                )
            } else if (
                collectionItems.isEmpty() &&
                collectionError != null
            ) {
                EmptyStickerCollection(
                    selectedTab = selectedTab,
                    searchText = searchText,
                    errorMessage = collectionError,
                    onRetry = { loadStickerCollection() },
                    modifier = Modifier.weight(1f)
                )
            } else if (visibleStickers.isEmpty()) {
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
                    contentPadding = PaddingValues(
                        top = 5.dp,
                        bottom = 10.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(
                        items = visibleStickers,
                        key = { it.id }
                    ) { sticker ->
                        StickerGridItem(
                            sticker = sticker,
                            onClick = { onStickerSelected(sticker) },
                            onFavoriteToggle = {
                                toggleFavorite(sticker.id)
                            }
                        )
                    }
                }
            }

            if (collectionError != null && collectionItems.isNotEmpty()) {
                Text(
                    text = collectionError.orEmpty(),
                    color = StickerPanelRed,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .clickable(onClick = onCreateSticker),
                color = StickerPanelSurface,
                shape = RoundedCornerShape(15.dp)
            ) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = 13.dp,
                        vertical = 10.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(35.dp)
                            .clip(CircleShape)
                            .background(StickerPanelBlue),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+", color = Color.White, fontSize = 24.sp)
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 11.dp)
                    ) {
                        Text(
                            "Crear sticker",
                            color = StickerPanelWhite,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Crear desde un video de tu galería",
                            color = StickerPanelGray,
                            fontSize = 10.sp
                        )
                    }
                    Text("›", color = StickerPanelGray, fontSize = 23.sp)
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
            .size(33.dp)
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
private fun StickerCollectionLoading(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            color = StickerPanelBlue,
            strokeWidth = 2.dp
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "Cargando tus stickers...",
            color = StickerPanelGray,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun EmptyStickerCollection(
    selectedTab: LiraStickerTab,
    searchText: String,
    errorMessage: String? = null,
    onRetry: () -> Unit = {},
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
                .size(82.dp)
                .clip(RoundedCornerShape(23.dp))
                .background(StickerPanelSurface)
                .border(
                    width = 1.dp,
                    color = StickerPanelGray.copy(alpha = 0.22f),
                    shape = RoundedCornerShape(23.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text("✦", color = StickerPanelWhite, fontSize = 37.sp)
        }
        Spacer(Modifier.height(15.dp))
        val title = when {
            errorMessage != null -> "No se pudo cargar la colección"
            searchText.isNotBlank() -> "No se encontraron stickers"
            selectedTab == LiraStickerTab.RECENT -> "Aún no hay stickers recientes"
            selectedTab == LiraStickerTab.FAVORITES -> "Aún no tienes favoritos"
            selectedTab == LiraStickerTab.SAVED -> "Aún no has guardado stickers"
            else -> "Tu colección está vacía"
        }
        Text(
            title,
            color = StickerPanelWhite,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(7.dp))
        val description = when {
            errorMessage != null -> errorMessage
            searchText.isNotBlank() -> "Prueba con otro nombre o elimina la búsqueda."
            selectedTab == LiraStickerTab.FAVORITES -> {
                "Toca el corazón de un sticker para guardarlo en Favoritos."
            }
            selectedTab == LiraStickerTab.RECENT -> {
                "Los stickers que envíes aparecerán aquí automáticamente."
            }
            selectedTab == LiraStickerTab.SAVED -> {
                "Los stickers que guardes desde un mensaje aparecerán aquí."
            }
            else -> "Los stickers que crees aparecerán aquí automáticamente."
        }
        Text(
            description,
            color = StickerPanelGray,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center
        )

        if (errorMessage != null) {
            Spacer(Modifier.height(14.dp))
            Text(
                "Reintentar",
                color = StickerPanelBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onRetry)
            )
        }
    }
}

@Composable
private fun StickerGridItem(
    sticker: LiraStickerPanelItem,
    onClick: () -> Unit,
    onFavoriteToggle: () -> Unit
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
                .aspectRatio(1f)
                .clip(RoundedCornerShape(15.dp))
                .background(StickerPanelSurface)
                .border(
                    width = 1.dp,
                    color = StickerPanelWhite.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(15.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = sticker.symbol,
                fontSize = 34.sp,
                color = StickerPanelWhite
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC08090B))
                    .clickable(onClick = onFavoriteToggle),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (sticker.isFavorite) "♥" else "♡",
                    color = if (sticker.isFavorite) {
                        StickerPanelRed
                    } else {
                        StickerPanelWhite
                    },
                    fontSize = 14.sp
                )
            }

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
        if (sticker.sizeLabel.isNotBlank()) {
            Text(
                text = sticker.sizeLabel,
                color = StickerPanelMuted,
                fontSize = 9.sp,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun formatStickerSize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(
            Locale.getDefault(),
            "%.1f MB",
            bytes / (1024.0 * 1024.0)
        )

        bytes >= 1024L -> String.format(
            Locale.getDefault(),
            "%.1f KB",
            bytes / 1024.0
        )

        else -> "$bytes B"
    }
}
