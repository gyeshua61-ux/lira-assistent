package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth

private val GroupBlack = Color(0xFF08090B)
private val GroupGraphite = Color(0xFF17191D)
private val GroupCharcoal = Color(0xFF292C32)
private val GroupWhite = Color(0xFFF0F1F3)
private val GroupSilver = Color(0xFFAEB3BC)
private val GroupMuted = Color(0xFF777D87)

private enum class GroupRole(val label: String) {
    OWNER("Propietario"),
    ADMIN("Administrador"),
    MODERATOR("Moderador"),
    MEMBER("Miembro"),
    GUEST("Invitado")
}

private data class GroupMember(
    val id: String,
    val name: String,
    val role: GroupRole
)

private data class GroupMessage(
    val author: String,
    val message: String,
    val time: String,
    val mine: Boolean = false
)

private data class LiraGroup(
    val id: String,
    val name: String,
    val description: String,
    val members: Int,
    val initial: String,
    val isPublic: Boolean = true
)

private data class GroupChannel(
    val id: String,
    val name: String,
    val description: String
)

@Composable
fun GroupScreen(
    onBack: () -> Unit = {},
    onOpenProjects: () -> Unit = {}
) {
    val groups = remember { mutableStateListOf<LiraGroup>() }

    val membersByGroup = remember {
        mutableStateMapOf<String, SnapshotStateList<GroupMember>>()
    }

    val messagesByChannel = remember {
        mutableStateMapOf<String, SnapshotStateList<GroupMessage>>().apply {
            put(
                "community:general",
                mutableStateListOf(
                    GroupMessage(
                        "LIRA",
                        "Este espacio está preparado para compartir ideas y colaborar.",
                        "Ahora"
                    )
                )
            )
        }
    }

    val channels = remember {
        listOf(
            GroupChannel("general", "general", "Conversación general"),
            GroupChannel("ideas", "ideas", "Ideas y propuestas"),
            GroupChannel("announcements", "anuncios", "Avisos del grupo"),
            GroupChannel("projects", "proyectos-comunidad", "Proyectos de los miembros")
        )
    }

    var selectedGroupId by remember { mutableStateOf("") }
    var selectedChannel by remember { mutableStateOf("general") }
    var selectedSection by remember { mutableStateOf("text") }
    var messageText by remember { mutableStateOf("") }

    var showGroupSelector by remember { mutableStateOf(false) }
    var showCreateGroup by remember { mutableStateOf(false) }
    var showGroupInfo by remember { mutableStateOf(false) }
    var showAdminPanel by remember { mutableStateOf(false) }

    var newGroupName by remember { mutableStateOf("") }
    var newGroupDescription by remember { mutableStateOf("") }
    var newGroupPublic by remember { mutableStateOf(true) }

    var isLoadingGroups by remember { mutableStateOf(true) }
    var isCreatingGroup by remember { mutableStateOf(false) }
    var adminNotice by remember { mutableStateOf("") }
    var loadError by remember { mutableStateOf("") }

    val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    fun loadGroups() {
        isLoadingGroups = true
        loadError = ""

        LiraGroupsApi.getMyGroups { result ->
            result.onSuccess { response ->
                val remoteGroups = LiraGroupsModels.groups(response)

                groups.clear()
                groups.addAll(
                    remoteGroups.map { remote ->
                        LiraGroup(
                            id = remote.id,
                            name = remote.name,
                            description = remote.description,
                            members = remote.memberCount,
                            initial = remote.initial,
                            isPublic = remote.isPublic
                        )
                    }
                )

                if (groups.none { it.id == selectedGroupId }) {
                    selectedGroupId = groups.firstOrNull()?.id.orEmpty()
                }

                isLoadingGroups = false
            }.onFailure { error ->
                loadError = error.message
                    ?: "No se pudieron cargar tus comunidades."
                isLoadingGroups = false
            }
        }
    }

    LaunchedEffect(Unit) {
        loadGroups()
    }

    LaunchedEffect(selectedGroupId) {
        if (selectedGroupId.isBlank()) return@LaunchedEffect

        LiraGroupsApi.getMembers(selectedGroupId) { result ->
            result.onSuccess { response ->
                val remoteMembers = LiraGroupsModels.members(response)

                membersByGroup[selectedGroupId] =
                    mutableStateListOf<GroupMember>().apply {
                        remoteMembers.forEachIndexed { index, member ->
                            val role = runCatching {
                                GroupRole.valueOf(member.role.uppercase())
                            }.getOrDefault(GroupRole.MEMBER)

                            val displayName = if (member.userId == currentUid) {
                                "Tú"
                            } else {
                                "Miembro ${index + 1}"
                            }

                            add(
                                GroupMember(
                                    id = member.userId,
                                    name = displayName,
                                    role = role
                                )
                            )
                        }
                    }
            }.onFailure { error ->
                adminNotice = error.message
                    ?: "No se pudieron cargar los miembros."
            }
        }
    }

    val selectedGroup = groups.firstOrNull {
        it.id == selectedGroupId
    } ?: LiraGroup(
        id = "",
        name = "Tus comunidades",
        description = "Crea o selecciona una comunidad.",
        members = 0,
        initial = "L"
    )

    val currentMembers: List<GroupMember> =
        membersByGroup[selectedGroupId] ?: emptyList()

    val currentUser = currentMembers.firstOrNull {
        it.id == currentUid
    }

    val currentRole = currentUser?.role ?: GroupRole.MEMBER
    val canManageGroup = currentRole == GroupRole.OWNER ||
        currentRole == GroupRole.ADMIN
    val canModerate = canManageGroup ||
        currentRole == GroupRole.MODERATOR

    val messageKey = "$selectedGroupId:$selectedChannel"
    val messages = messagesByChannel.getOrPut(messageKey) {
        mutableStateListOf()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GroupBlack)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "‹",
                color = GroupWhite,
                fontSize = 32.sp,
                modifier = Modifier.clickable { onBack() }
            )

            Spacer(Modifier.width(13.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    "COMUNIDADES",
                    color = GroupWhite,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    "Grupos y colaboración",
                    color = GroupMuted,
                    fontSize = 11.sp
                )
            }

            Text(
                "+",
                color = GroupWhite,
                fontSize = 27.sp,
                modifier = Modifier
                    .clickable { showCreateGroup = true }
                    .padding(horizontal = 10.dp)
            )

            Text(
                "•••",
                color = GroupSilver,
                fontSize = 20.sp,
                modifier = Modifier
                    .clickable { showGroupInfo = true }
                    .padding(6.dp)
            )
        }

        HorizontalDivider(color = GroupCharcoal)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (groups.isNotEmpty()) showGroupSelector = true
                }
                .padding(horizontal = 17.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(
                        GroupCharcoal,
                        RoundedCornerShape(14.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    selectedGroup.initial,
                    color = GroupWhite,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    selectedGroup.name,
                    color = GroupWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "${selectedGroup.members} miembros · " +
                        if (selectedGroup.isPublic) "Público" else "Privado",
                    color = GroupMuted,
                    fontSize = 10.sp
                )
            }

            Text("⌄", color = GroupSilver, fontSize = 22.sp)
        }

        HorizontalDivider(color = GroupCharcoal.copy(alpha = 0.6f))
                Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "Texto" to "text",
                "Voz" to "voice",
                "Proyectos" to "projects",
                "GitHub" to "github"
            ).forEach { (label, id) ->
                val active = selectedSection == id

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (active) GroupCharcoal else GroupGraphite,
                            RoundedCornerShape(11.dp)
                        )
                        .clickable {
                            selectedSection = id
                            if (id == "text") selectedChannel = "general"
                        }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        color = if (active) GroupWhite else GroupSilver,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (selectedSection == "text" && selectedGroupId.isNotBlank()) {
            Text(
                "CANALES DE TEXTO",
                color = GroupMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(
                    start = 17.dp,
                    top = 8.dp,
                    bottom = 8.dp
                )
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                channels.forEach { channel ->
                    val active = selectedChannel == channel.id

                    Box(
                        modifier = Modifier
                            .background(
                                if (active) GroupCharcoal else Color.Transparent,
                                RoundedCornerShape(18.dp)
                            )
                            .clickable {
                                selectedChannel = channel.id
                            }
                            .padding(horizontal = 9.dp, vertical = 9.dp)
                    ) {
                        Text(
                            "# ${channel.name}",
                            color = if (active) GroupWhite else GroupMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }

        HorizontalDivider(
            color = GroupCharcoal.copy(alpha = 0.55f),
            modifier = Modifier.padding(top = 9.dp)
        )

        if (isLoadingGroups && groups.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = GroupSilver)
            }
        } else if (groups.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(25.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    "Todavía no tienes comunidades",
                    color = GroupWhite,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    loadError.ifBlank {
                        "Crea tu primera comunidad para comenzar."
                    },
                    color = GroupMuted,
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (loadError.isNotBlank()) {
                            loadGroups()
                        } else {
                            showCreateGroup = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GroupCharcoal,
                        contentColor = GroupWhite
                    )
                ) {
                    Text(
                        if (loadError.isNotBlank()) {
                            "Reintentar"
                        } else {
                            "Crear comunidad"
                        }
                    )
                }
            }
        } else {
            when (selectedSection) {
                "voice" -> {
                    VoiceChannelsSection(
                        modifier = Modifier.weight(1f)
                    )
                }

                "projects" -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        ProjectsCommunityCard(onOpenProjects)
                    }
                }

                "github" -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        GitHubCollaborationCard {
                            showGroupInfo = true
                        }
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 17.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "# ${
                                    channels.firstOrNull {
                                        it.id == selectedChannel
                                    }?.name ?: "general"
                                }",
                                color = GroupWhite,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                channels.firstOrNull {
                                    it.id == selectedChannel
                                }?.description ?: "Conversación del grupo",
                                color = GroupMuted,
                                fontSize = 11.sp
                            )
                        }

                        Text(
                            "👥 ${selectedGroup.members}",
                            color = GroupSilver,
                            fontSize = 11.sp
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(
                            horizontal = 15.dp,
                            vertical = 10.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(15.dp)
                    ) {
                        items(messages) { item ->
                            GroupMessageItem(item)
                        }

                        item {
                            ProjectsCommunityCard(onOpenProjects)
                            GitHubCollaborationCard {
                                showGroupInfo = true
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .imePadding(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(GroupGraphite, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "+",
                                color = GroupSilver,
                                fontSize = 22.sp
                            )
                        }

                        Spacer(Modifier.width(9.dp))

                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    GroupGraphite,
                                    RoundedCornerShape(24.dp)
                                )
                                .padding(
                                    horizontal = 14.dp,
                                    vertical = 12.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BasicTextField(
                                value = messageText,
                                onValueChange = { messageText = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = GroupWhite,
                                    fontSize = 14.sp
                                ),
                                decorationBox = { inner ->
                                    Box {
                                        if (messageText.isEmpty()) {
                                            Text(
                                                "Escribe un mensaje...",
                                                color = GroupMuted,
                                                fontSize = 12.sp
                                            )
                                        }
                                        inner()
                                    }
                                }
                            )
                        }

                        Spacer(Modifier.width(9.dp))

                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(GroupWhite, CircleShape)
                                .clickable {
                                    if (messageText.isNotBlank()) {
                                        messages.add(
                                            GroupMessage(
                                                "Tú",
                                                messageText.trim(),
                                                "Ahora",
                                                true
                                            )
                                        )
                                        messageText = ""
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "↑",
                                color = GroupBlack,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GroupGraphite)
                .clickable {
                    if (selectedGroupId.isNotBlank()) {
                        showAdminPanel = true
                    }
                }
                .padding(horizontal = 17.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Administración del grupo",
                    color = GroupWhite,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Tu rol: ${currentRole.label}",
                    color = GroupMuted,
                    fontSize = 10.sp
                )
            }

            Text("›", color = GroupSilver, fontSize = 23.sp)
        }
    }
        if (showGroupSelector) {
        AlertDialog(
            onDismissRequest = { showGroupSelector = false },
            containerColor = GroupGraphite,
            title = {
                Text("Tus comunidades", color = GroupWhite)
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    groups.forEach { group ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedGroupId = group.id
                                    selectedChannel = "general"
                                    selectedSection = "text"
                                    showGroupSelector = false
                                }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(
                                        GroupCharcoal,
                                        RoundedCornerShape(10.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    group.initial,
                                    color = GroupWhite,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.width(11.dp))

                            Column {
                                Text(
                                    group.name,
                                    color = GroupWhite
                                )
                                Text(
                                    "${group.members} miembros · " +
                                        if (group.isPublic) "Público" else "Privado",
                                    color = GroupMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showGroupSelector = false }
                ) {
                    Text("Cerrar", color = GroupSilver)
                }
            }
        )
    }

    if (showCreateGroup) {
        AlertDialog(
            onDismissRequest = {
                if (!isCreatingGroup) showCreateGroup = false
            },
            containerColor = GroupGraphite,
            title = {
                Text("Crear comunidad", color = GroupWhite)
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Crea un espacio para reunir personas y colaborar.",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        label = { Text("Nombre del grupo") },
                        singleLine = true,
                        enabled = !isCreatingGroup
                    )

                    OutlinedTextField(
                        value = newGroupDescription,
                        onValueChange = { newGroupDescription = it },
                        label = { Text("Descripción") },
                        singleLine = false,
                        enabled = !isCreatingGroup
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Comunidad pública",
                                color = GroupWhite,
                                fontSize = 13.sp
                            )
                            Text(
                                "Visible para otros usuarios",
                                color = GroupMuted,
                                fontSize = 10.sp
                            )
                        }

                        Switch(
                            checked = newGroupPublic,
                            onCheckedChange = {
                                newGroupPublic = it
                            },
                            enabled = !isCreatingGroup
                        )
                    }

                    if (adminNotice.isNotBlank()) {
                        Text(
                            adminNotice,
                            color = GroupSilver,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newGroupName.isNotBlank() &&
                        !isCreatingGroup,
                    onClick = {
                        if (newGroupName.isNotBlank()) {
                            isCreatingGroup = true
                            adminNotice = ""

                            LiraGroupsApi.createGroup(
                                name = newGroupName.trim(),
                                description = newGroupDescription.trim(),
                                isPublic = newGroupPublic
                            ) { result ->
                                result.onSuccess {
                                    newGroupName = ""
                                    newGroupDescription = ""
                                    newGroupPublic = true
                                    showCreateGroup = false
                                    isCreatingGroup = false
                                    loadGroups()
                                }.onFailure { error ->
                                    adminNotice = error.message
                                        ?: "No se pudo crear la comunidad."
                                    isCreatingGroup = false
                                }
                            }
                        }
                    }
                ) {
                    Text(
                        if (isCreatingGroup) "Creando..." else "Crear",
                        color = GroupWhite
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingGroup,
                    onClick = { showCreateGroup = false }
                ) {
                    Text("Cancelar", color = GroupSilver)
                }
            }
        )
    }

    if (showGroupInfo) {
        AlertDialog(
            onDismissRequest = { showGroupInfo = false },
            containerColor = GroupGraphite,
            title = {
                Text(selectedGroup.name, color = GroupWhite)
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Text(
                        selectedGroup.description,
                        color = GroupSilver,
                        fontSize = 13.sp
                    )

                    HorizontalDivider(color = GroupCharcoal)

                    Text(
                        "${selectedGroup.members} miembros",
                        color = GroupWhite
                    )

                    Text(
                        "Tipo: ${
                            if (selectedGroup.isPublic) "Público" else "Privado"
                        }",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    Text(
                        "Tu rol: ${currentRole.label}",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    Text(
                        "Canales: general, ideas, anuncios y proyectos.",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    Text(
                        "GitHub + LIRA: espacio preparado para colaboración de código y tareas.",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showGroupInfo = false }
                ) {
                    Text("Cerrar", color = GroupWhite)
                }
            }
        )
    }
        if (showAdminPanel) {
        AlertDialog(
            onDismissRequest = {
                showAdminPanel = false
                adminNotice = ""
            },
            containerColor = GroupGraphite,
            title = {
                Text("Administración", color = GroupWhite)
            },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        selectedGroup.name,
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    Text(
                        "Tu rol: ${currentRole.label}",
                        color = GroupWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )

                    HorizontalDivider(color = GroupCharcoal)

                    Text(
                        "INFORMACIÓN DE LA COMUNIDAD",
                        color = GroupMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        if (selectedGroup.isPublic) {
                            "Comunidad pública"
                        } else {
                            "Comunidad privada"
                        },
                        color = GroupWhite,
                        fontSize = 13.sp
                    )

                    Text(
                        "${selectedGroup.members} miembros registrados",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    HorizontalDivider(color = GroupCharcoal)

                    Text(
                        "MIEMBROS",
                        color = GroupMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )

                    if (currentMembers.isEmpty()) {
                        Text(
                            "No hay miembros disponibles para mostrar.",
                            color = GroupMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        currentMembers.forEach { member ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .background(
                                            GroupCharcoal,
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        member.name.take(1).uppercase(),
                                        color = GroupWhite,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Spacer(Modifier.width(9.dp))

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        member.name,
                                        color = GroupWhite,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        member.role.label,
                                        color = GroupMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = GroupCharcoal)

                    Text(
                        "Los cambios de roles, la expulsión de miembros y las invitaciones todavía no están habilitados en el servidor.",
                        color = GroupMuted,
                        fontSize = 11.sp
                    )

                    if (adminNotice.isNotBlank()) {
                        Text(
                            adminNotice,
                            color = GroupSilver,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAdminPanel = false
                        adminNotice = ""
                    }
                ) {
                    Text("Cerrar", color = GroupWhite)
                }
            }
        )
    }
}

@Composable
private fun VoiceChannelsSection(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(17.dp)
    ) {
        Text(
            "SALAS DE VOZ",
            color = GroupWhite,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )

        Spacer(Modifier.height(7.dp))

        Text(
            "Espacios para conversar en directo.",
            color = GroupMuted,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(18.dp))

        listOf(
            "Sala general" to "Conversaciones de la comunidad",
            "Reunión de proyectos" to "Organización y colaboración",
            "Zona de trabajo" to "Trabajo en equipo"
        ).forEach { (name, description) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 11.dp)
                    .background(
                        GroupGraphite,
                        RoundedCornerShape(15.dp)
                    )
                    .padding(15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(
                            GroupCharcoal,
                            RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "♫",
                        color = GroupWhite,
                        fontSize = 20.sp
                    )
                }

                Spacer(Modifier.width(12.dp))

                Column(Modifier.weight(1f)) {
                    Text(
                        name,
                        color = GroupWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        description,
                        color = GroupMuted,
                        fontSize = 11.sp
                    )
                }

                Text(
                    "›",
                    color = GroupSilver,
                    fontSize = 23.sp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            "Las salas están preparadas visualmente. Las llamadas reales se integrarán después.",
            color = GroupMuted,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ProjectsCommunityCard(
    onOpenProjects: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(17.dp)
    ) {
        Text(
            "PROYECTOS DE LA COMUNIDAD",
            color = GroupMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )

        Spacer(Modifier.height(9.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    GroupGraphite,
                    RoundedCornerShape(15.dp)
                )
                .clickable { onOpenProjects() }
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(
                        GroupCharcoal,
                        RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "⌘",
                    color = GroupWhite,
                    fontSize = 21.sp
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    "Proyectos de los miembros",
                    color = GroupWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Explora y colabora en proyectos",
                    color = GroupMuted,
                    fontSize = 11.sp
                )
            }

            Text(
                "›",
                color = GroupSilver,
                fontSize = 24.sp
            )
        }
    }
}

@Composable
private fun GitHubCollaborationCard(
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(17.dp)
    ) {
        Text(
            "COLABORACIÓN",
            color = GroupMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )

        Spacer(Modifier.height(9.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    GroupGraphite,
                    RoundedCornerShape(15.dp)
                )
                .clickable { onClick() }
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(
                        GroupCharcoal,
                        RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "GH",
                    color = GroupWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    "GitHub + LIRA",
                    color = GroupWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Repositorios, tareas y colaboradores",
                    color = GroupMuted,
                    fontSize = 11.sp
                )
            }

            Text(
                "›",
                color = GroupSilver,
                fontSize = 24.sp
            )
        }
    }
}

@Composable
private fun GroupMessageItem(
    item: GroupMessage
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (item.mine) {
            Arrangement.End
        } else {
            Arrangement.Start
        },
        verticalAlignment = Alignment.Top
    ) {
        if (!item.mine) {
            Box(
                modifier = Modifier
                    .size(35.dp)
                    .background(GroupCharcoal, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    item.author.take(1).uppercase(),
                    color = GroupWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(9.dp))
        }

        Column(
            modifier = Modifier
                .widthIn(max = 285.dp)
                .background(
                    if (item.mine) GroupCharcoal else GroupGraphite,
                    RoundedCornerShape(15.dp)
                )
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.author,
                    color = GroupWhite,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(Modifier.width(8.dp))

                Text(
                    item.time,
                    color = GroupMuted,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(6.dp))

            Text(
                item.message,
                color = GroupSilver,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
    }
}
