package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.PosOrderMessage
import com.example.data.auth.PosPortalDocumentDto
import com.example.data.auth.PosPortalDocumentItemDto
import com.example.data.auth.PosPortalPackageDto
import com.example.data.auth.PosPortalSnapshot
import com.example.data.auth.PosPortalSnapshotPackager
import com.example.data.auth.PosPortalStatementLineDto
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.RestockOrderStatus
import com.example.data.local.AppDatabase
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.usecase.BackupRestoreUseCase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PosOrderReplyAndDocumentDetailTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    private class InMemoryFirestoreAdapter : FirestoreAdapter {
        val docs = mutableMapOf<String, Map<String, Any?>>()

        override fun isAvailable(): Boolean = true

        override suspend fun get(path: String): Map<String, Any?>? = docs[path]

        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            if (merge && docs.containsKey(path)) {
                val merged = docs[path]!!.toMutableMap()
                merged.putAll(data)
                docs[path] = merged
            } else {
                docs[path] = data
            }
        }

        override suspend fun delete(path: String) {
            docs.remove(path)
        }

        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            val prefix = collectionPath.trimEnd('/') + "/"
            return docs.entries
                .filter { (k, _) -> k.startsWith(prefix) && !k.removePrefix(prefix).contains("/") }
                .map { (k, v) -> k.removePrefix(prefix) to v }
        }

        override suspend fun queryCollectionGroup(collectionId: String, field: String, value: Any): List<Map<String, Any?>> {
            return docs.entries
                .filter { (path, data) -> path.contains("/$collectionId/") && data[field] == value }
                .map { it.value }
        }

        override suspend fun queryCollection(collectionPath: String, field: String, value: Any): List<Map<String, Any?>> {
            val prefix = collectionPath.trimEnd('/') + "/"
            return docs.entries
                .filter { (k, data) ->
                    k.startsWith(prefix) && !k.removePrefix(prefix).contains("/") && data[field] == value
                }
                .map { it.value }
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_cloud_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `portal document items, treasury, settlement, and fx rate survive map json and archive round trips`() {
        val salesDoc = PosPortalDocumentDto(
            docId = "INV-101",
            docType = "SALES_INVOICE",
            docNumber = 96L,
            docDateEpochDay = 20500L,
            currency = "SAR",
            totalOrigMinor = 15000L,
            totalBaseMinor = 6290000L,
            status = "POSTED",
            memo = "دفعة بقالة شارع الحلاقين",
            exchangeRateMicros = 419_333_333L,
            items = listOf(
                PosPortalDocumentItemDto("كرت 200 ريال", quantity = 100, unitPriceMinor = 18000L, totalMinor = 1800000L),
                PosPortalDocumentItemDto("كرت 500 ريال", quantity = 90, unitPriceMinor = 49889L, totalMinor = 4490000L)
            ),
            settledBaseMinor = 2000000L,
            treasuryName = "",
            allocationNote = "آجل (متبقي 42,900)"
        )
        val receiptDoc = PosPortalDocumentDto(
            docId = "RCV-202",
            docType = "RECEIPT_VOUCHER",
            docNumber = 18L,
            docDateEpochDay = 20501L,
            currency = "YER",
            totalOrigMinor = 2000000L,
            totalBaseMinor = 2000000L,
            status = "POSTED",
            memo = "تسديد دفعة نقدية",
            exchangeRateMicros = 1_000_000L,
            items = emptyList(),
            settledBaseMinor = 2000000L,
            treasuryName = "الصندوق الرئيسي (ريال يمني)",
            allocationNote = "مخصص لفاتورة #96 (20,000)"
        )

        // 1. Map round-trip
        val restoredSales = PosPortalDocumentDto.fromMap(salesDoc.toMap())!!
        assertEquals(2, restoredSales.items.size)
        assertEquals("كرت 200 ريال", restoredSales.items[0].description)
        assertEquals(100, restoredSales.items[0].quantity)
        assertEquals(1800000L, restoredSales.items[0].totalMinor)
        assertEquals(419_333_333L, restoredSales.exchangeRateMicros)
        assertEquals(2000000L, restoredSales.settledBaseMinor)
        assertEquals("آجل (متبقي 42,900)", restoredSales.allocationNote)

        val restoredReceipt = PosPortalDocumentDto.fromMap(receiptDoc.toMap())!!
        assertEquals("الصندوق الرئيسي (ريال يمني)", restoredReceipt.treasuryName)
        assertEquals("مخصص لفاتورة #96 (20,000)", restoredReceipt.allocationNote)

        // 2. Packager + archive + JSON offline cache round-trip
        val packaged = PosPortalSnapshotPackager.packageFullHistory(
            networkId = "NET_1",
            networkName = "شبكة النور",
            partyId = "POS_1",
            partyName = "بقالة السلام",
            closingBalanceMinor = 4290000L,
            totalDebitMinor = 6290000L,
            totalCreditMinor = 2000000L,
            allStatementLinesChronological = listOf(
                PosPortalStatementLineDto("E1", "INV-101", 20500L, "SALES_INVOICE", 96L, "فاتورة", 6290000L, 0L, 15000L, "SAR", 6290000L),
                PosPortalStatementLineDto("E2", "RCV-202", 20501L, "RECEIPT_VOUCHER", 18L, "قبض", 0L, 2000000L, 2000000L, "YER", 4290000L)
            ),
            allDocumentsNewestFirst = listOf(receiptDoc, salesDoc),
            packages = listOf(PosPortalPackageDto("P1", "كرت 200", 20000L)),
            docsPageSize = 1
        )
        assertEquals(1, packaged.latest.documents.size)
        assertEquals(1, packaged.archivePages.size)
        val merged = packaged.latest.mergeArchivePage(packaged.archivePages[0])
        val fromJson = PosPortalSnapshot.fromJson(merged.toJson())!!
        val jsonSales = fromJson.documents.first { it.docId == "INV-101" }
        val jsonReceipt = fromJson.documents.first { it.docId == "RCV-202" }
        assertEquals(2, jsonSales.items.size)
        assertEquals(419_333_333L, jsonSales.exchangeRateMicros)
        assertEquals(2000000L, jsonSales.settledBaseMinor)
        assertEquals("الصندوق الرئيسي (ريال يمني)", jsonReceipt.treasuryName)
    }

    @Test
    fun `legacy portal document map and json without detail fields default safely`() {
        val legacyMap = mapOf(
            "docId" to "DOC-LEGACY-1",
            "docType" to "SALES_INVOICE",
            "docNumber" to 12L,
            "docDateEpochDay" to 20100L,
            "currency" to "YER",
            "totalOrigMinor" to 50000L,
            "totalBaseMinor" to 50000L,
            "status" to "POSTED",
            "memo" to "مستند قديم"
        )
        val fromMap = PosPortalDocumentDto.fromMap(legacyMap)!!
        assertEquals(1_000_000L, fromMap.exchangeRateMicros)
        assertTrue(fromMap.items.isEmpty())
        assertEquals(0L, fromMap.settledBaseMinor)
        assertEquals("", fromMap.treasuryName)
        assertEquals("", fromMap.allocationNote)

        val legacySnapshotJson = JSONObject().apply {
            put("networkId", "NET_LEGACY")
            put("partyId", "POS_LEGACY")
            put("documents", JSONArray().apply {
                put(JSONObject().apply {
                    put("docId", "DOC-LEGACY-2")
                    put("docType", "RECEIPT_VOUCHER")
                    put("docNumber", 3L)
                    put("docDateEpochDay", 20102L)
                    put("totalOrigMinor", 10000L)
                    put("totalBaseMinor", 10000L)
                })
            })
        }
        val restored = PosPortalSnapshot.fromJson(legacySnapshotJson)!!
        assertEquals(1, restored.documents.size)
        assertEquals(1_000_000L, restored.documents[0].exchangeRateMicros)
        assertTrue(restored.documents[0].items.isEmpty())
        assertEquals("", restored.documents[0].treasuryName)
    }

    @Test
    fun `restock order supports threaded bidirectional replies, legacy fallback, and non-destructive merge`() = runBlocking {
        val authManager = AuthManager(context)
        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        val created = authManager.createPosRestockOrder(
            partyId = "POS_99",
            partyName = "بقالة السعادة",
            items = listOf(PosRestockOrderItem("P200", "كرت 200", 18000L, 50)),
            note = "مطلوب التوصيل صباحاً",
            networkId = "NET_TEST",
            orderId = "ORD-MSG-01",
            createdAtEpochMs = 1_700_000_000_000L,
            assignedAgentId = "AGT-01",
            senderRole = AppUserRole.POS_MERCHANT,
            senderUid = null
        )

        // 1. Owner/Agent sends a reply with status update -> PREPARING
        val afterAdminReply = authManager.addPosRestockOrderMessage(
            orderId = created.orderId,
            senderRole = AppUserRole.DISTRIBUTOR_AGENT,
            senderName = "الوكيل أحمد",
            messageText = "سيتم تجهيز الكروت وإرسالها غداً الساعة 9 صباحاً",
            isAdminResponder = true,
            newStatus = RestockOrderStatus.PREPARING,
            createdAtEpochMs = 1_700_000_010_000L
        )
        assertNotNull(afterAdminReply)
        assertEquals(RestockOrderStatus.PREPARING, afterAdminReply!!.status)
        assertEquals("سيتم تجهيز الكروت وإرسالها غداً الساعة 9 صباحاً", afterAdminReply.adminReply)
        assertEquals("الوكيل أحمد", afterAdminReply.adminReplyBy)
        assertEquals(1, afterAdminReply.messages.size)
        assertEquals(1, afterAdminReply.effectiveMessages().size)

        // 2. POS Merchant sends a follow-up message -> does not overwrite adminReply, captures senderUid
        val afterPosFollowUp = authManager.addPosRestockOrderMessage(
            orderId = created.orderId,
            senderRole = AppUserRole.POS_MERCHANT,
            senderName = "بقالة السعادة",
            messageText = "شكراً لك، نحتاج إضافة ربطة كروت 500 إن توفرت",
            isAdminResponder = false,
            newStatus = null,
            senderUid = "uid_pos_99",
            createdAtEpochMs = 1_700_000_020_000L
        )!!
        assertEquals(RestockOrderStatus.PREPARING, afterPosFollowUp.status)
        assertEquals("uid_pos_99", afterPosFollowUp.senderUid)
        assertEquals("سيتم تجهيز الكروت وإرسالها غداً الساعة 9 صباحاً", afterPosFollowUp.adminReply)
        assertEquals(2, afterPosFollowUp.effectiveMessages().size)

        // 3. Round-trip Map & JSON serialization preserves message thread
        val fromMap = PosRestockOrder.fromMap(afterPosFollowUp.toMap())!!
        val fromJson = PosRestockOrder.fromJson(afterPosFollowUp.toJson())!!
        assertEquals(2, fromMap.effectiveMessages().size)
        assertEquals(2, fromJson.effectiveMessages().size)
        assertEquals("الوكيل أحمد", fromJson.effectiveMessages()[0].senderName)
        assertEquals(AppUserRole.POS_MERCHANT, fromMap.effectiveMessages()[1].senderRole)

        // 4. Concurrent local vs remote merge retains messages from both sides
        assertTrue(syncManager.syncPosRestockOrderToCloud("NET_TEST", afterPosFollowUp).isSuccess)
        val remoteWithOwnerNote = afterAdminReply.copy(
            status = RestockOrderStatus.FULFILLED,
            updatedAtEpochMs = 1_700_000_030_000L,
            messages = afterAdminReply.messages + PosOrderMessage(
                messageId = "MSG-REMOTE-OWNER",
                senderRole = AppUserRole.NETWORK_OWNER,
                senderName = "مالك الشبكة",
                text = "تم تسليم الدفعة للمندوب",
                createdAtEpochMs = 1_700_000_030_000L
            )
        )
        adapter.docs["networks/NET_TEST/pos_orders/${created.orderId}"] = remoteWithOwnerNote.toMap()

        val pulled = syncManager.pullPosRestockOrders("NET_TEST")
        assertEquals(1, pulled.size)
        val mergedOrder = pulled.first()
        assertEquals(RestockOrderStatus.FULFILLED, mergedOrder.status)
        assertEquals(3, mergedOrder.effectiveMessages().size)
        assertTrue(mergedOrder.effectiveMessages().any { it.messageId == "MSG-REMOTE-OWNER" })
        assertTrue(mergedOrder.effectiveMessages().any { it.text.contains("إضافة ربطة كروت 500") })

        authManager.mergeRemotePosRestockOrders(pulled)
        assertEquals(3, authManager.posRestockOrders.value.first { it.orderId == created.orderId }.effectiveMessages().size)

        // 5. Legacy order with only adminReply (empty messages) synthesizes fallback message cleanly
        val legacyOrder = PosRestockOrder(
            orderId = "ORD-LEGACY-REPLY",
            partyId = "POS_77",
            partyName = "بقالة الأمل",
            items = listOf(PosRestockOrderItem("P1", "كرت 100", 9000L, 10)),
            status = RestockOrderStatus.PREPARING,
            adminReply = "قيد التجهيز الآن",
            adminReplyBy = "إدارة الشبكة",
            adminReplyAtEpochMs = 1_700_000_005_000L,
            messages = emptyList()
        )
        val legacyMsgs = legacyOrder.effectiveMessages()
        assertEquals(1, legacyMsgs.size)
        assertEquals("قيد التجهيز الآن", legacyMsgs[0].text)
        assertEquals("إدارة الشبكة", legacyMsgs[0].senderName)
    }

    @Test
    fun `adding reply to unknown order returns null cleanly`() {
        val authManager = AuthManager(context)
        val res = authManager.addPosRestockOrderMessage(
            orderId = "ORD-DOES-NOT-EXIST",
            senderRole = AppUserRole.NETWORK_OWNER,
            senderName = "المالك",
            messageText = "مرحباً",
            isAdminResponder = true
        )
        assertNull(res)
    }
}
