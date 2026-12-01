package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class PresenceStatus(val raw: String, val label: String) {
    ONLINE("online", "Online"),
    AWAY("away", "Away"),
    BUSY("busy", "Busy"),
    OFFLINE("offline", "Offline");

    companion object {
        fun fromRaw(raw: String?): PresenceStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: ONLINE
    }
}

enum class ThemeMode(val raw: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

enum class BubbleStyle(val raw: String, val label: String) {
    COBALT("cobalt", "Ocean Cobalt"),
    CYAN("cyan", "Electric Cyan"),
    OCEANIC("oceanic", "Deep Indigo");

    companion object {
        fun fromRaw(raw: String?): BubbleStyle =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: COBALT
    }
}

enum class ChatType(val raw: String) {
    DIRECT("direct"),
    GROUP("group"),
    BOT("bot");

    companion object {
        fun fromRaw(raw: String?): ChatType =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: DIRECT
    }
}

enum class MessageKind(val raw: String) {
    TEXT("text"),
    VOICE("voice"),
    FILE("file"),
    IMAGE("image"),
    BOT_REPLY("bot_reply"),
    SYSTEM("system");

    companion object {
        fun fromRaw(raw: String?): MessageKind =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: TEXT
    }
}

enum class MessageStatus(val raw: String) {
    SENT("sent"),
    DELIVERED("delivered"),
    READ("read");

    companion object {
        fun fromRaw(raw: String?): MessageStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: SENT
    }
}

enum class CallStatus(val raw: String) {
    RINGING("ringing"),
    CONNECTED("connected"),
    ENDED("ended"),
    DECLINED("declined"),
    MISSED("missed");

    companion object {
        fun fromRaw(raw: String?): CallStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: ENDED
    }
}

enum class BotTriggerMode(val raw: String, val label: String) {
    CHAT("chat", "Dedicated Chat"),
    COMMAND("command", "Group /commands"),
    BOTH("both", "Both Chat & /commands");

    companion object {
        fun fromRaw(raw: String?): BotTriggerMode =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: BOTH
    }
}

@Keep
@IgnoreExtraProperties
data class UserPublicProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val handle: String = "",
    val bio: String = "",
    val statusEmoji: String = "🌊",
    val statusText: String = "Available",
    val presence: String = PresenceStatus.ONLINE.raw,
    val publicKeyB64: String = "",
    val photoUrl: String = "",
    val discoverable: Boolean = true,
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "userId" to userId,
            "displayName" to displayName.take(60),
            "handle" to handle.take(40),
            "bio" to bio.take(200),
            "statusEmoji" to statusEmoji.take(16),
            "statusText" to statusText.take(80),
            "presence" to presence,
            "publicKeyB64" to publicKeyB64,
            "discoverable" to discoverable,
            "lastSeenAt" to FieldValue.serverTimestamp(),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (photoUrl.isNotBlank()) {
            map["photoUrl"] = photoUrl.take(500)
        }
        return map
    }
}

@Keep
@IgnoreExtraProperties
data class UserPrivateAccount(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val biometricLockEnabled: Boolean = false,
    val themeMode: String = ThemeMode.SYSTEM.raw,
    val bubbleStyle: String = BubbleStyle.COBALT.raw,
    val notificationsEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "userId" to userId,
            "biometricLockEnabled" to biometricLockEnabled,
            "themeMode" to themeMode,
            "bubbleStyle" to bubbleStyle,
            "notificationsEnabled" to notificationsEnabled,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (email.isNotBlank()) {
            map["email"] = email.take(200)
        }
        return map
    }
}

@Keep
@IgnoreExtraProperties
data class ChatThread(
    @DocumentId val id: String = "",
    val type: String = ChatType.DIRECT.raw,
    val title: String = "",
    val memberUids: List<String> = emptyList(),
    val adminUids: List<String> = emptyList(),
    val wrappedKeys: Map<String, String> = emptyMap(),
    val attachedBotIds: List<String> = emptyList(),
    val botId: String? = null,
    val lastMessagePreview: String = "",
    val lastMessageIv: String? = null,
    val lastMessageSenderId: String = "",
    @ServerTimestamp val lastMessageAt: Timestamp? = null,
    val typingBy: Map<String, Boolean> = emptyMap(),
    val readTimestamps: Map<String, Timestamp?> = emptyMap(),
    val createdBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val memberUids: List<String> = emptyList(),
    val senderId: String = "",
    val senderName: String = "",
    val senderBotId: String? = null,
    val kind: String = MessageKind.TEXT.raw,
    val ciphertextB64: String = "",
    val ivB64: String = "",
    val keyVersion: Long = 1L,
    val plainText: String? = null,
    val attachmentName: String? = null,
    val attachmentMime: String? = null,
    val attachmentSizeBytes: Long? = null,
    val voiceDurationMs: Long? = null,
    val waveformSamples: List<Long>? = null,
    val chunkCount: Long = 0L,
    val status: String = MessageStatus.SENT.raw,
    val readByUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class VoiceCallSession(
    @DocumentId val id: String = "",
    val callerId: String = "",
    val calleeId: String = "",
    val memberUids: List<String> = emptyList(),
    val callerName: String = "",
    val calleeName: String = "",
    val status: String = CallStatus.RINGING.raw,
    val callerPublicKeyB64: String = "",
    val calleePublicKeyB64: String? = null,
    val sdpOffer: String? = null,
    val sdpAnswer: String? = null,
    val durationSec: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class IceCandidateRecord(
    @DocumentId val id: String = "",
    val senderId: String = "",
    val memberUids: List<String> = emptyList(),
    val sdpMid: String = "",
    val sdpMLineIndex: Long = 0L,
    val candidate: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WebhookBot(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val handle: String = "",
    val description: String = "",
    val avatarColorHex: String = "#0066CC",
    val triggerMode: String = BotTriggerMode.BOTH.raw,
    val webhookUrl: String = "",
    val hasSigningSecret: Boolean = false,
    val commands: List<String> = emptyList(),
    val lastStatusCode: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val lastResponsePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
