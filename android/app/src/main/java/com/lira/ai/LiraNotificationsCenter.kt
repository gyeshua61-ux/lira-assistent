package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val NotificationBackground = Color(0xFF08090B)
private val NotificationPanel = Color(0xFF12161C)
private val NotificationCard = Color(0xFF15191F)
private val NotificationUnread = Color(0xFF1A2230)
private val NotificationText = Color(0xFFF0F1F3)
private val NotificationMuted = Color(0xFF9BA3AE)
private val NotificationAccent = Color(0xFF477DDA)
private val NotificationError = Color(0xFFFF7777)

@Composable
fun LiraNotificationsCenter(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    var notifications by remember {
        mutableStateOf<List<LiraNotificationItem>>(emptyList())
    }
    var filterType by remember { mutableStateOf("all") }
    var unreadOnly by remember { mutableStateOf(false) }
    var unreadCount by remember { mutableStateOf(0) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var refreshKey by remember { mutableStateOf(0) }

    LaunchedEffect(filterType, unreadOnly, refreshKey) {
        isLoading = true
        isLoadingMore = false
        errorMessage = ""
        notifications = emptyList()
        nextCursor = null
        hasMore = false

        LiraNotificationsApi.getNotifications(
            type = filterType,
            unreadOnly = unreadOnly
        ) { result ->
            result.fold(
                onSuccess = { page ->
                    notifications = page.notifications
                    nextCursor = page.pagination.nextCursor
                    hasMore = page.pagination.hasMore
                    isLoading = false
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las notificaciones."
                    isLoading = false
                }
            )
        }

        LiraNotificationsApi.getUnreadCount { result ->
            result.onSuccess { count ->
                unreadCount = count.unreadCount
            }
        }
    }

    fun refreshUnreadCount() {
        LiraNotificationsApi.getUnreadCount { result ->
            result.onSuccess { count ->
                unreadCount = count.unreadCount
            }
        }
    }

    fun markNotificationAsRead(notification: LiraNotificationItem) {
        if (notification.isRead) return

        val callback: (Result<LiraNotificationMutation>) -> Unit = { result ->
            result.fold(
                onSuccess = {
                    notifications = notifications.map { current ->
                        val sameNotification = current.id == notification.id
                        val sameGroup = !notification.groupKey.isNullOrBlank() &&
                            current.groupKey == notification.groupKey

                        if (sameNotification || sameGroup) {
                            current.copy(isRead = true, unreadCount = 0)
                        } else {
                            current
                        }
                    }
                    refreshUnreadCount()
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo actualizar el estado de lectura."
                }
            )
        }

        if (notification.type == "like" &&
            !notification.groupKey.isNullOrBlank()
        ) {
            LiraNotificationsApi.markLikeGroupAsRead(
                notification.groupKey,
                callback
            )
        } else {
            LiraNotificationsApi.markAsRead(notification.id, callback)
        }
    }

    val filters = listOf(
        "all" to "Todas",
        "follow" to "Seguidores",
        "follow_request" to "Solicitudes",
        "like" to "Me gusta",
        "comment" to "Comentarios",
        "reply" to "Respuestas",
        "mention" to "Menciones"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NotificationBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onBack) {
                Text("Volver", color = NotificationMuted, fontSize = 14.sp)
            }
            TextButton(onClick = { refreshKey++ }) {
                Text("Actualizar", color = NotificationText, fontSize = 13.sp)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "CENTRO DE ACTIVIDAD",
            color = NotificationAccent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp
        )
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "Notificaciones",
            color = NotificationText,
            fontSize = 29.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "Seguimiento de la actividad de tu comunidad.",
            color = NotificationMuted,
                      fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(18.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = NotificationPanel,
            shape = RoundedCornerShape(22.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 17.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bandeja de actividad",
                        color = NotificationText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (unreadCount == 1) "Tienes 1 aviso pendiente" else "Tienes $unreadCount avisos pendientes",
                        color = NotificationMuted,
                        fontSize = 12.sp
                    )
                }
                Surface(
                    color = if (unreadCount > 0) NotificationAccent else Color(0xFF292E36),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = unreadCount.toString(),
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                enabled = unreadCount > 0,
                onClick = {
                    LiraNotificationsApi.markAllAsRead { result ->
                        result.fold(
                            onSuccess = {
                                notifications = notifications.map { notification ->
                                    notification.copy(isRead = true, unreadCount = 0)
                                }
                                unreadCount = 0
                            },
                            onFailure = { error ->
                                errorMessage = error.localizedMessage
                                    ?: "No se pudieron marcar como leídas."
                            }
                        )
                    }
                }
            ) {
                Text(
                    text = "Marcar todas como leídas",
                    color = if (unreadCount > 0) NotificationText else NotificationMuted,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "FILTRAR ACTIVIDAD",
            color = NotificationMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp
        )
        Spacer(modifier = Modifier.height(9.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            filters.forEach { (value, label) ->
                val selected = filterType == value
                Surface(
                    modifier = Modifier.clickable {
                        if (filterType != value) filterType = value
                    },
                    color = if (selected) NotificationAccent else NotificationPanel,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                        color = if (selected) Color.White else NotificationMuted,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                Spacer(modifier = Modifier.width(7.dp))
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { unreadOnly = !unreadOnly },
            color = if (unreadOnly) Color(0xFF18263A) else NotificationPanel,
            shape = RoundedCornerShape(14.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Mostrar solo no leídas",
                    color = NotificationText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (unreadOnly) "ACTIVADO" else "DESACTIVADO",
                    color = if (unreadOnly) NotificationAccent else NotificationMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        when {
            isLoading -> {
                NotificationMessagePanel("Cargando notificaciones...")
            }
            errorMessage.isNotBlank() && notifications.isEmpty() -> {
                NotificationMessagePanel(errorMessage, isError = true)
            }
            notifications.isEmpty() -> {
                NotificationMessagePanel(
                    if (unreadOnly) {
                        "No tienes avisos pendientes en este filtro."
                    } else {
                        "Todavía no hay actividad en esta sección."
                    }
                )
            }
            else -> {
                notifications.forEach { notification ->
                    NotificationActivityCard(
                        notification = notification,
                        onOpenProfile = { liraId ->
                            markNotificationAsRead(notification)
                            onOpenProfile(liraId)
                        },
                        onMarkAsRead = {
                            markNotificationAsRead(notification)
                        }
                    )
                    Spacer(modifier = Modifier.height(9.dp))
                }
            }
        }

        if (errorMessage.isNotBlank() && notifications.isNotEmpty()) {
            Text(
                text = errorMessage,
                modifier = Modifier.padding(vertical = 8.dp),
                color = NotificationError,
                fontSize = 12.sp
            )
        }

        if (hasMore && !isLoading) {
            Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isLoadingMore) {
                        val cursor = nextCursor
                        if (!cursor.isNullOrBlank()) {
                            isLoadingMore = true
                            LiraNotificationsApi.getNotifications(
                                type = filterType,
                                unreadOnly = unreadOnly,
                                cursor = cursor
                            ) { result ->
                                result.fold(
                                    onSuccess = { page ->
                                        notifications = (notifications + page.notifications)
                                            .distinctBy { it.id }
                                        nextCursor = page.pagination.nextCursor
                                        hasMore = page.pagination.hasMore
                                        isLoadingMore = false
                                    },
                                    onFailure = { error ->
                                        errorMessage = error.localizedMessage
                                            ?: "No se pudieron cargar más notificaciones."
                                        isLoadingMore = false
                                    }
                                )
                            }
                        }
                    },
                color = NotificationPanel,
                shape = RoundedCornerShape(15.dp)
            ) {
                Text(
                    text = if (isLoadingMore) "Cargando más..." else "Cargar más notificaciones",
                    modifier = Modifier.padding(vertical = 14.dp, horizontal = 16.dp),
                    color = NotificationText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

@Composable
private fun NotificationActivityCard(
    notification: LiraNotificationItem,
    onOpenProfile: (String) -> Unit,
    onMarkAsRead: () -> Unit
) {
    val primaryActor = notification.actor ?: notification.actors.firstOrNull()
    val actorName = primaryActor?.displayName?.takeIf { it.isNotBlank() }
        ?: primaryActor?.liraId?.takeIf { it.isNotBlank() }?.let { "@$it" }
        ?: "Actividad de tu comunidad"
    val groupedLike = notification.type == "like" && notification.actorCount > 1
    val actorLine = if (groupedLike) {
        "$actorName y ${notification.actorCount - 1} más"
    } else {
        actorName
    }
    val eventTitle = when (notification.type) {
        "follow" -> "Nuevo seguidor"
        "follow_request" -> "Solicitud de seguimiento"
        "like" -> if (groupedLike) "Les gusta tu publicación" else "Me gusta"
        "comment" -> "Nuevo comentario"
        "reply" -> "Nueva respuesta"
        "mention" -> "Te mencionaron"
        else -> "Nueva actividad"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (notification.isRead) NotificationCard else NotificationUnread,
        shape = RoundedCornerShape(19.dp)
    ) {
        Column(modifier = Modifier.padding(15.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = eventTitle,
                    color = NotificationText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (notification.isRead) "LEÍDA" else "NUEVA",
                    color = if (notification.isRead) NotificationMuted else NotificationAccent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = actorLine,
                color = NotificationText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )

            if (notification.message.isNotBlank()) {
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = notification.message,
                    color = NotificationMuted,
                    fontSize = 12.sp
                )
            }

            notification.createdAt?.let { date ->
                Spacer(modifier = Modifier.height(7.dp))
                Text(
                    text = date.replace("T", " ").take(16),
                    color = NotificationMuted,
                    fontSize = 10.sp
                )
            }

            if (primaryActor != null && primaryActor.liraId.isNotBlank()) {
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = { onOpenProfile(primaryActor.liraId) }
                    ) {
                        Text("Ver perfil", color = NotificationAccent, fontSize = 12.sp)
                    }
                    if (!notification.isRead) {
                        TextButton(onClick = onMarkAsRead) {
                            Text("Marcar leída", color = NotificationMuted, fontSize = 12.sp)
                        }
                    }
                }
            } else if (!notification.isRead) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onMarkAsRead) {
                        Text("Marcar leída", color = NotificationMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationMessagePanel(
    message: String,
    isError: Boolean = false
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = NotificationPanel,
        shape = RoundedCornerShape(18.dp)
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 22.dp),
            color = if (isError) NotificationError else NotificationMuted,
            fontSize = 13.sp
        )
    }
}
          
