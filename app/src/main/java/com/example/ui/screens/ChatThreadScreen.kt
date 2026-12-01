package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.media.PlaybackState
import com.example.model.ChatThread
import com.example.model.ChatType
import com.example.model.MessageKind
import com.example.model.MessageStatus
import com.example.model.PresenceStatus
import com.example.model.UiState
import com.example.model.UserPublicProfile
import com.example.model.WebhookBot
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalCobaltColors
import com.example.viewmodel.ChatThreadViewModel
import com.example.viewmodel.DecryptedMessageItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatThreadScreen(
    viewModel: ChatThreadViewModel,
    myProfile: UserPublicProfile?,
    discoverableUsers: List<UserPublicProfile>,
    onBack: () -> Unit,
    onStartAudioCall: (UserPublicProfile) -> Unit,
    onSuppressAutoLock: () -> Unit
) {
    val context = LocalContext.current
    val chat by viewModel.chatThread.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val bots by viewModel.userBots.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val recordingDurationMs by viewModel.recordingDurationMs.collectAsStateWithLifecycle()
    val liveAmplitudes by viewModel.liveAmplitudes.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val safetyNumber by viewModel.safetyNumber.collectAsStateWithLifecycle()
    val downloadedNotice by viewModel.downloadedFileNotice.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showSafetyDialog by remember { mutableStateOf(false) }
    var showBotAttachSheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val cobalt = LocalCobaltColors.current

    val peerId = chat?.memberUids?.firstOrNull { it != viewModel.currentUserId }
    val peerProfile = peerId?.let { id -> discoverableUsers.firstOrNull { it.userId == id } }
    val chatType = ChatType.fromRaw(chat?.type)

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceRecording()
        }
    }

    val callPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && peerProfile != null) {
            onStartAudioCall(peerProfile)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.sendSelectedUri(uri, isImage = true, senderName = myProfile?.displayName ?: "You")
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.sendSelectedUri(uri, isImage = false, senderName = myProfile?.displayName ?: "You")
        }
    }

    LaunchedEffect(errorMessage) {
        errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }

    LaunchedEffect(downloadedNotice) {
        downloadedNotice?.let { (name, _) ->
            snackbarHostState.showSnackbar("Decrypted & saved $name to app cache")
            viewModel.clearDownloadedNotice()
        }
    }

    LaunchedEffect(messagesState) {
        if (messagesState is UiState.Success) {
            val count = (messagesState as UiState.Success).data.size
            if (count > 0) {
                listState.animateScrollToItem(count - 1)
            }
        }
    }

    val headerTitle = when (chatType) {
        ChatType.DIRECT -> peerProfile?.displayName ?: chat?.title ?: "Encrypted Chat"
        ChatType.GROUP -> chat?.title ?: "Group Chat"
        ChatType.BOT -> chat?.title ?: "Webhook Bot"
    }
    val someoneTyping = chat?.typingBy?.any { (uid, typing) -> uid != viewModel.currentUserId && typing } == true
    val headerSubtitle = when {
        someoneTyping -> "typing..."
        chatType == ChatType.DIRECT -> peerProfile?.let {
            "${it.statusEmoji} ${it.statusText.ifBlank { PresenceStatus.fromRaw(it.presence).label }}"
        } ?: "End-to-end encrypted"
        chatType == ChatType.GROUP -> "${chat?.memberUids?.size ?: 1} members • E2EE"
        else -> "Webhook Automation Bot"
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("chat_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CobaltAvatar(
                            name = headerTitle,
                            photoUrl = peerProfile?.photoUrl.orEmpty(),
                            presence = peerProfile?.let { PresenceStatus.fromRaw(it.presence) },
                            isGroup = chatType == ChatType.GROUP,
                            isBot = chatType == ChatType.BOT,
                            size = 40.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = headerSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (someoneTyping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    if (chatType != ChatType.BOT) {
                        IconButton(
                            onClick = {
                                viewModel.computeSafetyNumber(myProfile, peerProfile)
                                showSafetyDialog = true
                            },
                            modifier = Modifier.testTag("e2ee_verify_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = "Verify E2EE safety number",
                                tint = cobalt.verifiedBadge
                            )
                        }
                    }
                    if (chatType == ChatType.DIRECT && peerProfile != null && peerProfile.userId != viewModel.currentUserId) {
                        IconButton(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    onStartAudioCall(peerProfile)
                                } else {
                                    callPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier.testTag("start_voice_call_button")
                        ) {
                            Icon(Icons.Filled.Call, contentDescription = "Start E2EE audio call")
                        }
                    }
                    if ((chatType == ChatType.GROUP || chatType == ChatType.DIRECT) &&
                        chat?.adminUids?.contains(viewModel.currentUserId) == true
                    ) {
                        IconButton(
                            onClick = { showBotAttachSheet = true },
                            modifier = Modifier.testTag("attach_bot_button")
                        ) {
                            Icon(Icons.Filled.SmartToy, contentDescription = "Attach webhook bot")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Slash command autocomplete suggestions
                if (inputText.startsWith("/") && bots.isNotEmpty()) {
                    val query = inputText.substringBefore(" ").lowercase()
                    val suggestions = bots.flatMap { bot ->
                        bot.commands.filter { it.lowercase().startsWith(query) }
                            .map { cmd -> cmd to bot }
                    }.take(5)
                    if (suggestions.isNotEmpty()) {
                        Surface(
                            tonalElevation = 3.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                suggestions.forEach { (cmd, bot) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { inputText = "$cmd " }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.SmartToy,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = cmd,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "via ${bot.name}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (isRecording) {
                    VoiceRecordingBar(
                        durationMs = recordingDurationMs,
                        amplitudes = liveAmplitudes,
                        onCancel = { viewModel.cancelVoiceRecording() },
                        onSend = { viewModel.sendVoiceRecording(myProfile?.displayName ?: "You") }
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        IconButton(
                            onClick = { showAttachSheet = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("attach_media_button")
                        ) {
                            Icon(Icons.Filled.AttachFile, contentDescription = "Share file or photo")
                        }

                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { next ->
                                inputText = next
                                viewModel.onTypingChanged(next.isNotBlank())
                            },
                            placeholder = {
                                Text(
                                    if (chatType == ChatType.BOT) "Message bot or type /command..."
                                    else "Encrypted message or /command..."
                                )
                            },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("message_input")
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        AnimatedContent(
                            targetState = inputText.isNotBlank(),
                            label = "send_or_mic"
                        ) { hasText ->
                            if (hasText) {
                                FilledIconButton(
                                    onClick = {
                                        val msg = inputText
                                        inputText = ""
                                        viewModel.onTypingChanged(false)
                                        viewModel.sendMessage(msg, myProfile?.displayName ?: "You")
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("send_message_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message")
                                }
                            } else {
                                FilledIconButton(
                                    onClick = {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            viewModel.startVoiceRecording()
                                        } else {
                                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    },
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("record_voice_button")
                                ) {
                                    Icon(Icons.Filled.Mic, contentDescription = "Record voice message")
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when (val state = messagesState) {
                is UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Decrypting messages...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is UiState.Error -> {
                    EmptyIllustrationView(title = "Could not load thread", subtitle = state.message)
                }
                is UiState.Success -> {
                    if (state.data.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyIllustrationView(
                                title = if (chatType == ChatType.BOT) "Bot Ready" else "End-to-End Encrypted",
                                subtitle = if (chatType == ChatType.BOT) {
                                    "Send a message or /command to trigger this bot's webhook."
                                } else {
                                    "Messages, voice notes, and shared files in this chat are secured with AES-256-GCM."
                                }
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.data, key = { it.raw.id }) { item ->
                                MessageBubbleRow(
                                    item = item,
                                    isGroup = chatType == ChatType.GROUP,
                                    playbackState = playbackState,
                                    onToggleVoicePlay = { viewModel.playOrToggleVoiceMessage(item.raw) },
                                    onDownloadFile = { viewModel.downloadDecryptedAttachment(item.raw) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAttachSheet) {
        ModalBottomSheet(onDismissRequest = { showAttachSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Share Encrypted Media", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            showAttachSheet = false
                            onSuppressAutoLock()
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text("Photo from Gallery", style = MaterialTheme.typography.titleSmall)
                        Text("Zero-permission Android Photo Picker", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            showAttachSheet = false
                            onSuppressAutoLock()
                            documentPickerLauncher.launch(arrayOf("*/*"))
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text("Document or File (up to 4 MB)", style = MaterialTheme.typography.titleSmall)
                        Text("Encrypted client-side before upload", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showBotAttachSheet) {
        ModalBottomSheet(onDismissRequest = { showBotAttachSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Attach Webhook Bot to Chat", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Attached bots respond when you send their /commands in this chat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (bots.isEmpty()) {
                    Text("No bots created yet. Create one in the Bots tab.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    bots.forEach { bot ->
                        val isAttached = chat?.attachedBotIds?.contains(bot.id) == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    viewModel.attachBot(bot.id)
                                    showBotAttachSheet = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CobaltAvatar(name = bot.name, isBot = true, size = 40.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bot.name, style = MaterialTheme.typography.titleSmall)
                                Text(bot.commands.joinToString(", ").ifBlank { "No slash commands" }, style = MaterialTheme.typography.bodySmall)
                            }
                            if (isAttached) {
                                Icon(Icons.Filled.Check, contentDescription = "Attached", tint = cobalt.verifiedBadge)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showSafetyDialog) {
        AlertDialog(
            onDismissRequest = { showSafetyDialog = false },
            icon = { Icon(Icons.Filled.Lock, contentDescription = null, tint = cobalt.verifiedBadge) },
            title = { Text("E2EE Safety Number") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Compare this safety number with ${peerProfile?.displayName ?: "your contact"} to verify end-to-end encryption.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = safetyNumber ?: "Computing...",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSafetyDialog = false }) {
                    Text("Done")
                }
            }
        )
    }
}

@Composable
private fun VoiceRecordingBar(
    durationMs: Long,
    amplitudes: List<Long>,
    onCancel: () -> Unit,
    onSend: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Cancel voice recording", tint = MaterialTheme.colorScheme.error)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = formatDurationMmSs(durationMs / 1000L),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = Modifier.width(12.dp))
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bars = if (amplitudes.isEmpty()) List(20) { 15L } else amplitudes.takeLast(24)
            bars.forEach { amp ->
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height((8 + (amp * 0.24f)).dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        FilledIconButton(
            onClick = onSend,
            modifier = Modifier
                .size(48.dp)
                .testTag("send_voice_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send voice message")
        }
    }
}

@Composable
private fun MessageBubbleRow(
    item: DecryptedMessageItem,
    isGroup: Boolean,
    playbackState: PlaybackState,
    onToggleVoicePlay: () -> Unit,
    onDownloadFile: () -> Unit
) {
    val msg = item.raw
    val cobalt = LocalCobaltColors.current
    val kind = MessageKind.fromRaw(msg.kind)
    val isBotReply = kind == MessageKind.BOT_REPLY || msg.senderBotId != null

    val bubbleColor = when {
        isBotReply -> MaterialTheme.colorScheme.secondaryContainer
        item.isMine -> cobalt.outgoingBubble
        else -> cobalt.incomingBubble
    }
    val textColor = when {
        isBotReply -> MaterialTheme.colorScheme.onSecondaryContainer
        item.isMine -> cobalt.onOutgoingBubble
        else -> cobalt.onIncomingBubble
    }
    val shape = if (item.isMine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (item.isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = bubbleColor,
            shape = shape,
            tonalElevation = 1.dp,
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if ((!item.isMine && isGroup) || isBotReply) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isBotReply) {
                            Icon(
                                Icons.Filled.SmartToy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = if (isBotReply) "${msg.senderName} • Webhook" else msg.senderName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (item.isMine) textColor else MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }

                when (kind) {
                    MessageKind.VOICE -> {
                        val isPlayingThis = playbackState.activeMessageId == msg.id && playbackState.isPlaying
                        val progress = if (playbackState.activeMessageId == msg.id && playbackState.durationMs > 0) {
                            playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()
                        } else 0f

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onToggleVoicePlay,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(textColor.copy(alpha = 0.16f))
                            ) {
                                Icon(
                                    imageVector = if (isPlayingThis) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlayingThis) "Pause voice message" else "Play voice message",
                                    tint = textColor
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val samples = msg.waveformSamples ?: List(18) { 30L }
                                    samples.take(22).forEachIndexed { idx, amp ->
                                        val filled = idx.toFloat() / samples.size <= progress
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height((8 + (amp * 0.18f)).dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(
                                                    if (filled) textColor else textColor.copy(alpha = 0.35f)
                                                )
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = formatDurationMmSs((msg.voiceDurationMs ?: 1000L) / 1000L),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = textColor.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }

                    MessageKind.FILE, MessageKind.IMAGE -> {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onDownloadFile)
                                .background(textColor.copy(alpha = 0.1f))
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (kind == MessageKind.IMAGE) Icons.Filled.PhotoLibrary else Icons.AutoMirrored.Filled.InsertDriveFile,
                                contentDescription = null,
                                tint = textColor
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = msg.attachmentName ?: "Encrypted File",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = textColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${((msg.attachmentSizeBytes ?: 0L) / 1024L).coerceAtLeast(1L)} KB • Tap to decrypt",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = textColor.copy(alpha = 0.78f)
                                )
                            }
                            Icon(Icons.Filled.Download, contentDescription = "Decrypt file", tint = textColor)
                        }
                    }

                    else -> {
                        Text(
                            text = item.displayText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = textColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatTimestampShort(msg.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = textColor.copy(alpha = 0.72f)
                    )
                    if (item.isMine) {
                        Spacer(modifier = Modifier.width(4.dp))
                        val status = MessageStatus.fromRaw(msg.status)
                        val icon = if (status == MessageStatus.SENT) Icons.Filled.Check else Icons.Filled.DoneAll
                        val tint = if (status == MessageStatus.READ) cobalt.readCheckBlue else textColor.copy(alpha = 0.75f)
                        Icon(
                            imageVector = icon,
                            contentDescription = "Status: ${status.raw}",
                            tint = tint,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}
