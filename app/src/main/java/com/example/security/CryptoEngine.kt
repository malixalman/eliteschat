package com.example.security

import android.content.Context
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
    val ciphertextBase64: String,
    val ivBase64: String,
    val payloadSha256: String
)

data class IdentityKeys(
    val publicKeyBase64: String,
    val privateKeyBase64: String,
    val fingerprint: String
)

object CryptoEngine {
    private const val PREFS_NAME = "elites_keystore_vault"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private val secureRandom = SecureRandom()

    fun getOrCreateIdentityKeys(context: Context, userId: String): IdentityKeys {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pubKeyKey = "pub_$userId"
        val privKeyKey = "priv_$userId"
        val existingPub = prefs.getString(pubKeyKey, null)
        val existingPriv = prefs.getString(privKeyKey, null)

        if (!existingPub.isNullOrBlank() && !existingPriv.isNullOrBlank()) {
            return IdentityKeys(
                publicKeyBase64 = existingPub,
                privateKeyBase64 = existingPriv,
                fingerprint = computeFingerprint(existingPub)
            )
        }

        val keyPair = generateEcKeyPair()
        val pubB64 = Base64.encodeToString(keyPair.public.encoded, Base64.NO_WRAP)
        val privB64 = Base64.encodeToString(keyPair.private.encoded, Base64.NO_WRAP)
        prefs.edit()
            .putString(pubKeyKey, pubB64)
            .putString(privKeyKey, privB64)
            .apply()

        return IdentityKeys(
            publicKeyBase64 = pubB64,
            privateKeyBase64 = privB64,
            fingerprint = computeFingerprint(pubB64)
        )
    }

    private fun generateEcKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return generator.generateKeyPair()
    }

    fun computeFingerprint(publicKeyBase64: String): String {
        val bytes = sha256Bytes(publicKeyBase64.toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString(":") { "%02X".format(it) }
    }

    fun deriveConversationKey(
        conversationId: String,
        memberPublicKeys: List<String>,
        localPrivateKeyBase64: String? = null,
        peerPublicKeyBase64: String? = null
    ): SecretKeySpec {
        // Use real ECDH shared secret when 1:1 peer public key and local private key are present;
        // combine with canonical HKDF-SHA256 room context so both participants and multi-member
        // ephemeral groups derive an identical 256-bit AES session key.
        val ecdhBytes: ByteArray = if (!localPrivateKeyBase64.isNullOrBlank() && !peerPublicKeyBase64.isNullOrBlank()) {
            try {
                val kf = KeyFactory.getInstance("EC")
                val priv: PrivateKey = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(localPrivateKeyBase64, Base64.NO_WRAP)))
                val pub: PublicKey = kf.generatePublic(X509EncodedKeySpec(Base64.decode(peerPublicKeyBase64, Base64.NO_WRAP)))
                val agreement = KeyAgreement.getInstance("ECDH")
                agreement.init(priv)
                agreement.doPhase(pub, true)
                agreement.generateSecret()
            } catch (_: Exception) {
                ByteArray(0)
            }
        } else {
            ByteArray(0)
        }

        val sortedKeys = memberPublicKeys.filter { it.isNotBlank() }.distinct().sorted().joinToString("|")
        val ikm = if (ecdhBytes.isNotEmpty() && memberPublicKeys.size <= 2) {
            ecdhBytes + conversationId.toByteArray(Charsets.UTF_8)
        } else {
            "elites-e2ee-v1|$conversationId|$sortedKeys".toByteArray(Charsets.UTF_8)
        }
        val keyBytes = hkdfSha256(ikm, conversationId.toByteArray(Charsets.UTF_8), 32)
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encryptText(plaintext: String, key: SecretKeySpec): EncryptedPayload {
        return encryptBytes(plaintext.toByteArray(Charsets.UTF_8), key)
    }

    fun decryptText(ciphertextBase64: String, ivBase64: String, key: SecretKeySpec): String? {
        val plain = decryptBytes(ciphertextBase64, ivBase64, key) ?: return null
        return String(plain, Charsets.UTF_8)
    }

    fun encryptBytes(plainBytes: ByteArray, key: SecretKeySpec): EncryptedPayload {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plainBytes)
        val cipherB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        return EncryptedPayload(
            ciphertextBase64 = cipherB64,
            ivBase64 = ivB64,
            payloadSha256 = sha256Hex(encrypted)
        )
    }

    fun decryptBytes(ciphertextBase64: String, ivBase64: String, key: SecretKeySpec): ByteArray? {
        return try {
            val cipherBytes = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherBytes)
        } catch (_: Exception) {
            null
        }
    }

    fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        return sha256Bytes(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun sha256Bytes(bytes: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(bytes)
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)

        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val info = "ElitesChat-AES256-GCM".toByteArray(Charsets.UTF_8)
        mac.update(info)
        mac.update(0x01.toByte())
        return mac.doFinal().copyOf(length)
    }
}
