package com.example.util

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PasswordCryptoV1ToV2MigrationTest {

    @Before
    fun setUp() {
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @After
    fun tearDown() {
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @Test
    fun `DCV2 random DEK passphrase wrap unwrap and V1 to V2 migration work securely`() {
        val ownerUid = "uid_crypto_owner_42"
        val deviceId = "dev_sector_5g_01"
        val secretPassword = "Ubnt#Strong!Pass2026"
        val userPassphrase = "MyNetworkVaultPassphrase!2026"

        // 1. Legacy DCV1 payload (no V2 DEK registered yet)
        val v1Cipher = DeviceCloudPasswordCrypto.encryptForAccount(secretPassword, ownerUid, deviceId)
        assertTrue(DeviceCloudPasswordCrypto.isV1Encrypted(v1Cipher))
        assertFalse(v1Cipher.contains(secretPassword))
        assertEquals(secretPassword, DeviceCloudPasswordCrypto.decryptForAccount(v1Cipher, ownerUid, deviceId))

        // 2. Generate random 256-bit DEK and wrap with user passphrase (zero hardcoded APK secrets)
        val dek = DeviceCloudPasswordCrypto.generateRandomAccountDek()
        assertEquals(32, dek.size)
        val wrapped = DeviceCloudPasswordCrypto.wrapAccountDekWithPassphrase(
            dekBytes = dek,
            passphrase = userPassphrase,
            ownerUid = ownerUid,
            iterations = 20_000
        )
        assertEquals(2, wrapped.version)
        assertTrue(wrapped.wrappedKeyBase64.isNotBlank())

        // Wrong passphrase or wrong UID must fail unwrapping
        assertNull(DeviceCloudPasswordCrypto.unwrapAccountDekWithPassphrase(wrapped, "WrongPassphrase99", ownerUid))
        assertNull(DeviceCloudPasswordCrypto.unwrapAccountDekWithPassphrase(wrapped, userPassphrase, "uid_other_attacker"))

        // Correct passphrase + UID unwraps exact 256-bit DEK
        val unwrappedDek = DeviceCloudPasswordCrypto.unwrapAccountDekWithPassphrase(wrapped, userPassphrase, ownerUid)
        assertNotNull(unwrappedDek)
        assertArrayEquals(dek, unwrappedDek)

        // 3. Register V2 DEK -> migrate V1 ciphertext to V2 and verify automatic DCV2 output
        DeviceCloudPasswordCrypto.registerAccountDek(ownerUid, unwrappedDek!!)
        assertTrue(DeviceCloudPasswordCrypto.hasActiveV2Dek(ownerUid))

        val migratedV2 = DeviceCloudPasswordCrypto.migrateV1CiphertextToV2(v1Cipher, ownerUid, deviceId)
        assertNotNull(migratedV2)
        assertTrue(DeviceCloudPasswordCrypto.isV2Encrypted(migratedV2))
        assertFalse(migratedV2!!.contains(secretPassword))
        assertEquals(secretPassword, DeviceCloudPasswordCrypto.decryptForAccount(migratedV2, ownerUid, deviceId))

        // Subsequent encryptForAccount automatically emits DCV2 with unique random IV each call
        val autoV2A = DeviceCloudPasswordCrypto.encryptForAccount(secretPassword, ownerUid, deviceId)
        val autoV2B = DeviceCloudPasswordCrypto.encryptForAccount(secretPassword, ownerUid, deviceId)
        assertTrue(DeviceCloudPasswordCrypto.isV2Encrypted(autoV2A))
        assertTrue(DeviceCloudPasswordCrypto.isV2Encrypted(autoV2B))
        assertNotEquals("Fresh random IV must produce distinct ciphertexts", autoV2A, autoV2B)
        assertEquals(secretPassword, DeviceCloudPasswordCrypto.decryptForAccount(autoV2A, ownerUid, deviceId))
        assertEquals(secretPassword, DeviceCloudPasswordCrypto.decryptForAccount(autoV2B, ownerUid, deviceId))

        // 4. Strict AAD binding: wrong UID, wrong deviceId, or tampered bytes must fail decryption
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(autoV2A, "uid_attacker", deviceId))
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(autoV2A, ownerUid, "different_device_id"))
        val tampered = autoV2A.dropLast(2) + "AA"
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(tampered, ownerUid, deviceId))

        // 5. After clearKeyCache(), DCV2 cannot decrypt until DEK is re-registered (proves no static secret)
        DeviceCloudPasswordCrypto.clearKeyCache()
        assertFalse(DeviceCloudPasswordCrypto.hasActiveV2Dek(ownerUid))
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(autoV2A, ownerUid, deviceId))

        // Re-register unwrapped DEK -> decrypts cleanly again
        DeviceCloudPasswordCrypto.registerAccountDek(ownerUid, dek)
        assertEquals(secretPassword, DeviceCloudPasswordCrypto.decryptForAccount(autoV2A, ownerUid, deviceId))
    }
}
