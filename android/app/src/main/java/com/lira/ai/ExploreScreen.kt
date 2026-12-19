package com.lira.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URL

private val ExploreBackground = Color(0xFF080A0E)
private val ExploreSurface = Color(0xFF12161D)
private val ExploreSurfaceRaised = Color(0xFF1A202A)
private val ExploreWhite = Color(0xFFF3F5F8)
private val ExploreMuted = Color(0xFF9BA5B4)
private val ExploreBorder = Color(0xFF293342)
private val ExploreBlue = Color(0xFF6C8DFF)
private val ExploreError = Color(0xFFFF8585)

private const val EXPLORE_PREFERENCES = "lira_explore_preferences"
private const val EXPLORE_RECENT_SEARCHES = "recent_account_searches"
private const val EXPLORE_MAX_RECENT_SEARCHES = 8

private fun loadRecentSearches(context: Context): List<String> {
    return try {
        context.getSharedPreferences(
            EXPLORE_PREFERENCES,
            Context.MODE_PRIVATE
        )
            .getString(EXPLORE_RECENT_SEARCHES, "")
            .orEmpty()
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(EXPLORE_MAX_RECENT_SEARCHES)
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveRecentSearch(
    context: Context,
    query: String
): List<String> {
    val cleanQuery = query.trim()

    if (cleanQuery.length < 2) {
        return loadRecentSearches(context)
    }

    val updated = (
        listOf(cleanQuery) +
            loadRecentSearches(context).filterNot {
                it.equals(cleanQuery, ignoreCase = true)
            }
        )
        .take(EXPLORE_MAX_RECENT_SEARCHES)

    context.getSharedPreferences(
        EXPLORE_PREFERENCES,
        Context.MODE_PRIVATE
    )
        .edit()
        .putString(EXPLORE_RECENT_SEARCHES, updated.joinToString("\n"))
        .apply()

    return updated
}

private fun removeRecentSearch(
    context: Context,
    query: String
): List<String> {
    val updated = loadRecentSearches(context).filterNot {
        it.equals(query, ignoreCase = true)
    }

    context.getSharedPreferences(
        EXPLORE_PREFERENCES,
        Context.MODE_PRIVATE
    )
        .edit()
        .putString(EXPLORE_RECENT_SEARCHES, updated.joinToString("\n"))
        .apply()

    return updated
}

@Composable
fun ExploreScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    val context = LocalContext.current

    var searchText by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf("") }
    var searchPerformed by remember { mutableStateOf(false) }
    var searchRequestVersion by remember { mutableStateOf(0) }
    var searchResults by remember {
        mutableStateOf<List<LiraAccountSearchResult>>(emptyList())
    }

    var isLoadingRecommendations by remember { mutableStateOf(false) }
    var recommendationsError by remember { mutableStateOf("") }
    var recommendationsLoaded by remember { mutableStateOf(false) }
    var recommendations by remember {
        mutableStateOf<List<LiraAccountSearchResult>>(emptyList())
    }

    val recentSearches = remember {
        mutableStateListOf<String>().apply {
            addAll(loadRecentSearches(context))
        }
    }

    var isLoadingGroups by remember { mutableStateOf(false) }
    var groupsError by remember { mutableStateOf("") }
    var publicGroups by remember {
        mutableStateOf<List<LiraRemoteGroup>>(emptyList())
    }
    val joiningGroupIds = remember { mutableStateListOf<String>() }
    val joinStatuses = remember { mutableStateMapOf<String, String>() }
    var joinNotice by remember { mutableStateOf("") }

    fun loadPublicGroups() {
        if (isLoadingGroups) return
        isLoadingGroups = true
        groupsError = ""

        LiraGroupsApi.getPublicGroups(limit = 50) { result ->
            isLoadingGroups = false
            result.fold(
                onSuccess = { response ->
                    publicGroups = LiraGroupsModels.groups(response)
                },
                onFailure = { error ->
                    groupsError = error.localizedMessage
                        ?: "No se pudieron cargar las comunidades."
                }
            )
        }
    }

    fun loadRecommendedAccounts() {
        if (isLoadingRecommendations) return
        isLoadingRecommendations = true
        recommendationsError = ""

        LiraAccountsApi.getRecommendedAccounts(limit = 12) { result ->
            isLoadingRecommendations = false
            recommendationsLoaded = true
            result.fold(
                onSuccess = { accounts -> recommendations = accounts },
                onFailure = { error ->
                    recommendations = emptyList()
                    recommendationsError = error.localizedMessage
                        ?: "No se pudieron cargar las recomendaciones."
                }
            )
        }
    }

    fun searchAccounts(query: String, requestVersion: Int) {
        val cleanQuery = query.trim()
        if (cleanQuery.length !in 2..40) {
            isSearching = false
            searchResults = emptyList()
            searchPerformed = cleanQuery.length > 40
            searchError = if (cleanQuery.length > 40) {
                "La búsqueda no puede superar los 40 caracteres."
            } else {
                ""
            }
            return
        }

        isSearching = true
        searchError = ""
        searchPerformed = true

        LiraAccountsApi.searchAccounts(cleanQuery) { result ->
            if (
                requestVersion != searchRequestVersion ||
                searchText.trim() != cleanQuery
            ) {
                return@searchAccounts
            }

            isSearching = false
            result.fold(
                onSuccess = { accounts ->
                    searchResults = accounts
                    val updated = saveRecentSearch(context, cleanQuery)
                    recentSearches.clear()
                    recentSearches.addAll(updated)
                },
                onFailure = { error ->
                    searchResults = emptyList()
                    searchError = error.localizedMessage
                        ?: "No se pudieron buscar cuentas."
                }
            )
        }
    }

    fun requestGroupJoin(group: LiraRemoteGroup) {
        if (
            group.id.isBlank() ||
            joiningGroupIds.contains(group.id) ||
            joinStatuses[group.id] == "pending"
        ) {
            return
        }

        joiningGroupIds.add(group.id)
        joinNotice = ""
        LiraGroupsApi.requestJoin(group.id) { result ->
            joiningGroupIds.remove(group.id)
            result.fold(
                onSuccess = {
                    joinStatuses[group.id] = "pending"
                    joinNotice = "Solicitud enviada a ${group.name}."
                },
                onFailure = { error ->
                    joinNotice = error.localizedMessage
                        ?: "No se pudo solicitar el ingreso."
                }
            )
        }
    }

    LaunchedEffect(searchText) {
        searchRequestVersion += 1
        val requestVersion = searchRequestVersion
        val cleanQuery = searchText.trim()

        searchError = ""
        searchResults = emptyList()
        searchPerformed = false
        isSearching = false

        if (cleanQuery.length < 2) return@LaunchedEffect
        if (cleanQuery.length > 40) {
            searchPerformed = true
            searchError = "La búsqueda no puede superar los 40 caracteres."
            return@LaunchedEffect
        }

        delay(350)
        if (requestVersion == searchRequestVersion) {
            searchAccounts(cleanQuery, requestVersion)
                    }
    }

    LaunchedEffect(Unit) {
        loadPublicGroups()
        loadRecommendedAccounts()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ExploreBackground)
    ) {
        ExploreTopBar(onBack = onBack)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 18.dp,
                top = 5.dp,
                end = 18.dp,
                bottom = 30.dp
            ),
            verticalArrangement = Arrangement.spacedBy(19.dp)
        ) {
            item {
                ExploreSearchField(
                    value = searchText,
                    isSearching = isSearching,
                    onValueChange = { searchText = it },
                    onClear = {
                        searchText = ""
                        searchResults = emptyList()
                        searchError = ""
                        searchPerformed = false
                    },
                    onSearch = {
                        searchRequestVersion += 1
                        searchAccounts(searchText, searchRequestVersion)
                    }
                )
            }

            if (searchText.isNotBlank()) {
                item {
                    ExploreSectionHeader(
                        title = "Personas",
                        subtitle = "Resultados de búsqueda"
                    )
                }

                if (isSearching && searchResults.isEmpty()) {
                    item { ExploreLoadingState("Buscando cuentas de LIRA…") }
                }

                if (searchError.isNotBlank()) {
                    item { ExploreMessageCard(searchError, isError = true) }
                }

                if (
                    searchPerformed && !isSearching &&
                    searchError.isBlank() && searchResults.isEmpty()
                ) {
                    item {
                        ExploreEmptyState(
                            title = "No encontramos personas",
                            message = "Prueba con otro nombre o identificador @usuario."
                        )
                    }
                }

                items(searchResults, key = { it.uid }) { account ->
                    ExploreAccountRow(
                        account = account,
                        onClick = { onOpenProfile(account.liraId) }
                    )
                }
            } else {
                if (recentSearches.isNotEmpty()) {
                    item {
                        ExploreRecentSearches(
                            searches = recentSearches,
                            onSelect = { searchText = it },
                            onRemove = { query ->
                                val updated = removeRecentSearch(context, query)
                                recentSearches.clear()
                                recentSearches.addAll(updated)
                            },
                            onClearAll = {
                                recentSearches.clear()
                                context.getSharedPreferences(
                                    EXPLORE_PREFERENCES,
                                    Context.MODE_PRIVATE
                                ).edit().remove(EXPLORE_RECENT_SEARCHES).apply()
                            }
                        )
                    }
                }

                item {
                    ExploreSectionHeader(
                        title = "Personas que podrías conocer",
                        subtitle = "Cuentas para descubrir en LIRA",
                        actionLabel = "Actualizar",
                        onAction = {
                            loadRecommendedAccounts()
                        },
                        actionEnabled = !isLoadingRecommendations
                    )
                }

                if (isLoadingRecommendations && recommendations.isEmpty()) {
                    item { ExploreLoadingState("Buscando recomendaciones…") }
                }

                if (recommendationsError.isNotBlank()) {
                    item {
                        ExploreMessageCard(
                            message = recommendationsError,
                            isError = true,
                            actionLabel = "Reintentar",
                            onAction = { loadRecommendedAccounts() },
                            actionEnabled = !isLoadingRecommendations
                        )
                    }
                }

                if (
                    recommendationsLoaded && !isLoadingRecommendations &&
                    recommendationsError.isBlank() && recommendations.isEmpty()
                ) {
                    item {
                        ExploreEmptyState(
                            title = "Todavía no hay sugerencias",
                            message = "Cuando haya más cuentas públicas, aparecerán aquí."
                        )
                    }
                }

                if (recommendations.isNotEmpty()) {
                    item {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            items(recommendations, key = { it.uid }) { account ->
                                ExploreSuggestedAccountCard(
                                    account = account,
                                    onClick = { onOpenProfile(account.liraId) }
                                )
                            }
                        }
                    }
                }

                item {
                    ExploreSectionHeader(
                        title = "Comunidades",
                        subtitle = "Encuentra espacios para compartir ideas",
                        actionLabel = "Actualizar",
                        onAction = { loadPublicGroups() },
                        actionEnabled = !isLoadingGroups
                    )
                }

                if (isLoadingGroups && publicGroups.isEmpty()) {
                    item { ExploreLoadingState("Cargando comunidades…") }
                }

                if (groupsError.isNotBlank()) {
                    item {
                        ExploreMessageCard(
                            message = groupsError,
                            isError = true,
                            actionLabel = "Reintentar",
                            onAction = { loadPublicGroups() },
                            actionEnabled = !isLoadingGroups
                        )
                    }
                }

                if (
                    !isLoadingGroups && groupsError.isBlank() &&
                    publicGroups.isEmpty()
                ) {
                    item {
                        ExploreEmptyState(
                            title = "No hay comunidades públicas",
                            message = "Vuelve más tarde para descubrir nuevos espacios."
                        )
                    }
                }

                if (joinNotice.isNotBlank()) {
                    item { ExploreMessageCard(joinNotice, isError = false) }
                }

                items(publicGroups, key = { it.id }) { group ->
                    ExploreCommunityCard(
                        group = group,
                        isJoining = joiningGroupIds.contains(group.id),
                        isPending = joinStatuses[group.id] == "pending",
                        onJoin = { requestGroupJoin(group) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExploreTopBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 17.dp, end = 20.dp, top = 16.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(ExploreSurface)
                .border(1.dp, ExploreBorder, CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            ExploreIcon(name = "back", color = ExploreWhite, size = 19.dp)
        }

        Spacer(modifier = Modifier.width(13.dp))

        Column {
            Text(
                text = "Explorar",
                color = ExploreWhite,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Descubre personas y comunidades",
                color = ExploreMuted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun ExploreSearchField(
    value: String,
    isSearching: Boolean,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(18.dp))
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ExploreIcon(name = "search", color = ExploreMuted, size = 22.dp)
        Spacer(modifier = Modifier.width(12.dp))

        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = TextStyle(
                color = ExploreWhite,
                fontSize = 15.sp
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            decorationBox = { innerTextField ->
                Box {
                    if (value.isEmpty()) {
                        Text(
                            text = "Buscar personas por nombre o @usuario",
                            color = ExploreMuted,
                            fontSize = 13.sp
                        )
                    }
                    innerTextField()
                }
            }
        )

        if (isSearching) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = ExploreBlue,
                strokeWidth = 2.dp
            )
        } else if (value.isNotEmpty()) {
            Box(
                               modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClear),
                contentAlignment = Alignment.Center
            ) {
                ExploreIcon(name = "close", color = ExploreMuted, size = 15.dp)
            }
        }
    }
}

@Composable
private fun ExploreSectionHeader(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = ExploreWhite,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = ExploreMuted,
                fontSize = 12.sp
            )
        }

        if (actionLabel != null && onAction != null) {
            TextButton(
                onClick = onAction,
                enabled = actionEnabled
            ) {
                Text(
                    text = actionLabel,
                    color = if (actionEnabled) ExploreBlue else ExploreMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ExploreRecentSearches(
    searches: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(20.dp))
            .padding(horizontal = 15.dp, vertical = 13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Búsquedas recientes",
                color = ExploreWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClearAll) {
                Text("Borrar todo", color = ExploreBlue, fontSize = 11.sp)
            }
        }

        searches.forEach { query ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(query) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExploreIcon(name = "history", color = ExploreMuted, size = 18.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = query,
                    color = ExploreWhite,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onRemove(query) },
                    contentAlignment = Alignment.Center
                ) {
                    ExploreIcon(name = "close", color = ExploreMuted, size = 13.dp)
                }
            }
        }
    }
}

@Composable
private fun ExploreAccountRow(
    account: LiraAccountSearchResult,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(17.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ExploreAvatar(
            photoUrl = account.photoUrl,
            displayName = account.displayName,
            modifier = Modifier.size(49.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.displayName.ifBlank { "Usuario de LIRA" },
                color = ExploreWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "@${account.liraId.removePrefix("@")}",
                color = ExploreMuted,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
        ExploreIcon(name = "chevron", color = ExploreMuted, size = 18.dp)
    }
}

@Composable
private fun ExploreSuggestedAccountCard(
    account: LiraAccountSearchResult,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(154.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(19.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 15.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ExploreAvatar(
            photoUrl = account.photoUrl,
            displayName = account.displayName,
            modifier = Modifier.size(58.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = account.displayName.ifBlank { "Usuario de LIRA" },
            color = ExploreWhite,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = "@${account.liraId.removePrefix("@")}",
            color = ExploreMuted,
            fontSize = 11.sp,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(11.dp))
        Text(
            text = "Ver perfil",
            color = ExploreBlue,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ExploreCommunityCard(
    group: LiraRemoteGroup,
    isJoining: Boolean,
    isPending: Boolean,
    onJoin: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(19.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(19.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ExploreSurfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = group.name.firstOrNull()?.uppercase() ?: "L",
                color = ExploreBlue,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.name,
                color = ExploreWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (group.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = group.description,
                    color = ExploreMuted,
                    fontSize = 12.sp,
                    maxLines = 3
                )
            }
            Spacer(modifier = Modifier.height(7.dp))
            Text(
                text = "${group.memberCount} miembros · Pública",
                color = ExploreMuted,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(7.dp))

            when {
                isPending -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ExploreIcon(name = "check", color = ExploreBlue, size = 15.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Solicitud enviada",
                            color = ExploreBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                isJoining -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = ExploreBlue,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "Enviando solicitud…",
                            color = ExploreMuted,
                            fontSize = 11.sp
                        )
                    }
                }
                else -> {
                    TextButton(
                        onClick = onJoin,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 0.dp,
                            vertical = 2.dp
                        )
                    ) {
                        Text(
                            text = "Solicitar unirse",
                            color = ExploreBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                                                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreAvatar(
    photoUrl: String?,
    displayName: String,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(photoUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(photoUrl) {
        bitmap = if (photoUrl.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                try {
                    URL(photoUrl).openStream().use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(ExploreSurfaceRaised)
            .border(1.dp, ExploreBorder, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val loadedBitmap = bitmap
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap.asImageBitmap(),
                contentDescription = "Foto de ${displayName.ifBlank { "usuario" }}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = displayName.firstOrNull()?.uppercase() ?: "L",
                color = ExploreBlue,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ExploreLoadingState(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(ExploreSurface)
            .padding(18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = ExploreBlue,
            strokeWidth = 2.dp
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = message, color = ExploreMuted, fontSize = 12.sp)
    }
}

@Composable
private fun ExploreMessageCard(
    message: String,
    isError: Boolean,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(
            text = message,
            color = if (isError) ExploreError else ExploreMuted,
            fontSize = 12.sp
        )
        if (actionLabel != null && onAction != null) {
            TextButton(
                onClick = onAction,
                enabled = actionEnabled
            ) {
                Text(actionLabel, color = ExploreBlue, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ExploreEmptyState(
    title: String,
    message: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(ExploreSurface)
            .border(1.dp, ExploreBorder, RoundedCornerShape(18.dp))
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ExploreIcon(name = "search", color = ExploreMuted, size = 25.dp)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = title,
            color = ExploreWhite,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = message,
            color = ExploreMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ExploreIcon(
    name: String,
    color: Color,
    size: androidx.compose.ui.unit.Dp
) {
    androidx.compose.foundation.Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
            width = w * 0.09f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round
        )
        val cx = w / 2f
        val cy = h / 2f

        when (name) {
            "search" -> {
                drawCircle(
                    color = color,
                    radius = w * 0.29f,
                    center = androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.42f),
                    style = stroke
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.63f, h * 0.63f),
                    androidx.compose.ui.geometry.Offset(w * 0.88f, h * 0.88f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "back" -> {
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.78f, h * 0.5f),
                    androidx.compose.ui.geometry.Offset(w * 0.2f, h * 0.5f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.2f, h * 0.5f),
                    androidx.compose.ui.geometry.Offset(w * 0.48f, h * 0.22f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.2f, h * 0.5f),
                    androidx.compose.ui.geometry.Offset(w * 0.48f, h * 0.78f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "close" -> {
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.24f, h * 0.24f),
                    androidx.compose.ui.geometry.Offset(w * 0.76f, h * 0.76f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.76f, h * 0.24f),
                    androidx.compose.ui.geometry.Offset(w * 0.24f, h * 0.76f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "history" -> {
                drawArc(
                    color = color,
                    startAngle = -48f,
                    sweepAngle = 300f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(w * 0.13f, h * 0.13f),
                    size = androidx.compose.ui.geometry.Size(w * 0.74f, h * 0.74f),
                    style = stroke
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(cx, h * 0.27f),
                    androidx.compose.ui.geometry.Offset(cx, cy),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(cx, cy),
                    androidx.compose.ui.geometry.Offset(w * 0.69f, h * 0.62f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "chevron" -> {
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.2f),
                    androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.5f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.5f),
                    androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.8f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            "check" -> {
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.18f, h * 0.52f),
                    androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.75f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color,
                    androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.75f),
                    androidx.compose.ui.geometry.Offset(w * 0.84f, h * 0.25f),
                    stroke.width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
        }
    }
}
