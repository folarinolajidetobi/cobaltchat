package com.example.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
    val ciphertextB64: String,
    val ivB64: String
)

class E2eeCryptoManager(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureRandom = SecureRandom()

    @Synchronized
    fun getOrCreateIdentityKeyPair(userId: String): KeyPair {
        val privKeyKey = "ecdh_priv_$userId"
        val pubKeyKey = "ecdh_pub_$userId"
        val existingPriv = prefs.getString(privKeyKey, null)
        val existingPub = prefs.getString(pubKeyKey, null)
        if (!existingPriv.isNullOrBlank() && !existingPub.isNullOrBlank()) {
            runCatching {
                val privBytes = decryptWithKeystore(existingPriv)
                val pubBytes = Base64.decode(existingPub, Base64.NO_WRAP)
                val kf = KeyFactory.getInstance("EC")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubBytes))
                return KeyPair(pub, priv)
            }
        }

        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        val kp = kpg.generateKeyPair()
        val encryptedPriv = encryptWithKeystore(kp.private.encoded)
        val pubB64 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        prefs.edit()
            .putString(privKeyKey, encryptedPriv)
            .putString(pubKeyKey, pubB64)
            .apply()
        return kp
    }

    fun getPublicKeyBase64(userId: String): String {
        val kp = getOrCreateIdentityKeyPair(userId)
        return Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
    }

    fun generateRandomRoomKey(): SecretKey {
        val kg = KeyGenerator.getInstance("AES")
        kg.init(256, secureRandom)
        return kg.generateKey()
    }

    fun deriveDirectSharedKey(myUserId: String, peerPublicKeyB64: String): SecretKey {
        val myPriv = getOrCreateIdentityKeyPair(myUserId).private
        val peerPubBytes = Base64.decode(peerPublicKeyB64, Base64.NO_WRAP)
        val peerPub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPubBytes))
        return deriveSharedAesKey(myPriv, peerPub)
    }

    fun deriveSharedAesKey(myPrivateKey: PrivateKey, peerPublicKey: PublicKey): SecretKey {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(myPrivateKey)
        ka.doPhase(peerPublicKey, true)
        val rawSecret = ka.generateSecret()
        val digest = MessageDigest.getInstance("SHA-256").digest(rawSecret)
        return SecretKeySpec(digest, "AES")
    }

    fun wrapRoomKeyForPeer(myUserId: String, peerPublicKeyB64: String, roomKey: SecretKey): String {
        val wrappingKey = deriveDirectSharedKey(myUserId, peerPublicKeyB64)
        val enc = encryptBytes(roomKey.encoded, wrappingKey)
        return "${enc.ivB64}:${enc.ciphertextB64}"
    }

    fun unwrapRoomKeyFromSender(myUserId: String, senderPublicKeyB64: String, wrappedPayload: String): SecretKey {
        val parts = wrappedPayload.split(":")
        require(parts.size == 2) { "Invalid wrapped key format" }
        val wrappingKey = deriveDirectSharedKey(myUserId, senderPublicKeyB64)
        val rawRoomKey = decryptBytes(parts[1], parts[0], wrappingKey)
        return SecretKeySpec(rawRoomKey, "AES")
    }

    fun encryptText(plaintext: String, key: SecretKey): EncryptedPayload {
        return encryptBytes(plaintext.toByteArray(Charsets.UTF_8), key)
    }

    fun decryptText(ciphertextB64: String, ivB64: String, key: SecretKey): String {
        val bytes = decryptBytes(ciphertextB64, ivB64, key)
        return String(bytes, Charsets.UTF_8)
    }

    fun encryptBytes(plainBytes: ByteArray, key: SecretKey): EncryptedPayload {
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainBytes)
        return EncryptedPayload(
            ciphertextB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP),
            ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        )
    }

    fun decryptBytes(ciphertextB64: String, ivB64: String, key: SecretKey): ByteArray {
        val iv = Base64.decode(ivB64, Base64.NO_WRAP)
        val cipherBytes = Base64.decode(ciphertextB64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(cipherBytes)
    }

    fun computeSafetyNumber(keyA: String, keyB: String): String {
        val sorted = listOf(keyA, keyB).sorted()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((sorted[0] + "|" + sorted[1]).toByteArray(Charsets.UTF_8))
        val digits = StringBuilder()
        for (i in 0 until 12) {
            val v = (digest[i].toInt() and 0xFF) % 100
            digits.append(String.format("%02d", v))
            if ((i + 1) % 3 == 0 && i < 11) digits.append(" ")
        }
        return digits.toString()
    }

    fun computeKeyFingerprint(publicKeyB64: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(publicKeyB64.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString(":") { "%02X".format(it) }
    }

    fun computeCallVerificationEmojis(callerPubB64: String, calleePubB64: String?): List<String> {
        val emojis = listOf("🌊", "🔐", "⚡", "🐋", "🛰️", "🧊", "🛡️", "💠", "🐬", "🧭", "🔑", "🌟", "⚓", "💎", "🐚", "🌀")
        val combined = listOfNotNull(callerPubB64, calleePubB64).sorted().joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(combined.toByteArray(Charsets.UTF_8))
        return (0 until 4).map { idx ->
            val byteVal = digest[idx].toInt() and 0xFF
            emojis[byteVal % emojis.size]
        }
    }

    fun signWebhookPayload(secret: String, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return "sha256=" + digest.joinToString("") { "%02x".format(it) }
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(MASTER_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun encryptWithKeystore(rawBytes: ByteArray): String {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val encB64 = Base64.encodeToString(cipher.doFinal(rawBytes), Base64.NO_WRAP)
        return "$ivB64:$encB64"
    }

    private fun decryptWithKeystore(stored: String): ByteArray {
        val parts = stored.split(":")
        require(parts.size == 2) { "Invalid keystore payload" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val enc = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(enc)
    }

    companion object {
        private const val PREFS_NAME = "cobalt_e2ee_keys"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val MASTER_KEY_ALIAS = "cobalt_e2ee_master_key"
        private const val AES_GCM = "AES/GCM/NoPadding"
    }
}
