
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ChatBlack = Color(0xFF08090B)
private val ChatGraphite = Color(0xFF17191D)
private val ChatCharcoal = Color(0xFF292C32)
private val ChatWhite = Color(0xFFF0F1F3)
private val ChatSilver = Color(0xFFAEB3BC)
private val ChatMuted = Color(0xFF777D87)
private val ChatAccent = Color(0xFF8B7CF6)

private data class PrivateContact(
    val name: String,
    val preview: String,
    val time: String,
    val initial: String,
    val online: Boolean,
    val unread: Int = 0,
    val favorite: Boolean = false
)

private data class PrivateMessage(
    val message: String,
    val time: String,
    val mine: Boolean
)

private data class ChatTheme(
    val name: String,
    val background: Color,
    val sentBubble: Color,
    val receivedBubble: Color
)

@Composable
fun PrivateChatsScreen(
    onBack: () -> Unit = {},
    onOpenGroups: () -> Unit = {}
) {
    val contacts = remember {
        listOf(
            PrivateContact("Sofía Martínez", "¿Cómo va el proyecto?", "Ahora", "S", true, 2, true),
            PrivateContact("Daniel", "Te envié los archivos.", "12:42", "D", true, 1),
            PrivateContact("Laura", "Perfecto, muchas gracias.", "11:30", "L", false),
            PrivateContact("Carlos", "¿Hablamos más tarde?", "Ayer", "C", false, 0, true)
        )
    }

    val messagesByContact = remember {
        mutableStateMapOf(
            "Sofía Martínez" to mutableStateListOf(
                PrivateMessage("Hola, ¿cómo estás? Quería comentarte algo del proyecto.", "10:30", false),
                PrivateMessage("¡Claro! Cuéntame.", "10:32", true),
                PrivateMessage("Tengo algunas ideas nuevas para compartir.", "10:34", false)
            ),
            "Daniel" to mutableStateListOf(
                PrivateMessage("Te envié los archivos.", "12:40", false),
                PrivateMessage("Perfecto, ya los revisaré.", "12:42", true)
            ),
            "Laura" to mutableStateListOf(
                PrivateMessage("Perfecto, muchas gracias.", "11:30", false)
            ),
            "Carlos" to mutableStateListOf(
                PrivateMessage("¿Hablamos más tarde?", "Ayer", false)
            )
        )
    }

    val themes = remember {
        listOf(
            ChatTheme("LIRA oscuro", Color(0xFF101216), Color(0xFF343044), Color(0xFF202329)),
            ChatTheme("Grafito", Color(0xFF202329), Color(0xFF414653), Color(0xFF30343C)),
            ChatTheme("Azul noche", Color(0xFF101C2C), Color(0xFF244B70), Color(0xFF1D2C3D)),
            ChatTheme("Violeta", Color(0xFF21182D), Color(0xFF594078), Color(0xFF33263F)),
            ChatTheme("Verde oscuro", Color(0xFF10231F), Color(0xFF28604C), Color(0xFF1D342D)),
            ChatTheme("Rosa profundo", Color(0xFF2A1B25), Color(0xFF75405D), Color(0xFF3B2935))
        )
    }

    val contactThemes = remember {
        mutableStateMapOf<String, ChatTheme>()
    }

    var selectedContact by remember { mutableStateOf<String?>(null) }
    var searchText by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Todos") }
    var messageText by remember { mutableStateOf("") }
    var showThemePicker by remember { mutableStateOf(false) }
    var showChatOptions by remember { mutableStateOf(false) }

    val currentContact = contacts.firstOrNull { it.name == selectedContact }
    val currentMessages = selectedContact?.let { messagesByContact[it] }

    val filteredContacts = contacts.filter { contact ->
        val matchesSearch = contact.name.contains(searchText, ignoreCase = true)
        val matchesFilter = when (selectedFilter) {
            "No leídos" -> contact.unread > 0
            "Favoritos" -> contact.favorite
            else -> true
        }
        matchesSearch && matchesFilter
    }

    if (selectedContact == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ChatBlack)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 17.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "‹",
                    color = ChatWhite,
                    fontSize = 31.sp,
                    modifier = Modifier.clickable { onBack() }
                )
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "LIRA",
                        color = ChatWhite,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                    Text("Chat", color = ChatMuted, fontSize = 11.sp)
                }
                Text(
                    "+",
                    color = ChatWhite,
                    fontSize = 27.sp,
                    modifier = Modifier.clickable { }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ChatGraphite)
                    .clickable { onOpenGroups() }
                    .padding(horizontal = 15.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ChatCharcoal),
                    contentAlignment = Alignment.Center
                ) {
                    Text("◎", color = ChatWhite, fontSize = 23.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Grupos", color = ChatWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Comunidades y conversaciones grupales",
                        color = ChatMuted,
                        fontSize = 11.sp
                    )
                }
                Text("›", color = ChatSilver, fontSize = 25.sp)
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                Spacer(Modifier.height(19.dp))
                Text("Tus conversaciones", color = ChatWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Text("Mantente conectado.", color = ChatSilver, fontSize = 13.sp)
                Spacer(Modifier.height(17.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ChatGraphite, RoundedCornerShape(15.dp))
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⌕", color = ChatSilver, fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    BasicTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = TextStyle(color = ChatWhite, fontSize = 14.sp),
                        decorationBox = { inner ->
                            Box {
                                if (searchText.isEmpty()) {
                                    Text("Buscar conversaciones...", color = ChatMuted, fontSize = 13.sp)
                                }
                                inner()
                            }
                        }
                    )
                }

                Spacer(Modifier.height(15.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    listOf("Todos", "No leídos", "Favoritos").forEach { filter ->
                        val selected = selectedFilter == filter
                        Box(
                            modifier = Modifier
                                .background(
                                    if (selected) ChatCharcoal else ChatGraphite,
                                    RoundedCornerShape(20.dp)
                                )
                                .clickable { selectedFilter = filter }
                                .padding(horizontal = 13.dp, vertical = 9.dp)
                        ) {
                            Text(
                                filter,
                                color = if (selected) ChatWhite else ChatMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = ChatCharcoal.copy(alpha = 0.7f))
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp)
            ) {
                items(filteredContacts) { contact ->
                    PrivateContactItem(contact) {
                        selectedContact = contact.name
                    }
                }
                if (filteredContacts.isEmpty()) {
                    item {
                        Text(
                            "No hay conversaciones disponibles.",
                            color = ChatMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().padding(35.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().background(ChatBlack).padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Text("Inicio", color = ChatMuted, fontSize = 11.sp)
                Text("Mensajes", color = ChatWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Explorar", color = ChatMuted, fontSize = 11.sp)
                Text("Perfil", color = ChatMuted, fontSize = 11.sp)
            }
        }
    } else {
        val contact = currentContact
        val activeTheme = contact?.let { contactThemes[it.name] } ?: themes.first()

        if (contact != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(activeTheme.background)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ChatBlack.copy(alpha = 0.94f))
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "‹",
                        color = ChatWhite,
                        fontSize = 31.sp,
                        modifier = Modifier.clickable {
                            selectedContact = null
                            showThemePicker = false
                            showChatOptions = false
                        }
                    )
                    Spacer(Modifier.width(9.dp))
                    ContactAvatar(contact.initial, contact.online)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(contact.name, color = ChatWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (contact.online) "En línea" else "Desconectado",
                            color = ChatMuted,
                            fontSize = 11.sp
                        )
                    }
                    Text("☎", color = ChatSilver, fontSize = 20.sp)
                    Spacer(Modifier.width(17.dp))
                    Text("⋮", color = ChatWhite, fontSize = 23.sp, modifier = Modifier.clickable {
                        showChatOptions = true
                    })
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    item {
                        Text(
                            "HOY",
                            color = ChatMuted,
                            fontSize = 10.sp,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                    items(currentMessages?.toList() ?: emptyList()) { message ->
                        PrivateMessageItem(message, activeTheme)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ChatBlack.copy(alpha = 0.96f))
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "+",
                        color = ChatSilver,
                        fontSize = 26.sp,
                        modifier = Modifier.padding(horizontal = 5.dp)
                    )

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(25.dp))
                            .background(ChatGraphite)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = messageText,
                            onValueChange = { messageText = it },
                            modifier = Modifier.weight(1f),
                            textStyle = TextStyle(
                                color = ChatWhite,
                                fontSize = 14.sp
                            ),
                            decorationBox = { inner ->
                                Box {
                                    if (messageText.isEmpty()) {
                                        Text(
                                            "Escribe un mensaje...",
                                            color = ChatMuted,
                                            fontSize = 13.sp
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("☺", color = ChatSilver, fontSize = 20.sp)
                    }

                    Spacer(Modifier.width(9.dp))

                    Box(
                        modifier = Modifier
                            .size(43.dp)
                            .clip(CircleShape)
                            .background(ChatAccent)
                            .clickable {
                                val text = messageText.trim()
                                if (text.isNotEmpty()) {
                                    messagesByContact[contact.name]?.add(
                                        PrivateMessage(text, "Ahora", true)
                                    )
                                    messageText = ""
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "↑",
                            color = Color.White,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    if (showThemePicker && selectedContact != null) {
        val contactName = selectedContact!!

        AlertDialog(
            onDismissRequest = { showThemePicker = false },
            containerColor = ChatGraphite,
            title = {
                Text(
                    "Personalizar conversación",
                    color = ChatWhite,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(
                        "Elige el estilo de esta conversación. El cambio solo afecta a este chat.",
                        color = ChatSilver,
                        fontSize = 12.sp
                    )

                    themes.forEach { theme ->
                        val selected = contactThemes[contactName]?.name == theme.name ||
                            (contactThemes[contactName] == null && theme.name == themes.first().name)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) ChatCharcoal else ChatGraphite
                                )
                                .clickable {
                                    contactThemes[contactName] = theme
                                    showThemePicker = false
                                }
                                .padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(39.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(theme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Box(
                                        Modifier
                                            .size(10.dp, 17.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(theme.receivedBubble)
                                    )
                                    Box(
                                        Modifier
                                            .size(10.dp, 17.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(theme.sentBubble)
                                    )
                                }
                            }

                            Spacer(Modifier.width(12.dp))
                            Text(
                                theme.name,
                                color = ChatWhite,
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp
                            )
                            if (selected) {
                                Text("✓", color = ChatAccent, fontSize = 18.sp)
                            }
                        }
                    }

                    TextButton(
                        onClick = {
                            contactThemes.remove(contactName)
                            showThemePicker = false
                        }
                    ) {
                        Text("Restaurar tema original", color = ChatSilver)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemePicker = false }) {
                    Text("Cerrar", color = ChatAccent)
                }
            }
        )
    }

    if (showChatOptions) {
        AlertDialog(
            onDismissRequest = { showChatOptions = false },
            containerColor = ChatGraphite,
            title = {
                Text("Opciones del chat", color = ChatWhite)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    TextButton(
                        onClick = {
                            showChatOptions = false
                            showThemePicker = true
                        }
                    ) {
                        Text("Personalizar fondo y colores", color = ChatWhite)
                    }
                    TextButton(onClick = { showChatOptions = false }) {
                        Text("Cerrar conversación", color = ChatSilver)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChatOptions = false }) {
                    Text("Listo", color = ChatAccent)
                }
            }
        )
    }
}

@Composable
private fun PrivateContactItem(
    contact: PrivateContact,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ContactAvatar(contact.initial, contact.online)

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    contact.name,
                    color = ChatWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(contact.time, color = ChatMuted, fontSize = 10.sp)
            }

            Spacer(Modifier.height(5.dp))

            Text(
                contact.preview,
                color = ChatSilver,
                fontSize = 12.sp,
                maxLines = 1
            )
        }

        if (contact.unread > 0) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(21.dp)
                    .background(ChatAccent, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    contact.unread.toString(),
                    color = Color.White,
                    fontSize = 10.sp
                )
            }
        }
    }

    HorizontalDivider(
        color = ChatCharcoal.copy(alpha = 0.45f),
        thickness = 0.6.dp
    )
}

@Composable
private fun ContactAvatar(
    initial: String,
    online: Boolean
) {
    Box(Modifier.size(47.dp)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ChatCharcoal, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                initial,
                color = ChatWhite,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (online) {
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .align(Alignment.BottomEnd)
                    .background(Color(0xFF69B88A), CircleShape)
            )
        }
    }
}

@Composable
private fun PrivateMessageItem(
    message: PrivateMessage,
    theme: ChatTheme
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .background(
                    if (message.mine) theme.sentBubble else theme.receivedBubble,
                    RoundedCornerShape(
                        topStart = 17.dp,
                        topEnd = 17.dp,
                        bottomStart = if (message.mine) 17.dp else 5.dp,
                        bottomEnd = if (message.mine) 5.dp else 17.dp
                    )
                )
                .padding(horizontal = 14.dp, vertical = 11.dp)
        ) {
            Text(
                message.message,
                color = ChatWhite,
                fontSize = 13.sp
            )
        }

        Spacer(Modifier.height(4.dp))

        Text(
            message.time,
            color = ChatMuted,
            fontSize = 9.sp
        )
    }
}
