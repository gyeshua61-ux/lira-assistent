package com.lira.ai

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val FriendsBackground = Color(0xFF08090B)
private val FriendsSurface = Color(0xFF17191D)
private val FriendsSurfaceLight = Color(0xFF22252B)
private val FriendsWhite = Color(0xFFF0F1F3)
private val FriendsMuted = Color(0xFFAEB3BC)
private val FriendsBorder = Color(0xFF30343B)
private val FriendsError = Color(0xFFFF7777)

private enum class FriendsTab(
    val label: String,
    val endpoint: String,
    val emptyMessage: String
) {
    FRIENDS(
        label = "Amigos",
        endpoint = "friends",
        emptyMessage = "Todavía no tienes amigos en LIRA."
    ),
    FOLLOWERS(
        label = "Seguidores",
        endpoint = "followers",
        emptyMessage = "Todavía no tienes seguidores."
    ),
    FOLLOWING(
        label = "Seguidos",
        endpoint = "following",
        emptyMessage = "Todavía no sigues ninguna cuenta."
    )
}

@Composable
fun FriendsScreen(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    var selectedTab by remember {
        mutableStateOf(FriendsTab.FRIENDS)
    }

    var connections by remember {
        mutableStateOf<List<LiraConnection>>(emptyList())
    }

    var nextCursor by remember {
        mutableStateOf<String?>(null)
    }

    var hasMore by remember {
        mutableStateOf(false)
    }

    var isLoading by remember {
        mutableStateOf(false)
    }

    var isLoadingMore by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    var requestVersion by remember {
        mutableIntStateOf(0)
    }

    fun loadConnections(reset: Boolean) {
        if (isLoading || isLoadingMore) {
            return
        }

        if (!reset && (!hasMore || nextCursor.isNullOrBlank())) {
            return
        }

        val requestedTab = selectedTab
        val requestedCursor = if (reset) {
            null
        } else {
            nextCursor
        }

        requestVersion++
        val currentRequest = requestVersion

        if (reset) {
            isLoading = true
            isLoadingMore = false
            connections = emptyList()
            nextCursor = null
            hasMore = false
        } else {
            isLoadingMore = true
        }

        errorMessage = ""

        LiraConnectionsApi.getConnections(
            type = requestedTab.endpoint,
            cursor = requestedCursor,
            limit = 50
        ) { result ->

            if (
                currentRequest != requestVersion ||
                selectedTab != requestedTab
            ) {
                return@getConnections
            }

            isLoading = false
            isLoadingMore = false

            result.fold(
                onSuccess = { page ->

                    val combined = if (reset) {
                        page.connections
                    } else {
                        connections + page.connections
                    }

                    connections = combined.distinctBy {
                        it.uid
                    }

                    nextCursor = page.nextCursor
                    hasMore = page.hasMore
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudieron cargar las conexiones."
                }
            )
        }
    }

    LaunchedEffect(selectedTab) {
        requestVersion++

        connections = emptyList()
        nextCursor = null
        hasMore = false
        isLoading = false
        isLoadingMore = false
        errorMessage = ""

        loadConnections(reset = true)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = FriendsBackground
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = 16.dp,
                        vertical = 12.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onBack
                ) {
                    Text(
                        text = "‹",
                        color = FriendsWhite,
                        fontSize = 31.sp
                    )
                }

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Amigos",
                        color = FriendsWhite,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Tus conexiones en LIRA",
                        color = FriendsMuted,
                        fontSize = 12.sp
                    )
                }

                TextButton(
                    onClick = {
                        if (!isLoading && !isLoadingMore) {
                            loadConnections(reset = true)
                        }
                    },
                    enabled = !isLoading && !isLoadingMore
                ) {
                    Text(
                        text = "Actualizar",
                        color = FriendsWhite,
                        fontSize = 12.sp
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = 16.dp,
                        vertical = 10.dp
                    )
                    .clip(RoundedCornerShape(15.dp))
                    .background(FriendsSurface)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FriendsTab.values().forEach { tab ->

                    val selected = selectedTab == tab

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) {
                                    FriendsSurfaceLight
                                } else {
                                    Color.Transparent
                                }
                            )
                            .clickable {
                                if (selectedTab != tab) {
                                    selectedTab = tab
                                }
                            }
                            .padding(
                                vertical = 13.dp,
                                horizontal = 3.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            color = if (selected) {
                                FriendsWhite
                            } else {
                                FriendsMuted
                            },
                            fontSize = 12.sp,
                            fontWeight = if (selected) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            }
                        )
                    }
                }
            }

            if (errorMessage.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = 18.dp,
                            vertical = 12.dp
                        )
                        .clip(RoundedCornerShape(14.dp))
                        .background(FriendsSurface)
                        .padding(16.dp)
                ) {
                    Text(
                        text = errorMessage,
                        color = FriendsError,
                        fontSize = 13.sp
                    )

                    Spacer(
                        modifier = Modifier.height(8.dp)
                    )

                    TextButton(
                        onClick = {
                            loadConnections(reset = true)
                        }
                    ) {
                        Text(
                            text = "Intentar nuevamente",
                            color = FriendsWhite
                        )
                    }
                }
            }

            when {
                isLoading && connections.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = FriendsWhite,
                            strokeWidth = 2.dp
                        )
                    }
                }

                !isLoading &&
                    errorMessage.isBlank() &&
                    connections.isEmpty() -> {

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f)
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment =
                                Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "◯",
                                color = FriendsMuted,
                                fontSize = 38.sp
                            )

                            Spacer(
                                modifier = Modifier.height(14.dp)
                            )

                            Text(
                                text = selectedTab.emptyMessage,
                                color = FriendsWhite,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )

                            Spacer(
                                modifier = Modifier.height(6.dp)
                            )

                            Text(
                                text = "Tus conexiones aparecerán aquí.",
                                color = FriendsMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f)
                            .padding(horizontal = 16.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = connections,
                            key = { it.uid }
                        ) { connection ->

                            ConnectionRow(
                                connection = connection,
                                onClick = {
                                    onOpenProfile(
                                        connection.liraId
                                    )
                                }
                            )
                        }

                        if (isLoadingMore) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = FriendsWhite,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        } else if (hasMore) {
                            item {
                                TextButton(
                                    onClick = {
                                        loadConnections(
                                            reset = false
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "Cargar más",
                                        color = FriendsWhite,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }

                        item {
                            Spacer(
                                modifier = Modifier.height(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionRow(
    connection: LiraConnection,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(FriendsSurface)
            .clickable(onClick = onClick)
            .padding(
                horizontal = 13.dp,
                vertical = 12.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(49.dp)
                .clip(CircleShape)
                .background(FriendsSurfaceLight),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = connection.displayName
                    .firstOrNull()
                    ?.uppercase()
                    ?: connection.liraId
                        .firstOrNull()
                        ?.uppercase()
                        ?: "L",
                color = FriendsWhite,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(
            modifier = Modifier.width(12.dp)
        )

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = connection.displayName.ifBlank {
                    connection.liraId
                },
                color = FriendsWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(
                modifier = Modifier.height(3.dp)
            )

            Text(
                text = "@${connection.liraId.removePrefix("@")}",
                color = FriendsMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = "Ver perfil  ›",
            color = FriendsMuted,
            fontSize = 11.sp
        )
    }
}
