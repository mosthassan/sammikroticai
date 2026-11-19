package com.example

import com.example.data.auth.AppUserRole
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.PosSupportTicket
import com.example.data.auth.RestockOrderStatus
import com.example.data.auth.TicketCategory
import com.example.data.auth.TicketStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HierarchicalOrdersAndTicketsTest {

    @Test
    fun agentOutgoingOrder_visibleToSenderAgentAndOwner_hiddenFromOtherAgentsAndPos() {
        val agentAOrder = PosRestockOrder(
            orderId = "ORD-AGT-01",
            networkId = "NET_OWNER_1",
            partyId = "AGT-AAAA",
            partyName = "الوكيل أحمد",
            items = listOf(PosRestockOrderItem("PKG_200", "كرت 200", 180L, 100)),
            note = "تغذية محفظة عاجلة",
            assignedAgentId = null,
            targetRecipientUid = "NET_OWNER_1",
            senderRole = AppUserRole.DISTRIBUTOR_AGENT,
            senderUid = "uid_agent_a",
            senderAgentId = "AGT-AAAA",
            targetRole = AppUserRole.NETWORK_OWNER
        )

        // Agent A sees it as outgoing, NOT incoming
        assertTrue(agentAOrder.isFromAgent)
        assertTrue(agentAOrder.isSentByAgent(setOf("AGT-AAAA"), "uid_agent_a"))
        assertFalse(agentAOrder.isIncomingToAgent(setOf("AGT-AAAA"), "uid_agent_a"))
        assertTrue(agentAOrder.isVisibleToRole(AppUserRole.DISTRIBUTOR_AGENT, setOf("AGT-AAAA"), "uid_agent_a"))

        // Agent B must NOT see Agent A's outgoing order
        assertFalse(agentAOrder.isSentByAgent(setOf("AGT-BBBB"), "uid_agent_b"))
        assertFalse(agentAOrder.isVisibleToRole(AppUserRole.DISTRIBUTOR_AGENT, setOf("AGT-BBBB"), "uid_agent_b"))

        // POS merchant must NOT see Agent A's outgoing order
        assertFalse(agentAOrder.isVisibleToRole(AppUserRole.POS_MERCHANT, boundPartyId = "POS_1"))
        assertFalse(agentAOrder.isVisibleToRole(AppUserRole.POS_MERCHANT, boundPartyId = "AGT-AAAA"))

        // Network Owner sees it
        assertTrue(agentAOrder.isVisibleToRole(AppUserRole.NETWORK_OWNER))
    }

    @Test
    fun posToAgentTicket_visibleToAssignedAgentAndOwner_hiddenFromOtherAgents() {
        val posTicket = PosSupportTicket(
            ticketId = "TKT-POS-01",
            networkId = "NET_OWNER_1",
            partyId = "PARTY_POS_1",
            partyName = "بقالة النور",
            category = TicketCategory.VOUCHER_ISSUE,
            voucherCode = "77482910",
            message = "كرت لا يعمل",
            assignedAgentId = "AGT-AAAA",
            targetRecipientUid = "uid_agent_a",
            senderRole = AppUserRole.POS_MERCHANT,
            senderUid = "uid_pos_1",
            senderAgentId = null,
            targetRole = AppUserRole.DISTRIBUTOR_AGENT
        )

        // Agent A sees it as incoming, NOT outgoing
        assertFalse(posTicket.isFromAgent)
        assertTrue(posTicket.isIncomingToAgent(setOf("AGT-AAAA"), "uid_agent_a"))
        assertFalse(posTicket.isSentByAgent(setOf("AGT-AAAA"), "uid_agent_a"))
        assertTrue(posTicket.isVisibleToRole(AppUserRole.DISTRIBUTOR_AGENT, setOf("AGT-AAAA"), "uid_agent_a"))

        // Agent B cannot see it
        assertFalse(posTicket.isVisibleToRole(AppUserRole.DISTRIBUTOR_AGENT, setOf("AGT-BBBB"), "uid_agent_b"))

        // Owner sees it for monitoring
        assertTrue(posTicket.isVisibleToRole(AppUserRole.NETWORK_OWNER))

        // POS merchant sees their own ticket
        assertTrue(posTicket.isVisibleToRole(AppUserRole.POS_MERCHANT, boundPartyId = "PARTY_POS_1"))
        assertFalse(posTicket.isVisibleToRole(AppUserRole.POS_MERCHANT, boundPartyId = "PARTY_POS_2"))
    }

    @Test
    fun roundTripSerialization_preservesHierarchicalFields_andDefaultsLegacyRecords() {
        val agentTicket = PosSupportTicket(
            ticketId = "TKT-AGT-99",
            networkId = "NET_1",
            partyId = "AGT-100",
            partyName = "الوكيل خالد",
            category = TicketCategory.BILLING_INQUIRY,
            message = "استفسار حول تسوية دفعة الأسبوع",
            status = TicketStatus.RESOLVED,
            adminReply = "تمت المراجعة والتسوية بنجاح",
            assignedAgentId = null,
            targetRecipientUid = "NET_1",
            senderRole = AppUserRole.DISTRIBUTOR_AGENT,
            senderUid = "uid_khalid",
            senderAgentId = "AGT-100",
            targetRole = AppUserRole.NETWORK_OWNER
        )

        val fromMap = PosSupportTicket.fromMap(agentTicket.toMap())!!
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, fromMap.senderRole)
        assertEquals("uid_khalid", fromMap.senderUid)
        assertEquals("AGT-100", fromMap.senderAgentId)
        assertEquals(AppUserRole.NETWORK_OWNER, fromMap.targetRole)
        assertEquals("تمت المراجعة والتسوية بنجاح", fromMap.adminReply)

        // Legacy map without senderRole/targetRole defaults cleanly to POS_MERCHANT -> DISTRIBUTOR_AGENT
        val legacyOrderMap = mapOf(
            "orderId" to "ORD-LEGACY-1",
            "networkId" to "NET_1",
            "partyId" to "POS_7",
            "partyName" to "بقالة الأمل",
            "items" to listOf(
                mapOf("packageId" to "P1", "packageName" to "كرت 200", "unitPrice" to 180L, "requestedQuantity" to 20)
            ),
            "status" to RestockOrderStatus.PENDING.name,
            "assignedAgentId" to "AGT-100"
        )
        val parsedLegacy = PosRestockOrder.fromMap(legacyOrderMap)!!
        assertEquals(AppUserRole.POS_MERCHANT, parsedLegacy.senderRole)
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, parsedLegacy.targetRole)
        assertFalse(parsedLegacy.isFromAgent)
    }

    @Test
    fun firestoreRules_enforceHierarchicalAgentIsolationAndPreventSelfApproval() {
        val rulesFile = listOf(
            File("firestore.rules"),
            File("../firestore.rules")
        ).firstOrNull { it.exists() }
        assertTrue("firestore.rules must exist", rulesFile != null)
        val content = rulesFile!!.readText()

        assertTrue(content.contains("match /networks/{networkId}/pos_orders/{orderId}"))
        assertTrue(content.contains("match /networks/{networkId}/pos_tickets/{ticketId}"))
        assertTrue(content.contains("resource.data.senderUid == request.auth.uid"))
        assertTrue(content.contains("resource.data.senderAgentId == callerAgentId(networkId)"))
        assertTrue(content.contains("resource.data.get('senderRole', 'POS_MERCHANT') != 'DISTRIBUTOR_AGENT'"))
    }
}
