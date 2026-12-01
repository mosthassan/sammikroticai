package com.example

import com.example.data.reseller.ResellerEmailUidResolver
import com.example.data.reseller.ResellerEmailUidResolver.UidCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppResellerEmailResolutionTest {

    @Test
    fun sanitizeEmailDocId_matchesUsersByEmailFirestoreKeyFormat() {
        val normalized = ResellerEmailUidResolver.normalizeEmail("  Atheer.Ye1@Gmail.com\u200F ")
        assertEquals("atheer.ye1@gmail.com", normalized)
        assertEquals("atheer_ye1_at_gmail_com", ResellerEmailUidResolver.sanitizeEmailDocId(normalized))
    }

    @Test
    fun extractUidFromUsersByEmailDoc_readsDirectUidAndUserId() {
        val fromUid = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            mapOf("uid" to "firebaseUid123456", "email" to "atheer.ye1@gmail.com")
        )
        assertEquals(UidCandidate.Valid("firebaseUid123456"), fromUid)

        val fromUserId = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            mapOf("userId" to "firebaseUid789012")
        )
        assertEquals(UidCandidate.Valid("firebaseUid789012"), fromUserId)
    }

    @Test
    fun extractUidFromUsersByEmailDoc_usesOwnerFallbackOnlyForNetworkOwner() {
        val ownerDoc = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            mapOf(
                "uid" to "LOCAL_1700000000",
                "role" to "NETWORK_OWNER",
                "networkId" to "realOwnerFirebaseUid99"
            )
        )
        assertEquals(UidCandidate.Valid("realOwnerFirebaseUid99"), ownerDoc)

        val agentDocWithLocalUid = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            mapOf(
                "uid" to "LOCAL_1700000000",
                "role" to "DISTRIBUTOR_AGENT",
                "ownerUid" to "ownerFirebaseUidShouldNotBeUsed",
                "networkId" to "ownerFirebaseUidShouldNotBeUsed"
            )
        )
        assertEquals(UidCandidate.LocalPlaceholderOnly("LOCAL_1700000000"), agentDocWithLocalUid)

        val posDocWithoutOwnUid = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            mapOf(
                "role" to "POS_MERCHANT",
                "ownerUid" to "ownerFirebaseUidShouldNotBeUsed",
                "networkId" to "ownerFirebaseUidShouldNotBeUsed"
            )
        )
        assertEquals(UidCandidate.None, posDocWithoutOwnUid)
    }

    @Test
    fun extractUidFromGlobalRoleDirectoryDoc_resolvesUidSafely() {
        val direct = ResellerEmailUidResolver.extractUidFromGlobalRoleDirectoryDoc(
            mapOf(
                "email" to "atheer.ye1@gmail.com",
                "role" to "POS_MERCHANT",
                "uid" to "posOwnFirebaseUid55",
                "ownerUid" to "ownerFirebaseUid11"
            )
        )
        assertEquals(UidCandidate.Valid("posOwnFirebaseUid55"), direct)

        val ownerFallback = ResellerEmailUidResolver.extractUidFromGlobalRoleDirectoryDoc(
            mapOf(
                "email" to "owner@example.com",
                "role" to "NETWORK_OWNER",
                "uid" to "",
                "ownerUid" to "ownerFirebaseUid11"
            )
        )
        assertEquals(UidCandidate.Valid("ownerFirebaseUid11"), ownerFallback)

        val agentNoOwnUid = ResellerEmailUidResolver.extractUidFromGlobalRoleDirectoryDoc(
            mapOf(
                "email" to "agent@example.com",
                "role" to "DISTRIBUTOR_AGENT",
                "uid" to "",
                "ownerUid" to "ownerFirebaseUid11"
            )
        )
        assertEquals(UidCandidate.None, agentNoOwnUid)
    }

    @Test
    fun extractUidFromUsersAndSubscriptionRequestsAndResellers_matchesCaseInsensitively() {
        val userMatch = ResellerEmailUidResolver.extractUidFromUsersDoc(
            docId = "authUidUser001",
            data = mapOf("email" to "Atheer.Ye1@gmail.com", "currentPlan" to "FREE"),
            targetEmailLower = "atheer.ye1@gmail.com"
        )
        assertEquals(UidCandidate.Valid("authUidUser001"), userMatch)

        val reqMatch = ResellerEmailUidResolver.extractUidFromSubscriptionRequestDoc(
            data = mapOf("userEmail" to "  ATHEER.YE1@GMAIL.COM ", "userId" to "authUidReq002"),
            targetEmailLower = "atheer.ye1@gmail.com"
        )
        assertEquals(UidCandidate.Valid("authUidReq002"), reqMatch)

        val resellerMatch = ResellerEmailUidResolver.extractUidFromResellerDoc(
            docId = "authUidReseller003",
            data = mapOf("email" to "atheer.ye1@gmail.com"),
            targetEmailLower = "atheer.ye1@gmail.com"
        )
        assertEquals(UidCandidate.Valid("authUidReseller003"), resellerMatch)
    }

    @Test
    fun localPlaceholderValidation_rejectsNonFirebaseIds() {
        assertTrue(ResellerEmailUidResolver.isLocalPlaceholderUid("LOCAL_123456"))
        assertTrue(ResellerEmailUidResolver.isLocalPlaceholderUid("OWNER_LOCAL_abc"))
        assertTrue(ResellerEmailUidResolver.isLocalPlaceholderUid("DEFAULT_ORG"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("LOCAL_123456"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("DEFAULT_ORG"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("atheer.ye1@gmail.com"))
        assertTrue(ResellerEmailUidResolver.isValidFirebaseAuthUid("k9XmP2qR7tVzN4wB8cDfGhJ1kL23"))
    }
}
