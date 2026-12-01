package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.os.Build
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class KeystoreManager(private val context: Context) {

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @Volatile
    private var robolectricSessionHmacKey: ByteArray? = null

    private fun isRobolectricRuntime(): Boolean {
        return try {
            Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as KeyStore.SecretKeyEntry
        return entry.secretKey
    }

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encryption = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        // Combine IV (12 bytes) and ciphertext
        val combined = ByteArray(iv.size + encryption.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encryption, 0, combined, iv.size, encryption.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decrypt(cipherTextBase64: String): String {
        if (cipherTextBase64.isEmpty()) return ""
        return try {
            val combined = Base64.decode(cipherTextBase64, Base64.NO_WRAP)
            if (combined.size < 12) return ""
            val iv = combined.copyOfRange(0, 12)
            val cipherText = combined.copyOfRange(12, combined.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(128, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
            val decryptedBytes = cipher.doFinal(cipherText)
            String(decryptedBytes, Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    fun storeApiKey(providerId: String, apiKey: String) {
        val encrypted = encrypt(apiKey)
        prefs.edit().putString("key_$providerId", encrypted).apply()
    }

    fun getApiKey(providerId: String): String {
        val encrypted = prefs.getString("key_$providerId", null) ?: return ""
        return decrypt(encrypted)
    }

    fun hasApiKey(providerId: String): Boolean {
        return getApiKey(providerId).isNotBlank()
    }

    fun getMaskedApiKey(providerId: String): String {
        val key = getApiKey(providerId)
        if (key.isBlank()) return "Not configured"
        return if (key.length > 8) {
            "${key.take(4)}...${key.takeLast(4)}"
        } else {
            "********"
        }
    }

    /**
     * Computes an HMAC-SHA256 integrity tag over [payload] using a 256-bit random secret
     * wrapped by AndroidKeyStore (AES-256-GCM). Fails closed on real devices if Keystore fails.
     */
    fun computeIntegrityHmac(payload: String): String {
        val secretBytes = getOrCreateIntegrityHmacKeyBytes()
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secretBytes, "HmacSHA256"))
        val digest = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyIntegrityHmac(payload: String, expectedTag: String): Boolean {
        if (expectedTag.isBlank()) return false
        return try {
            val actual = computeIntegrityHmac(payload).toByteArray(Charsets.UTF_8)
            val expected = expectedTag.lowercase().toByteArray(Charsets.UTF_8)
            MessageDigest.isEqual(actual, expected)
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized
    private fun getOrCreateIntegrityHmacKeyBytes(): ByteArray {
        val stored = prefs.getString(INTEGRITY_HMAC_PREF_KEY, null)
        return try {
            if (!stored.isNullOrBlank()) {
                val decodedHex = decrypt(stored)
                val parsed = hexToBytes(decodedHex)
                if (parsed.size == 32) return parsed
            }
            val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val encrypted = encrypt(fresh.joinToString("") { "%02x".format(it) })
            prefs.edit().putString(INTEGRITY_HMAC_PREF_KEY, encrypted).apply()
            fresh
        } catch (e: Throwable) {
            // Robolectric JVM tests may not provide AndroidKeyStore; isolate ephemeral test key strictly to Robolectric.
            if (isRobolectricRuntime()) {
                val existingB64 = prefs.getString(ROBOLECTRIC_TEST_HMAC_KEY, null)
                if (!existingB64.isNullOrBlank()) {
                    val decoded = Base64.decode(existingB64, Base64.NO_WRAP)
                    if (decoded.size == 32) return decoded
                }
                val inMem = robolectricSessionHmacKey
                if (inMem != null && inMem.size == 32) return inMem
                val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
                robolectricSessionHmacKey = fresh
                prefs.edit().putString(ROBOLECTRIC_TEST_HMAC_KEY, Base64.encodeToString(fresh, Base64.NO_WRAP)).apply()
                fresh
            } else {
                throw SecurityException("Hardware-backed Keystore integrity key unavailable: ${e.message}", e)
            }
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        if (hex.length % 2 != 0) return ByteArray(0)
        return try {
            ByteArray(hex.length / 2) { idx ->
                hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        } catch (_: Exception) {
            ByteArray(0)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "MOUSE_ENCRYPTION_KEY"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "mouse_secure_storage"
        private const val INTEGRITY_HMAC_PREF_KEY = "core_integrity_hmac_wrapped"
        private const val ROBOLECTRIC_TEST_HMAC_KEY = "robolectric_integrity_hmac_test_only"
    }
}
