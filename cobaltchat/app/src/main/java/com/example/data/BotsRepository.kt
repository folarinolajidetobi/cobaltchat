package com.example.data

import android.content.Context
import com.example.R
import com.example.crypto.E2eeCryptoManager
import com.example.model.BotTriggerMode
import com.example.model.WebhookBot
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class WebhookDispatchResult(
    val statusCode: Int,
    val latencyMs: Long,
    val replyText: String,
    val rawBody: String,
    val requestPayload: String
)

class BotsRepository(
    private val db: FirebaseFirestore,
    private val crypto: E2eeCryptoManager,
    private val prefsStore: UserPreferencesStore
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        E2eeCryptoManager(context.applicationContext),
        UserPreferencesStore(context.applicationContext)
    )

    private val auth = Firebase.auth
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing bots.")
    }

    fun observeBots(userId: String): Flow<List<WebhookBot>> = flow {
        val uid = requireUserId()
        val path = "users/$userId/bots"
        emitAll(
            db.collection("users").document(userId).collection("bots")
                .snapshots()
                .map { snap ->
                    snap.toObjects(WebhookBot::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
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

    suspend fun createOrUpdateBot(
        existingId: String?,
        name: String,
        handle: String,
        description: String,
        avatarColorHex: String,
        triggerMode: BotTriggerMode,
        webhookUrl: String,
        signingSecret: String,
        commands: List<String>
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanName = name.trim().take(60)
        if (cleanName.isEmpty()) return Result.failure(IllegalArgumentException("Bot name is required"))
        val cleanHandle = handle.trim().let { if (it.startsWith("@")) it else "@$it" }.take(40)
        if (cleanHandle.length < 2) return Result.failure(IllegalArgumentException("Bot handle is required"))

        val cleanUrl = webhookUrl.trim().take(500)
        if (cleanUrl.isNotEmpty()) {
            val parsed = cleanUrl.toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("Webhook URL must be a valid http:// or https:// URL"))
            if (parsed.scheme != "https" && parsed.scheme != "http") {
                return Result.failure(IllegalArgumentException("Only http and https webhook URLs are allowed"))
            }
        }

        val cleanCommands = commands
            .map { it.trim().let { cmd -> if (cmd.startsWith("/")) cmd else "/$cmd" } }
            .filter { it.length > 1 }
            .distinct()
            .take(15)

        val colRef = db.collection("users").document(uid).collection("bots")
        val docRef = if (existingId.isNullOrBlank()) colRef.document() else colRef.document(existingId)
        val path = docRef.path

        return try {
            if (signingSecret.isNotBlank()) {
                prefsStore.saveBotSigningSecret(docRef.id, signingSecret.trim())
            }
            val hasSecret = !prefsStore.getBotSigningSecret(docRef.id).isNullOrBlank()

            if (existingId.isNullOrBlank()) {
                val payload = mapOf(
                    "userId" to uid,
                    "name" to cleanName,
                    "handle" to cleanHandle,
                    "description" to description.trim().take(240),
                    "avatarColorHex" to avatarColorHex.take(9).ifBlank { "#0066CC" },
                    "triggerMode" to triggerMode.raw,
                    "webhookUrl" to cleanUrl,
                    "hasSigningSecret" to hasSecret,
                    "commands" to cleanCommands,
                    "lastStatusCode" to 0L,
                    "lastLatencyMs" to 0L,
                    "lastResponsePreview" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val updates = mapOf(
                    "name" to cleanName,
                    "handle" to cleanHandle,
                    "description" to description.trim().take(240),
                    "avatarColorHex" to avatarColorHex.take(9).ifBlank { "#0066CC" },
                    "triggerMode" to triggerMode.raw,
                    "webhookUrl" to cleanUrl,
                    "hasSigningSecret" to hasSecret,
                    "commands" to cleanCommands,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
            }
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteBot(botId: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid/bots/$botId"
        return try {
            db.collection("users").document(uid).collection("bots").document(botId).delete().await()
            prefsStore.saveBotSigningSecret(botId, "")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun dispatchWebhook(
        bot: WebhookBot,
        chatId: String,
        command: String?,
        text: String,
        eventType: String = "message"
    ): Result<WebhookDispatchResult> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val parsedUrl = bot.webhookUrl.trim().toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("No valid webhook URL configured for ${bot.name}"))

        val payloadJson = JSONObject().apply {
            put("event", eventType)
            put("botId", bot.id)
            put("botHandle", bot.handle)
            put("chatId", chatId)
            put("senderUid", uid)
            put("command", command ?: JSONObject.NULL)
            put("text", text)
            put("timestampMs", System.currentTimeMillis())
        }.toString()

        val secret = prefsStore.getBotSigningSecret(bot.id)
        val startMs = System.currentTimeMillis()

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val requestBuilder = Request.Builder()
                    .url(parsedUrl)
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", "CobaltChat-Webhook/1.0")
                    .header("X-Cobalt-Event", eventType)

                if (!secret.isNullOrBlank()) {
                    requestBuilder.header("X-Cobalt-Signature", crypto.signWebhookPayload(secret, payloadJson))
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val bodyStr = response.body?.string().orEmpty()
                    val parsedReply = extractReplyFromResponse(bodyStr, response.code, bot.name)
                    WebhookDispatchResult(
                        statusCode = response.code,
                        latencyMs = latency,
                        replyText = parsedReply,
                        rawBody = bodyStr.take(1000),
                        requestPayload = payloadJson
                    )
                }
            }
        }

        result.onSuccess { dispatch ->
            runCatching {
                db.collection("users").document(uid).collection("bots").document(bot.id).update(
                    mapOf(
                        "lastStatusCode" to dispatch.statusCode.toLong(),
                        "lastLatencyMs" to dispatch.latencyMs,
                        "lastResponsePreview" to dispatch.rawBody.ifBlank { dispatch.replyText }.take(1000),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }

        return result
    }

    private fun extractReplyFromResponse(rawBody: String, statusCode: Int, botName: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) {
            return "Webhook delivered (HTTP $statusCode) with empty body."
        }
        return try {
            val json = JSONObject(trimmed)
            val candidate = listOf("replyText", "reply", "text", "message", "output", "response")
                .firstNotNullOfOrNull { key -> json.optString(key).takeIf { it.isNotBlank() } }
            candidate ?: "[$botName HTTP $statusCode]\n${trimmed.take(500)}"
        } catch (_: Exception) {
            "[$botName HTTP $statusCode]\n${trimmed.take(500)}"
        }
    }
}
