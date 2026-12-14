package com.example.util

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Account-bound AES-256-GCM encryption for Network Device passwords synced to Firestore
 * and full cloud backups.
 *
 * Security properties:
 * - Zero plaintext passwords are ever stored in Firestore or cloud backups.
 * - Derives a 256-bit account key via PBKDF2WithHmacSHA256 bound strictly to the
 *   authenticated Firebase owner UID (`ownerUid`).
 * - Uses a fresh 12-byte cryptographically random IV per encryption and binds
 *   `(ownerUid, deviceId)` via AES-GCM Additional Authenticated Data (AAD),
 *   preventing cross-account decryption or ciphertext transplanting.
 * - Derived keys are cached in memory per UID for performance and cleared on sign-out
 *   or tenant switch via [clearKeyCache].
 */
object DeviceCloudPasswordCrypto {

    private const val PREFIX = "DCV1:"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 60_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()
    private val keyCache = ConcurrentHashMap<String, SecretKey>()

    fun isCloudEncrypted(value: String?): Boolean {
        return !value.isNullOrBlank() && value.startsWith(PREFIX)
    }

    /**
     * Encrypts [plainPassword] for cloud storage bound strictly to [ownerUid] and [deviceId].
     * Returns empty string if [plainPassword] or [ownerUid] is blank.
     */
    fun encryptForAccount(
        plainPassword: String,
        ownerUid: String,
        deviceId: String = ""
    ): String {
        val cleanUid = ownerUid.trim()
        if (plainPassword.isEmpty() || cleanUid.isBlank()) return ""
        if (isCloudEncrypted(plainPassword)) return plainPassword
        return try {
            val key = deriveAccountKey(cleanUid)
            val iv = ByteArray(GCM_IV_BYTES)
            secureRandom.nextBytes(iv)

            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildAad(cleanUid, deviceId))

            val cipherBytes = cipher.doFinal(plainPassword.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)

            PREFIX + Base64.getEncoder().encodeToString(combined)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Decrypts a [PREFIX]-tagged cloud password payload strictly for [ownerUid] and [deviceId].
     * Returns empty string on blank input, non-encrypted input, wrong account UID, or tampering.
     */
    fun decryptForAccount(
        cipherPayload: String?,
        ownerUid: String,
        deviceId: String = ""
    ): String {
        val cleanUid = ownerUid.trim()
        val payload = cipherPayload?.trim().orEmpty()
        if (payload.isEmpty() || cleanUid.isBlank() || !isCloudEncrypted(payload)) return ""
        return try {
            val encoded = payload.removePrefix(PREFIX)
            val combined = Base64.getDecoder().decode(encoded)
            if (combined.size <= GCM_IV_BYTES + 16) return ""

            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = combined.copyOfRange(GCM_IV_BYTES, combined.size)

            val key = deriveAccountKey(cleanUid)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildAad(cleanUid, deviceId))

            val plainBytes = cipher.doFinal(cipherBytes)
            String(plainBytes, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    fun clearKeyCache() {
        keyCache.clear()
    }

    private fun deriveAccountKey(cleanUid: String): SecretKey {
        return keyCache.computeIfAbsent(cleanUid) { uid ->
            val saltDigest = MessageDigest.getInstance("SHA-256")
                .digest("SamMikrotik:DeviceVault:Salt:v1:$uid".toByteArray(StandardCharsets.UTF_8))
            val secretChars = "SamMikrotik:DeviceVault:Key:v1:$uid".toCharArray()
            val spec = PBEKeySpec(secretChars, saltDigest, KDF_ITERATIONS, KEY_LENGTH_BITS)
            try {
                val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
                val keyBytes = factory.generateSecret(spec).encoded
                SecretKeySpec(keyBytes, "AES")
            } finally {
                spec.clearPassword()
            }
        }
    }

    private fun buildAad(cleanUid: String, deviceId: String): ByteArray {
        val normalizedId = deviceId.trim()
        return "SamMikrotik:DCV1:$cleanUid:$normalizedId".toByteArray(StandardCharsets.UTF_8)
    }
}
