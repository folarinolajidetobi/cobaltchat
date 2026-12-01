package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.E2eeCryptoManager
import com.example.data.ChatRepository
import com.example.data.LocalAppPreferences
import com.example.data.UserPreferencesStore
import com.example.model.BubbleStyle
import com.example.model.ChatThread
import com.example.model.ChatType
import com.example.model.PresenceStatus
import com.example.model.ThemeMode
import com.example.model.UiState
import com.example.model.UserPrivateAccount
import com.example.model.UserPublicProfile
import com.example.security.ChatNotificationManager
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatListEntry(
    val chat: ChatThread,
    val decryptedPreview: String,
    val peerProfile: UserPublicProfile?,
    val isUnread: Boolean
)

class MainViewModel(
    private val appContext: Context,
    private val chatRepo: ChatRepository,
    private val prefsStore: UserPreferencesStore,
    private val crypto: E2eeCryptoManager,
    val currentUserId: String
) : ViewModel() {

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var initialLockApplied = false
    private var lastNotifiedTimestampMs: Long = System.currentTimeMillis()

    val localPreferences: StateFlow<LocalAppPreferences> = prefsStore.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LocalAppPreferences())

    val myProfile: StateFlow<UserPublicProfile?> = chatRepo.observeMyProfile(currentUserId)
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.w("MainVM", "Error observing profile", fsErr ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val privateAccount: StateFlow<UserPrivateAccount?> = chatRepo.observePrivateAccount(currentUserId)
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.w("MainVM", "Error observing private account", fsErr ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val discoverableUsers: StateFlow<List<UserPublicProfile>> = chatRepo.observeDiscoverableUsers()
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.w("MainVM", "Error observing users", fsErr ?: error)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val chatsState: StateFlow<UiState<List<ChatListEntry>>> = combine(
        chatRepo.observeUserChats(currentUserId),
        discoverableUsers,
        localPreferences
    ) { chats, users, prefs ->
        val userMap = users.associateBy { it.userId }
        val entries = chats.map { chat ->
            val peerId = chat.memberUids.firstOrNull { it != currentUserId }
            val peer = peerId?.let { userMap[it] }
            val preview = decryptPreview(chat, userMap)
            val myReadTs = chat.readTimestamps[currentUserId]?.toDate()?.time ?: 0L
            val lastMsgTs = chat.lastMessageAt?.toDate()?.time ?: 0L
            val unread = chat.lastMessageSenderId.isNotBlank() &&
                chat.lastMessageSenderId != currentUserId &&
                lastMsgTs > myReadTs

            if (unread && lastMsgTs > lastNotifiedTimestampMs && prefs.notificationsEnabled) {
                lastNotifiedTimestampMs = lastMsgTs
                val title = if (ChatType.fromRaw(chat.type) == ChatType.DIRECT) {
                    peer?.displayName ?: chat.title
                } else {
                    chat.title
                }
                ChatNotificationManager.notifyMessage(
                    context = appContext,
                    title = title,
                    body = preview,
                    notificationId = chat.id.hashCode()
                )
            }
            ChatListEntry(
                chat = chat,
                decryptedPreview = preview,
                peerProfile = peer,
                isUnread = unread
            )
        }
        UiState.Success(entries) as UiState<List<ChatListEntry>>
    }.catch { error ->
        val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
        val root = fsErr ?: error
        Log.w("MainVM", "Error observing chats", root)
        emit(UiState.Error(root.message ?: "Failed to load chats"))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    init {
        viewModelScope.launch {
            chatRepo.bootstrapUserSession().onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Failed to initialize profile"
            }
        }
        viewModelScope.launch {
            localPreferences.collect { prefs ->
                if (!initialLockApplied) {
                    initialLockApplied = true
                    if (prefs.biometricLockEnabled) {
                        _isLocked.value = true
                    }
                }
            }
        }
        viewModelScope.launch {
            privateAccount.collect { acct ->
                if (acct != null) {
                    prefsStore.setThemeMode(ThemeMode.fromRaw(acct.themeMode))
                    prefsStore.setBubbleStyle(BubbleStyle.fromRaw(acct.bubbleStyle))
                    prefsStore.setBiometricLockEnabled(acct.biometricLockEnabled)
                    prefsStore.setNotificationsEnabled(acct.notificationsEnabled)
                }
            }
        }
    }

    fun lockIfEnabled() {
        if (localPreferences.value.biometricLockEnabled) {
            _isLocked.value = true
        }
    }

    fun unlock() {
        _isLocked.value = false
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun startDirectChat(peer: UserPublicProfile, onCreated: (String) -> Unit) {
        val me = myProfile.value ?: return
        viewModelScope.launch {
            chatRepo.getOrCreateDirectChat(peer, me)
                .onSuccess(onCreated)
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not open chat" }
        }
    }

    fun createGroupChat(title: String, members: List<UserPublicProfile>, onCreated: (String) -> Unit) {
        val me = myProfile.value ?: return
        viewModelScope.launch {
            chatRepo.createGroupChat(title, members, me)
                .onSuccess(onCreated)
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not create group" }
        }
    }

    fun openBotChat(botId: String, botName: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            chatRepo.getOrCreateBotChat(botId, botName)
                .onSuccess(onCreated)
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not open bot chat" }
        }
    }

    fun updateProfile(
        displayName: String,
        handle: String,
        bio: String,
        statusEmoji: String,
        statusText: String,
        presence: PresenceStatus
    ) {
        viewModelScope.launch {
            chatRepo.updateProfile(displayName, handle, bio, statusEmoji, statusText, presence)
                .onSuccess { _statusMessage.value = "Profile updated" }
                .onFailure { _statusMessage.value = it.localizedMessage ?: "Update failed" }
        }
    }

    fun updateAppearanceAndSecurity(
        themeMode: ThemeMode = localPreferences.value.themeMode,
        bubbleStyle: BubbleStyle = localPreferences.value.bubbleStyle,
        biometricLockEnabled: Boolean = localPreferences.value.biometricLockEnabled,
        notificationsEnabled: Boolean = localPreferences.value.notificationsEnabled
    ) {
        viewModelScope.launch {
            prefsStore.setThemeMode(themeMode)
            prefsStore.setBubbleStyle(bubbleStyle)
            prefsStore.setBiometricLockEnabled(biometricLockEnabled)
            prefsStore.setNotificationsEnabled(notificationsEnabled)
            chatRepo.updatePrivateSettings(
                biometricLockEnabled = biometricLockEnabled,
                themeMode = themeMode,
                bubbleStyle = bubbleStyle,
                notificationsEnabled = notificationsEnabled
            ).onFailure {
                _statusMessage.value = it.localizedMessage ?: "Failed to sync settings"
            }
        }
    }

    fun getMyKeyFingerprint(): String {
        val pub = myProfile.value?.publicKeyB64 ?: crypto.getPublicKeyBase64(currentUserId)
        return crypto.computeKeyFingerprint(pub)
    }

    private fun decryptPreview(chat: ChatThread, userMap: Map<String, UserPublicProfile>): String {
        if (ChatType.fromRaw(chat.type) == ChatType.BOT || chat.lastMessageIv.isNullOrBlank()) {
            return chat.lastMessagePreview.ifBlank { "Encrypted conversation" }
        }
        val wrapped = chat.wrappedKeys[currentUserId] ?: return "🔒 Encrypted message"
        val creatorPub = userMap[chat.createdBy]?.publicKeyB64 ?: return "🔒 Encrypted message"
        return runCatching {
            val roomKey = crypto.unwrapRoomKeyFromSender(currentUserId, creatorPub, wrapped)
            crypto.decryptText(chat.lastMessagePreview, chat.lastMessageIv, roomKey)
        }.getOrDefault("🔒 Encrypted message")
    }
}
