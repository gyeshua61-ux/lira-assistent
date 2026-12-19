package com.lira.ai

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val ExploreBackground = Color(0xFF08090B)
private val ExploreSurface = Color(0xFF15171B)
private val ExploreSurfaceLight = Color(0xFF202329)
private val ExploreWhite = Color(0xFFF0F1F3)
private val ExploreMuted = Color(0xFFAEB3BC)
private val ExploreBorder = Color(0xFF30343B)
private val ExploreError = Color(0xFFFF7777)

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
        .putString(
            EXPLORE_RECENT_SEARCHES,
            updated.joinToString("\n")
        )
        .apply()

    return updated
}

@Composable
fun ExploreScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    val context = LocalContext.current

    var searchText by remember {
        mutableStateOf("")
    }

    var isSearching by remember {
        mutableStateOf(false)
    }

    var searchError by remember {
        mutableStateOf("")
    }

    var searchPerformed by remember {
        mutableStateOf(false)
    }

    var searchRequestVersion by remember {
        mutableStateOf(0)
    }

    var searchResults by remember {
        mutableStateOf<List<LiraAccountSearchResult>>(emptyList())
    }

    var isLoadingRecommendations by remember {
        mutableStateOf(false)
    }

    var recommendationsError by remember {
        mutableStateOf("")
    }

    var recommendationsLoaded by remember {
        mutableStateOf(false)
    }

    var recommendations by remember {
        mutableStateOf<List<LiraAccountSearchResult>>(emptyList())
    }

    val recentSearches = remember {
        mutableStateListOf<String>().apply {
            addAll(loadRecentSearches(context))
        }
    }

    var isLoadingGroups by remember {
        mutableStateOf(false)
    }

    var groupsError by remember {
        mutableStateOf("")
    }

    var publicGroups by remember {
        mutableStateOf<List<LiraRemoteGroup>>(emptyList())
    }

    val joiningGroupIds = remember {
        mutableStateListOf<String>()
    }

    val joinStatuses = remember {
        mutableStateMapOf<String, String>()
    }

    var joinNotice by remember {
        mutableStateOf("")
    }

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
                onSuccess = { accounts ->
                    recommendations = accounts
                },
                onFailure = { error ->
                    recommendations = emptyList()
                    recommendationsError = error.localizedMessage
                        ?: "No se pudieron cargar las recomendaciones."
                }
            )
        }
    }

    fun searchAccounts(
        query: String,
        requestVersion: Int
    ) {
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

                    val updated = saveRecentSearch(
                        context,
                        cleanQuery
                    )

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

        if (cleanQuery.length < 2) {
            return@LaunchedEffect
        }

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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 20.dp,
                    vertical = 16.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onBack
            ) {
                Text(
                    text = "‹",
                    color = ExploreWhite,
                    fontSize = 32.sp
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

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

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                ExploreSectionTitle(
                    title = "Personas",
                    subtitle = "Busca por nombre o identificador LIRA"
                )
            }

            item {
                                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            ExploreSurface,
                            RoundedCornerShape(18.dp)
                        )
                        .padding(16.dp)
                ) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = {
                            searchText = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = {
                            Text("Nombre o @usuario")
                        },
                        placeholder = {
                            Text("Buscar personas en LIRA")
                        },
                        shape = RoundedCornerShape(13.dp),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                searchRequestVersion += 1
                                searchAccounts(
                                    searchText,
                                    searchRequestVersion
                                )
                            }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = ExploreWhite,
                            unfocusedTextColor = ExploreWhite,
                            focusedBorderColor = ExploreWhite,
                            unfocusedBorderColor = ExploreBorder,
                            focusedLabelColor = ExploreWhite,
                            unfocusedLabelColor = ExploreMuted,
                            cursorColor = ExploreWhite
                        )
                    )

                    if (searchText.isNotBlank()) {
                        TextButton(
                            onClick = {
                                searchText = ""
                                searchResults = emptyList()
                                searchError = ""
                                searchPerformed = false
                            }
                        ) {
                            Text(
                                text = "Limpiar búsqueda",
                                color = ExploreMuted,
                                fontSize = 12.sp
                            )
                        }
                    }

                    if (isSearching) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(19.dp),
                                color = ExploreWhite,
                                strokeWidth = 2.dp
                            )

                            Spacer(modifier = Modifier.width(10.dp))

                            Text(
                                text = "Buscando cuentas...",
                                color = ExploreMuted,
                                fontSize = 12.sp
                            )
                        }
                    }

                    if (searchError.isNotBlank()) {
                        Text(
                            text = searchError,
                            color = ExploreError,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    }

                    if (
                        searchPerformed &&
                        !isSearching &&
                        searchError.isBlank() &&
                        searchResults.isEmpty()
                    ) {
                        EmptyExploreState(
                            message = "No encontramos cuentas con esa búsqueda."
                        )
                    }

                    if (searchResults.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "Resultados",
                            color = ExploreWhite,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        searchResults.forEach { account ->
                            AccountResultCard(
                                account = account,
                                onClick = {
                                    onOpenProfile(account.liraId)
                                }
                            )

                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }
                        if (searchText.isBlank() && recentSearches.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                ExploreSurface,
                                RoundedCornerShape(18.dp)
                            )
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Búsquedas recientes",
                                color = ExploreWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            TextButton(
                                onClick = {
                                    recentSearches.clear()

                                    context.getSharedPreferences(
                                        EXPLORE_PREFERENCES,
                                        Context.MODE_PRIVATE
                                    )
                                        .edit()
                                        .remove(EXPLORE_RECENT_SEARCHES)
                                        .apply()
                                }
                            ) {
                                Text(
                                    text = "Borrar",
                                    color = ExploreMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        recentSearches.forEach { query ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        searchText = query
                                    }
                                    .padding(vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "↻",
                                    color = ExploreMuted,
                                    fontSize = 18.sp
                                )

                                Spacer(modifier = Modifier.width(12.dp))

                                Text(
                                    text = query,
                                    color = ExploreWhite,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            if (searchText.isBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                ExploreSurface,
                                RoundedCornerShape(18.dp)
                            )
                            .padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "Personas que podrías conocer",
                                    color = ExploreWhite,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Spacer(modifier = Modifier.height(4.dp))

                                Text(
                                    text = "Cuentas públicas para descubrir en LIRA",
                                    color = ExploreMuted,
                                    fontSize = 12.sp
                                )
                            }

                            TextButton(
                                onClick = {
                                    loadRecommendedAccounts()
                                },
                                enabled = !isLoadingRecommendations
                            ) {
                                Text(
                                    text = "Actualizar",
                                    color = ExploreWhite,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (
                            isLoadingRecommendations &&
                            recommendations.isEmpty()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(19.dp),
                                    color = ExploreWhite,
                                    strokeWidth = 2.dp
                                )

                                Spacer(modifier = Modifier.width(10.dp))

                                Text(
                                    text = "Buscando personas para descubrir...",
                                    color = ExploreMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        if (recommendationsError.isNotBlank()) {
                            Text(
                                text = recommendationsError,
                                color = ExploreError,
                                fontSize = 13.sp
                            )

                            TextButton(
                                onClick = {
                                    loadRecommendedAccounts()
                                },
                                enabled = !isLoadingRecommendations
                            ) {
                                Text(
                                    text = "Intentar nuevamente",
                                    color = ExploreWhite
                                )
                            }
                        }

                        if (
                            recommendationsLoaded &&
                            !isLoadingRecommendations &&
                            recommendationsError.isBlank() &&
                            recommendations.isEmpty()
                        ) {
                            EmptyExploreState(
                                message = "Todavía no hay suficientes cuentas públicas para recomendar."
                            )
                        }

                        recommendations.forEach { account ->
                            AccountResultCard(
                                account = account,
                                onClick = {
                                    onOpenProfile(account.liraId)
                                }
                            )

                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ExploreSectionTitle(
                        title = "Comunidades",
                        subtitle = "Descubre comunidades públicas"
                    )

                    TextButton(
                        onClick = {
                            loadPublicGroups()
                        },
                        enabled = !isLoadingGroups
                    ) {
                        Text(
                            text = "Actualizar",
                            color = ExploreWhite,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            if (isLoadingGroups && publicGroups.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(30.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = ExploreWhite
                        )
                    }
                }
            }

            if (groupsError.isNotBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                ExploreSurface,
                                RoundedCornerShape(16.dp)
                            )
                            .padding(16.dp)
                    ) {
                        Text(
                            text = groupsError,
                            color = ExploreError,
                            fontSize = 13.sp
                        )

                        TextButton(
                            onClick = {
                                loadPublicGroups()
                            }
                        ) {
                            Text(
                                text = "Intentar nuevamente",
                                color = ExploreWhite
                            )
                        }
                    }
                }
                            }
                        if (
                !isLoadingGroups &&
                groupsError.isBlank() &&
                publicGroups.isEmpty()
            ) {
                item {
                    EmptyExploreState(
                        message = "Todavía no hay comunidades públicas para mostrar."
                    )
                }
            }

            if (joinNotice.isNotBlank()) {
                item {
                    Text(
                        text = joinNotice,
                        color = ExploreMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                ExploreSurface,
                                RoundedCornerShape(12.dp)
                            )
                            .padding(12.dp)
                    )
                }
            }

            items(
                items = publicGroups,
                key = { it.id }
            ) { group ->
                PublicGroupCard(
                    group = group,
                    isJoining = joiningGroupIds.contains(group.id),
                    isPending = joinStatuses[group.id] == "pending",
                    onJoin = {
                        requestGroupJoin(group)
                    }
                )
            }

            item {
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun ExploreSectionTitle(
    title: String,
    subtitle: String
) {
    Column {
        Text(
            text = title,
            color = ExploreWhite,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(3.dp))

        Text(
            text = subtitle,
            color = ExploreMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun AccountResultCard(
    account: LiraAccountSearchResult,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                ExploreSurfaceLight,
                RoundedCornerShape(14.dp)
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(
                    ExploreBorder,
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = account.displayName
                    .firstOrNull()
                    ?.uppercase() ?: "L",
                color = ExploreWhite,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = account.displayName.ifBlank {
                    "Usuario de LIRA"
                },
                color = ExploreWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = "@${account.liraId.removePrefix("@")}",
                color = ExploreMuted,
                fontSize = 12.sp
            )
        }

        Text(
            text = "Ver perfil",
            color = ExploreMuted,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun PublicGroupCard(
    group: LiraRemoteGroup,
    isJoining: Boolean,
    isPending: Boolean,
    onJoin: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                ExploreSurface,
                RoundedCornerShape(16.dp)
            )
            .padding(15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .background(
                    ExploreSurfaceLight,
                    RoundedCornerShape(15.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = group.initial,
                color = ExploreWhite,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(13.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = group.name,
                color = ExploreWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (group.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = group.description,
                    color = ExploreMuted,
                    fontSize = 12.sp,
                    maxLines = 2
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "${group.memberCount} miembros · Pública",
                color = ExploreMuted,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(8.dp))

            when {
                isPending -> {
                    Text(
                        text = "Solicitud enviada",
                        color = ExploreMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                isJoining -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = ExploreWhite,
                            strokeWidth = 2.dp
                        )

                        Spacer(modifier = Modifier.width(7.dp))

                        Text(
                            text = "Enviando solicitud...",
                            color = ExploreMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                else -> {
                    TextButton(
                        onClick = onJoin
                    ) {
                        Text(
                            text = "Solicitar unirse",
                            color = ExploreWhite,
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
private fun EmptyExploreState(
    message: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                ExploreSurface,
                RoundedCornerShape(16.dp)
            )
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = message,
            color = ExploreMuted,
            fontSize = 13.sp
        )
    }
}
                
