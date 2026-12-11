package com.lira.ai

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ExploreBackground = Color(0xFF08090B)
private val ExploreSurface = Color(0xFF15171B)
private val ExploreSurfaceLight = Color(0xFF202329)
private val ExploreWhite = Color(0xFFF0F1F3)
private val ExploreMuted = Color(0xFFAEB3BC)
private val ExploreBorder = Color(0xFF30343B)
private val ExploreError = Color(0xFFFF7777)

@Composable
fun ExploreScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    var searchText by remember {
        mutableStateOf("")
    }

    var isSearching by remember {
        mutableStateOf(false)
    }

    var searchError by remember {
        mutableStateOf("")
    }

    var foundAccount by remember {
        mutableStateOf<LiraAccountSearchResult?>(null)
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

    fun searchAccount() {
        val cleanId = searchText.trim()

        if (cleanId.isBlank()) {
            searchError = "Escribe el identificador de una cuenta."
            foundAccount = null
            return
        }

        isSearching = true
        searchError = ""
        foundAccount = null

        LiraAccountsApi.searchAccount(cleanId) { result ->
            isSearching = false

            result.fold(
                onSuccess = { account ->
                    foundAccount = account
                },
                onFailure = { error ->
                    searchError = error.localizedMessage
                        ?: "No se encontró la cuenta."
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

    LaunchedEffect(Unit) {
        loadPublicGroups()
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
                    text = "Descubre lo que sucede en LIRA",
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
                    subtitle = "Encuentra cuentas de LIRA"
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
                            searchError = ""
                            foundAccount = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = {
                            Text("Identificador de usuario")
                        },
                        placeholder = {
                            Text("@usuario")
                        },
                        shape = RoundedCornerShape(13.dp),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (!isSearching) {
                                    searchAccount()
                                }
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
                        ),
                        enabled = !isSearching
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            searchAccount()
                        },
                        enabled = !isSearching,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ExploreWhite,
                            contentColor = Color.Black
                        )
                    ) {
                        if (isSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(19.dp),
                                color = Color.Black,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                text = "Buscar cuenta",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (searchError.isNotBlank()) {
                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = searchError,
                            color = ExploreError,
                            fontSize = 13.sp
                        )
                    }

                    foundAccount?.let { account ->
                        Spacer(modifier = Modifier.height(14.dp))

                        AccountResultCard(
                            account = account,
                            onClick = {
                                onOpenProfile(account.liraId)
                            }
                        )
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
                            if (!isLoadingGroups) {
                                loadPublicGroups()
                            }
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
            text = "Cuenta",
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
