package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BotsRepository
import com.example.data.WebhookDispatchResult
import com.example.model.BotTriggerMode
import com.example.model.UiState
import com.example.model.WebhookBot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BotsViewModel(
    private val botsRepo: BotsRepository,
    val currentUserId: String
) : ViewModel() {

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _lastDispatchResult = MutableStateFlow<WebhookDispatchResult?>(null)
    val lastDispatchResult: StateFlow<WebhookDispatchResult?> = _lastDispatchResult.asStateFlow()

    private val _isTestingWebhook = MutableStateFlow(false)
    val isTestingWebhook: StateFlow<Boolean> = _isTestingWebhook.asStateFlow()

    val botsState: StateFlow<UiState<List<WebhookBot>>> = botsRepo.observeBots(currentUserId)
        .map<List<WebhookBot>, UiState<List<WebhookBot>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w("BotsVM", "Error observing bots", root)
            emit(UiState.Error(root.message ?: "Failed to load bots"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun clearDispatchResult() {
        _lastDispatchResult.value = null
    }

    fun saveBot(
        existingId: String?,
        name: String,
        handle: String,
        description: String,
        avatarColorHex: String,
        triggerMode: BotTriggerMode,
        webhookUrl: String,
        signingSecret: String,
        commandsCsv: String,
        onSaved: () -> Unit
    ) {
        val commands = commandsCsv.split(",", " ", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }

        viewModelScope.launch {
            botsRepo.createOrUpdateBot(
                existingId = existingId,
                name = name,
                handle = handle,
                description = description,
                avatarColorHex = avatarColorHex,
                triggerMode = triggerMode,
                webhookUrl = webhookUrl,
                signingSecret = signingSecret,
                commands = commands
            ).onSuccess {
                _actionMessage.value = if (existingId == null) "Bot created" else "Bot updated"
                onSaved()
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not save bot"
            }
        }
    }

    fun deleteBot(botId: String) {
        viewModelScope.launch {
            botsRepo.deleteBot(botId)
                .onSuccess { _actionMessage.value = "Bot deleted" }
                .onFailure { _actionMessage.value = it.localizedMessage ?: "Delete failed" }
        }
    }

    fun testWebhook(bot: WebhookBot, testInput: String, eventType: String) {
        viewModelScope.launch {
            _isTestingWebhook.value = true
            val command = if (testInput.trim().startsWith("/")) {
                testInput.trim().substringBefore(" ")
            } else null

            botsRepo.dispatchWebhook(
                bot = bot,
                chatId = "webhook_test_${bot.id}",
                command = command,
                text = testInput.ifBlank { "/ping" },
                eventType = eventType
            ).onSuccess { result ->
                _lastDispatchResult.value = result
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Webhook request failed"
            }
            _isTestingWebhook.value = false
        }
    }
}
