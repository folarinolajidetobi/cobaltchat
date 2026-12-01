package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ChatType
import com.example.model.PresenceStatus
import com.example.model.UiState
import com.example.model.UserPublicProfile
import com.example.model.WebhookBot
import com.example.ui.theme.LocalCobaltColors
import com.example.viewmodel.ChatListEntry

private enum class ChatFilter(val label: String) {
    ALL("All"),
    GROUPS("Groups"),
    BOTS("Bots"),
    UNREAD("Unread")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsListScreen(
    chatsState: UiState<List<ChatListEntry>>,
    discoverableUsers: List<UserPublicProfile>,
    bots: List<WebhookBot>,
    currentUserId: String,
    onOpenChat: (String) -> Unit,
    onStartDirectChat: (UserPublicProfile) -> Unit,
    onCreateGroupChat: (String, List<UserPublicProfile>) -> Unit,
    onOpenBotChat: (WebhookBot) -> Unit
) {
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ChatFilter.ALL) }
    var showNewChatSheet by remember { mutableStateOf(false) }
    val cobalt = LocalCobaltColors.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searchOpen) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search chats or contacts...") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chats_search_input")
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "CobaltChat",
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = cobalt.verifiedContainer,
                                shape = RoundedCornerShape(50)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Lock,
                                        contentDescription = "E2EE Active",
                                        tint = cobalt.verifiedBadge,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "E2EE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cobalt.verifiedBadge
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) searchQuery = ""
                        },
                        modifier = Modifier.testTag("chats_search_toggle")
                    ) {
                        Icon(
                            imageVector = if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = if (searchOpen) "Close search" else "Search chats"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showNewChatSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("new_chat_fab")
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Start new chat or group")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(ChatFilter.entries) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("chat_filter_${filter.name.lowercase()}")
                    )
                }
            }

            when (chatsState) {
                is UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is UiState.Error -> {
                    EmptyIllustrationView(
                        title = "Unable to sync chats",
                        subtitle = chatsState.message
                    )
                }
                is UiState.Success -> {
                    val filtered = chatsState.data.filter { entry ->
                        val type = ChatType.fromRaw(entry.chat.type)
                        val matchesFilter = when (selectedFilter) {
                            ChatFilter.ALL -> true
                            ChatFilter.GROUPS -> type == ChatType.GROUP
                            ChatFilter.BOTS -> type == ChatType.BOT
                            ChatFilter.UNREAD -> entry.isUnread
                        }
                        val title = if (type == ChatType.DIRECT) {
                            entry.peerProfile?.displayName ?: entry.chat.title
                        } else {
                            entry.chat.title
                        }
                        val matchesQuery = searchQuery.isBlank() ||
                            title.contains(searchQuery, ignoreCase = true) ||
                            entry.decryptedPreview.contains(searchQuery, ignoreCase = true)
                        matchesFilter && matchesQuery
                    }

                    if (filtered.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyIllustrationView(
                                drawableRes = R.drawable.img_empty_chats,
                                title = "No encrypted chats yet",
                                subtitle = "Tap + to start a 1:1 E2EE conversation, create a group, or chat with a webhook bot.",
                                actionLabel = "Start a Chat",
                                onAction = { showNewChatSheet = true }
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp)
                        ) {
                            items(filtered, key = { it.chat.id }) { entry ->
                                ChatRowItem(
                                    entry = entry,
                                    currentUserId = currentUserId,
                                    onClick = { onOpenChat(entry.chat.id) }
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                    modifier = Modifier.padding(start = 82.dp, end = 16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewChatSheet) {
        NewChatBottomSheet(
            discoverableUsers = discoverableUsers.filter { it.userId != currentUserId },
            selfProfile = discoverableUsers.firstOrNull { it.userId == currentUserId },
            bots = bots,
            onDismiss = { showNewChatSheet = false },
            onSelectDirect = { user ->
                showNewChatSheet = false
                onStartDirectChat(user)
            },
            onCreateGroup = { title, members ->
                showNewChatSheet = false
                onCreateGroupChat(title, members)
            },
            onSelectBot = { bot ->
                showNewChatSheet = false
                onOpenBotChat(bot)
            }
        )
    }
}

@Composable
private fun ChatRowItem(
    entry: ChatListEntry,
    currentUserId: String,
    onClick: () -> Unit
) {
    val chat = entry.chat
    val type = ChatType.fromRaw(chat.type)
    val cobalt = LocalCobaltColors.current
    val displayTitle = if (type == ChatType.DIRECT) {
        entry.peerProfile?.displayName ?: chat.title
    } else {
        chat.title
    }
    val presence = entry.peerProfile?.let { PresenceStatus.fromRaw(it.presence) }
    val someoneTyping = chat.typingBy.any { (uid, typing) -> uid != currentUserId && typing }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("chat_row_${chat.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CobaltAvatar(
            name = displayTitle,
            photoUrl = entry.peerProfile?.photoUrl.orEmpty(),
            presence = presence,
            isGroup = type == ChatType.GROUP,
            isBot = type == ChatType.BOT,
            size = 54.dp
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (type != ChatType.BOT) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "End-to-end encrypted",
                            tint = cobalt.verifiedBadge,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    val peer = entry.peerProfile
                    if (peer != null && peer.statusEmoji.isNotBlank() && type == ChatType.DIRECT) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = peer.statusEmoji,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Text(
                    text = formatTimestampShort(chat.lastMessageAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.isUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (someoneTyping) "typing..." else entry.decryptedPreview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (someoneTyping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (entry.isUnread || someoneTyping) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (entry.isUnread) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewChatBottomSheet(
    discoverableUsers: List<UserPublicProfile>,
    selfProfile: UserPublicProfile?,
    bots: List<WebhookBot>,
    onDismiss: () -> Unit,
    onSelectDirect: (UserPublicProfile) -> Unit,
    onCreateGroup: (String, List<UserPublicProfile>) -> Unit,
    onSelectBot: (WebhookBot) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var groupTitle by remember { mutableStateOf("") }
    var filterQuery by remember { mutableStateOf("") }
    val selectedMembers = remember { mutableStateListOf<UserPublicProfile>() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                text = "New Conversation",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Direct") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("New Group") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Bots") })
            }

            Spacer(modifier = Modifier.height(12.dp))

            when (selectedTab) {
                0 -> {
                    OutlinedTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = { Text("Filter by name or @handle...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val list = (discoverableUsers + listOfNotNull(selfProfile)).filter {
                        filterQuery.isBlank() ||
                            it.displayName.contains(filterQuery, ignoreCase = true) ||
                            it.handle.contains(filterQuery, ignoreCase = true)
                    }
                    LazyColumn(modifier = Modifier.height(300.dp)) {
                        items(list, key = { it.userId }) { user ->
                            val isSelf = user.userId == selfProfile?.userId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectDirect(user) }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CobaltAvatar(
                                    name = user.displayName,
                                    photoUrl = user.photoUrl,
                                    presence = PresenceStatus.fromRaw(user.presence),
                                    size = 44.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isSelf) "${user.displayName} (Saved Notes)" else user.displayName,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "${user.handle} • ${user.statusEmoji} ${user.statusText}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                1 -> {
                    OutlinedTextField(
                        value = groupTitle,
                        onValueChange = { groupTitle = it },
                        label = { Text("Group Title") },
                        placeholder = { Text("e.g., Core Engineering") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_group_title_input")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Select Members (${selectedMembers.size} selected)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(modifier = Modifier.height(210.dp)) {
                        items(discoverableUsers, key = { it.userId }) { user ->
                            val checked = selectedMembers.any { it.userId == user.userId }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (checked) selectedMembers.removeAll { it.userId == user.userId }
                                        else selectedMembers.add(user)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isNow ->
                                        if (isNow) selectedMembers.add(user)
                                        else selectedMembers.removeAll { it.userId == user.userId }
                                    }
                                )
                                CobaltAvatar(name = user.displayName, size = 38.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(user.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(user.handle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { onCreateGroup(groupTitle.ifBlank { "New Encrypted Group" }, selectedMembers.toList()) },
                        enabled = groupTitle.isNotBlank(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("create_group_confirm_button")
                    ) {
                        Icon(Icons.Filled.GroupAdd, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Create E2EE Group")
                    }
                }
                2 -> {
                    if (bots.isEmpty()) {
                        EmptyIllustrationView(
                            title = "No bots configured yet",
                            subtitle = "Create a webhook bot in the Bots tab to start automated bot threads."
                        )
                    } else {
                        LazyColumn(modifier = Modifier.height(280.dp)) {
                            items(bots, key = { it.id }) { bot ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectBot(bot) }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CobaltAvatar(name = bot.name, isBot = true, size = 44.dp)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(bot.name, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "${bot.handle} • ${bot.commands.joinToString(", ").ifBlank { "Webhook chat" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(Icons.Filled.SmartToy, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
