package com.example.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.Keep
import com.example.data.sync.BackupCryptoEngine
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-wrapped per-account 256-bit Data Encryption Key (DEK) envelope stored in
 * Firestore vault metadata (`users/{uid}/network_devices/_vault_meta`).
 * Contains ZERO plaintext key material and ZERO hardcoded APK secrets.
 */
@Keep
data class WrappedAccountDek(
    val version: Int = 2,
    val kdf: String = BackupCryptoEngine.KDF_ALGORITHM,
    val iterations: Int = 120_000,
    val saltBase64: String = "",
    val ivBase64: String = "",
    val wrappedKeyBase64: String = "",
    val keyFingerprintSha256: String = "",
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    fun toFirestoreMap(): Map<String, Any> = linkedMapOf(
        "version" to version,
        "kdf" to kdf,
        "iterations" to iterations,
        "saltBase64" to saltBase64,
        "ivBase64" to ivBase64,
        "wrappedKeyBase64" to wrappedKeyBase64,
        "keyFingerprintSha256" to keyFingerprintSha256,
        "updatedAtEpochMs" to updatedAtEpochMs
    )

    companion object {
        fun fromFirestoreMap(map: Map<String, Any?>?): WrappedAccountDek? {
            if (map == null) return null
            val salt = map["saltBase64"]?.toString()?.trim().orEmpty()
            val iv = map["ivBase64"]?.toString()?.trim().orEmpty()
            val wrapped = map["wrappedKeyBase64"]?.toString()?.trim().orEmpty()
            if (salt.isBlank() || iv.isBlank() || wrapped.isBlank()) return null
            return WrappedAccountDek(
                version = (map["version"] as? Number)?.toInt() ?: 2,
                kdf = map["kdf"]?.toString()?.ifBlank { BackupCryptoEngine.KDF_ALGORITHM }
                    ?: BackupCryptoEngine.KDF_ALGORITHM,
                iterations = (map["iterations"] as? Number)?.toInt()?.coerceAtLeast(10_000) ?: 120_000,
                saltBase64 = salt,
                ivBase64 = iv,
                wrappedKeyBase64 = wrapped,
                keyFingerprintSha256 = map["keyFingerprintSha256"]?.toString()?.trim().orEmpty(),
                updatedAtEpochMs = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
        }
    }
}

/**
 * Account-bound AES-256-GCM encryption for Network Device passwords synced to Firestore
 * and cloud backups.
 *
 * Dual-version architecture:
 * - **DCV2 (Preferred):** Uses a per-account cryptographically random 256-bit Data Encryption Key
 *   (DEK) generated via [SecureRandom] — ZERO static secrets inside the APK. The DEK is wrapped
 *   for cloud recovery using the user's passphrase via PBKDF2-HMAC-SHA256 + AES-256-GCM
 *   ([BackupCryptoEngine.deriveKey]), and can also be wrapped locally via Android Keystore.
 * - **DCV1 (Legacy read-compatible):** Preserved for backward-compatible decryption of existing
 *   cloud documents and automatic migration to DCV2 once a per-account DEK is active.
 *
 * Security invariants:
 * - Zero plaintext passwords are ever stored in Firestore or logs.
 * - Fresh 12-byte random IV per encryption and strict AES-GCM AAD binding to `(ownerUid, deviceId)`.
 * - All cached keys are wiped on sign-out / tenant switch via [clearKeyCache].
 */
object DeviceCloudPasswordCrypto {

    private const val PREFIX_V1 = "DCV1:"
    private const val PREFIX_V2 = "DCV2:"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val LEGACY_V1_KDF_ITERATIONS = 60_000
    private const val DEFAULT_WRAP_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val DEK_BYTES_LENGTH = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS_PREFIX = "sammikrotik_dcv2_"

    private val secureRandom = SecureRandom()
    private val v1KeyCache = ConcurrentHashMap<String, SecretKey>()
    private val v2DekCache = ConcurrentHashMap<String, SecretKey>()

    fun isCloudEncrypted(value: String?): Boolean {
        return isV2Encrypted(value) || isV1Encrypted(value)
    }

    fun isV2Encrypted(value: String?): Boolean {
        return !value.isNullOrBlank() && value.startsWith(PREFIX_V2)
    }

    fun isV1Encrypted(value: String?): Boolean {
        return !value.isNullOrBlank() && value.startsWith(PREFIX_V1)
    }

    /**
     * Generates a fresh 256-bit (32-byte) cryptographically random Data Encryption Key (DEK).
     */
    fun generateRandomAccountDek(): ByteArray {
        val dek = ByteArray(DEK_BYTES_LENGTH)
        secureRandom.nextBytes(dek)
        return dek
    }

    /**
     * Registers an unwrapped 256-bit DEK in memory for [ownerUid] so all subsequent
     * [encryptForAccount] calls automatically emit `DCV2:` ciphertexts.
     */
    fun registerAccountDek(ownerUid: String, dekBytes: ByteArray) {
        val cleanUid = ownerUid.trim()
        require(cleanUid.isNotBlank()) { "ownerUid must not be blank" }
        require(dekBytes.size == DEK_BYTES_LENGTH) { "DEK must be exactly 32 bytes (256 bits)" }
        v2DekCache[cleanUid] = SecretKeySpec(dekBytes.copyOf(), "AES")
    }

    fun hasActiveV2Dek(ownerUid: String): Boolean {
        val cleanUid = ownerUid.trim()
        return cleanUid.isNotBlank() && v2DekCache.containsKey(cleanUid)
    }

    fun getActiveV2DekFingerprint(ownerUid: String): String? {
        val key = v2DekCache[ownerUid.trim()] ?: return null
        return BackupCryptoEngine.sha256Hex(key.encoded)
    }

    /**
     * Wraps a random 256-bit [dekBytes] using the user's [passphrase] via PBKDF2-HMAC-SHA256
     * + AES-256-GCM (zero hardcoded APK secrets).
     */
    fun wrapAccountDekWithPassphrase(
        dekBytes: ByteArray,
        passphrase: String,
        ownerUid: String,
        iterations: Int = DEFAULT_WRAP_ITERATIONS
    ): WrappedAccountDek {
        val cleanUid = ownerUid.trim()
        require(cleanUid.isNotBlank()) { "ownerUid must not be blank" }
        require(dekBytes.size == DEK_BYTES_LENGTH) { "DEK must be 32 bytes" }
        require(passphrase.length >= 8) { "يجب ألا تقل عبارة المرور عن 8 أحرف" }

        val salt = BackupCryptoEngine.generateSalt()
        val iv = BackupCryptoEngine.generateIv()
        val kek = BackupCryptoEngine.deriveKey(passphrase, salt, iterations)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD("SamMikrotik:DEKWrapV2:$cleanUid".toByteArray(StandardCharsets.UTF_8))
        val wrapped = cipher.doFinal(dekBytes)

        val encoder = Base64.getEncoder()
        return WrappedAccountDek(
            version = 2,
            kdf = BackupCryptoEngine.KDF_ALGORITHM,
            iterations = iterations,
            saltBase64 = encoder.encodeToString(salt),
            ivBase64 = encoder.encodeToString(iv),
            wrappedKeyBase64 = encoder.encodeToString(wrapped),
            keyFingerprintSha256 = BackupCryptoEngine.sha256Hex(dekBytes),
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    /**
     * Unwraps a [WrappedAccountDek] with [passphrase] bound to [ownerUid].
     * Returns `null` on wrong passphrase, wrong UID, or ciphertext tampering.
     */
    fun unwrapAccountDekWithPassphrase(
        wrapped: WrappedAccountDek,
        passphrase: String,
        ownerUid: String
    ): ByteArray? {
        val cleanUid = ownerUid.trim()
        if (cleanUid.isBlank() || passphrase.length < 8) return null
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(wrapped.saltBase64)
            val iv = decoder.decode(wrapped.ivBase64)
            val cipherBytes = decoder.decode(wrapped.wrappedKeyBase64)
            val kek = BackupCryptoEngine.deriveKey(passphrase, salt, wrapped.iterations)

            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD("SamMikrotik:DEKWrapV2:$cleanUid".toByteArray(StandardCharsets.UTF_8))
            val dek = cipher.doFinal(cipherBytes)
            if (dek.size != DEK_BYTES_LENGTH) return null
            if (wrapped.keyFingerprintSha256.isNotBlank() &&
                BackupCryptoEngine.sha256Hex(dek) != wrapped.keyFingerprintSha256
            ) {
                return null
            }
            dek
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Wraps [dekBytes] locally using an Android Keystore AES-256-GCM key bound to [ownerUid].
     * Returns `null` cleanly when Android Keystore is unavailable (e.g., plain JVM/Robolectric tests).
     */
    fun wrapAccountDekWithKeystore(dekBytes: ByteArray, ownerUid: String): String? {
        val cleanUid = ownerUid.trim()
        if (cleanUid.isBlank() || dekBytes.size != DEK_BYTES_LENGTH) return null
        return try {
            val ksKey = getOrCreateKeystoreWrappingKey(cleanUid) ?: return null
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, ksKey)
            cipher.updateAAD("SamMikrotik:KSWrapV2:$cleanUid".toByteArray(StandardCharsets.UTF_8))
            val iv = cipher.iv
            val encrypted = cipher.doFinal(dekBytes)
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            Base64.getEncoder().encodeToString(combined)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Unwraps a locally Keystore-wrapped DEK blob for [ownerUid].
     */
    fun unwrapAccountDekWithKeystore(wrappedBase64: String?, ownerUid: String): ByteArray? {
        val cleanUid = ownerUid.trim()
        if (cleanUid.isBlank() || wrappedBase64.isNullOrBlank()) return null
        return try {
            val ksKey = loadKeystoreWrappingKey(cleanUid) ?: return null
            val combined = Base64.getDecoder().decode(wrappedBase64.trim())
            if (combined.size < 2 + GCM_IV_BYTES) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || combined.size <= 1 + ivLen + 16) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val encrypted = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, ksKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD("SamMikrotik:KSWrapV2:$cleanUid".toByteArray(StandardCharsets.UTF_8))
            val dek = cipher.doFinal(encrypted)
            if (dek.size == DEK_BYTES_LENGTH) dek else null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Encrypts [plainPassword] using `DCV2:` with the per-account random 256-bit DEK.
     * Uses [explicitDekBytes] if supplied, else looks up the active registered DEK for [ownerUid].
     * Returns empty string if no DEK is available.
     */
    fun encryptV2(
        plainPassword: String,
        ownerUid: String,
        deviceId: String = "",
        explicitDekBytes: ByteArray? = null
    ): String {
        val cleanUid = ownerUid.trim()
        if (plainPassword.isEmpty() || cleanUid.isBlank()) return ""
        if (isV2Encrypted(plainPassword)) return plainPassword
        val key: SecretKey = when {
            explicitDekBytes != null && explicitDekBytes.size == DEK_BYTES_LENGTH ->
                SecretKeySpec(explicitDekBytes, "AES")
            else -> v2DekCache[cleanUid] ?: return ""
        }
        return try {
            val iv = ByteArray(GCM_IV_BYTES)
            secureRandom.nextBytes(iv)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildV2Aad(cleanUid, deviceId))

            val cipherBytes = cipher.doFinal(plainPassword.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)

            PREFIX_V2 + Base64.getEncoder().encodeToString(combined)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Decrypts a `DCV2:` payload using [explicitDekBytes] or the registered V2 DEK for [ownerUid].
     */
    fun decryptV2(
        cipherPayload: String?,
        ownerUid: String,
        deviceId: String = "",
        explicitDekBytes: ByteArray? = null
    ): String {
        val cleanUid = ownerUid.trim()
        val payload = cipherPayload?.trim().orEmpty()
        if (payload.isEmpty() || cleanUid.isBlank() || !isV2Encrypted(payload)) return ""
        val key: SecretKey = when {
            explicitDekBytes != null && explicitDekBytes.size == DEK_BYTES_LENGTH ->
                SecretKeySpec(explicitDekBytes, "AES")
            else -> v2DekCache[cleanUid] ?: return ""
        }
        return try {
            val encoded = payload.removePrefix(PREFIX_V2)
            val combined = Base64.getDecoder().decode(encoded)
            if (combined.size <= GCM_IV_BYTES + 16) return ""

            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = combined.copyOfRange(GCM_IV_BYTES, combined.size)

            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildV2Aad(cleanUid, deviceId))

            val plainBytes = cipher.doFinal(cipherBytes)
            String(plainBytes, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Encrypts [plainPassword] for cloud storage bound strictly to [ownerUid] and [deviceId].
     *
     * Automatically emits **`DCV2:`** whenever a per-account random 256-bit DEK is registered
     * for [ownerUid] (zero static APK secrets). Falls back to backward-compatible `DCV1:` only
     * when no V2 DEK has been unlocked/registered yet for that account.
     */
    fun encryptForAccount(
        plainPassword: String,
        ownerUid: String,
        deviceId: String = ""
    ): String {
        val cleanUid = ownerUid.trim()
        if (plainPassword.isEmpty() || cleanUid.isBlank()) return ""
        if (isV2Encrypted(plainPassword)) return plainPassword
        if (v2DekCache.containsKey(cleanUid)) {
            val unwrappedPlain = if (isV1Encrypted(plainPassword)) {
                decryptV1Legacy(plainPassword, cleanUid, deviceId)
            } else {
                plainPassword
            }
            if (unwrappedPlain.isNotEmpty()) {
                val v2 = encryptV2(unwrappedPlain, cleanUid, deviceId)
                if (v2.isNotEmpty()) return v2
            }
        }
        if (isV1Encrypted(plainPassword)) return plainPassword
        return encryptV1Legacy(plainPassword, cleanUid, deviceId)
    }

    /**
     * Decrypts a `DCV2:` or legacy `DCV1:` cloud password payload strictly for [ownerUid] and [deviceId].
     * Returns empty string on blank input, non-encrypted input, wrong account UID, missing DEK, or tampering.
     */
    fun decryptForAccount(
        cipherPayload: String?,
        ownerUid: String,
        deviceId: String = ""
    ): String {
        val cleanUid = ownerUid.trim()
        val payload = cipherPayload?.trim().orEmpty()
        if (payload.isEmpty() || cleanUid.isBlank()) return ""
        return when {
            isV2Encrypted(payload) -> decryptV2(payload, cleanUid, deviceId)
            isV1Encrypted(payload) -> decryptV1Legacy(payload, cleanUid, deviceId)
            else -> ""
        }
    }

    /**
     * Migrates a legacy `DCV1:` ciphertext to `DCV2:` using the active V2 DEK (or [explicitDekBytes]).
     * Returns `null` if decryption fails or no V2 DEK is available.
     */
    fun migrateV1CiphertextToV2(
        v1CipherPayload: String?,
        ownerUid: String,
        deviceId: String = "",
        explicitDekBytes: ByteArray? = null
    ): String? {
        val cleanUid = ownerUid.trim()
        val payload = v1CipherPayload?.trim().orEmpty()
        if (cleanUid.isBlank() || !isV1Encrypted(payload)) return null
        val plain = decryptV1Legacy(payload, cleanUid, deviceId)
        if (plain.isEmpty()) return null
        val v2 = encryptV2(plain, cleanUid, deviceId, explicitDekBytes)
        return v2.takeIf { isV2Encrypted(it) }
    }

    fun clearKeyCache() {
        v1KeyCache.clear()
        v2DekCache.clear()
    }

    private fun encryptV1Legacy(
        plainPassword: String,
        cleanUid: String,
        deviceId: String
    ): String {
        return try {
            val key = deriveLegacyV1AccountKey(cleanUid)
            val iv = ByteArray(GCM_IV_BYTES)
            secureRandom.nextBytes(iv)

            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildV1Aad(cleanUid, deviceId))

            val cipherBytes = cipher.doFinal(plainPassword.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)

            PREFIX_V1 + Base64.getEncoder().encodeToString(combined)
        } catch (_: Exception) {
            ""
        }
    }

    private fun decryptV1Legacy(
        payload: String,
        cleanUid: String,
        deviceId: String
    ): String {
        return try {
            val encoded = payload.removePrefix(PREFIX_V1)
            val combined = Base64.getDecoder().decode(encoded)
            if (combined.size <= GCM_IV_BYTES + 16) return ""

            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = combined.copyOfRange(GCM_IV_BYTES, combined.size)

            val key = deriveLegacyV1AccountKey(cleanUid)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(buildV1Aad(cleanUid, deviceId))

            val plainBytes = cipher.doFinal(cipherBytes)
            String(plainBytes, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private fun deriveLegacyV1AccountKey(cleanUid: String): SecretKey {
        return v1KeyCache.computeIfAbsent(cleanUid) { uid ->
            val saltDigest = MessageDigest.getInstance("SHA-256")
                .digest("SamMikrotik:DeviceVault:Salt:v1:$uid".toByteArray(StandardCharsets.UTF_8))
            val secretChars = "SamMikrotik:DeviceVault:Key:v1:$uid".toCharArray()
            val spec = PBEKeySpec(secretChars, saltDigest, LEGACY_V1_KDF_ITERATIONS, KEY_LENGTH_BITS)
            try {
                val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
                val keyBytes = factory.generateSecret(spec).encoded
                SecretKeySpec(keyBytes, "AES")
            } finally {
                spec.clearPassword()
            }
        }
    }

    private fun keystoreAliasForUid(cleanUid: String): String {
        val hashPrefix = BackupCryptoEngine.sha256Hex(cleanUid).take(16)
        return "$KEYSTORE_ALIAS_PREFIX$hashPrefix"
    }

    private fun loadKeystoreWrappingKey(cleanUid: String): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
        val alias = keystoreAliasForUid(cleanUid)
        if (!ks.containsAlias(alias)) return null
        return ks.getKey(alias, null) as? SecretKey
    }

    private fun getOrCreateKeystoreWrappingKey(cleanUid: String): SecretKey? {
        val existing = loadKeystoreWrappingKey(cleanUid)
        if (existing != null) return existing
        val alias = keystoreAliasForUid(cleanUid)
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_LENGTH_BITS)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun buildV1Aad(cleanUid: String, deviceId: String): ByteArray {
        val normalizedId = deviceId.trim()
        return "SamMikrotik:DCV1:$cleanUid:$normalizedId".toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildV2Aad(cleanUid: String, deviceId: String): ByteArray {
        val normalizedId = deviceId.trim()
        return "SamMikrotik:DCV2:$cleanUid:$normalizedId".toByteArray(StandardCharsets.UTF_8)
    }
}
