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

private val GroupBlack = Color(0xFF08090B)
private val GroupGraphite = Color(0xFF17191D)
private val GroupCharcoal = Color(0xFF292C32)
private val GroupWhite = Color(0xFFF0F1F3)
private val GroupSilver = Color(0xFFAEB3BC)
private val GroupMuted = Color(0xFF777D87)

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
    val initial: String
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
    val groups = remember {
        mutableStateListOf(
            LiraGroup(
                "community",
                "Comunidad LIRA",
                "Espacio general de colaboración",
                24,
                "L"
            ),
            LiraGroup(
                "developers",
                "Desarrolladores",
                "Tecnología, código y desarrollo",
                12,
                "D"
            ),
            LiraGroup(
                "creators",
                "Creadores",
                "Ideas, contenido y creatividad",
                8,
                "C"
            )
        )
    }

    val channels = remember {
        listOf(
            GroupChannel("general", "general", "Conversación general"),
            GroupChannel("ideas", "ideas", "Ideas y propuestas"),
            GroupChannel("announcements", "anuncios", "Avisos del grupo"),
            GroupChannel("projects", "proyectos-comunidad", "Proyectos de los miembros")
        )
    }

    var selectedGroupId by remember { mutableStateOf("community") }
    var selectedChannel by remember { mutableStateOf("general") }
    var messageText by remember { mutableStateOf("") }
    var showGroupSelector by remember { mutableStateOf(false) }
    var showCreateGroup by remember { mutableStateOf(false) }
    var showGroupInfo by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }
    var newGroupDescription by remember { mutableStateOf("") }

    val selectedGroup = groups.firstOrNull { it.id == selectedGroupId }
        ?: groups.first()

    val messagesByChannel = remember {
        mutableStateMapOf<String, SnapshotStateList<GroupMessage>>().apply {
            put(
                "community:general",
                mutableStateListOf(
                    GroupMessage(
                        "Alex",
                        "Bienvenidos a la comunidad. Este será nuestro espacio para compartir ideas y proyectos.",
                        "10:32"
                    ),
                    GroupMessage(
                        "María",
                        "Estoy trabajando en una nueva propuesta. Pronto compartiré los avances.",
                        "10:35"
                    ),
                    GroupMessage(
                        "LIRA",
                        "Puedo ayudarles a organizar ideas, revisar proyectos y colaborar en las conversaciones.",
                        "10:36"
                    )
                )
            )
            put(
                "community:ideas",
                mutableStateListOf(
                    GroupMessage(
                        "Lucía",
                        "Este canal es para compartir ideas y nuevas posibilidades.",
                        "11:15"
                    )
                )
            )
            put(
                "community:projects",
                mutableStateListOf(
                    GroupMessage(
                        "Carlos",
                        "Comparte aquí los avances de tus proyectos.",
                        "11:02"
                    )
                )
            )
        }
    }

    val messageKey = "$selectedGroupId:$selectedChannel"
    val messages = messagesByChannel.getOrPut(messageKey) {
        mutableStateListOf()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GroupBlack)
    ) {
        // ENCABEZADO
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

        // GRUPO SELECCIONADO
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showGroupSelector = true }
                .padding(horizontal = 17.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(GroupCharcoal, RoundedCornerShape(14.dp)),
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
                    "${selectedGroup.members} miembros · ${selectedGroup.description}",
                    color = GroupMuted,
                    fontSize = 10.sp
                )
            }

            Text("⌄", color = GroupSilver, fontSize = 22.sp)
        }

        HorizontalDivider(color = GroupCharcoal.copy(alpha = 0.6f))

        // ACCESOS PRINCIPALES
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "Texto" to "text",
                "Voz" to "voice",
                "Proyectos" to "projects",
                "GitHub" to "github"
            ).forEach { (label, id) ->
                val active = when (id) {
                    "text" -> true
                    else -> false
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (active) GroupCharcoal else GroupGraphite,
                            RoundedCornerShape(11.dp)
                        )
                        .clickable {
                            when (id) {
                                "projects" -> onOpenProjects()
                                "github" -> showGroupInfo = true
                                "voice" -> selectedChannel = "voice"
                                "text" -> selectedChannel = "general"
                            }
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

        // CANALES DE TEXTO
        if (selectedChannel != "voice") {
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
                    .padding(horizontal = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                            .padding(horizontal = 10.dp, vertical = 9.dp)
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

        // CONTENIDO CENTRAL
        if (selectedChannel == "voice") {
            VoiceChannelsSection()
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 17.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "# ${channels.firstOrNull { it.id == selectedChannel }?.name ?: "general"}",
                        color = GroupWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        channels.firstOrNull { it.id == selectedChannel }?.description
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

            // COMPOSITOR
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
                    Text("+", color = GroupSilver, fontSize = 22.sp)
                }

                Spacer(Modifier.width(9.dp))

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            GroupGraphite,
                            RoundedCornerShape(24.dp)
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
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

    // SELECTOR DE COMUNIDADES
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
                                Text(group.name, color = GroupWhite)
                                Text(
                                    "${group.members} miembros",
                                    color = GroupMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGroupSelector = false }) {
                    Text("Cerrar", color = GroupSilver)
                }
            }
        )
    }
        // CREAR COMUNIDAD
    if (showCreateGroup) {
        AlertDialog(
            onDismissRequest = { showCreateGroup = false },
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
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = newGroupDescription,
                        onValueChange = { newGroupDescription = it },
                        label = { Text("Descripción") },
                        singleLine = false
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newGroupName.isNotBlank()) {
                            val id = "group-${System.currentTimeMillis()}"

                            groups.add(
                                LiraGroup(
                                    id = id,
                                    name = newGroupName.trim(),
                                    description = newGroupDescription.trim()
                                        .ifBlank { "Nueva comunidad" },
                                    members = 1,
                                    initial = newGroupName.trim()
                                        .take(1).uppercase()
                                )
                            )

                            selectedGroupId = id
                            selectedChannel = "general"
                            newGroupName = ""
                            newGroupDescription = ""
                            showCreateGroup = false
                        }
                    }
                ) {
                    Text("Crear", color = GroupWhite)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroup = false }) {
                    Text("Cancelar", color = GroupSilver)
                }
            }
        )
    }

    // INFORMACIÓN DEL GRUPO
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
                        "Canales de texto: general, ideas, anuncios y proyectos.",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    Text(
                        "GitHub + LIRA: espacio preparado para colaboración de código y tareas.",
                        color = GroupSilver,
                        fontSize = 12.sp
                    )

                    Text(
                        "Los permisos, invitaciones y administración se implementarán en una siguiente etapa.",
                        color = GroupMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showGroupInfo = false }) {
                    Text("Cerrar", color = GroupWhite)
                }
            }
        )
    }
}

@Composable
private fun VoiceChannelsSection() {
    Column(
        modifier = Modifier
            .fillMaxSize()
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
            .padding(top = 12.dp, bottom = 12.dp)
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
            .padding(bottom = 12.dp)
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

            Text("›", color = GroupSilver, fontSize = 24.sp)
        }
    }
}

@Composable
private fun GroupMessageItem(item: GroupMessage) {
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
