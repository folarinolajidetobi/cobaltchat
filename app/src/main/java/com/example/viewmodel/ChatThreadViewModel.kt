package com.example.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.E2eeCryptoManager
import com.example.data.BotsRepository
import com.example.data.ChatRepository
import com.example.media.PlaybackState
import com.example.media.VoiceRecorderPlayer
import com.example.model.BotTriggerMode
import com.example.model.ChatMessage
import com.example.model.ChatThread
import com.example.model.ChatType
import com.example.model.MessageKind
import com.example.model.UiState
import com.example.model.UserPublicProfile
import com.example.model.WebhookBot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.crypto.SecretKey

data class DecryptedMessageItem(
    val raw: ChatMessage,
    val displayText: String,
    val isMine: Boolean
)

class ChatThreadViewModel(
    private val appContext: Context,
    private val chatRepo: ChatRepository,
    private val botsRepo: BotsRepository,
    private val crypto: E2eeCryptoManager,
    val voiceEngine: VoiceRecorderPlayer,
    val chatId: String,
    val currentUserId: String
) : ViewModel() {

    private var cachedRoomKey: SecretKey? = null
    private val decryptedAttachmentCache = mutableMapOf<String, ByteArray>()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    private val _safetyNumber = MutableStateFlow<String?>(null)
    val safetyNumber: StateFlow<String?> = _safetyNumber.asStateFlow()

    private val _downloadedFileNotice = MutableStateFlow<Pair<String, File>?>(null)
    val downloadedFileNotice: StateFlow<Pair<String, File>?> = _downloadedFileNotice.asStateFlow()

    val isRecording: StateFlow<Boolean> = voiceEngine.isRecording
    val recordingDurationMs: StateFlow<Long> = voiceEngine.recordingDurationMs
    val liveAmplitudes: StateFlow<List<Long>> = voiceEngine.liveAmplitudes
    val playbackState: StateFlow<PlaybackState> = voiceEngine.playbackState

    val chatThread: StateFlow<ChatThread?> = chatRepo.observeChat(chatId)
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.w("ChatThreadVM", "Error observing chat", fsErr ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val userBots: StateFlow<List<WebhookBot>> = botsRepo.observeBots(currentUserId)
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.w("ChatThreadVM", "Error observing bots", fsErr ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val messagesState: StateFlow<UiState<List<DecryptedMessageItem>>> = combine(
        chatThread,
        chatRepo.observeMessages(chatId, currentUserId)
    ) { chat, rawMessages ->
        if (chat != null) {
            if (cachedRoomKey == null && ChatType.fromRaw(chat.type) != ChatType.BOT) {
                cachedRoomKey = chatRepo.resolveRoomKey(chat, currentUserId)
            }
            if (rawMessages.any { it.senderId != currentUserId && !it.readByUids.contains(currentUserId) }) {
                viewModelScope.launch {
                    chatRepo.markMessagesRead(chat, rawMessages)
                }
            }
        }
        val key = cachedRoomKey
        val items = rawMessages.map { msg ->
            val text = when {
                !msg.plainText.isNullOrBlank() -> msg.plainText
                msg.ciphertextB64.isNotBlank() && msg.ivB64.isNotBlank() && key != null -> {
                    runCatching { crypto.decryptText(msg.ciphertextB64, msg.ivB64, key) }
                        .getOrDefault("🔒 Unable to decrypt with current key")
                }
                else -> msg.attachmentName ?: "Encrypted payload"
            }
            DecryptedMessageItem(
                raw = msg,
                displayText = text,
                isMine = msg.senderId == currentUserId && msg.senderBotId == null
            )
        }
        UiState.Success(items) as UiState<List<DecryptedMessageItem>>
    }.catch { error ->
        val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
        val root = fsErr ?: error
        Log.w("ChatThreadVM", "Error observing messages", root)
        emit(UiState.Error(root.message ?: "Failed to load messages"))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearDownloadedNotice() {
        _downloadedFileNotice.value = null
    }

    fun computeSafetyNumber(myProfile: UserPublicProfile?, peerProfile: UserPublicProfile?) {
        val myPub = myProfile?.publicKeyB64 ?: crypto.getPublicKeyBase64(currentUserId)
        val peerPub = peerProfile?.publicKeyB64 ?: myPub
        _safetyNumber.value = crypto.computeSafetyNumber(myPub, peerPub)
    }

    fun sendMessage(text: String, senderName: String) {
        val chat = chatThread.value ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            _isSending.value = true
            chatRepo.sendEncryptedTextMessage(chat, senderName, trimmed)
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Failed to send message" }

            // Dispatch webhook if this is a bot thread or matches an attached /command bot
            triggerMatchingBotsIfNeeded(chat, trimmed)
            _isSending.value = false
        }
    }

    private suspend fun triggerMatchingBotsIfNeeded(chat: ChatThread, messageText: String) {
        val bots = userBots.value
        val isBotChat = ChatType.fromRaw(chat.type) == ChatType.BOT
        val parsedCommand = if (messageText.startsWith("/")) {
            messageText.substringBefore(" ").lowercase()
        } else null

        val targetBots = if (isBotChat) {
            bots.filter { it.id == chat.botId || chat.attachedBotIds.contains(it.id) }
        } else if (parsedCommand != null) {
            bots.filter { bot ->
                val mode = BotTriggerMode.fromRaw(bot.triggerMode)
                val allowsCommand = mode == BotTriggerMode.COMMAND || mode == BotTriggerMode.BOTH
                val attached = chat.attachedBotIds.isEmpty() || chat.attachedBotIds.contains(bot.id)
                allowsCommand && attached && bot.commands.any { it.equals(parsedCommand, ignoreCase = true) }
            }
        } else {
            emptyList()
        }

        for (bot in targetBots) {
            if (bot.webhookUrl.isBlank()) {
                chatRepo.postBotReplyMessage(
                    chat = chat,
                    botId = bot.id,
                    botName = bot.name,
                    replyText = "Configure a Webhook URL in the Bots tab to connect ${bot.name} to external automation tools."
                )
            } else {
                botsRepo.dispatchWebhook(
                    bot = bot,
                    chatId = chat.id,
                    command = parsedCommand,
                    text = messageText,
                    eventType = if (parsedCommand != null) "slash_command" else "bot_chat_message"
                ).onSuccess { result ->
                    chatRepo.postBotReplyMessage(
                        chat = chat,
                        botId = bot.id,
                        botName = bot.name,
                        replyText = result.replyText
                    )
                }.onFailure { err ->
                    chatRepo.postBotReplyMessage(
                        chat = chat,
                        botId = bot.id,
                        botName = bot.name,
                        replyText = "Webhook call failed: ${err.localizedMessage ?: "Network error"}"
                    )
                }
            }
        }
    }

    fun attachBot(botId: String) {
        viewModelScope.launch {
            chatRepo.attachBotToChat(chatId, botId)
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Could not attach bot" }
        }
    }

    fun onTypingChanged(isTyping: Boolean) {
        viewModelScope.launch {
            chatRepo.setTypingStatus(chatId, isTyping)
        }
    }

    fun startVoiceRecording() {
        voiceEngine.startRecording(viewModelScope)
            .onFailure { _errorMessage.value = it.localizedMessage ?: "Unable to access microphone" }
    }

    fun cancelVoiceRecording() {
        voiceEngine.cancelRecording()
    }

    fun sendVoiceRecording(senderName: String) {
        val chat = chatThread.value ?: return
        viewModelScope.launch {
            _isSending.value = true
            voiceEngine.stopAndFinalizeRecording().onSuccess { rec ->
                chatRepo.sendEncryptedBinaryMessage(
                    chat = chat,
                    senderName = senderName,
                    kind = MessageKind.VOICE,
                    rawBytes = rec.bytes,
                    attachmentName = "voice_note.m4a",
                    attachmentMime = "audio/mp4",
                    voiceDurationMs = rec.durationMs,
                    waveformSamples = rec.waveform
                ).onFailure { _errorMessage.value = it.localizedMessage ?: "Failed to upload voice note" }
            }.onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to stop recording"
            }
            _isSending.value = false
        }
    }

    fun sendSelectedUri(uri: Uri, isImage: Boolean, senderName: String) {
        val chat = chatThread.value ?: return
        viewModelScope.launch {
            _isSending.value = true
            val resolved = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = appContext.contentResolver
                    val mime = cr.getType(uri) ?: if (isImage) "image/jpeg" else "application/octet-stream"
                    var fileName = if (isImage) "photo_${System.currentTimeMillis()}.jpg" else "file_${System.currentTimeMillis()}"
                    cr.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (cursor.moveToFirst() && nameIdx >= 0) {
                            cursor.getString(nameIdx)?.let { fileName = it }
                        }
                    }
                    val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Cannot read selected file")
                    Triple(fileName, mime, bytes)
                }
            }
            resolved.onSuccess { (fileName, mime, bytes) ->
                chatRepo.sendEncryptedBinaryMessage(
                    chat = chat,
                    senderName = senderName,
                    kind = if (isImage) MessageKind.IMAGE else MessageKind.FILE,
                    rawBytes = bytes,
                    attachmentName = fileName,
                    attachmentMime = mime
                ).onFailure { _errorMessage.value = it.localizedMessage ?: "Attachment failed" }
            }.onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to read file"
            }
            _isSending.value = false
        }
    }

    fun playOrToggleVoiceMessage(message: ChatMessage) {
        val chat = chatThread.value ?: return
        viewModelScope.launch {
            val cached = decryptedAttachmentCache[message.id]
            if (cached != null) {
                voiceEngine.playAudioBytes(message.id, cached, viewModelScope)
                return@launch
            }
            chatRepo.downloadAndDecryptChunks(chat, message)
                .onSuccess { bytes ->
                    decryptedAttachmentCache[message.id] = bytes
                    voiceEngine.playAudioBytes(message.id, bytes, viewModelScope)
                        .onFailure { _errorMessage.value = it.localizedMessage ?: "Audio playback failed" }
                }
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Failed to decrypt voice note" }
        }
    }

    fun downloadDecryptedAttachment(message: ChatMessage) {
        val chat = chatThread.value ?: return
        viewModelScope.launch {
            chatRepo.downloadAndDecryptChunks(chat, message)
                .onSuccess { bytes ->
                    decryptedAttachmentCache[message.id] = bytes
                    val safeName = (message.attachmentName ?: "shared_file").replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val outFile = File(appContext.cacheDir, safeName)
                    withContext(Dispatchers.IO) { outFile.writeBytes(bytes) }
                    _downloadedFileNotice.value = safeName to outFile
                }
                .onFailure { _errorMessage.value = it.localizedMessage ?: "Failed to decrypt attachment" }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceEngine.cancelRecording()
        voiceEngine.stopPlayback()
    }
}
