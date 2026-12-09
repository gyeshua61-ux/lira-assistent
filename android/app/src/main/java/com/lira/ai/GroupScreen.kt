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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

@Composable
fun GroupScreen(
    onBack: () -> Unit = {},
    onOpenProjects: () -> Unit = {}
) {
    var selectedChannel by remember { mutableStateOf("general") }
    var messageText by remember { mutableStateOf("") }
    var showInfo by remember { mutableStateOf(false) }
    var showChannels by remember { mutableStateOf(false) }

    // Cada canal conserva su propia conversación.
    val messagesByChannel = remember {
        mutableStateMapOf(
            "general" to mutableStateListOf(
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
            ),
            "proyectos" to mutableStateListOf(
                GroupMessage(
                    "Carlos",
                    "Bienvenidos al canal de proyectos. Aquí podemos compartir nuestros avances.",
                    "11:02"
                ),
                GroupMessage(
                    "LIRA",
                    "Puedo ayudar a revisar propuestas y organizar las tareas de cada proyecto.",
                    "11:04"
                )
            ),
            "ideas" to mutableStateListOf(
                GroupMessage(
                    "Lucía",
                    "Este canal es para compartir ideas, propuestas y nuevas posibilidades.",
                    "11:15"
                ),
                GroupMessage(
                    "LIRA",
                    "Toda buena propuesta puede comenzar con una conversación.",
                    "11:17"
                )
            )
        )
    }

    val messages = messagesByChannel.getValue(selectedChannel)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GroupBlack)
    ) {
        // ENCABEZADO
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GroupBlack)
                .padding(horizontal = 18.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹",
                color = GroupWhite,
                fontSize = 32.sp,
                modifier = Modifier.clickable { onBack() }
            )

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "GRUPAL",
                    color = GroupWhite,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "Comunidad LIRA",
                    color = GroupSilver,
                    fontSize = 12.sp
                )
            }

            Text(
                text = "⌕",
                color = GroupSilver,
                fontSize = 25.sp,
                modifier = Modifier
                    .clickable { showChannels = true }
                    .padding(8.dp)
            )

            Text(
                text = "•••",
                color = GroupWhite,
                fontSize = 21.sp,
                modifier = Modifier
                    .clickable { showInfo = true }
                    .padding(8.dp)
            )
        }

        HorizontalDivider(color = GroupCharcoal.copy(alpha = 0.55f))

        // COMUNIDAD ACTUAL
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(43.dp)
                    .background(GroupCharcoal, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "L",
                    color = GroupWhite,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Comunidad LIRA",
                    color = GroupWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Espacio de colaboración",
                    color = GroupMuted,
                    fontSize = 12.sp
                )
            }

            Text(
                text = "⌄",
                color = GroupSilver,
                fontSize = 20.sp,
                modifier = Modifier.clickable {
                    showChannels = true
                }
            )
        }

        // CANALES
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("general", "proyectos", "ideas").forEach { channel ->
                val selected = selectedChannel == channel

                Box(
                    modifier = Modifier
                        .background(
                            if (selected) GroupCharcoal else Color.Transparent,
                            RoundedCornerShape(20.dp)
                        )
                        .clickable {
                            selectedChannel = channel
                        }
                        .padding(horizontal = 15.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = "# $channel",
                        color = if (selected) GroupWhite else GroupMuted,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold
                        else FontWeight.Normal
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        HorizontalDivider(color = GroupCharcoal.copy(alpha = 0.45f))

        // CHAT CENTRAL
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "# $selectedChannel",
                    color = GroupWhite,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Conversación de la comunidad",
                    color = GroupMuted,
                    fontSize = 11.sp
                )
            }

            Text(
                text = "👥 24",
                color = GroupSilver,
                fontSize = 12.sp,
                modifier = Modifier.clickable {
                    showInfo = true
                }
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 18.dp
            ),
            verticalArrangement = Arrangement.spacedBy(19.dp)
        ) {
            items(messages) { item ->
                GroupMessageItem(item)
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Text(
                        text = "PROYECTOS DESTACADOS",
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
                                .size(39.dp)
                                .background(
                                    GroupCharcoal,
                                    RoundedCornerShape(11.dp)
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

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Proyectos de la comunidad",
                                color = GroupWhite,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Explora y colabora con otros miembros",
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
        }

        // COMPOSITOR DE MENSAJES
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GroupBlack)
                .padding(horizontal = 13.dp, vertical = 12.dp)
                .imePadding(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(GroupGraphite, CircleShape)
                    .clickable { },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "+",
                    color = GroupSilver,
                    fontSize = 23.sp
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
                    .padding(horizontal = 15.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = messageText,
                    onValueChange = { messageText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = GroupWhite,
                        fontSize = 14.sp
                    ),
                    decorationBox = { innerTextField ->
                        Box {
                            if (messageText.isEmpty()) {
                                Text(
                                    "Escribe un mensaje...",
                                    color = GroupMuted,
                                    fontSize = 13.sp
                                )
                            }
                            innerTextField()
                        }
                    }
                )

                Text(
                    text = "☺",
                    color = GroupSilver,
                    fontSize = 20.sp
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
                                    author = "Tú",
                                    message = messageText.trim(),
                                    time = "Ahora",
                                    mine = true
                                )
                            )
                            messageText = ""
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "↑",
                    color = GroupBlack,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    // INFORMACIÓN DE LA COMUNIDAD
    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            containerColor = GroupGraphite,
            title = {
                Text(
                    "Comunidad LIRA",
                    color = GroupWhite,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Text(
                        "Un espacio para conversar, compartir ideas y colaborar.",
                        color = GroupSilver,
                        fontSize = 13.sp
                    )
                    HorizontalDivider(color = GroupCharcoal)
                    Text("24 miembros", color = GroupWhite)
                    Text(
                        "Canales: general, proyectos e ideas",
                        color = GroupSilver
                    )
                    Text(
                        "Proyectos destacados",
                        color = GroupSilver
                    )
                    Text(
                        "Asistente LIRA integrado",
                        color = GroupSilver
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text("Cerrar", color = GroupWhite)
                }
            }
        )
    }

    // SELECTOR DE CANALES
    if (showChannels) {
        AlertDialog(
            onDismissRequest = { showChannels = false },
            containerColor = GroupGraphite,
            title = {
                Text("Canales", color = GroupWhite)
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("general", "proyectos", "ideas").forEach { channel ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedChannel = channel
                                    showChannels = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "# $channel",
                                color = GroupWhite
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChannels = false }) {
                    Text("Cerrar", color = GroupSilver)
                }
            }
        )
    }
}

@Composable
private fun GroupMessageItem(item: GroupMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (item.mine) Arrangement.End
        else Arrangement.Start,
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
                    text = item.author.take(1).uppercase(),
                    color = GroupWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(10.dp))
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
                    text = item.author,
                    color = GroupWhite,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.time,
                    color = GroupMuted,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(6.dp))

            Text(
                text = item.message,
                color = GroupSilver,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
    }
}
