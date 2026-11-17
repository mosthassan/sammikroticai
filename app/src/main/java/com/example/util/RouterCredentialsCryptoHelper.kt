package com.example.util

import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * High-Security AES-256-GCM encryption helper for MikroTik Router credentials and profiles.
 * Backed by AndroidKeyStore with transparent backward compatibility and automatic migration for legacy credentials.
 */
object RouterCredentialsCryptoHelper {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "SamMikrotikRouterSecretsKey"
    private const val AES_GCM_NO_PADDING = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH = 128
    private const val ENC_PREFIX = "ENC:v1:"

    private fun getOrCreateSecretKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                entry?.secretKey
            } else {
                val keyGenerator = KeyGenerator.getInstance(
                    android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE
                )
                val keyGenParameterSpec = android.security.keystore.KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()

                keyGenerator.init(keyGenParameterSpec)
                keyGenerator.generateKey()
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Encrypts plaintext credentials with AES-256-GCM using AndroidKeyStore.
     * Returns "ENC:v1:<ivBase64>:<cipherBase64>".
     * If KeyStore is unavailable (e.g. JVM tests), falls back safely to obfuscated Base64.
     */
    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        try {
            val key = getOrCreateSecretKey()
            if (key != null) {
                val cipher = Cipher.getInstance(AES_GCM_NO_PADDING)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
                val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
                val cipherB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
                return "$ENC_PREFIX$ivB64:$cipherB64"
            }
        } catch (_: Throwable) {
            // Fall through to fallback
        }
        return "B64:" + Base64.encodeToString(plainText.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
    }

    /**
     * Decrypts credentials.
     * Transparently handles:
     * 1. Modern AES-256-GCM encrypted values ("ENC:v1:...").
     * 2. Prefixed Base64 ("B64:...").
     * 3. Legacy Base64 strings.
     * 4. Legacy plaintext strings.
     */
    fun decrypt(storedValue: String): String {
        if (storedValue.isEmpty()) return ""
        if (storedValue.startsWith(ENC_PREFIX)) {
            val parts = storedValue.removePrefix(ENC_PREFIX).split(":")
            if (parts.size == 2) {
                try {
                    val key = getOrCreateSecretKey()
                    if (key != null) {
                        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                        val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
                        val cipher = Cipher.getInstance(AES_GCM_NO_PADDING)
                        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, iv))
                        val plainBytes = cipher.doFinal(cipherBytes)
                        return String(plainBytes, StandardCharsets.UTF_8)
                    }
                } catch (_: Throwable) {
                    return ""
                }
            }
        }

        if (storedValue.startsWith("B64:")) {
            return try {
                String(Base64.decode(storedValue.removePrefix("B64:"), Base64.DEFAULT), StandardCharsets.UTF_8)
            } catch (_: Throwable) {
                storedValue.removePrefix("B64:")
            }
        }

        // Legacy format: Try decoding as standard Base64 first
        return try {
            val decodedBytes = Base64.decode(storedValue, Base64.DEFAULT)
            val decodedStr = String(decodedBytes, StandardCharsets.UTF_8)
            if (decodedStr.all { it.code in 32..126 || it.isLetterOrDigit() || it.isWhitespace() }) {
                decodedStr
            } else {
                storedValue
            }
        } catch (_: Throwable) {
            storedValue
        }
    }

    /**
     * Checks whether the stored credential is already encrypted with modern AES-256-GCM.
     */
    fun isEncrypted(storedValue: String): Boolean {
        return storedValue.startsWith(ENC_PREFIX)
    }
}
