package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.network.RouterBackupScriptBuilder
import com.example.data.network.RouterConfigurationBackup
import com.example.data.sync.CloudResult
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.usecase.BackupRestoreUseCase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouterCloudBackupUnitTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    private class OwnerScopedRouterBackupAdapter(
        var authUid: String?
    ) : FirestoreAdapter {
        val docs = mutableMapOf<String, Map<String, Any?>>()

        override fun isAvailable(): Boolean = true
        override fun isAuthRequired(): Boolean = true
        override fun currentAuthUid(): String? = authUid

        private fun checkOwnerRule(path: String) {
            val segments = path.trim('/').split("/").filter { it.isNotBlank() }
            if (segments.size >= 3 && segments[0] == "users" && segments[2] == "router_backups") {
                val targetUid = segments[1]
                if (authUid.isNullOrBlank() || authUid != targetUid) {
                    throw SecurityException("PERMISSION_DENIED: owner-only router_backups rule failed for $path")
                }
            } else {
                throw SecurityException("PERMISSION_DENIED: unexpected path $path")
            }
        }

        override suspend fun get(path: String): Map<String, Any?>? {
            return when (val res = getResult(path)) {
                is CloudResult.Found -> res.value
                else -> null
            }
        }

        override suspend fun getResult(path: String): CloudResult<Map<String, Any?>> {
            return try {
                checkOwnerRule(path)
                val found = docs[path.trim('/')]
                if (found != null) CloudResult.Found(found) else CloudResult.NotFound
            } catch (_: SecurityException) {
                CloudResult.PermissionDenied
            }
        }

        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            checkOwnerRule(path)
            val clean = path.trim('/')
            docs[clean] = if (merge && docs[clean] != null) docs[clean].orEmpty() + data else data.toMap()
        }

        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            checkOwnerRule(collectionPath)
            val prefix = "${collectionPath.trim('/')}/"
            return docs.entries
                .filter { (k, _) -> k.startsWith(prefix) && !k.removePrefix(prefix).contains("/") }
                .map { (k, v) -> k.removePrefix(prefix) to v }
        }

        override suspend fun queryCollection(collectionPath: String, field: String, value: Any): List<Map<String, Any?>> =
            emptyList()

        override suspend fun queryCollectionGroup(collectionId: String, field: String, value: Any): List<Map<String, Any?>> =
            emptyList()
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `buildRscBackupScript generates import-ready RouterOS config including hotspot profiles and vouchers`() {
        val script = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "Talqa-Core-RB1100",
            boardName = "RB1100AHx4",
            routerOsVersion = "7.14.2",
            host = "192.168.88.1",
            timestampEpochMs = 1_732_000_000_000L,
            bridges = listOf(mapOf("name" to "bridge-hotspot", "protocol-mode" to "rstp")),
            ipPools = listOf(mapOf("name" to "hs-pool-1", "ranges" to "10.10.0.2-10.10.3.254")),
            hotspotUserProfiles = listOf(
                mapOf("name" to "profile-200", "rate-limit" to "2M/2M", "shared-users" to "1")
            ),
            hotspotUsers = listOf(
                mapOf("name" to "88441122", "password" to "", "profile" to "profile-200", "limit-uptime" to "2h", "comment" to "batch-nov"),
                mapOf("name" to "88441123", "password" to "9911", "profile" to "profile-200", "limit-bytes-total" to "524288000")
            )
        )

        assertTrue(script.contains("# Identity        : Talqa-Core-RB1100"))
        assertTrue(script.contains("# Board / Model   : RB1100AHx4"))
        assertTrue(script.contains("# RouterOS Version: 7.14.2"))
        assertTrue(script.contains("/system identity set name=\"Talqa-Core-RB1100\""))
        assertTrue(script.contains("/ip hotspot user profile"))
        assertTrue(script.contains("name=\"profile-200\""))
        assertTrue(script.contains("/ip hotspot user"))
        assertTrue(script.contains("name=\"88441122\""))
        assertTrue(script.contains("name=\"88441123\" password=\"9911\""))
    }

    @Test
    fun `encrypted router cloud backup enforces Overwrite-Latest, safe failure preservation, decryption, and owner-only isolation`() = runBlocking {
        val ownerUid = "OWNER_UID_9001"
        val intruderUid = "INTRUDER_UID_9999"
        val routerId = "rb1100_main"
        val adapter = OwnerScopedRouterBackupAdapter(authUid = ownerUid)
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        // 1. First backup (v1)
        val rscV1 = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "Talqa-Core",
            boardName = "RB1100AHx4",
            routerOsVersion = "7.14.2",
            host = "192.168.88.1",
            timestampEpochMs = 1_732_000_000_000L,
            hotspotUsers = listOf(mapOf("name" to "VOUCHER_V1_001", "profile" to "200"))
        )
        val backupV1 = RouterConfigurationBackup(
            identity = "Talqa-Core",
            boardName = "RB1100AHx4",
            routerOsVersion = "7.14.2",
            host = "192.168.88.1",
            timestampEpochMs = 1_732_000_000_000L,
            hotspotUsersCount = 1,
            hotspotProfilesCount = 1,
            rscScript = rscV1,
            sizeBytes = rscV1.toByteArray(Charsets.UTF_8).size
        )

        val uploadV1 = syncManager.uploadRouterConfigurationBackupOverwriteLatest(
            uid = ownerUid,
            routerId = routerId,
            backup = backupV1,
            userEmail = "owner@talqanet.com"
        )
        assertTrue("First upload must succeed: ${uploadV1.exceptionOrNull()?.message}", uploadV1.isSuccess)
        assertEquals(1, adapter.docs.size)

        // Ensure ciphertext is stored and plaintext voucher code NEVER leaks in Firestore document
        val storedDocV1 = adapter.docs["users/$ownerUid/router_backups/$routerId"]
        assertNotNull(storedDocV1)
        assertEquals(true, storedDocV1?.get("isEncrypted"))
        assertFalse(
            "Plaintext voucher code must NOT appear in encrypted payload",
            storedDocV1?.get("payloadBase64")?.toString().orEmpty().contains("VOUCHER_V1_001")
        )

        // 2. Failed/empty backup must NOT overwrite existing cloud backup
        val emptyBackup = backupV1.copy(rscScript = "", sizeBytes = 0)
        val failedUpload = syncManager.uploadRouterConfigurationBackupOverwriteLatest(
            uid = ownerUid,
            routerId = routerId,
            backup = emptyBackup,
            userEmail = "owner@talqanet.com"
        )
        assertTrue("Empty backup must fail before touching Firestore", failedUpload.isFailure)
        val afterFailedDownload = syncManager.downloadAndDecryptRouterBackup(
            uid = ownerUid,
            routerId = routerId,
            userEmail = "owner@talqanet.com"
        )
        assertTrue(afterFailedDownload.isSuccess)
        assertEquals(rscV1, afterFailedDownload.getOrThrow().rscScript)

        // 3. Second valid backup (v2) strictly overwrites v1 at the exact same document path (no accumulation)
        val rscV2 = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "Talqa-Core",
            boardName = "RB1100AHx4",
            routerOsVersion = "7.15.0",
            host = "192.168.88.1",
            timestampEpochMs = 1_732_100_000_000L,
            hotspotUsers = listOf(
                mapOf("name" to "VOUCHER_V2_001", "profile" to "500"),
                mapOf("name" to "VOUCHER_V2_002", "profile" to "500")
            )
        )
        val backupV2 = backupV1.copy(
            routerOsVersion = "7.15.0",
            timestampEpochMs = 1_732_100_000_000L,
            hotspotUsersCount = 2,
            rscScript = rscV2,
            sizeBytes = rscV2.toByteArray(Charsets.UTF_8).size
        )

        val uploadV2 = syncManager.uploadRouterConfigurationBackupOverwriteLatest(
            uid = ownerUid,
            routerId = routerId,
            backup = backupV2,
            userEmail = "owner@talqanet.com"
        )
        assertTrue("Second upload must succeed", uploadV2.isSuccess)
        assertEquals("Overwrite-Latest must keep strictly 1 document per router", 1, adapter.docs.size)

        // 4. Download & decrypt returns v2 script intact with verified SHA-256
        val restoredV2 = syncManager.downloadAndDecryptRouterBackup(
            uid = ownerUid,
            routerId = routerId,
            userEmail = "owner@talqanet.com"
        )
        assertTrue("Decryption must succeed: ${restoredV2.exceptionOrNull()?.message}", restoredV2.isSuccess)
        assertEquals(rscV2, restoredV2.getOrThrow().rscScript)
        assertEquals(2, restoredV2.getOrThrow().meta.hotspotUsersCount)
        assertEquals("7.15.0", restoredV2.getOrThrow().meta.routerOsVersion)

        // 5. Intruder (another authenticated UID) is strictly denied reading or overwriting owner's router backup
        adapter.authUid = intruderUid
        val intruderDownload = syncManager.downloadAndDecryptRouterBackup(
            uid = ownerUid,
            routerId = routerId,
            userEmail = "owner@talqanet.com"
        )
        assertTrue("Intruder must be denied reading owner's router backup", intruderDownload.isFailure)

        val intruderOverwrite = syncManager.uploadRouterConfigurationBackupOverwriteLatest(
            uid = ownerUid,
            routerId = routerId,
            backup = backupV1,
            userEmail = "intruder@evil.com"
        )
        assertTrue("Intruder must be denied overwriting owner's router backup", intruderOverwrite.isFailure)

        // 6. Verify firestore.rules explicitly defines owner-only rule for users/{userId}/router_backups/{routerId}
        val rulesFile = File("../firestore.rules").takeIf { it.exists() } ?: File("firestore.rules")
        if (rulesFile.exists()) {
            val rulesText = rulesFile.readText()
            assertTrue(
                "firestore.rules must explicitly guard users/{userId}/router_backups/{routerId}",
                rulesText.contains("match /users/{userId}/router_backups/{routerId}") &&
                    rulesText.contains("allow read, write: if signedIn() && request.auth.uid == userId;")
            )
        }
    }
}
