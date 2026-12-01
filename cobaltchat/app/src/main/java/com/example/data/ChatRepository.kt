package com.example.data

import android.content.Context
import android.util.Base64
import com.example.R
import com.example.crypto.E2eeCryptoManager
import com.example.model.BubbleStyle
import com.example.model.CallStatus
import com.example.model.ChatMessage
import com.example.model.ChatThread
import com.example.model.ChatType
import com.example.model.MessageKind
import com.example.model.MessageStatus
import com.example.model.PresenceStatus
import com.example.model.ThemeMode
import com.example.model.UserPrivateAccount
import com.example.model.UserPublicProfile
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import javax.crypto.SecretKey

class ChatRepository(
    private val db: FirebaseFirestore,
    private val crypto: E2eeCryptoManager
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        E2eeCryptoManager(context.applicationContext)
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    suspend fun bootstrapUserSession(): Result<UserPublicProfile> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val userPath = "users/$uid"
        val privatePath = "users/$uid/private/account"
        return try {
            val currentUser = auth.currentUser!!
            val pubKeyB64 = crypto.getPublicKeyBase64(uid)
            val userRef = db.collection("users").document(uid)
            val existingSnap = userRef.get().await()

            val profile = if (!existingSnap.exists()) {
                val baseName = currentUser.displayName?.takeIf { it.isNotBlank() } ?: "Cobalt User"
                val emailHandle = currentUser.email?.substringBefore("@")?.lowercase()
                    ?.replace(Regex("[^a-z0-9_]"), "")?.take(20) ?: uid.take(8)
                val newProfile = UserPublicProfile(
                    id = uid,
                    userId = uid,
                    displayName = baseName.take(60),
                    handle = "@$emailHandle".take(40),
                    bio = "Encrypted with CobaltChat",
                    statusEmoji = "🌊",
                    statusText = "Available",
                    presence = PresenceStatus.ONLINE.raw,
                    publicKeyB64 = pubKeyB64,
                    photoUrl = currentUser.photoUrl?.toString()?.take(500) ?: "",
                    discoverable = true
                )
                userRef.set(newProfile.toCreateMap()).await()
                newProfile
            } else {
                userRef.update(
                    mapOf(
                        "publicKeyB64" to pubKeyB64,
                        "presence" to PresenceStatus.ONLINE.raw,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                existingSnap.toObject(UserPublicProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?.copy(publicKeyB64 = pubKeyB64, presence = PresenceStatus.ONLINE.raw)
                    ?: UserPublicProfile(id = uid, userId = uid, displayName = "Cobalt User", handle = "@user", publicKeyB64 = pubKeyB64)
            }

            val privateRef = db.collection("users").document(uid).collection("private").document("account")
            val privateSnap = privateRef.get().await()
            if (!privateSnap.exists()) {
                val acct = UserPrivateAccount(
                    id = "account",
                    userId = uid,
                    email = currentUser.email ?: "",
                    biometricLockEnabled = false,
                    themeMode = ThemeMode.SYSTEM.raw,
                    bubbleStyle = BubbleStyle.COBALT.raw,
                    notificationsEnabled = true
                )
                privateRef.set(acct.toCreateMap()).await()
            }

            Result.success(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$userPath | $privatePath")
            Result.failure(e)
        }
    }

    fun observeMyProfile(userId: String): Flow<UserPublicProfile?> =
        db.collection("users").document(userId)
            .snapshots()
            .map { it.toObject(UserPublicProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

    fun observePrivateAccount(userId: String): Flow<UserPrivateAccount?> =
        db.collection("users").document(userId).collection("private").document("account")
            .snapshots()
            .map { it.toObject(UserPrivateAccount::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

    fun observeDiscoverableUsers(): Flow<List<UserPublicProfile>> = flow {
        val uid = requireUserId()
        val path = "users"
        emitAll(
            db.collection(path)
                .whereEqualTo("discoverable", true)
                .snapshots()
                .map { snap ->
                    snap.toObjects(UserPublicProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.displayName.lowercase() }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeUserChats(userId: String): Flow<List<ChatThread>> = flow {
        val uid = requireUserId()
        val path = "chats"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(ChatThread::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.lastMessageAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeChat(chatId: String): Flow<ChatThread?> =
        db.collection("chats").document(chatId)
            .snapshots()
            .map { it.toObject(ChatThread::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

    fun observeMessages(chatId: String, userId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId()
        val path = "chats/$chatId/messages"
        emitAll(
            db.collection("chats").document(chatId).collection("messages")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snap ->
                    snap.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt ?: Timestamp(Long.MAX_VALUE / 2, 0) }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateProfile(
        displayName: String,
        handle: String,
        bio: String,
        statusEmoji: String,
        statusText: String,
        presence: PresenceStatus
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid"
        return try {
            val cleanName = displayName.trim().take(60)
            require(cleanName.isNotEmpty()) { "Display name cannot be empty" }
            val normalizedHandle = handle.trim().let { if (it.startsWith("@")) it else "@$it" }.take(40)
            require(normalizedHandle.length >= 2) { "Handle must be at least 2 characters" }

            db.collection("users").document(uid).update(
                mapOf(
                    "displayName" to cleanName,
                    "handle" to normalizedHandle,
                    "bio" to bio.trim().take(200),
                    "statusEmoji" to statusEmoji.trim().take(16).ifEmpty { "🌊" },
                    "statusText" to statusText.trim().take(80),
                    "presence" to presence.raw,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePresence(presence: PresenceStatus): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid"
        return try {
            db.collection("users").document(uid).update(
                mapOf(
                    "presence" to presence.raw,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePrivateSettings(
        biometricLockEnabled: Boolean,
        themeMode: ThemeMode,
        bubbleStyle: BubbleStyle,
        notificationsEnabled: Boolean
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid/private/account"
        return try {
            db.collection("users").document(uid).collection("private").document("account").update(
                mapOf(
                    "biometricLockEnabled" to biometricLockEnabled,
                    "themeMode" to themeMode.raw,
                    "bubbleStyle" to bubbleStyle.raw,
                    "notificationsEnabled" to notificationsEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun getOrCreateDirectChat(peer: UserPublicProfile, myProfile: UserPublicProfile): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val sortedIds = listOf(uid, peer.userId).sorted()
        val chatId = "direct_${sortedIds[0]}_${sortedIds[1]}"
        val path = "chats/$chatId"
        return try {
            val chatRef = db.collection("chats").document(chatId)
            val snap = chatRef.get().await()
            if (snap.exists()) {
                return Result.success(chatId)
            }

            val roomKey = crypto.generateRandomRoomKey()
            val wrappedKeys = mutableMapOf<String, String>()
            wrappedKeys[uid] = crypto.wrapRoomKeyForPeer(uid, myProfile.publicKeyB64, roomKey)
            if (peer.publicKeyB64.isNotBlank() && peer.userId != uid) {
                wrappedKeys[peer.userId] = crypto.wrapRoomKeyForPeer(uid, peer.publicKeyB64, roomKey)
            }

            val previewEnc = crypto.encryptText("End-to-end encrypted chat started", roomKey)
            val members = if (peer.userId == uid) listOf(uid) else listOf(uid, peer.userId)

            val payload = mapOf(
                "type" to ChatType.DIRECT.raw,
                "title" to peer.displayName.ifBlank { peer.handle }.take(80),
                "memberUids" to members,
                "adminUids" to members,
                "wrappedKeys" to wrappedKeys,
                "attachedBotIds" to emptyList<String>(),
                "lastMessagePreview" to previewEnc.ciphertextB64.take(500),
                "lastMessageIv" to previewEnc.ivB64,
                "lastMessageSenderId" to uid,
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "typingBy" to emptyMap<String, Boolean>(),
                "readTimestamps" to mapOf(uid to FieldValue.serverTimestamp()),
                "createdBy" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            chatRef.set(payload).await()
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun createGroupChat(
        title: String,
        members: List<UserPublicProfile>,
        myProfile: UserPublicProfile,
        attachedBotIds: List<String> = emptyList()
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanTitle = title.trim().take(80)
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("Group title is required"))

        val chatRef = db.collection("chats").document()
        val path = chatRef.path
        return try {
            val allMembers = (listOf(myProfile) + members)
                .distinctBy { it.userId }
                .take(25)
            val memberUids = allMembers.map { it.userId }
            val roomKey = crypto.generateRandomRoomKey()
            val wrappedKeys = mutableMapOf<String, String>()
            allMembers.forEach { member ->
                if (member.publicKeyB64.isNotBlank()) {
                    wrappedKeys[member.userId] = crypto.wrapRoomKeyForPeer(uid, member.publicKeyB64, roomKey)
                }
            }
            val previewEnc = crypto.encryptText("Group created with E2EE", roomKey)

            val payload = mapOf(
                "type" to ChatType.GROUP.raw,
                "title" to cleanTitle,
                "memberUids" to memberUids,
                "adminUids" to listOf(uid),
                "wrappedKeys" to wrappedKeys,
                "attachedBotIds" to attachedBotIds.take(10),
                "lastMessagePreview" to previewEnc.ciphertextB64.take(500),
                "lastMessageIv" to previewEnc.ivB64,
                "lastMessageSenderId" to uid,
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "typingBy" to emptyMap<String, Boolean>(),
                "readTimestamps" to mapOf(uid to FieldValue.serverTimestamp()),
                "createdBy" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            chatRef.set(payload).await()
            Result.success(chatRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun getOrCreateBotChat(botId: String, botName: String): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val chatId = "bot_${uid}_${botId}".take(128)
        val path = "chats/$chatId"
        return try {
            val chatRef = db.collection("chats").document(chatId)
            val snap = chatRef.get().await()
            if (snap.exists()) return Result.success(chatId)

            val payload = mapOf(
                "type" to ChatType.BOT.raw,
                "title" to botName.take(80),
                "memberUids" to listOf(uid),
                "adminUids" to listOf(uid),
                "wrappedKeys" to emptyMap<String, String>(),
                "attachedBotIds" to listOf(botId),
                "botId" to botId,
                "lastMessagePreview" to "Bot thread ready — send a message or /command",
                "lastMessageSenderId" to uid,
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "typingBy" to emptyMap<String, Boolean>(),
                "readTimestamps" to mapOf(uid to FieldValue.serverTimestamp()),
                "createdBy" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            chatRef.set(payload).await()
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun attachBotToChat(chatId: String, botId: String): Result<Unit> {
        val path = "chats/$chatId"
        return try {
            requireUserId()
            db.collection("chats").document(chatId).update(
                mapOf(
                    "attachedBotIds" to FieldValue.arrayUnion(botId),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resolveRoomKey(chat: ChatThread, myUserId: String): SecretKey? {
        if (ChatType.fromRaw(chat.type) == ChatType.BOT) return null
        val wrapped = chat.wrappedKeys[myUserId] ?: return null
        val creatorSnap = db.collection("users").document(chat.createdBy).get().await()
        val creatorPub = creatorSnap.getString("publicKeyB64") ?: return null
        return runCatching {
            crypto.unwrapRoomKeyFromSender(myUserId, creatorPub, wrapped)
        }.getOrNull()
    }

    suspend fun sendEncryptedTextMessage(
        chat: ChatThread,
        senderName: String,
        plaintext: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanText = plaintext.trim()
        if (cleanText.isEmpty()) return Result.failure(IllegalArgumentException("Message cannot be empty"))

        val msgRef = db.collection("chats").document(chat.id).collection("messages").document()
        val path = msgRef.path
        return try {
            val isBotChat = ChatType.fromRaw(chat.type) == ChatType.BOT
            val roomKey = if (isBotChat) null else resolveRoomKey(chat, uid)

            val ciphertextB64: String
            val ivB64: String
            val plainField: String?
            val previewText: String
            val previewIv: String?

            if (roomKey != null) {
                val enc = crypto.encryptText(cleanText, roomKey)
                ciphertextB64 = enc.ciphertextB64.take(32000)
                ivB64 = enc.ivB64
                plainField = null
                val previewEnc = crypto.encryptText(cleanText.take(120), roomKey)
                previewText = previewEnc.ciphertextB64.take(500)
                previewIv = previewEnc.ivB64
            } else {
                ciphertextB64 = ""
                ivB64 = ""
                plainField = cleanText.take(8000)
                previewText = cleanText.take(120)
                previewIv = null
            }

            val payload = mutableMapOf<String, Any>(
                "chatId" to chat.id,
                "memberUids" to chat.memberUids,
                "senderId" to uid,
                "senderName" to senderName.take(80),
                "kind" to MessageKind.TEXT.raw,
                "ciphertextB64" to ciphertextB64,
                "ivB64" to ivB64,
                "keyVersion" to 1L,
                "chunkCount" to 0L,
                "status" to if (chat.memberUids.size <= 1) MessageStatus.READ.raw else MessageStatus.SENT.raw,
                "readByUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (plainField != null) payload["plainText"] = plainField

            msgRef.set(payload).await()

            val chatUpdate = mutableMapOf<String, Any>(
                "lastMessagePreview" to previewText,
                "lastMessageSenderId" to uid,
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "typingBy.$uid" to false,
                "readTimestamps.$uid" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (previewIv != null) chatUpdate["lastMessageIv"] = previewIv

            db.collection("chats").document(chat.id).update(chatUpdate).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun postBotReplyMessage(
        chat: ChatThread,
        botId: String,
        botName: String,
        replyText: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val msgRef = db.collection("chats").document(chat.id).collection("messages").document()
        val path = msgRef.path
        return try {
            val cleanReply = replyText.trim().take(8000)
            val roomKey = if (ChatType.fromRaw(chat.type) == ChatType.BOT) null else resolveRoomKey(chat, uid)

            val payload = mutableMapOf<String, Any>(
                "chatId" to chat.id,
                "memberUids" to chat.memberUids,
                "senderId" to uid,
                "senderName" to botName.take(80),
                "senderBotId" to botId.take(128),
                "kind" to MessageKind.BOT_REPLY.raw,
                "ciphertextB64" to "",
                "ivB64" to "",
                "keyVersion" to 1L,
                "plainText" to cleanReply,
                "chunkCount" to 0L,
                "status" to MessageStatus.READ.raw,
                "readByUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            msgRef.set(payload).await()

            val previewText: String
            val previewIv: String?
            if (roomKey != null) {
                val enc = crypto.encryptText("🤖 $botName: ${cleanReply.take(80)}", roomKey)
                previewText = enc.ciphertextB64.take(500)
                previewIv = enc.ivB64
            } else {
                previewText = "🤖 $botName: ${cleanReply.take(80)}"
                previewIv = null
            }

            val chatUpdate = mutableMapOf<String, Any>(
                "lastMessagePreview" to previewText,
                "lastMessageSenderId" to uid,
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (previewIv != null) chatUpdate["lastMessageIv"] = previewIv

            db.collection("chats").document(chat.id).update(chatUpdate).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendEncryptedBinaryMessage(
        chat: ChatThread,
        senderName: String,
        kind: MessageKind,
        rawBytes: ByteArray,
        attachmentName: String,
        attachmentMime: String,
        voiceDurationMs: Long? = null,
        waveformSamples: List<Long>? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        if (rawBytes.size > MAX_ATTACHMENT_BYTES) {
            return Result.failure(IllegalArgumentException("Attachment exceeds 4 MB encrypted transfer limit"))
        }

        val msgRef = db.collection("chats").document(chat.id).collection("messages").document()
        val path = msgRef.path
        return try {
            val roomKey = resolveRoomKey(chat, uid) ?: crypto.deriveDirectSharedKey(uid, crypto.getPublicKeyBase64(uid))
            val chunkSize = 240_000
            val chunks = rawBytes.toList().chunked(chunkSize).map { it.toByteArray() }
            if (chunks.size > 20) {
                return Result.failure(IllegalArgumentException("Attachment too large"))
            }

            val label = when (kind) {
                MessageKind.VOICE -> "🎤 Voice message (${((voiceDurationMs ?: 0L) / 1000L).coerceAtLeast(1)}s)"
                MessageKind.IMAGE -> "🖼️ $attachmentName"
                else -> "📎 $attachmentName"
            }
            val captionEnc = crypto.encryptText(label, roomKey)
            val previewEnc = crypto.encryptText(label.take(120), roomKey)

            val payload = mutableMapOf<String, Any>(
                "chatId" to chat.id,
                "memberUids" to chat.memberUids,
                "senderId" to uid,
                "senderName" to senderName.take(80),
                "kind" to kind.raw,
                "ciphertextB64" to captionEnc.ciphertextB64.take(32000),
                "ivB64" to captionEnc.ivB64,
                "keyVersion" to 1L,
                "attachmentName" to attachmentName.take(255),
                "attachmentMime" to attachmentMime.take(128),
                "attachmentSizeBytes" to rawBytes.size.toLong(),
                "chunkCount" to chunks.size.toLong(),
                "status" to if (chat.memberUids.size <= 1) MessageStatus.READ.raw else MessageStatus.SENT.raw,
                "readByUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (voiceDurationMs != null) payload["voiceDurationMs"] = voiceDurationMs
            if (waveformSamples != null) payload["waveformSamples"] = waveformSamples.take(64)

            msgRef.set(payload).await()

            chunks.forEachIndexed { idx, chunkBytes ->
                val encChunk = crypto.encryptBytes(chunkBytes, roomKey)
                val chunkPayload = mapOf(
                    "chatId" to chat.id,
                    "messageId" to msgRef.id,
                    "senderId" to uid,
                    "memberUids" to chat.memberUids,
                    "index" to idx.toLong(),
                    "ciphertextB64" to encChunk.ciphertextB64,
                    "ivB64" to encChunk.ivB64,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                msgRef.collection("chunks").document(idx.toString()).set(chunkPayload).await()
            }

            db.collection("chats").document(chat.id).update(
                mapOf(
                    "lastMessagePreview" to previewEnc.ciphertextB64.take(500),
                    "lastMessageIv" to previewEnc.ivB64,
                    "lastMessageSenderId" to uid,
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "readTimestamps.$uid" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun downloadAndDecryptChunks(chat: ChatThread, message: ChatMessage): Result<ByteArray> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "chats/${chat.id}/messages/${message.id}/chunks"
        return try {
            val roomKey = resolveRoomKey(chat, uid) ?: crypto.deriveDirectSharedKey(uid, crypto.getPublicKeyBase64(uid))
            val snap = db.collection("chats").document(chat.id)
                .collection("messages").document(message.id)
                .collection("chunks")
                .whereArrayContains("memberUids", uid)
                .get()
                .await()

            val sortedDocs = snap.documents.sortedBy { (it.getLong("index") ?: 0L) }
            val output = java.io.ByteArrayOutputStream()
            for (doc in sortedDocs) {
                val cipher = doc.getString("ciphertextB64") ?: continue
                val iv = doc.getString("ivB64") ?: continue
                output.write(crypto.decryptBytes(cipher, iv, roomKey))
            }
            Result.success(output.toByteArray())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun markMessagesRead(chat: ChatThread, messages: List<ChatMessage>): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        return try {
            val unread = messages.filter { it.senderId != uid && !it.readByUids.contains(uid) }
            if (unread.isEmpty()) return Result.success(Unit)

            val batch = db.batch()
            unread.take(25).forEach { msg ->
                val newReaders = (msg.readByUids + uid).distinct().take(25)
                val newStatus = if (newReaders.size >= chat.memberUids.size) {
                    MessageStatus.READ.raw
                } else {
                    MessageStatus.DELIVERED.raw
                }
                val docRef = db.collection("chats").document(chat.id)
                    .collection("messages").document(msg.id)
                batch.update(
                    docRef,
                    mapOf(
                        "status" to newStatus,
                        "readByUids" to newReaders,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.update(
                db.collection("chats").document(chat.id),
                mapOf(
                    "readTimestamps.$uid" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "chats/${chat.id}/messages")
            Result.failure(e)
        }
    }

    suspend fun setTypingStatus(chatId: String, isTyping: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "chats/$chatId"
        return try {
            db.collection("chats").document(chatId).update(
                mapOf(
                    "typingBy.$uid" to isTyping,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    companion object {
        private const val MAX_ATTACHMENT_BYTES = 4 * 1024 * 1024
    }
}
