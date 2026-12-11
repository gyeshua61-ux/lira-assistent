package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val publicGroups = remember { mutableStateListOf<LiraGroup>() }

    val membersByGroup = remember {
        mutableStateMapOf<String, SnapshotStateList<GroupMember>>()
    }
    val membersLoadedGroupIds = remember { mutableStateListOf<String>() }
    val joinRequestsByGroup = remember {
        mutableStateMapOf<String, SnapshotStateList<LiraRemoteJoinRequest>>()
    }
    val loadingJoinRequestsGroupIds = remember { mutableStateListOf<String>() }
    val processingJoinRequestIds = remember { mutableStateListOf<String>() }
    val joinRequestsErrors = remember { mutableStateMapOf<String, String>() }
    val receivedInvitations = remember { mutableStateListOf<LiraRemoteInvitation>() }
    val processingInvitationIds = remember { mutableStateListOf<String>() }
    var isLoadingInvitations by remember { mutableStateOf(false) }
    var invitationsError by remember { mutableStateOf("") }
    var invitationNotice by remember { mutableStateOf("") }
    var inviteSearchQuery by remember { mutableStateOf("") }
    var foundInviteAccount by remember { mutableStateOf<LiraAccountSearchResult?>(null) }
    var isSearchingInviteAccount by remember { mutableStateOf(false) }
    var isSendingInvitation by remember { mutableStateOf(false) }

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

    var searchQuery by remember { mutableStateOf("") }
    var isLoadingExplore by remember { mutableStateOf(false) }
    var exploreError by remember { mutableStateOf("") }
    var hasLoadedExplore by remember { mutableStateOf(false) }

    val joinStatuses = remember {
        mutableStateMapOf<String, String>()
    }

    val joiningGroupIds = remember {
        mutableStateListOf<String>()
    }

    var joinNotice by remember { mutableStateOf("") }

    val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    fun loadJoinRequests(groupId: String) {
        if (groupId.isBlank() || loadingJoinRequestsGroupIds.contains(groupId)) return
        loadingJoinRequestsGroupIds.add(groupId)
        joinRequestsErrors.remove(groupId)
        LiraGroupsApi.getJoinRequests(groupId) { result ->
            loadingJoinRequestsGroupIds.remove(groupId)
            result.onSuccess { response ->
                joinRequestsByGroup[groupId] =
                    mutableStateListOf<LiraRemoteJoinRequest>().apply {
                        addAll(LiraGroupsModels.joinRequests(response))
                    }
            }.onFailure { error ->
                joinRequestsErrors[groupId] = error.message
                    ?: "No se pudieron cargar las solicitudes."
            }
        }
    }

    fun loadReceivedInvitations() {
        if (isLoadingInvitations) return
        isLoadingInvitations = true
        invitationsError = ""
        invitationNotice = ""
        LiraGroupsApi.getMyInvitations { result ->
            isLoadingInvitations = false
            result.onSuccess { response ->
                receivedInvitations.clear()
                receivedInvitations.addAll(LiraGroupsModels.invitations(response))
            }.onFailure { error ->
                invitationsError = error.message ?: "No se pudieron cargar las invitaciones recibidas."
            }
        }
    }

    fun searchAccountToInvite() {
        val query = inviteSearchQuery.trim()
        if (query.isBlank() || isSearchingInviteAccount) return
        isSearchingInviteAccount = true
        foundInviteAccount = null
        adminNotice = ""
        LiraAccountsApi.searchAccount(query) { result ->
            isSearchingInviteAccount = false
            result.onSuccess { account ->
                if (account.uid == currentUid) adminNotice = "No puedes invitarte a ti mismo."
                else foundInviteAccount = account
            }.onFailure { error ->
                adminNotice = error.message ?: "No se encontró esa cuenta LIRA."
            }
        }
    }

    fun sendGroupInvitation() {
        val account = foundInviteAccount ?: return
        if (isSendingInvitation) return
        isSendingInvitation = true
        adminNotice = ""
        LiraGroupsApi.inviteUser(selectedGroupId, account.uid) { result ->
            isSendingInvitation = false
            result.onSuccess {
                adminNotice = "Invitación enviada a ${account.liraId}."
                inviteSearchQuery = ""
                foundInviteAccount = null
            }.onFailure { error ->
                adminNotice = error.message ?: "No se pudo enviar la invitación."
            }
        }
    }

    fun refreshGroupMembers(groupId: String) {
        LiraGroupsApi.getMembers(groupId) { result ->
            result.onSuccess { response ->
                val remoteMembers = LiraGroupsModels.members(response)
                membersByGroup[groupId] =
                    mutableStateListOf<GroupMember>().apply {
                        remoteMembers.forEachIndexed { index, member ->
                                                        val role = runCatching {
                                GroupRole.valueOf(member.role.uppercase())
                            }.getOrDefault(GroupRole.MEMBER)
                            val displayName = if (member.userId == currentUid) "Tú"
                                else "Miembro ${index + 1}"
                            add(GroupMember(member.userId, displayName, role))
                        }
                    }
                membersLoadedGroupIds.add(groupId)
            }.onFailure { error ->
                membersLoadedGroupIds.remove(groupId)
                adminNotice = error.message ?: "No se pudieron actualizar los miembros."
            }
        }
    }

    fun reviewJoinRequest(groupId: String, request: LiraRemoteJoinRequest, approved: Boolean) {
        if (processingJoinRequestIds.contains(request.id)) return
        processingJoinRequestIds.add(request.id)
        LiraGroupsApi.reviewJoinRequest(groupId, request.id, approved) { result ->
            processingJoinRequestIds.remove(request.id)
            result.onSuccess {
                joinRequestsByGroup[groupId]?.removeAll { it.id == request.id }
                adminNotice = if (approved) "Solicitud aprobada." else "Solicitud rechazada."
                if (approved) refreshGroupMembers(groupId)
            }.onFailure { error ->
                adminNotice = error.message ?: "No se pudo procesar la solicitud."
            }
        }
    }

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

    fun respondToGroupInvitation(invitation: LiraRemoteInvitation, accepted: Boolean) {
        if (processingInvitationIds.contains(invitation.id)) return
        processingInvitationIds.add(invitation.id)
        LiraGroupsApi.respondToInvitation(invitation.groupId, invitation.id, accepted) { result ->
            processingInvitationIds.remove(invitation.id)
            result.onSuccess {
                receivedInvitations.removeAll { it.id == invitation.id }
                if (accepted) {
                    selectedGroupId = invitation.groupId
                    selectedSection = "text"
                    loadGroups()
                    adminNotice = "Te has unido a ${invitation.groupName}."
                } else invitationNotice = "Invitación rechazada."
            }.onFailure { error ->
                invitationsError = error.message ?: "No se pudo responder a la invitación."
            }
        }
    }

    fun loadPublicGroups() {
        isLoadingExplore = true
        exploreError = ""

        LiraGroupsApi.getPublicGroups(limit = 50) { result ->
            result.onSuccess { response ->
                val ownIds = groups.map { it.id }.toSet()

                publicGroups.clear()
                publicGroups.addAll(
                    LiraGroupsModels.groups(response)
                        .filter { it.id !in ownIds }
                        .map { remote ->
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

                hasLoadedExplore = true
                isLoadingExplore = false
            }.onFailure { error ->
                exploreError = error.message
                    ?: "No se pudieron cargar las comunidades públicas."
                isLoadingExplore = false
            }
        }
    }

    fun requestGroupJoin(group: LiraGroup) {
        if (group.id.isBlank() ||
            joiningGroupIds.contains(group.id) ||
            joinStatuses[group.id] == "pending"
        ) {
            return
        }

        joiningGroupIds.add(group.id)
        joinNotice = ""

        LiraGroupsApi.requestJoin(group.id) { result ->
            joiningGroupIds.remove(group.id)

            result.onSuccess {
                joinStatuses[group.id] = "pending"
                joinNotice = "Solicitud enviada a ${group.name}."
            }.onFailure { error ->
                joinNotice = error.message
                    ?: "No se pudo enviar la solicitud."
            }
        }
    }

    LaunchedEffect(Unit) {
        loadGroups()
    }

    LaunchedEffect(selectedGroupId) {
        if (selectedGroupId.isBlank()) return@LaunchedEffect

        val groupId = selectedGroupId

        LiraGroupsApi.getMembers(groupId) { result ->
            result.onSuccess { response ->
                val remoteMembers = LiraGroupsModels.members(response)

                membersByGroup[groupId] =
                    mutableStateListOf<GroupMember>().apply {
                        remoteMembers.forEachIndexed { index, member ->
                            val role = runCatching {
                                GroupRole.valueOf(member.role.uppercase())
                            }.getOrDefault(GroupRole.MEMBER)
                            val displayName = if (member.userId == currentUid) "Tú"
                                else "Miembro ${index + 1}"
                            add(GroupMember(member.userId, displayName, role))
                        }
                    }
                if (!membersLoadedGroupIds.contains(groupId)) membersLoadedGroupIds.add(groupId)
            }.onFailure { error ->
                membersLoadedGroupIds.remove(groupId)
                adminNotice = error.message ?: "No se pudieron cargar los miembros."
            }
        }
    }

    LaunchedEffect(selectedSection) {
        if (selectedSection == "explore" && !hasLoadedExplore) loadPublicGroups()
        if (selectedSection == "invitations") loadReceivedInvitations()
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
    val canManageGroup = membersLoadedGroupIds.contains(selectedGroupId) &&
        currentUser != null &&
        (currentRole == GroupRole.OWNER || currentRole == GroupRole.ADMIN)

    val messageKey = "$selectedGroupId:$selectedChannel"
    val messages = messagesByChannel.getOrPut(messageKey) {
        mutableStateListOf()
    }

    val filteredPublicGroups = publicGroups.filter { group ->
        group.name.contains(searchQuery, ignoreCase = true) ||
            group.description.contains(searchQuery, ignoreCase = true)
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(GroupBlack)
    ) {
        GroupCommunityRail(
            groups = groups,
            selectedGroupId = selectedGroupId,
            selectedSection = selectedSection,
            onSelectGroup = { groupId ->
                selectedGroupId = groupId
                selectedSection = "text"
                selectedChannel = "general"
            },
            onOpenInvitations = { selectedSection = "invitations" },
            onExplore = { selectedSection = "explore" }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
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

                Spacer(Modifier.width(12.dp))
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

            if (selectedSection == "explore") {
                                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 8.dp)
                        .background(
                            GroupGraphite,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⌕", color = GroupSilver, fontSize = 21.sp)
                    Spacer(Modifier.width(9.dp))
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = TextStyle(
                            color = GroupWhite,
                            fontSize = 13.sp
                        ),
                        decorationBox = { inner ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    "Buscar comunidades...",
                                    color = GroupMuted,
                                    fontSize = 13.sp
                                )
                            }
                            inner()
                        }
                    )
                    if (searchQuery.isNotEmpty()) {
                        Text(
                            "×",
                            color = GroupSilver,
                            fontSize = 19.sp,
                            modifier = Modifier.clickable {
                                searchQuery = ""
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 17.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "DESCUBRE COMUNIDADES",
                            color = GroupWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            "Encuentra espacios públicos de LIRA.",
                            color = GroupMuted,
                            fontSize = 11.sp
                        )
                    }

                    Text(
                        "↻",
                        color = GroupSilver,
                        fontSize = 21.sp,
                        modifier = Modifier.clickable {
                            loadPublicGroups()
                        }
                    )
                }

                HorizontalDivider(color = GroupCharcoal)

                when {
                    isLoadingExplore -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = GroupSilver)
                        }
                    }

                    exploreError.isNotBlank() -> {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                exploreError,
                                color = GroupSilver,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = { loadPublicGroups() }) {
                                Text("Reintentar", color = GroupWhite)
                            }
                        }
                    }

                    filteredPublicGroups.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (searchQuery.isBlank()) {
                                    "No hay comunidades públicas disponibles."
                                } else {
                                    "No se encontraron comunidades con ese nombre."
                                },
                                color = GroupMuted,
                                fontSize = 13.sp
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(
                                horizontal = 14.dp,
                                vertical = 10.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = filteredPublicGroups,
                                key = { it.id }
                            ) { group ->
                                PublicGroupCard(
                                    group = group,
                                    isJoining = joiningGroupIds.contains(group.id),
                                    isPending = joinStatuses[group.id] == "pending",
                                    onJoin = { requestGroupJoin(group) }
                                )
                            }
                        }
                    }
                }

                if (joinNotice.isNotBlank()) {
                    Text(
                        joinNotice,
                        color = GroupSilver,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(
                            horizontal = 17.dp,
                            vertical = 8.dp
                        )
                    )
                }
            } else if (selectedSection == "invitations") {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "INVITACIONES RECIBIDAS",
                                color = GroupWhite,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                "Comunidades que te han invitado.",
                                color = GroupMuted,
                                fontSize = 11.sp
                            )
                        }
                        TextButton(onClick = { loadReceivedInvitations() }) {
                            Text("Actualizar", color = GroupSilver, fontSize = 11.sp)
                        }
                    }

                    when {
                        isLoadingInvitations -> Box(
                            Modifier.fillMaxWidth().weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = GroupSilver)
                        }

                        invitationsError.isNotBlank() && receivedInvitations.isEmpty() -> Column(
                            Modifier.fillMaxWidth().weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(invitationsError, color = GroupSilver, fontSize = 12.sp)
                            TextButton(onClick = { loadReceivedInvitations() }) {
                                Text("Reintentar", color = GroupWhite)
                            }
                        }

                        receivedInvitations.isEmpty() -> Box(
                            Modifier.fillMaxWidth().weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "No tienes invitaciones pendientes.",
                                color = GroupMuted,
                                fontSize = 13.sp
                            )
                        }

                        else -> LazyColumn(
                            Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(receivedInvitations, key = { it.id }) { invitation ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(
                                            GroupGraphite,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text(
                                        invitation.groupName,
                                        color = GroupWhite,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (invitation.groupDescription.isNotBlank()) {
                                        Text(
                                            invitation.groupDescription,
                                            color = GroupMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Text(
                                        "Invitación recibida",
                                        color = GroupSilver,
                                        fontSize = 10.sp
                                    )
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (processingInvitationIds.contains(invitation.id)) {
                                            CircularProgressIndicator(
                                                Modifier.size(20.dp),
                                                color = GroupSilver,
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            TextButton(
                                                onClick = {
                                                    respondToGroupInvitation(invitation, false)
                                                }
                                            ) {
                                                Text(
                                                    "Rechazar",
                                                    color = GroupSilver,
                                                    fontSize = 11.sp
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    respondToGroupInvitation(invitation, true)
                                                }
                                            ) {
                                                Text(
                                                    "Aceptar",
                                                    color = GroupWhite,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (invitationsError.isNotBlank() && receivedInvitations.isNotEmpty()) {
                        Text(invitationsError, color = GroupSilver, fontSize = 11.sp)
                    }
                    if (invitationNotice.isNotBlank()) {
                        Text(invitationNotice, color = GroupSilver, fontSize = 11.sp)
                    }
                }
            } else {
                                if (groups.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showGroupSelector = true }
                            .padding(horizontal = 17.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .background(
                                    GroupCharcoal,
                                    RoundedCornerShape(13.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                selectedGroup.initial,
                                color = GroupWhite,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(Modifier.width(11.dp))

                        Column(Modifier.weight(1f)) {
                            Text(
                                selectedGroup.name,
                                color = GroupWhite,
                                fontSize = 14.sp,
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
                }

                HorizontalDivider(color = GroupCharcoal.copy(alpha = 0.6f))

                if (groups.isEmpty() && isLoadingGroups) {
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
                                "Puedes crear una comunidad o explorar las públicas."
                            },
                            color = GroupMuted,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                if (loadError.isNotBlank()) loadGroups()
                                else showCreateGroup = true
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GroupCharcoal,
                                contentColor = GroupWhite
                            )
                        ) {
                            Text(
                                if (loadError.isNotBlank()) "Reintentar"
                                else "Crear comunidad"
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "General" to "text",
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

                    if (selectedSection == "text") {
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
                                BasicTextField(
                                    value = messageText,
                                    onValueChange = { messageText = it },
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(
                                            GroupGraphite,
                                            RoundedCornerShape(22.dp)
                                        )
                                        .padding(
                                            horizontal = 15.dp,
                                            vertical = 12.dp
                                        ),
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = GroupWhite,
                                        fontSize = 13.sp
                                    ),
                                    decorationBox = { inner ->
                                        if (messageText.isEmpty()) {
                                            Text(
                                                "Escribe un mensaje...",
                                                color = GroupMuted,
                                                fontSize = 13.sp
                                            )
                                        }
                                        inner()
                                    }
                                )

                                Spacer(Modifier.width(9.dp))

                                Text(
                                    "➤",
                                    color = GroupWhite,
                                    fontSize = 21.sp,
                                    modifier = Modifier.clickable {
                                        val cleanMessage = messageText.trim()
                                        if (cleanMessage.isNotEmpty()) {
                                            messages.add(
                                                GroupMessage(
                                                    author = "Tú",
                                                    message = cleanMessage,
                                                    time = "Ahora",
                                                    mine = true
                                                )
                                            )
                                            messageText = ""
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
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
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    groups.forEach { group ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (group.id == selectedGroupId) {
                                        GroupCharcoal
                                    } else {
                                        Color.Transparent
                                    },
                                    RoundedCornerShape(11.dp)
                                )
                                .clickable {
                                    selectedGroupId = group.id
                                    selectedChannel = "general"
                                    selectedSection = "text"
                                    showGroupSelector = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                group.initial,
                                color = GroupWhite,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    group.name,
                                    color = GroupWhite,
                                    fontSize = 13.sp
                                )
                                Text(
                                    "${group.members} miembros",
                                    color = GroupMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGroupSelector = false }) {
                    Text("Cerrar", color = GroupWhite)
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
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        label = { Text("Nombre de la comunidad") },
                        singleLine = true,
                        enabled = !isCreatingGroup
                    )

                    OutlinedTextField(
                        value = newGroupDescription,
                        onValueChange = { newGroupDescription = it },
                        label = { Text("Descripción") },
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
                            onCheckedChange = { newGroupPublic = it },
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
                    enabled = newGroupName.isNotBlank() && !isCreatingGroup,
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        "Tipo: ${if (selectedGroup.isPublic) "Público" else "Privado"}",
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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canManageGroup) {
                        TextButton(
                            onClick = {
                                showGroupInfo = false
                                showAdminPanel = true
                                loadJoinRequests(selectedGroupId)
                            }
                        ) {
                            Text("Administrar", color = GroupWhite)
                        }
                    }
                    TextButton(onClick = { showGroupInfo = false }) {
                        Text("Cerrar", color = GroupWhite)
                    }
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
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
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
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .background(GroupCharcoal, CircleShape),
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
                        "INVITAR A UNA CUENTA LIRA",
                        color = GroupMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = inviteSearchQuery,
                        onValueChange = {
                            inviteSearchQuery = it
                            foundInviteAccount = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Identificador exacto, por ejemplo @usuario") },
                        singleLine = true,
                        enabled = !isSearchingInviteAccount && !isSendingInvitation
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            enabled = inviteSearchQuery.isNotBlank() &&
                                !isSearchingInviteAccount &&
                                !isSendingInvitation,
                            onClick = { searchAccountToInvite() }
                        ) {
                            Text(
                                if (isSearchingInviteAccount) "Buscando..." else "Buscar cuenta",
                                color = GroupWhite
                            )
                        }
                    }
                    foundInviteAccount?.let { account ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(GroupCharcoal, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(account.displayName, color = GroupWhite, fontSize = 12.sp)
                                Text(account.liraId, color = GroupMuted, fontSize = 10.sp)
                            }
                            TextButton(
                                enabled = !isSendingInvitation,
                                onClick = { sendGroupInvitation() }
                            ) {
                                Text(
                                    if (isSendingInvitation) "Enviando..." else "Invitar",
                                    color = GroupWhite
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = GroupCharcoal)
                    Text(
                        "SOLICITUDES PARA UNIRSE",
                        color = GroupMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )

                    when {
                                                loadingJoinRequestsGroupIds.contains(selectedGroupId) -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(
                                    Modifier.size(22.dp),
                                    color = GroupSilver,
                                    strokeWidth = 2.dp
                                )
                            }
                        }

                        joinRequestsErrors[selectedGroupId].orEmpty().isNotBlank() -> {
                            Text(
                                joinRequestsErrors[selectedGroupId].orEmpty(),
                                color = GroupSilver,
                                fontSize = 11.sp
                            )
                            TextButton(onClick = { loadJoinRequests(selectedGroupId) }) {
                                Text("Reintentar", color = GroupWhite)
                            }
                        }

                        joinRequestsByGroup[selectedGroupId].orEmpty().isEmpty() -> {
                            Text(
                                "No hay solicitudes pendientes.",
                                color = GroupMuted,
                                fontSize = 12.sp
                            )
                        }

                        else -> {
                            joinRequestsByGroup[selectedGroupId].orEmpty().forEach { request ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier
                                            .size(34.dp)
                                            .background(GroupCharcoal, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            request.profile.displayName
                                                .ifBlank { "U" }
                                                .take(1)
                                                .uppercase(),
                                            color = GroupWhite,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.width(9.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            request.profile.displayName
                                                .ifBlank { "Usuario de LIRA" },
                                            color = GroupWhite,
                                            fontSize = 12.sp
                                        )
                                        Text(
                                            request.profile.liraId.ifBlank { "@usuario" },
                                            color = GroupMuted,
                                            fontSize = 10.sp
                                        )
                                    }
                                    if (processingJoinRequestIds.contains(request.id)) {
                                        CircularProgressIndicator(
                                            Modifier.size(19.dp),
                                            color = GroupSilver,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Column {
                                            TextButton(
                                                onClick = {
                                                    reviewJoinRequest(
                                                        selectedGroupId,
                                                        request,
                                                        true
                                                    )
                                                },
                                                contentPadding = PaddingValues(
                                                    horizontal = 4.dp,
                                                    vertical = 2.dp
                                                )
                                            ) {
                                                Text(
                                                    "Aprobar",
                                                    color = GroupWhite,
                                                    fontSize = 10.sp
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    reviewJoinRequest(
                                                        selectedGroupId,
                                                        request,
                                                        false
                                                    )
                                                },
                                                contentPadding = PaddingValues(
                                                    horizontal = 4.dp,
                                                    vertical = 2.dp
                                                )
                                            ) {
                                                Text(
                                                    "Rechazar",
                                                    color = GroupSilver,
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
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
private fun PublicGroupCard(
    group: LiraGroup,
    isJoining: Boolean,
    isPending: Boolean,
    onJoin: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(GroupGraphite, RoundedCornerShape(15.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(45.dp)
                .background(GroupCharcoal, RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                group.initial,
                color = GroupWhite,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                group.name,
                color = GroupWhite,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                group.description.ifBlank { "Comunidad pública de LIRA." },
                color = GroupMuted,
                fontSize = 11.sp,
                maxLines = 2
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${group.members} miembros · Pública",
                color = GroupSilver,
                fontSize = 10.sp
            )
        }

        Spacer(Modifier.width(8.dp))

        when {
            isPending -> {
                Text(
                    "Enviada",
                    color = GroupSilver,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            isJoining -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(21.dp),
                    color = GroupSilver,
                    strokeWidth = 2.dp
                )
            }

            else -> {
                TextButton(
                    onClick = onJoin,
                    contentPadding = PaddingValues(
                        horizontal = 8.dp,
                        vertical = 5.dp
                    )
                ) {
                    Text(
                        "Unirme",
                        color = GroupWhite,
                        fontSize = 11.sp
                    )
                }
            }
        }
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
                    .background(GroupGraphite, RoundedCornerShape(15.dp))
                    .padding(15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(GroupCharcoal, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("♫", color = GroupWhite, fontSize = 20.sp)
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
                Text("›", color = GroupSilver, fontSize = 23.sp)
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
                .background(GroupGraphite, RoundedCornerShape(15.dp))
                .clickable { onOpenProjects() }
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(GroupCharcoal, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("⌘", color = GroupWhite, fontSize = 21.sp)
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
            Text("›", color = GroupSilver, fontSize = 24.sp)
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
                .background(GroupGraphite, RoundedCornerShape(15.dp))
                .clickable { onClick() }
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(GroupCharcoal, RoundedCornerShape(12.dp)),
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
            Text("›", color = GroupSilver, fontSize = 24.sp)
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

@Composable
private fun GroupCommunityRail(
    groups: List<LiraGroup>,
    selectedGroupId: String,
    selectedSection: String,
    onSelectGroup: (String) -> Unit,
    onOpenInvitations: () -> Unit,
    onExplore: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(68.dp)
            .fillMaxHeight()
            .background(GroupGraphite)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = 12.dp)
                .size(42.dp)
                .background(GroupCharcoal, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "L",
                color = GroupWhite,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )
        }

        HorizontalDivider(
            color = GroupCharcoal,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            items(groups, key = { it.id }) { group ->
                val active = selectedGroupId == group.id &&
                    selectedSection != "explore" &&
                    selectedSection != "invitations"

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            if (active) GroupCharcoal else GroupBlack,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onSelectGroup(group.id) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        group.initial,
                        color = if (active) GroupWhite else GroupSilver,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (groups.isEmpty()) {
                item {
                    Text(
                        "—",
                        color = GroupMuted,
                        fontSize = 18.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }

        HorizontalDivider(
            color = GroupCharcoal,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        Box(
            modifier = Modifier
                .padding(top = 10.dp)
                .size(44.dp)
                .background(
                    if (selectedSection == "invitations") {
                        GroupCharcoal
                    } else {
                        GroupBlack
                    },
                    RoundedCornerShape(14.dp)
                )
                .clickable { onOpenInvitations() },
            contentAlignment = Alignment.Center
        ) {
            Text("✉", color = GroupSilver, fontSize = 19.sp)
        }

        Box(
            modifier = Modifier
                .padding(top = 9.dp, bottom = 4.dp)
                .size(44.dp)
                .background(
                    if (selectedSection == "explore") {
                        GroupCharcoal
                    } else {
                        GroupBlack
                    },
                    RoundedCornerShape(14.dp)
                )
                .clickable { onExplore() },
            contentAlignment = Alignment.Center
        ) {
            Text("+", color = GroupWhite, fontSize = 25.sp)
        }
    }
}
