package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.WebhookDispatchResult
import com.example.model.BotTriggerMode
import com.example.model.UiState
import com.example.model.WebhookBot
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalCobaltColors
import com.example.viewmodel.BotsViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BotsScreen(
    viewModel: BotsViewModel,
    onOpenBotChat: (WebhookBot) -> Unit
) {
    val botsState by viewModel.botsState.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val lastDispatch by viewModel.lastDispatchResult.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTestingWebhook.collectAsStateWithLifecycle()

    var editingBot by remember { mutableStateOf<WebhookBot?>(null) }
    var showEditorSheet by remember { mutableStateOf(false) }
    var inspectingBot by remember { mutableStateOf<WebhookBot?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(actionMessage) {
        actionMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearActionMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Bots & Webhooks", style = MaterialTheme.typography.headlineSmall) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingBot = null
                    showEditorSheet = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("create_bot_fab")
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Create webhook bot")
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when (val state = botsState) {
                is UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is UiState.Error -> {
                    EmptyIllustrationView(title = "Unable to load bots", subtitle = state.message)
                }
                is UiState.Success -> {
                    if (state.data.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyIllustrationView(
                                title = "Build Webhook Bots",
                                subtitle = "Create bots that connect dedicated chat threads or group /commands to external automation tools like n8n, Zapier, or custom APIs.",
                                actionLabel = "Create First Bot",
                                onAction = {
                                    editingBot = null
                                    showEditorSheet = true
                                }
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(state.data, key = { it.id }) { bot ->
                                BotCard(
                                    bot = bot,
                                    onOpenChat = { onOpenBotChat(bot) },
                                    onTestWebhook = {
                                        viewModel.clearDispatchResult()
                                        inspectingBot = bot
                                    },
                                    onEdit = {
                                        editingBot = bot
                                        showEditorSheet = true
                                    },
                                    onDelete = { viewModel.deleteBot(bot.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditorSheet) {
        BotEditorBottomSheet(
            existing = editingBot,
            onDismiss = { showEditorSheet = false },
            onSave = { name, handle, desc, mode, url, secret, commands ->
                viewModel.saveBot(
                    existingId = editingBot?.id,
                    name = name,
                    handle = handle,
                    description = desc,
                    avatarColorHex = "#0066CC",
                    triggerMode = mode,
                    webhookUrl = url,
                    signingSecret = secret,
                    commandsCsv = commands,
                    onSaved = { showEditorSheet = false }
                )
            }
        )
    }

    inspectingBot?.let { bot ->
        WebhookInspectorSheet(
            bot = bot,
            isTesting = isTesting,
            lastResult = lastDispatch,
            onDismiss = { inspectingBot = null },
            onDispatchTest = { payloadText, eventType ->
                viewModel.testWebhook(bot, payloadText, eventType)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BotCard(
    bot: WebhookBot,
    onOpenChat: () -> Unit,
    onTestWebhook: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val cobalt = LocalCobaltColors.current
    val mode = BotTriggerMode.fromRaw(bot.triggerMode)

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CobaltAvatar(name = bot.name, isBot = true, size = 48.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(bot.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${bot.handle} • ${mode.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit bot")
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete bot", tint = MaterialTheme.colorScheme.error)
                }
            }

            if (bot.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = bot.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Webhook, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = bot.webhookUrl.ifBlank { "No webhook URL set" },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (bot.hasSigningSecret) {
                    Surface(color = cobalt.verifiedContainer, shape = RoundedCornerShape(8.dp)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Key, contentDescription = "HMAC signed", tint = cobalt.verifiedBadge, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("HMAC", style = MaterialTheme.typography.labelSmall, color = cobalt.verifiedBadge)
                        }
                    }
                }
            }

            if (bot.commands.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    bot.commands.forEach { cmd ->
                        AssistChip(
                            onClick = onOpenChat,
                            label = { Text(cmd, fontFamily = JetBrainsMonoFamily, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            if (bot.lastStatusCode > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Last Webhook: HTTP ${bot.lastStatusCode} (${bot.lastLatencyMs} ms)",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (bot.lastStatusCode in 200..299) cobalt.verifiedBadge else MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onTestWebhook,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Hook")
                }
                Button(
                    onClick = onOpenChat,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open Chat")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotEditorBottomSheet(
    existing: WebhookBot?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, BotTriggerMode, String, String, String) -> Unit
) {
    var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
    var handle by remember(existing) { mutableStateOf(existing?.handle ?: "@") }
    var desc by remember(existing) { mutableStateOf(existing?.description ?: "") }
    var triggerMode by remember(existing) { mutableStateOf(BotTriggerMode.fromRaw(existing?.triggerMode)) }
    var webhookUrl by remember(existing) { mutableStateOf(existing?.webhookUrl ?: "https://") }
    var signingSecret by remember { mutableStateOf("") }
    var commandsCsv by remember(existing) {
        mutableStateOf(existing?.commands?.joinToString(", ") ?: "/status, /summarize")
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (existing == null) "Create Webhook Bot" else "Edit ${existing.name}",
                style = MaterialTheme.typography.headlineSmall
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Bot Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bot_name_input")
            )
            OutlinedTextField(
                value = handle,
                onValueChange = { handle = it },
                label = { Text("Bot Handle") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = desc,
                onValueChange = { desc = it },
                label = { Text("Description") },
                modifier = Modifier.fillMaxWidth()
            )
            Text("Trigger Mode", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BotTriggerMode.entries.forEach { mode ->
                    FilterChip(
                        selected = triggerMode == mode,
                        onClick = { triggerMode = mode },
                        label = { Text(mode.label) }
                    )
                }
            }
            OutlinedTextField(
                value = webhookUrl,
                onValueChange = { webhookUrl = it },
                label = { Text("Outgoing Webhook URL (http/https)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bot_webhook_url_input")
            )
            OutlinedTextField(
                value = signingSecret,
                onValueChange = { signingSecret = it },
                label = { Text("HMAC Signing Secret (stored locally only)") },
                placeholder = { Text(if (existing?.hasSigningSecret == true) "Leave blank to keep existing" else "Optional secret") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = commandsCsv,
                onValueChange = { commandsCsv = it },
                label = { Text("Slash Commands (comma-separated)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = { onSave(name, handle, desc, triggerMode, webhookUrl, signingSecret, commandsCsv) },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_bot_button")
            ) {
                Text(if (existing == null) "Create Bot" else "Save Changes")
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebhookInspectorSheet(
    bot: WebhookBot,
    isTesting: Boolean,
    lastResult: WebhookDispatchResult?,
    onDismiss: () -> Unit,
    onDispatchTest: (String, String) -> Unit
) {
    var payloadText by remember { mutableStateOf(bot.commands.firstOrNull() ?: "Hello from CobaltChat") }
    var eventType by remember { mutableStateOf("slash_command") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Webhook Inspector • ${bot.name}", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Send a live HTTP POST JSON payload with optional X-Cobalt-Signature HMAC-SHA256 header.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("slash_command", "bot_chat_message", "incoming_automation_event").forEach { evt ->
                    FilterChip(
                        selected = eventType == evt,
                        onClick = { eventType = evt },
                        label = { Text(evt) }
                    )
                }
            }
            OutlinedTextField(
                value = payloadText,
                onValueChange = { payloadText = it },
                label = { Text("Test Message / Command Text") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onDispatchTest(payloadText, eventType) },
                enabled = !isTesting && bot.webhookUrl.isNotBlank(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("dispatch_webhook_test_button")
            ) {
                if (isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                } else {
                    Text("Send Test Webhook")
                }
            }

            if (lastResult != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "HTTP ${lastResult.statusCode} • ${lastResult.latencyMs} ms",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Request JSON:", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = lastResult.requestPayload,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("Response Body:", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = lastResult.rawBody.ifBlank { lastResult.replyText },
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
