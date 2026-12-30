package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.LocalContext
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay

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
    val id: String,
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
    val receivedInvitations = remember {
        mutableStateListOf<LiraRemoteInvitation>()
    }
    val processingInvitationIds = remember { mutableStateListOf<String>() }

    var isLoadingInvitations by remember { mutableStateOf(false) }
    var invitationsError by remember { mutableStateOf("") }
    var invitationNotice by remember { mutableStateOf("") }
    var inviteSearchQuery by remember { mutableStateOf("") }
    var foundInviteAccount by remember {
        mutableStateOf<LiraAccountSearchResult?>(null)
    }
    var isSearchingInviteAccount by remember { mutableStateOf(false) }
    var isSendingInvitation by remember { mutableStateOf(false) }

    val messagesByChannel = remember {
        mutableStateMapOf<String, SnapshotStateList<GroupMessage>>()
    }
    val liraInformaticaMessages = remember {
        mutableStateListOf<LiraChatMessage>()
    }
    val loadingMessageChannelKeys = remember {
        mutableStateListOf<String>()
    }
    val loadedMessageChannelKeys = remember {
        mutableStateListOf<String>()
    }
    val sendingMessageChannelKeys = remember {
        mutableStateListOf<String>()
    }
    val messageErrorsByChannel = remember {
        mutableStateMapOf<String, String>()
    }

    val communityProjectsByGroup = remember {
        mutableStateMapOf<
            String,
            SnapshotStateList<LiraRemoteCommunityProject>
        >()
    }
    val loadingCommunityProjectGroupIds = remember {
        mutableStateListOf<String>()
    }
    val loadedCommunityProjectGroupIds = remember {
        mutableStateListOf<String>()
    }
    val communityProjectErrors = remember {
        mutableStateMapOf<String, String>()
    }

    val channels = remember {
        listOf(
            GroupChannel("general", "general", "Conversación general"),
            GroupChannel("ideas", "ideas", "Ideas y propuestas"),
            GroupChannel("announcements", "anuncios", "Avisos del grupo"),
            GroupChannel("projects", "proyectos-comunidad", "Proyectos de los miembros"),
            GroupChannel("lira", "lira", "Conversación pública con LIRA")
        )
    }

    var selectedGroupId by remember { mutableStateOf("") }
    var selectedChannel by remember { mutableStateOf("general") }
    var selectedSection by remember { mutableStateOf("text") }
    var showLiraVoiceConversation by remember {
        mutableStateOf(false)
    }
    var voiceReturnSection by remember { mutableStateOf("text") }
    var voiceReturnChannel by remember { mutableStateOf("general") }
    var voiceArea by remember { mutableStateOf("groups") }
var voiceConversationType by remember { mutableStateOf("member") }
    var messageText by remember { mutableStateOf("") }

    var groupMusicLibrary by remember {
        mutableStateOf<LiraGroupMusicLibrary?>(null)
    }
    var isLoadingGroupMusic by remember {
        mutableStateOf(false)
    }
    var groupMusicError by remember {
        mutableStateOf("")
    }
    var groupMusicPositionMs by remember {
        mutableStateOf(0L)
    }
    val groupMusicAppContext = LocalContext.current.applicationContext
    val appliedGroupMusicRevisions = remember {
        mutableStateMapOf<String, Long>()
    }

    var showGroupSelector by remember { mutableStateOf(false) }
    var showCreateGroup by remember { mutableStateOf(false) }
    var showGroupInfo by remember { mutableStateOf(false) }
    var showAdminPanel by remember { mutableStateOf(false) }
    var showCreateCommunityProject by remember { mutableStateOf(false) }

    var newGroupName by remember { mutableStateOf("") }
    var newGroupDescription by remember { mutableStateOf("") }
    var newGroupPublic by remember { mutableStateOf(true) }

    var newCommunityProjectTitle by remember { mutableStateOf("") }
    var newCommunityProjectDescription by remember { mutableStateOf("") }
    var isCreatingCommunityProject by remember { mutableStateOf(false) }
    var communityProjectNotice by remember { mutableStateOf("") }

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

    fun loadGroupMessages(
        groupId: String,
        channelId: String,
        force: Boolean = false
    ) {
        if (groupId.isBlank() || channelId.isBlank()) return

        val key = "$groupId:$channelId"

        if (loadingMessageChannelKeys.contains(key)) return
        if (!force && loadedMessageChannelKeys.contains(key)) return

        loadingMessageChannelKeys.add(key)
        messageErrorsByChannel.remove(key)
        LiraGroupsApi.getMessages(groupId, channelId) { result ->
            loadingMessageChannelKeys.remove(key)

            result.onSuccess { response ->
                val remoteMessages = LiraGroupsModels.messages(response)

                messagesByChannel[key] =
                    mutableStateListOf<GroupMessage>().apply {
                        remoteMessages.forEach { remote ->
                            val time = remote.createdAt
                                .substringAfter('T', remote.createdAt)
                                .take(5)

                            add(
                                GroupMessage(
                                    id = remote.id,
                                    author = if (remote.userId == currentUid) {
                                        "Tú"
                                    } else {
                                        remote.author.ifBlank { "Miembro" }
                                    },
                                    message = remote.message,
                                    time = time,
                                    mine = remote.userId == currentUid
                                )
                            )
                        }
                    }

                if (!loadedMessageChannelKeys.contains(key)) {
                    loadedMessageChannelKeys.add(key)
                }
            }.onFailure { error ->
                messageErrorsByChannel[key] = error.message
                    ?: "No se pudieron cargar los mensajes de este canal."
            }
        }
    }

    fun sendGroupMessage(groupId: String, channelId: String) {
        val cleanMessage = messageText.trim()
                val maximumLength = if (channelId == "lira") 10000 else 4000

        if (
            groupId.isBlank() ||
            channelId.isBlank() ||
            cleanMessage.isBlank() ||
            cleanMessage.length > maximumLength
        ) {
            return
        }

        val key = "$groupId:$channelId"

        if (sendingMessageChannelKeys.contains(key)) return

        sendingMessageChannelKeys.add(key)

        if (channelId == "lira") {
            LiraGroupAssistantApi.sendMessage(
                groupId = groupId,
                message = cleanMessage
            ) { result ->
                sendingMessageChannelKeys.remove(key)

                result.onSuccess {
                    messageText = ""
                    messageErrorsByChannel.remove(key)
                    loadedMessageChannelKeys.remove(key)
                    loadGroupMessages(
                        groupId,
                        channelId,
                        force = true
                    )
                }.onFailure { error ->
                                     messageErrorsByChannel[key] = error.message
                        ?: "No se pudo enviar el mensaje a LIRA."
                }
            }
            return
        }

        LiraGroupsApi.sendGroupMessage(
            groupId = groupId,
            channelId = channelId,
            message = cleanMessage
        ) { result ->
            sendingMessageChannelKeys.remove(key)

            result.onSuccess { response ->
                val remote = LiraGroupsModels.message(response)

                if (remote != null) {
                    val destination = messagesByChannel.getOrPut(key) {
                        mutableStateListOf()
                    }

                    if (destination.none { it.id == remote.id }) {
                        destination.add(
                            GroupMessage(
                                id = remote.id,
                                author = if (remote.userId == currentUid) {
                                    "Tú"
                                } else {
                                    remote.author.ifBlank { "Miembro" }
                                },
                                message = remote.message,
                                time = remote.createdAt
                                    .substringAfter('T', remote.createdAt)
                                    .take(5),
                                mine = remote.userId == currentUid
                            )
                        )
                    }

                    if (!loadedMessageChannelKeys.contains(key)) {
                        loadedMessageChannelKeys.add(key)
                    }

                    messageErrorsByChannel.remove(key)
                    messageText = ""
                } else {
                    loadedMessageChannelKeys.remove(key)
                                        loadGroupMessages(groupId, channelId, force = true)
                    messageText = ""
                }
            }.onFailure { error ->
                messageErrorsByChannel[key] = error.message
                    ?: "No se pudo enviar el mensaje."
            }
        }
    }

    fun loadCommunityProjects(
        groupId: String,
        force: Boolean = false
    ) {
        if (groupId.isBlank()) return
        if (loadingCommunityProjectGroupIds.contains(groupId)) return
        if (!force && loadedCommunityProjectGroupIds.contains(groupId)) return

        loadingCommunityProjectGroupIds.add(groupId)
        communityProjectErrors.remove(groupId)

        LiraGroupsApi.getCommunityProjects(groupId) { result ->
            loadingCommunityProjectGroupIds.remove(groupId)

            result.onSuccess { response ->
                communityProjectsByGroup[groupId] =
                    mutableStateListOf<LiraRemoteCommunityProject>().apply {
                        addAll(LiraGroupsModels.communityProjects(response))
                    }

                if (!loadedCommunityProjectGroupIds.contains(groupId)) {
                    loadedCommunityProjectGroupIds.add(groupId)
                }
            }.onFailure { error ->
                               communityProjectErrors[groupId] = error.message
                    ?: "No se pudieron cargar los proyectos de esta comunidad."
            }
        }
    }

    fun createCommunityProject() {
        val groupId = selectedGroupId
        val cleanTitle = newCommunityProjectTitle.trim()
        val cleanDescription = newCommunityProjectDescription.trim()

        if (
            groupId.isBlank() ||
            cleanTitle.isBlank() ||
            cleanTitle.length > 100 ||
            cleanDescription.length > 3000 ||
                         isCreatingCommunityProject
        ) {
            return
        }

        isCreatingCommunityProject = true
        communityProjectNotice = ""

        LiraGroupsApi.createCommunityProject(
            groupId = groupId,
            title = cleanTitle,
            description = cleanDescription
        ) { result ->
            isCreatingCommunityProject = false

            result.onSuccess {
                newCommunityProjectTitle = ""
                newCommunityProjectDescription = ""
                showCreateCommunityProject = false
                communityProjectNotice = "Proyecto añadido a esta comunidad."
                loadedCommunityProjectGroupIds.remove(groupId)
                loadCommunityProjects(groupId, force = true)
            }.onFailure { error ->
                communityProjectNotice = error.message
                    ?: "No se pudo crear el proyecto comunitario."
            }
        }
    }

    fun loadJoinRequests(groupId: String) {
        if (
            groupId.isBlank() ||
            loadingJoinRequestsGroupIds.contains(groupId)
        ) {
            return
        }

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
                receivedInvitations.addAll(
                    LiraGroupsModels.invitations(response)
                )
            }.onFailure { error ->
                invitationsError = error.message
                    ?: "No se pudieron cargar las invitaciones recibidas."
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
                if (account.uid == currentUid) {
                    adminNotice = "No puedes invitarte a ti mismo."
                } else {
                    foundInviteAccount = account
                }
            }.onFailure { error ->
                adminNotice = error.message
                    ?: "No se encontró esa cuenta LIRA."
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
                adminNotice = error.message
                    ?: "No se pudo enviar la invitación."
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

                            val displayName = if (member.userId == currentUid) {
                                "Tú"
                            } else {
                                "Miembro ${index + 1}"
                            }

                            add(
                                GroupMember(
                                    member.userId,
                                    displayName,
                                    role
                                )
                            )
                        }
                    }

                if (!membersLoadedGroupIds.contains(groupId)) {
                    membersLoadedGroupIds.add(groupId)
                }
            }.onFailure { error ->
                membersLoadedGroupIds.remove(groupId)
                adminNotice = error.message
                    ?: "No se pudieron actualizar los miembros."
            }
        }
    }

    fun reviewJoinRequest(
        groupId: String,
        request: LiraRemoteJoinRequest,
        approved: Boolean
    ) {
        if (processingJoinRequestIds.contains(request.id)) return

        processingJoinRequestIds.add(request.id)

        LiraGroupsApi.reviewJoinRequest(
            groupId,
            request.id,
            approved
        ) { result ->
            processingJoinRequestIds.remove(request.id)

            result.onSuccess {
                            joinRequestsByGroup[groupId]?.removeAll {
                    it.id == request.id
                }

                adminNotice = if (approved) {
                    "Solicitud aprobada."
                } else {
                    "Solicitud rechazada."
                }

                if (approved) refreshGroupMembers(groupId)
            }.onFailure { error ->
                adminNotice = error.message
                    ?: "No se pudo procesar la solicitud."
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

    fun respondToGroupInvitation(
        invitation: LiraRemoteInvitation,
        accepted: Boolean
    ) {
        if (processingInvitationIds.contains(invitation.id)) return

        processingInvitationIds.add(invitation.id)

        LiraGroupsApi.respondToInvitation(
            invitation.groupId,
            invitation.id,
            accepted
        ) { result ->
            processingInvitationIds.remove(invitation.id)

            result.onSuccess {
                receivedInvitations.removeAll {
                    it.id == invitation.id
                }

                if (accepted) {
                    selectedGroupId = invitation.groupId
                    selectedSection = "text"
                    selectedChannel = "general"
                    loadGroups()
                    adminNotice = "Te has unido a ${invitation.groupName}."
                } else {
                    invitationNotice = "Invitación rechazada."
                }
            }.onFailure { error ->
                invitationsError = error.message
                    ?: "No se pudo responder a la invitación."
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

            result.onSuccess {
                joinStatuses[group.id] = "pending"
                joinNotice = "Solicitud enviada a ${group.name}."
            }.onFailure { error ->
                joinNotice = error.message
                    ?: "No se pudo enviar la solicitud."
            }
        }
    }
        fun loadGroupMusic(
        groupId: String,
        force: Boolean = false
    ) {
        if (groupId.isBlank()) {
            groupMusicLibrary = null
            groupMusicError = ""
            groupMusicPositionMs = 0L
            isLoadingGroupMusic = false
            return
        }

        if (
            isLoadingGroupMusic &&
            groupMusicLibrary?.groupId == groupId
        ) {
            return
        }

        if (
            !force &&
            groupMusicLibrary?.groupId == groupId
        ) {
            return
        }

        isLoadingGroupMusic = true
        groupMusicError = ""

        LiraGroupMusicApi.getLibrary(groupId) { result ->
            if (selectedGroupId == groupId) {
                isLoadingGroupMusic = false

                result.onSuccess { library ->
                    val previousPlayback = groupMusicLibrary
                        ?.takeIf { it.groupId == groupId }
                        ?.playback
                    val playback = library.playback
                    val shouldApplyPlayback =
                        appliedGroupMusicRevisions[groupId] != playback.revision

                    groupMusicLibrary = library
                    groupMusicPositionMs = playback.positionMs
                    groupMusicError = ""

                    if (!shouldApplyPlayback) {
                        return@onSuccess
                    }

                    appliedGroupMusicRevisions[groupId] = playback.revision
                    val activeTrack = library.tracks.firstOrNull {
                        it.id == playback.currentTrackId
                    }

                    when {
                        library.preference.preference == "MUTED" -> {
                            LiraGroupMusicService.sendCommand(
                                context = groupMusicAppContext,
                                action = LiraGroupMusicService.ACTION_PAUSE,
                                groupId = groupId
                            )
                        }
                        playback.status == "stopped" -> {
                            LiraGroupMusicService.sendCommand(
                                context = groupMusicAppContext,
                                action = LiraGroupMusicService.ACTION_STOP,
                                groupId = groupId
                            )
                        }
                        playback.status == "paused" -> {
                            LiraGroupMusicService.sendCommand(
                                context = groupMusicAppContext,
                                action = LiraGroupMusicService.ACTION_PAUSE,
                                groupId = groupId
                            )
                            if (previousPlayback?.isPlaying == true) {
                                LiraGroupMusicService.sendCommand(
                                    context = groupMusicAppContext,
                                    action = LiraGroupMusicService.ACTION_SYNC_POSITION,
                                    groupId = groupId,
                                    positionMs = playback.positionMs
                                )
                            }
                        }
                        playback.isPlaying && activeTrack == null -> {
                            groupMusicError =
                                "No se encontró la canción de la playlist."
                        }
                        playback.isPlaying -> {
                            val sameTrack =
                                previousPlayback?.currentTrackId ==
                                    playback.currentTrackId
                            if (
                                previousPlayback?.isPlaying == true &&
                                sameTrack
                            ) {
                                LiraGroupMusicService.sendCommand(
                                    context = groupMusicAppContext,
                                    action = LiraGroupMusicService.ACTION_SYNC_POSITION,
                                    groupId = groupId,
                                    positionMs = playback.positionMs
                                )
                            } else {
                                LiraGroupMusicService.play(
                                    context = groupMusicAppContext,
                                    groupId = groupId,
                                    track = activeTrack ?: return@onSuccess,
                                    preference = library.preference.preference,
                                )
                            }
                        }
                    }
                }.onFailure { error ->
                    groupMusicError = error.message
                        ?: "No se pudo cargar la playlist del grupo."
                }
            }
        }
    }

    fun controlGroupMusic(
        action: String,
        trackId: String? = null,
        positionMs: Long? = null
    ) {
        val groupId = selectedGroupId
        if (groupId.isBlank()) return

        val isAuthorized = membersByGroup[groupId]?.any { member ->
            member.id == currentUid &&
                (
                    member.role == GroupRole.OWNER ||
                        member.role == GroupRole.ADMIN
                )
        } == true

        if (!isAuthorized) {
            groupMusicError = "Solo los administradores pueden controlar la playlist."
            return
        }

        groupMusicError = ""

        LiraGroupMusicApi.control(
            groupId = groupId,
            action = action,
            trackId = trackId,
            positionMs = positionMs
        ) { result ->
            if (selectedGroupId == groupId) {
                result.onSuccess { playback ->
                    val currentLibrary = groupMusicLibrary

                    if (currentLibrary != null) {
                        val updatedLibrary = currentLibrary.copy(
                            playback = playback
                        )

                        groupMusicLibrary = updatedLibrary
                        groupMusicPositionMs = playback.positionMs
                        appliedGroupMusicRevisions[groupId] = playback.revision

                        val activeTrack = updatedLibrary.tracks.firstOrNull {
                            it.id == playback.currentTrackId
                        }

                        when {
                            action == "seek" -> {
                                LiraGroupMusicService.sendCommand(
                                    context = groupMusicAppContext,
                                    action = LiraGroupMusicService.ACTION_SYNC_POSITION,
                                    groupId = groupId,
                                    positionMs = playback.positionMs
                                )
                            }

                            action == "enqueue" ||
                                action == "clear_queue" -> {
                                // La cola cambia, pero el audio actual continúa.
                            }

                            playback.status == "paused" -> {
                                LiraGroupMusicService.sendCommand(
                                    context = groupMusicAppContext,
                                    action = LiraGroupMusicService.ACTION_PAUSE,
                                    groupId = groupId
                                )
                            }

                            playback.status == "stopped" -> {
                                LiraGroupMusicService.sendCommand(
                                    context = groupMusicAppContext,
                                    action = LiraGroupMusicService.ACTION_STOP,
                                    groupId = groupId
                                )
                            }

                            playback.isPlaying &&
                                activeTrack != null &&
                                updatedLibrary.preference.preference != "MUTED" -> {
                                LiraGroupMusicService.play(
                                    context = groupMusicAppContext,
                                    groupId = groupId,
                                    track = activeTrack ?: return@onSuccess,
                                    preference = updatedLibrary.preference.preference,
                                )
                            }

                            playback.isPlaying -> {
                                groupMusicError =
                                    "No se encontró la canción que debe reproducirse."
                            }
                        }
                    } else {
                        loadGroupMusic(groupId, force = true)
                    }
                }.onFailure { error ->
                    groupMusicError = error.message
                        ?: "No se pudo actualizar la reproducción."
                }
            }
        }
    }

    fun changeGroupMusicPreference(preference: String) {
        val groupId = selectedGroupId
        if (groupId.isBlank()) return

        groupMusicError = ""

        LiraGroupMusicApi.setPreference(
            groupId = groupId,
            preference = preference
        ) { result ->
            if (selectedGroupId == groupId) {
                result.onSuccess { updatedPreference ->
                    groupMusicLibrary?.let { library ->
                        groupMusicLibrary = library.copy(
                            preference = updatedPreference
                        )
                    }

                    LiraGroupMusicService.sendCommand(
                        context = groupMusicAppContext,
                        action = LiraGroupMusicService.ACTION_UPDATE_PREFERENCE,
                        groupId = groupId,
                        preference = updatedPreference.preference
                    )
                }.onFailure { error ->
                    groupMusicError = error.message
                        ?: "No se pudo guardar tu preferencia musical."
                }
            }
        }
    }
        LaunchedEffect(Unit) {
        loadGroups()
    }

    LaunchedEffect(selectedGroupId) {
        if (selectedGroupId.isBlank()) {
            groupMusicLibrary = null
            groupMusicPositionMs = 0L
            return@LaunchedEffect
        }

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

                            val displayName = if (member.userId == currentUid) {
                                "Tú"
                            } else {
                                "Miembro ${index + 1}"
                            }

                            add(
                                GroupMember(
                                    member.userId,
                                    displayName,
                                    role
                                )
                            )
                        }
                    }

                if (!membersLoadedGroupIds.contains(groupId)) {
                    membersLoadedGroupIds.add(groupId)
                }

                loadGroupMusic(groupId)
            }.onFailure { error ->
                adminNotice = error.message
                    ?: "No se pudieron cargar los miembros."
                loadGroupMusic(groupId)
            }
        }
    }

    LaunchedEffect(selectedGroupId) {
        val groupId = selectedGroupId

        if (groupId.isBlank()) {
            return@LaunchedEffect
        }

        var requestInFlight = false

        while (true) {
            delay(3000L)

            if (selectedGroupId != groupId) {
                break
            }
                        if (requestInFlight) {
                continue
            }

            requestInFlight = true

            LiraGroupMusicApi.getPlayback(groupId) { result ->
                requestInFlight = false

                if (selectedGroupId == groupId) {
                    result.onSuccess { remotePlayback ->
                        val localRevision = groupMusicLibrary
                            ?.takeIf { it.groupId == groupId }
                            ?.playback
                            ?.revision

                        if (
                            localRevision == null ||
                            localRevision != remotePlayback.revision
                        ) {
                            loadGroupMusic(
                                groupId,
                                force = true
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(
        selectedGroupId,
        selectedChannel,
        selectedSection
    ) {
        if (selectedGroupId.isBlank()) return@LaunchedEffect

        if (selectedSection == "text") {
            loadGroupMessages(
                selectedGroupId,
                selectedChannel,
                force = true
            )
        }

        if (selectedSection == "projects") {
            loadCommunityProjects(selectedGroupId)
        }

        if (selectedSection == "playlist") {
            loadGroupMusic(selectedGroupId)
        }
    }

    LaunchedEffect(selectedSection) {
        if (selectedSection == "explore" && !hasLoadedExplore) {
            loadPublicGroups()
        }

        if (selectedSection == "invitations") {
            loadReceivedInvitations()
        }

        if (selectedSection == "playlist") {
            loadGroupMusic(selectedGroupId)
        }
    }

    LaunchedEffect(
        groupMusicLibrary?.playback?.isPlaying,
        selectedGroupId
    ) {
        while (
            selectedGroupId.isNotBlank() &&
            groupMusicLibrary?.playback?.isPlaying == true
        ) {
            delay(1000L)

            val currentTrack = groupMusicLibrary
                ?.tracks
                ?.firstOrNull {
                    it.id == groupMusicLibrary?.playback?.currentTrackId
                }

            val durationMs = (currentTrack?.durationSeconds ?: 0L) * 1000L

            groupMusicPositionMs = (
                groupMusicPositionMs + 1000L
            ).let { position ->
                if (durationMs > 0L) {
                    position.coerceAtMost(durationMs)
                } else {
                    position
                }
            }
        }
    }

    DisposableEffect(selectedGroupId) {
        val leavingGroupId = selectedGroupId

        onDispose {
            if (leavingGroupId.isNotBlank()) {
                LiraGroupMusicService.sendCommand(
                    context = groupMusicAppContext,
                    action = LiraGroupMusicService.ACTION_GROUP_LEFT,
                    groupId = leavingGroupId
                )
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

    val canManageGroup = membersLoadedGroupIds.contains(selectedGroupId) &&
        currentUser != null &&
        (
            currentRole == GroupRole.OWNER ||
                currentRole == GroupRole.ADMIN
        )

    val messageKey = "$selectedGroupId:$selectedChannel"
    val messages = messagesByChannel.getOrPut(messageKey) {
        mutableStateListOf()
    }

    val isLoadingMessages =
        loadingMessageChannelKeys.contains(messageKey)

    val isSendingMessage =
        sendingMessageChannelKeys.contains(messageKey)

    val messageError =
        messageErrorsByChannel[messageKey].orEmpty()

    val communityProjects =
        communityProjectsByGroup[selectedGroupId]?.toList().orEmpty()

    val isLoadingCommunityProjects =
        loadingCommunityProjectGroupIds.contains(selectedGroupId)

    val communityProjectError =
        communityProjectErrors[selectedGroupId].orEmpty()

    val filteredPublicGroups = publicGroups.filter { group ->
        group.name.contains(searchQuery, ignoreCase = true) ||
            group.description.contains(searchQuery, ignoreCase = true)
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(GroupBlack)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(GroupBlack)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "‹",
                    color = GroupWhite,
                    fontSize = 30.sp,
                    modifier = Modifier.clickable { onBack() }
                )

                Spacer(Modifier.width(9.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            if (groups.isNotEmpty()) {
                                showGroupSelector = true
                            }
                        }
                        .padding(vertical = 3.dp)
                ) {
                                       Text(
                        selectedGroup.name,
                        color = GroupWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )

                    Text(
                        "${selectedGroup.members} miembros · Comunidad",
                        color = GroupMuted,
                        fontSize = 10.sp
                    )
                }

                Text(
                    "+",
                    color = GroupWhite,
                    fontSize = 26.sp,
                    modifier = Modifier
                        .clickable { showCreateGroup = true }
                        .padding(horizontal = 9.dp)
                )

                Text(
                    "•••",
                    color = GroupSilver,
                    fontSize = 19.sp,
                    modifier = Modifier
                        .clickable { showGroupInfo = true }
                        .padding(5.dp)
                )
            }

            DropdownMenu(
                expanded = showGroupSelector,
                onDismissRequest = {
                    showGroupSelector = false
                }
            ) {
                groups.forEach { group ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                "${group.initial}  ${group.name}"
                            )
                        },
                        onClick = {
                            selectedGroupId = group.id
                            selectedSection = "text"
                            selectedChannel = "general"
                            showGroupSelector = false
                        }
                    )
                }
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
                            Text(
                                "Actualizar",
                                color = GroupSilver,
                                fontSize = 11.sp
                            )
                        }
                    }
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
                            Text(
                                "Actualizar",
                                color = GroupSilver,
                                fontSize = 11.sp
                            )
                        }
                    }
                                        when {
                        isLoadingInvitations -> {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = GroupSilver)
                            }
                        }

                        invitationsError.isNotBlank() &&
                            receivedInvitations.isEmpty() -> {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    invitationsError,
                                    color = GroupSilver,
                                    fontSize = 12.sp
                                )
                                TextButton(
                                    onClick = {
                                        loadReceivedInvitations()
                                    }
                                ) {
                                    Text("Reintentar", color = GroupWhite)
                                }
                            }
                        }

                        receivedInvitations.isEmpty() -> {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No tienes invitaciones pendientes.",
                                    color = GroupMuted,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        else -> {
                            LazyColumn(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 12.dp)
                            ) {
                                items(
                                    receivedInvitations,
                                    key = { it.id }
                                ) { invitation ->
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
                                            if (
                                                processingInvitationIds.contains(
                                                    invitation.id
                                                )
                                            ) {
                                                CircularProgressIndicator(
                                                    Modifier.size(20.dp),
                                                    color = GroupSilver,
                                                    strokeWidth = 2.dp
                                                )
                                            } else {
                                                TextButton(
                                                    onClick = {
                                                        respondToGroupInvitation(
                                                            invitation,
                                                            false
                                                        ) 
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
                                                        respondToGroupInvitation(
                                                            invitation,
                                                            true
                                                        )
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
                                        }



                    if (
                        invitationsError.isNotBlank() &&
                        receivedInvitations.isNotEmpty()
                    ) {
                        Text(
                            invitationsError,
                            color = GroupSilver,
                                                        fontSize = 11.sp
                        )
                    }
                }
            } else {
                HorizontalDivider(color = GroupCharcoal)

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
                            loadError.ifBlank {
                                "Puedes crear una comunidad o explorar las públicas."
                            },
                            color = GroupMuted,
                            fontSize = 12.sp
                        )

                        Spacer(Modifier.height(14.dp))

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
                                       Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val sectionTabs = buildList {
                            add("General" to "text")
                            add("Voz" to "voice")
                            add("Proyectos" to "projects")
                            add("GitHub + LIRA" to "github")
                            add("#lira" to "public_lira")
                            add("Playlist" to "playlist")

                            if (canManageGroup) {
                                add("LIRA Admin" to "lira")
                            }
                        }
                                                sectionTabs.forEach { (label, id) ->
                            val active = when (id) {
                                "text" -> selectedSection == "text" &&
                                    selectedChannel == "general"

                                "public_lira" -> selectedSection == "text" &&
                                    selectedChannel == "lira"

                                else -> selectedSection == id
                            }

                            Box(
                                modifier = Modifier
                                    .background(
                                        if (active) {
                                            GroupCharcoal
                                        } else {
                                            GroupGraphite
                                        },
                                        RoundedCornerShape(11.dp)
                                    )
                                    .clickable {
                                        when (id) {
                                            "public_lira" -> {
                                                selectedSection = "text"
                                                selectedChannel = "lira"
                                            }

                                            "text" -> {
                                                selectedSection = "text"
                                                selectedChannel = "general"
                                            }

                                            else -> {
                                                selectedSection = id
                                            }
                                        }
                                    }
                                    .padding(
                                        horizontal = 13.dp,
                                        vertical = 11.dp
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    label,
                                    color = if (active) {
                                        GroupWhite
                                    } else {
                                        GroupSilver
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    val miniTrack = groupMusicLibrary
                        ?.tracks
                        ?.firstOrNull {
                            it.id == groupMusicLibrary
                                ?.playback
                                ?.currentTrackId
                        }

                    if (miniTrack != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp)
                                .background(
                                    GroupGraphite,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    selectedSection = "playlist"
                                }
                                .padding(
                                    horizontal = 12.dp,
                                    vertical = 9.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(
                                        GroupCharcoal,
                                        RoundedCornerShape(9.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "♫",
                                    color = GroupWhite,
                                    fontSize = 18.sp
                                )
                            }

                            Spacer(Modifier.width(9.dp))

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    miniTrack.title,
                                    color = GroupWhite,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )

                                Text(
                                    if (
                                        groupMusicLibrary
                                            ?.playback
                                            ?.isPlaying == true
                                    ) {
                                        "SONANDO · ${miniTrack.artist}"
                                    } else {
                                        miniTrack.artist
                                    },
                                    color = GroupMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }

                            if (canManageGroup) {
                                Text(
                                    if (
                                        groupMusicLibrary
                                            ?.playback
                                            ?.isPlaying == true
                                    ) {
                                        "Ⅱ"
                                    } else {
                                        "▶"
                                    },
                                    color = GroupWhite,
                                    fontSize = 18.sp,
                                    modifier = Modifier.clickable {
                                        controlGroupMusic(
                                            if (
                                                groupMusicLibrary
                                                    ?.playback
                                                    ?.isPlaying == true
                                            ) {
                                                "pause"
                                            } else {
                                                "resume"
                                            }
                                        )
                                    }
                                )
                            } else {
                                Text(
                                    "›",
                                    color = GroupSilver,
                                    fontSize = 20.sp
                                )
                            }
                        }
                    }

                    if (
                        selectedSection == "text" &&
                        selectedChannel != "lira"
                    ) {
                        Text(
                            "CANALES",
                            color = GroupMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(
                                start = 15.dp,
                                top = 8.dp,
                                bottom = 7.dp
                            )
                        )
                                                Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            channels
                                .filter { it.id != "lira" }
                                .forEach { channel ->
                                    val active = selectedChannel == channel.id

                                    Box(
                                        modifier = Modifier
                                            .background(
                                                if (active) {
                                                    GroupCharcoal
                                                } else {
                                                    Color.Transparent
                                                },
                                                RoundedCornerShape(18.dp)
                                            )
                                            .clickable {
                                                selectedChannel = channel.id
                                                selectedSection = "text"
                                            }
                                            .padding(
                                                horizontal = 10.dp,
                                                vertical = 9.dp
                                            )
                                    ) {
                                        Text(
                                            "# ${channel.name}",
                                            color = if (active) {
                                                GroupWhite
                                            } else {
                                                GroupMuted
                                            },
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                        }
                    }

                    HorizontalDivider(
                        color = GroupCharcoal.copy(alpha = 0.55f),
                        modifier = Modifier.padding(top = 8.dp)
                    )

                    when (selectedSection) {
                        "voice" -> {
                            if (showLiraVoiceConversation) {
                                LiraVoiceConversationScreen(
    onBack = {
        showLiraVoiceConversation = false
        selectedSection = voiceReturnSection
                selectedChannel = voiceReturnChannel
    },
    area = voiceArea,
    groupId = selectedGroupId,
    groupName = selectedGroup.name,
    conversationType = voiceConversationType
)
                            } else {
                             VoiceChannelsSection(
    modifier = Modifier.weight(1f),
    onTalkToLira = {
        voiceArea = "groups"
        voiceConversationType = "member"
        showLiraVoiceConversation = true
    }
)   
                            }
                        }
                                                "projects" -> {
                            ProjectsCommunityCard(
                                groupName = selectedGroup.name,
                                projects = communityProjects,
                                isLoading = isLoadingCommunityProjects,
                                error = communityProjectError,
                                notice = communityProjectNotice,
                                canCreate = canManageGroup,
                                                                onRefresh = {
                                    loadCommunityProjects(
                                        selectedGroupId,
                                        force = true
                                    )
                                },
                                onCreate = {
                                    communityProjectNotice = ""
                                    showCreateCommunityProject = true
                                }
                            )
                        }

                        "github" -> {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            ) {
                                if (selectedGroupId.isNotBlank()) {
                                    LiraInformaticaScreen(
                                        messages = liraInformaticaMessages,
                                        onBack = {
                                            selectedSection = "text"
                                        },
                                        onOpenProjects = {
                                            selectedSection = "projects"
                                        },
                                        groupId = selectedGroupId,
                                        canManageGroup = canManageGroup,
                                                                                onOpenLive = {
                                            voiceReturnSection = "github"
                                            voiceReturnChannel = selectedChannel
                                            voiceArea = "informatica"
                                            voiceConversationType = "member"
                                            showLiraVoiceConversation = true
                                            selectedSection = "voice"
                                                                                }
                                    )
                                } else {
                                    Text(
                                        "Selecciona una comunidad para utilizar GitHub + LIRA.",
                                        color = GroupSilver,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(17.dp)
                                    )
                                }
                            }
                        }

                        "lira" -> {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            ) {
                                if (canManageGroup) {
                                    LiraGroupAssistantSection(
                                        groupId = selectedGroupId,
                                        groupName = selectedGroup.name,
                                        onOpenLive = {
                                            voiceReturnSection = "lira"
                                            voiceReturnChannel = selectedChannel
                                            voiceArea = "groups"
                                            voiceConversationType = "admin"
                                            showLiraVoiceConversation = true
                                            selectedSection = "voice"
                                        }
                                    )
                                } else {
                                    Text(
                                        "El panel de administración de LIRA está reservado para administradores del grupo.",
                                        color = GroupSilver,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(17.dp)
                                    )
                                }
                            }
                        }

                        "playlist" -> {
                            val playlistPlayback =
                                groupMusicLibrary?.playback
                                    ?: LiraGroupMusicPlayback(
                                                                             currentTrackId = null,
                                        status = "stopped",
                                        positionMs = 0L,
                                        startedAtMs = null,
                                        queue = emptyList(),
                                        revision = 0L,
                                        updatedAtMs = 0L,
                                        updatedBy = null,
                                        serverTimeMs = 0L
                                    )

                            LiraGroupMusicPlayer(
                                groupId = selectedGroupId,
                                tracks = groupMusicLibrary?.tracks.orEmpty(),
                                playback = playlistPlayback,
                                preference = groupMusicLibrary
                                    ?.preference
                                    ?.preference
                                    ?: "IN_GROUP",
                                isController = canManageGroup,
                                currentPositionMs = groupMusicPositionMs,
                                isLoading = isLoadingGroupMusic,
                                errorMessage = groupMusicError
                                    .takeIf { it.isNotBlank() },
                                onPlayTrack = { trackId ->
                                    controlGroupMusic(
                                        action = "play",
                                        trackId = trackId
                                    )
                                },
                                onTogglePlayback = {
                                    controlGroupMusic(
                                        if (playlistPlayback.isPlaying) {
                                            "pause"
                                        } else {
                                            "resume"
                                        }
                                    )
                                },
                                onNext = {
                                    controlGroupMusic("next")
                                },
                                onSeek = { position ->
                                    controlGroupMusic(
                                        action = "seek",
                                        positionMs = position
                                    )
                                },
                                onEnqueue = { trackId ->
                                    controlGroupMusic(
                                        action = "enqueue",
                                        trackId = trackId
                                    )
                                },
                                onPreferenceChange = { preference ->
                                    changeGroupMusicPreference(preference)
                                },
                                onRefresh = {
                                    loadGroupMusic(
                                        selectedGroupId,
                                        force = true
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(14.dp)
                            )
                        }

                        else -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = 17.dp,
                                        vertical = 12.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (selectedChannel == "lira") {
                                            "# lira"
                                        } else {
                                            "# ${
                                                channels.firstOrNull {
                                                    it.id == selectedChannel
                                                }?.name ?: "general"
                                            }"
                                        },
                                        color = GroupWhite,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Text(
                                        channels.firstOrNull {
                                            it.id == selectedChannel
                                        }?.description
                                            ?: "Conversación del grupo",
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

                            if (messageError.isNotBlank()) {
                                Row(
                                    modifier = Modifier
                                                                            .fillMaxWidth()
                                        .padding(horizontal = 15.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        messageError,
                                        color = GroupSilver,
                                        fontSize = 11.sp,
                                        modifier = Modifier.weight(1f)
                                    )

                                    TextButton(
                                        onClick = {
                                            loadGroupMessages(
                                                selectedGroupId,
                                                selectedChannel,
                                                force = true
                                            )
                                        }
                                    ) {
                                        Text(
                                            "Reintentar",
                                            color = GroupWhite,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }

                            when {
                                isLoadingMessages && messages.isEmpty() -> {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = GroupSilver
                                        )
                                    }
                                }
                                                                messages.isEmpty() -> {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .padding(20.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "Todavía no hay mensajes en este canal.",
                                            color = GroupMuted,
                                            fontSize = 12.sp
                                        )
                                    }
                                }

                                else -> {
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
                                        items(
                                            messages,
                                            key = { it.id }
                                        ) { item ->
                                            GroupMessageItem(item)
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = 12.dp,
                                        vertical = 10.dp
                                    )
                                    .imePadding(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BasicTextField(
                                    value = messageText,
                                    onValueChange = {
                                        val maxLength =
                                            if (selectedChannel == "lira") {
                                                10000
                                            } else {
                                                4000
                                            }
                                        messageText = it.take(maxLength)
                                    },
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
                                    enabled = !isSendingMessage,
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

                                if (selectedChannel == "lira") {
                                    Text(
                                        "LIVE",
                                        color = GroupWhite,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable {
                                            voiceReturnSection = "text"
                                            voiceReturnChannel = "lira"
                                            voiceArea = "groups"
                                            voiceConversationType = "member"
                                            showLiraVoiceConversation = true
                                            selectedSection = "voice"
                                        }
                                    )
                                    Spacer(Modifier.width(9.dp))
                                }

                                Text(
                                    if (isSendingMessage) "…" else "➤",
                                    color = if (
                                        messageText.isNotBlank() &&
                                        !isSendingMessage
                                    ) {
                                        GroupWhite
                                    } else {
                                        GroupMuted
                                    },
                                    fontSize = 21.sp,
                                    modifier = Modifier.clickable {
                                        sendGroupMessage(
                                            selectedGroupId,
                                            selectedChannel
                                        )
                                    }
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

    if (showCreateCommunityProject) {
        AlertDialog(
            onDismissRequest = {
                if (!isCreatingCommunityProject) {
                    showCreateCommunityProject = false
                }
            },
            containerColor = GroupGraphite,
            title = {
                Text(
                    "Nuevo proyecto de la comunidad",
                    color = GroupWhite
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        selectedGroup.name,
                        color = GroupSilver,
                        fontSize = 11.sp
                    )

                    OutlinedTextField(
                        value = newCommunityProjectTitle,
                        onValueChange = {
                            newCommunityProjectTitle = it.take(100)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Nombre del proyecto") },
                        singleLine = true,
                        enabled = !isCreatingCommunityProject
                    )

                    OutlinedTextField(
                        value = newCommunityProjectDescription,
                        onValueChange = {
                            newCommunityProjectDescription = it.take(3000)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Descripción") },
                        minLines = 3,
                        enabled = !isCreatingCommunityProject
                    )

                    Text(
                        "Este proyecto quedará asociado a esta comunidad y separado de tus proyectos personales.",
                        color = GroupMuted,
                        fontSize = 11.sp
                    )

                    if (communityProjectNotice.isNotBlank()) {
                        Text(
                            communityProjectNotice,
                            color = GroupSilver,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newCommunityProjectTitle.isNotBlank() &&
                        !isCreatingCommunityProject,
                    onClick = {
                        createCommunityProject()
                    }
                ) {
                    Text(
                        if (isCreatingCommunityProject) {
                            "Guardando..."
                        } else {
                            "Publicar proyecto"
                        },
                        color = GroupWhite
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingCommunityProject,
                    onClick = {
                        showCreateCommunityProject = false
                        communityProjectNotice = ""
                    }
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
                        "Tipo: ${
                            if (selectedGroup.isPublic) {
                                "Público"
                            } else {
                                "Privado"
                            }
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

                    Text(
                        "Playlist: música compartida y preferencias individuales de escucha.",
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

                    TextButton(
                        onClick = { showGroupInfo = false }
                    ) {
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
                        label = {
                            Text("Identificador exacto, por ejemplo @usuario")
                        },
                        singleLine = true,
                        enabled = !isSearchingInviteAccount &&
                            !isSendingInvitation
                    )
                                        Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            enabled = inviteSearchQuery.isNotBlank() &&
                                !isSearchingInviteAccount &&
                                !isSendingInvitation,
                            onClick = {
                                searchAccountToInvite()
                            }
                        ) {
                            Text(
                                if (isSearchingInviteAccount) {
                                    "Buscando..."
                                } else {
                                    "Buscar cuenta"
                                },
                                color = GroupWhite
                            )
                        }
                                        }
                                                            foundInviteAccount?.let { account ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    GroupCharcoal,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    account.displayName,
                                    color = GroupWhite,
                                    fontSize = 12.sp
                                )

                                Text(
                                    account.liraId,
                                    color = GroupMuted,
                                    fontSize = 10.sp
                                )
                            }

                            TextButton(
                                enabled = !isSendingInvitation,
                                onClick = {
                                    sendGroupInvitation()
                                }
                            ) {
                                Text(
                                    if (isSendingInvitation) {
                                        "Enviando..."
                                    } else {
                                        "Invitar"
                                    },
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

                        joinRequestsErrors[selectedGroupId]
                            .orEmpty()
                            .isNotBlank() -> {
                            Text(
                                joinRequestsErrors[selectedGroupId].orEmpty(),
                                color = GroupSilver,
                                fontSize = 11.sp
                            )

                            TextButton(
                                onClick = {
                                    loadJoinRequests(selectedGroupId)
                                }
                            ) {
                                Text("Reintentar", color = GroupWhite)
                            }
                        }

                        joinRequestsByGroup[selectedGroupId]
                            .orEmpty()
                            .isEmpty() -> {
                            Text(
                                "No hay solicitudes pendientes.",
                                color = GroupMuted,
                                fontSize = 12.sp
                            )
                            }
                                                    else -> {
                            joinRequestsByGroup[selectedGroupId]
                                .orEmpty()
                                .forEach { request ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier
                                                .size(34.dp)
                                                .background(
                                                    GroupCharcoal,
                                                    CircleShape
                                                ),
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
                                                    .ifBlank {
                                                        "Usuario de LIRA"
                                                    },
                                                color = GroupWhite,
                                                fontSize = 12.sp
                                            )

                                            Text(
                                                request.profile.liraId
                                                    .ifBlank { "@usuario" },
                                                color = GroupMuted,
                                                fontSize = 10.sp
                                            )
                                        }

                                        if (
                                            processingJoinRequestIds.contains(
                                                request.id
                                            )
                                        ) {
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
            .background(
                GroupGraphite,
                RoundedCornerShape(15.dp)
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(45.dp)
                .background(
                    GroupCharcoal,
                    RoundedCornerShape(13.dp)
                ),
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
                group.description.ifBlank {
                    "Comunidad pública de LIRA."
                },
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
    modifier: Modifier = Modifier,
    onTalkToLira: () -> Unit = {}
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    GroupGraphite,
                    RoundedCornerShape(15.dp)
                )
                .clickable { onTalkToLira() }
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
                Text("L", color = GroupWhite, fontSize = 21.sp)
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    "Hablar con LIRA",
                    color = GroupWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Conversación de voz con la inteligencia del grupo",
                    color = GroupMuted,
                    fontSize = 11.sp
                )
            }

            Text("›", color = GroupSilver, fontSize = 23.sp)
        }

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
            "Las salas grupales reales se integrarán después.",
            color = GroupMuted,
            fontSize = 11.sp
        )
    }
}


@Composable
private fun ProjectsCommunityCard(
    groupName: String,
    projects: List<LiraRemoteCommunityProject>,
    isLoading: Boolean,
    error: String,
    notice: String,
    canCreate: Boolean,
    onRefresh: () -> Unit,
    onCreate: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "PROYECTOS DE LA COMUNIDAD",
                    color = GroupMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Text(
                    groupName,
                    color = GroupWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                                    )
            }

            TextButton(onClick = onRefresh) {
                Text(
                    "Actualizar",
                    color = GroupSilver,
                    fontSize = 11.sp
                )
            }
        }

        Text(
            "Proyectos compartidos por esta comunidad. Se mantienen separados de tus proyectos personales.",
            color = GroupMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )

        if (canCreate) {
            Button(
                onClick = onCreate,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GroupCharcoal,
                    contentColor = GroupWhite
                )
            ) {
                Text("Añadir proyecto comunitario")
            }
        }

        if (notice.isNotBlank()) {
                        Text(
                notice,
                color = GroupSilver,
                fontSize = 11.sp
            )
        }

        when {
            isLoading && projects.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 35.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = GroupSilver
                    )
                }
            }

            error.isNotBlank() && projects.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        error,
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    TextButton(onClick = onRefresh) {
                        Text(
                            "Reintentar",
                            color = GroupWhite
                        )
                    }
                }
            }

            projects.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 35.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Esta comunidad todavía no tiene proyectos compartidos.",
                        color = GroupMuted,
                        fontSize = 12.sp
                    )
                }
            }

            else -> {
                projects.forEach { project ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                GroupGraphite,
                                RoundedCornerShape(15.dp)
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            project.title,
                            color = GroupWhite,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (project.description.isNotBlank()) {
                            Text(
                                project.description,
                                color = GroupSilver,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }

                        HorizontalDivider(
                            color = GroupCharcoal
                        )

                        Text(
                            "Publicado por ${
                                project.createdByName.ifBlank { "Miembro" }
                            }",
                            color = GroupMuted,
                            fontSize = 10.sp
                        )

                        Text(
                            project.createdAt
                                .replace("T", " ")
                                .take(16),
                            color = GroupMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }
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
                    .background(
                        GroupCharcoal,
                        CircleShape
                    ),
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
                    if (item.mine) {
                        GroupCharcoal
                    } else {
                        GroupGraphite
                    },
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
