package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.EmailIdentityResolution
import com.example.data.local.AppDatabase
import com.example.data.sync.CloudResult
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.usecase.BackupRestoreUseCase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Rules-simulating in-memory FirestoreAdapter that enforces the actual security rules
 * defined in `firestore.rules` (authUid, authEmail, ownerUid checks, and get-vs-list rules).
 */
class RulesSimulatingFirestoreAdapter(
    var authUid: String? = null,
    var authEmail: String? = null
) : FirestoreAdapter {

    val docs = mutableMapOf<String, Map<String, Any?>>()
    var simulateOffline: Boolean = false
    var simulatePermissionDeniedOnGet: Boolean = false
    var enforceStrictWalletRules: Boolean = false
    val failingWritePaths = mutableSetOf<String>()

    var queryCollectionCallCount = 0
        private set
    var queryCollectionGroupCallCount = 0
        private set
    val getResultCalls = mutableListOf<String>()

    fun resetCallCounters() {
        queryCollectionCallCount = 0
        queryCollectionGroupCallCount = 0
        getResultCalls.clear()
    }

    override fun isAvailable(): Boolean = !simulateOffline
    override fun isAuthRequired(): Boolean = true
    override fun currentAuthUid(): String? = authUid

    override suspend fun get(path: String): Map<String, Any?>? {
        return when (val res = getResult(path)) {
            is CloudResult.Found -> res.value
            else -> null
        }
    }

    private fun authEmailLower(): String? = authEmail?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

    private fun isAuthorizedAgentOfNetwork(netId: String): Boolean {
        val email = authEmailLower() ?: return false
        val dirDoc = docs["global_role_directory/$email"] ?: return false
        val role = dirDoc["role"]?.toString().orEmpty()
        val active = (dirDoc["isActive"] as? Boolean) ?: false
        val docNet = dirDoc["networkId"]?.toString().orEmpty()
        return role == "DISTRIBUTOR_AGENT" && active && docNet == netId
    }

    @Suppress("UNCHECKED_CAST")
    private fun isAuthorizedAgentForPosCodes(netId: String): Boolean {
        if (!isAuthorizedAgentOfNetwork(netId)) return false
        val email = authEmailLower() ?: return false
        val dirDoc = docs["global_role_directory/$email"] ?: return false
        val perms = dirDoc["permissions"] as? Map<String, Any?> ?: return false
        return (perms["canGeneratePosCodes"] as? Boolean) == true
    }

    private fun isLinkedPosForParty(netId: String, partyId: String): Boolean {
        if (netId.isBlank() || partyId.isBlank()) return false
        val uid = authUid?.takeIf { it.isNotBlank() } ?: return false
        val link = docs["users/$uid/linked_pos_networks/$netId"]
        val viaLink = link != null &&
            ((link["isActive"] as? Boolean) == true) &&
            (link["partyId"]?.toString().orEmpty() == partyId)
        val email = authEmailLower()
        val dir = if (email != null) docs["global_role_directory/$email"] else null
        val viaDirectory = dir != null &&
            ((dir["isActive"] as? Boolean) == true) &&
            (dir["role"]?.toString().orEmpty() == "POS_MERCHANT") &&
            (dir["networkId"]?.toString().orEmpty() == netId) &&
            (dir["partyId"]?.toString().orEmpty() == partyId)
        return viaLink || viaDirectory
    }

    private fun isCallerSubordinateRole(): Boolean {
        val email = authEmailLower() ?: return false
        val dirDoc = docs["global_role_directory/$email"] ?: return false
        val role = dirDoc["role"]?.toString().orEmpty()
        return role == "DISTRIBUTOR_AGENT" || role == "POS_MERCHANT"
    }

    override suspend fun getResult(path: String): CloudResult<Map<String, Any?>> {
        val cleanPath = path.trim('/')
        getResultCalls.add(cleanPath)
        if (simulateOffline) return CloudResult.Offline
        if (simulatePermissionDeniedOnGet) return CloudResult.PermissionDenied

        val segments = cleanPath.split("/").filter { it.isNotBlank() }
        // Verify single-document read rules from firestore.rules
        when {
            segments.size == 2 && segments[0] == "access_codes_index" -> {
                // allow get: if true
            }
            segments.size == 2 && segments[0] == "global_role_directory" -> {
                // allow get: if true
            }
            segments.size == 2 && segments[0] == "users_by_email" -> {
                // allow get: if true
            }
            segments.size == 4 && segments[0] == "networks" && segments[2] == "access_codes" -> {
                // allow get: if true
            }
            segments.size == 4 && segments[0] == "users" && segments[2] == "linked_pos_networks" -> {
                if (authUid != segments[1]) return CloudResult.PermissionDenied
            }
            segments.size == 4 && segments[0] == "networks" && segments[2] == "parties" -> {
                val netId = segments[1]
                val partyId = segments[3]
                val allowed = (authUid == netId) || isAuthorizedAgentOfNetwork(netId) || isLinkedPosForParty(netId, partyId)
                if (!allowed) return CloudResult.PermissionDenied
            }
            segments.size == 6 && segments[0] == "networks" && segments[2] == "parties" && segments[4] == "portal_snapshot" -> {
                val netId = segments[1]
                val partyId = segments[3]
                val allowed = (authUid == netId) || isAuthorizedAgentOfNetwork(netId) || isLinkedPosForParty(netId, partyId)
                if (!allowed) return CloudResult.PermissionDenied
            }
            else -> return CloudResult.PermissionDenied
        }

        val doc = docs[cleanPath]
        return if (doc != null) CloudResult.Found(doc) else CloudResult.NotFound
    }

    override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
        if (simulateOffline) {
            throw IllegalStateException("UNAVAILABLE: Firestore is offline")
        }
        val cleanPath = path.trim('/')
        if (cleanPath in failingWritePaths) {
            throw SecurityException("PERMISSION_DENIED: forced failure on $cleanPath")
        }

        val existing = docs[cleanPath]
        val merged: Map<String, Any?> = if (merge && existing != null) {
            existing + data
        } else {
            data.toMap()
        }

        val segments = cleanPath.split("/").filter { it.isNotBlank() }
        when {
            // 1. access_codes_index/{code}
            segments.size == 2 && segments[0] == "access_codes_index" -> {
                val code = segments[1]
                val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                if (existing == null) {
                    val reqCode = merged["code"] as? String ?: ""
                    val reqOwner = merged["ownerUid"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val reqNet = merged["networkId"] as? String ?: ""
                    val isOwner = !isCallerSubordinateRole() && reqCode == code && reqOwner == uid
                    val isAgentPos = reqCode == code && reqRole == "POS_MERCHANT" && isAuthorizedAgentForPosCodes(reqNet)
                    if (!isOwner && !isAgentPos) {
                        throw SecurityException("PERMISSION_DENIED: access_codes_index create rule failed (code=$reqCode, ownerUid=$reqOwner, authUid=$uid)")
                    }
                } else {
                    val existingOwner = existing["ownerUid"] as? String ?: ""
                    val reqOwner = merged["ownerUid"] as? String ?: ""
                    val reqCode = merged["code"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val existingNet = existing["networkId"] as? String ?: ""
                    val isOwner = !isCallerSubordinateRole() && (existingOwner == uid || existingNet == uid) && reqOwner == existingOwner && reqCode == code
                    val isAgentPos = reqCode == code && reqRole == "POS_MERCHANT" && isAuthorizedAgentForPosCodes(existingNet)
                    if (!isOwner && !isAgentPos) {
                        throw SecurityException("PERMISSION_DENIED: access_codes_index update rule failed (existingOwner=$existingOwner, reqOwner=$reqOwner, authUid=$uid)")
                    }
                }
            }

            // 2. networks/{networkId}/access_codes/{code}
            segments.size == 4 && segments[0] == "networks" && segments[2] == "access_codes" -> {
                val netId = segments[1]
                val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                if (existing == null) {
                    val reqOwner = merged["ownerUid"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val isOwner = !isCallerSubordinateRole() && (reqOwner == uid || uid == netId)
                    val isAgentPos = reqRole == "POS_MERCHANT" && isAuthorizedAgentForPosCodes(netId)
                    if (!isOwner && !isAgentPos) {
                        throw SecurityException("PERMISSION_DENIED: networks/$netId/access_codes create rule failed (ownerUid=$reqOwner, authUid=$uid)")
                    }
                } else {
                    val existingOwner = existing["ownerUid"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val isOwner = !isCallerSubordinateRole() && (existingOwner == uid || uid == netId)
                    val isAgentPos = reqRole == "POS_MERCHANT" && isAuthorizedAgentForPosCodes(netId)
                    if (!isOwner && !isAgentPos) {
                        throw SecurityException("PERMISSION_DENIED: networks/$netId/access_codes update rule failed (existingOwner=$existingOwner, authUid=$uid)")
                    }
                }
            }

            // 3. global_role_directory/{emailKey}
            segments.size == 2 && segments[0] == "global_role_directory" -> {
                val emailKey = segments[1].lowercase()
                val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                val tokenEmail = authEmail?.trim()?.lowercase()
                if (existing == null) {
                    val docEmail = (merged["email"] as? String)?.trim()?.lowercase().orEmpty()
                    val reqOwner = merged["ownerUid"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val reqNet = merged["networkId"] as? String ?: ""
                    val netUnclaimedOrSelf = docs.keys.none { it.startsWith("users/$reqNet/") } || reqNet == uid
                    val isSelfOwner = tokenEmail != null && tokenEmail == emailKey &&
                        !isCallerSubordinateRole() &&
                        reqRole == "NETWORK_OWNER" &&
                        reqOwner == uid &&
                        netUnclaimedOrSelf
                    val isOwnerCreatingSubordinate = !isCallerSubordinateRole() &&
                        (tokenEmail == null || tokenEmail != emailKey) &&
                        reqOwner == uid &&
                        reqRole in setOf("DISTRIBUTOR_AGENT", "POS_MERCHANT") &&
                        netUnclaimedOrSelf
                    val isAgentCreatingPos = (tokenEmail == null || tokenEmail != emailKey) &&
                        reqRole == "POS_MERCHANT" &&
                        isAuthorizedAgentForPosCodes(reqNet)
                    if (docEmail != emailKey || (!isSelfOwner && !isOwnerCreatingSubordinate && !isAgentCreatingPos)) {
                        throw SecurityException("PERMISSION_DENIED: global_role_directory create rule failed for $emailKey (role=$reqRole, ownerUid=$reqOwner, net=$reqNet)")
                    }
                } else {
                    val existingOwner = existing["ownerUid"] as? String ?: ""
                    val reqOwner = merged["ownerUid"] as? String ?: ""
                    val existingEmail = (existing["email"] as? String)?.trim()?.lowercase().orEmpty()
                    val existingRole = existing["role"] as? String ?: ""
                    val existingNet = existing["networkId"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val reqNet = merged["networkId"] as? String ?: ""
                    val affectedKeys = merged.keys.filter { merged[it] != existing[it] }.toSet()
                    val isOwnerAllowed = !isCallerSubordinateRole() && existingOwner.isNotBlank() &&
                        (existingOwner == uid || existingNet == uid) &&
                        reqOwner == existingOwner &&
                        reqNet == existingNet &&
                        !(tokenEmail != null && tokenEmail == emailKey && reqRole == "DISTRIBUTOR_AGENT")
                    val isSelfAllowed = tokenEmail != null && tokenEmail == existingEmail && (
                        (existingRole == "NETWORK_OWNER" &&
                            reqRole == "NETWORK_OWNER" &&
                            reqOwner == existingOwner &&
                            reqNet == existingNet) ||
                            affectedKeys.all { it in setOf("uid", "displayName", "updatedAtEpochMs", "updatedAt") }
                        )
                    val isAgentPosAllowed = existingRole == "POS_MERCHANT" &&
                        reqRole == "POS_MERCHANT" &&
                        isAuthorizedAgentForPosCodes(existingNet) &&
                        reqNet == existingNet &&
                        reqOwner == existingOwner
                    if (!isOwnerAllowed && !isSelfAllowed && !isAgentPosAllowed) {
                        throw SecurityException("PERMISSION_DENIED: global_role_directory update rule failed for $emailKey (affectedKeys=$affectedKeys)")
                    }
                }
            }

            // 4. users_by_email/{emailKey}
            segments.size == 2 && segments[0] == "users_by_email" -> {
                val emailKey = segments[1]
                val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                val tokenEmail = authEmail?.trim()?.lowercase()
                if (existing == null) {
                    val sanitized = merged["sanitizedEmail"] as? String ?: ""
                    val docEmail = (merged["email"] as? String)?.trim()?.lowercase().orEmpty()
                    val reqRole = merged["role"] as? String ?: ""
                    val reqNet = merged["networkId"] as? String ?: ""
                    val netUnclaimedOrSelf = docs.keys.none { it.startsWith("users/$reqNet/") } || reqNet == uid
                    val posCode = merged["posCode"] as? String ?: ""
                    val codeDoc = if (posCode.isNotBlank()) docs["access_codes_index/$posCode"] else null
                    val validPosCode = codeDoc != null &&
                        (codeDoc["isActive"] as? Boolean) == true &&
                        codeDoc["role"]?.toString() == "POS_MERCHANT" &&
                        codeDoc["networkId"]?.toString() == reqNet &&
                        codeDoc["partyId"]?.toString() == (merged["partyId"] as? String ?: "")
                    val reqParty = merged["partyId"] as? String ?: ""
                    val roleAllowed = when (reqRole) {
                        "NETWORK_OWNER" -> !isCallerSubordinateRole() && netUnclaimedOrSelf
                        "DISTRIBUTOR_AGENT" -> isAuthorizedAgentOfNetwork(reqNet)
                        "POS_MERCHANT" -> isLinkedPosForParty(reqNet, reqParty) ||
                            uid == reqNet ||
                            isAuthorizedAgentOfNetwork(reqNet) ||
                            validPosCode
                        else -> false
                    }
                    if (sanitized != emailKey || tokenEmail == null || tokenEmail != docEmail || !roleAllowed) {
                        throw SecurityException("PERMISSION_DENIED: users_by_email create rule failed for $emailKey (role=$reqRole, net=$reqNet)")
                    }
                } else {
                    val existingUid = existing["uid"] as? String ?: ""
                    val existingEmail = (existing["email"] as? String)?.trim()?.lowercase().orEmpty()
                    val existingRole = existing["role"] as? String ?: ""
                    val existingNet = existing["networkId"] as? String ?: ""
                    val reqRole = merged["role"] as? String ?: ""
                    val reqNet = merged["networkId"] as? String ?: ""
                    val affectedKeys = merged.keys.filter { merged[it] != existing[it] }.toSet()
                    val isIdentityMatch = (existingUid.isNotBlank() && existingUid == uid) || (tokenEmail != null && tokenEmail == existingEmail)
                    val isFieldAllowed = (existingRole == "NETWORK_OWNER" && reqRole == "NETWORK_OWNER" && reqNet == existingNet) ||
                        affectedKeys.all { it in setOf("uid", "displayName", "updatedAt", "sanitizedEmail") }
                    if (!isIdentityMatch || !isFieldAllowed) {
                        throw SecurityException("PERMISSION_DENIED: users_by_email update rule failed for $emailKey")
                    }
                }
            }

            // 5. users/{uid}/linked_pos_networks/{netId}
            segments.size == 4 && segments[0] == "users" && segments[2] == "linked_pos_networks" -> {
                val targetUid = segments[1]
                val netId = segments[3]
                val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                val reqParty = merged["partyId"] as? String ?: ""
                val reqCode = merged["accessCode"] as? String ?: ""
                val codeDoc = if (reqCode.isNotBlank()) docs["access_codes_index/$reqCode"] else null
                val validByCode = codeDoc != null &&
                    (codeDoc["isActive"] as? Boolean) == true &&
                    codeDoc["role"]?.toString() == "POS_MERCHANT" &&
                    codeDoc["networkId"]?.toString() == netId &&
                    codeDoc["partyId"]?.toString() == reqParty
                val email = authEmailLower()
                val dirDoc = if (email != null) docs["global_role_directory/$email"] else null
                val validByDir = dirDoc != null &&
                    (dirDoc["isActive"] as? Boolean) == true &&
                    dirDoc["role"]?.toString() == "POS_MERCHANT" &&
                    dirDoc["networkId"]?.toString() == netId &&
                    dirDoc["partyId"]?.toString() == reqParty
                val validDeactivate = existing != null &&
                    (merged["isActive"] as? Boolean) == false &&
                    merged["networkId"] == existing["networkId"] &&
                    merged["partyId"] == existing["partyId"]
                if (uid != targetUid || merged["networkId"] != netId || reqParty.isBlank() || (!validByCode && !validByDir && !validDeactivate)) {
                    throw SecurityException("PERMISSION_DENIED: linked_pos_networks write rule failed for $cleanPath")
                }
            }

            // 6. networks/{netId}/parties/{partyId}/portal_snapshot/{docId}
            segments.size == 6 && segments[0] == "networks" && segments[2] == "parties" && segments[4] == "portal_snapshot" -> {
                val netId = segments[1]
                val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                if (uid != netId && !isAuthorizedAgentOfNetwork(netId)) {
                    throw SecurityException("PERMISSION_DENIED: portal_snapshot write rule failed for $cleanPath")
                }
            }

            // 7. wallet_vouchers/{voucherId} and voucher_transfers/{transferId}
            segments.size == 2 && segments[0] in setOf("wallet_vouchers", "voucher_transfers") -> {
                val uid = authUid?.takeIf { it.isNotBlank() }
                    ?: throw SecurityException("PERMISSION_DENIED: unauthenticated write to $cleanPath")
                if (enforceStrictWalletRules && segments[0] == "wallet_vouchers") {
                    val docNet = (existing?.get("networkId") ?: merged["networkId"])?.toString().orEmpty()
                    val isOwner = !isCallerSubordinateRole() && docNet == uid
                    val isAgent = isAuthorizedAgentOfNetwork(docNet)
                    if (existing == null) {
                        if (!isOwner && !isAgent) {
                            throw SecurityException("PERMISSION_DENIED: wallet_vouchers create forbidden for $uid")
                        }
                    } else {
                        val existingParty = existing["partyId"]?.toString().orEmpty()
                        val existingHolder = existing["holderId"]?.toString().orEmpty()
                        val isPosOwner = isLinkedPosForParty(docNet, existingParty) || isLinkedPosForParty(docNet, existingHolder)
                        val validPosBurn = isPosOwner &&
                            existing["status"]?.toString() == "AVAILABLE" &&
                            merged["status"]?.toString() == "SOLD" &&
                            merged["networkId"]?.toString().orEmpty() == docNet &&
                            merged["holderId"]?.toString().orEmpty() == existingHolder &&
                            merged["partyId"]?.toString().orEmpty() == existingParty &&
                            merged["username"]?.toString().orEmpty() == existing["username"]?.toString().orEmpty() &&
                            merged["password"]?.toString().orEmpty() == existing["password"]?.toString().orEmpty()
                        if (!isOwner && !isAgent && !validPosBurn) {
                            throw SecurityException("PERMISSION_DENIED: wallet_vouchers update rule failed for $uid on $cleanPath")
                        }
                    }
                }
            }

            else -> throw SecurityException("PERMISSION_DENIED: default deny on $cleanPath")
        }

        docs[cleanPath] = merged
    }

    override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
        val cleanCol = collectionPath.trim('/')
        val segments = cleanCol.split("/").filter { it.isNotBlank() }
        if (segments.size == 1 && segments[0] in setOf("global_role_directory", "access_codes_index", "users_by_email")) {
            throw SecurityException("PERMISSION_DENIED: list is forbidden on $cleanCol")
        }
        if (segments.size == 3 && segments[0] == "users" && segments[2] == "linked_pos_networks") {
            val targetUid = segments[1]
            if (authUid != targetUid) {
                throw SecurityException("PERMISSION_DENIED: unauthorized list on $cleanCol")
            }
            val prefix = "$cleanCol/"
            return docs.entries
                .filter { (k, _) -> k.startsWith(prefix) && !k.removePrefix(prefix).contains("/") }
                .map { (k, v) -> k.removePrefix(prefix) to v }
        }
        if (segments.size == 1 && segments[0] in setOf("wallet_vouchers", "voucher_transfers")) {
            val uid = authUid?.takeIf { it.isNotBlank() }
                ?: throw SecurityException("PERMISSION_DENIED: unauthenticated list on $cleanCol")
            if (enforceStrictWalletRules) {
                // Unscoped list of all wallet_vouchers/voucher_transfers fails for POS_MERCHANT (rules are not filters)
                val email = authEmailLower()
                val dirRole = if (email != null) docs["global_role_directory/$email"]?.get("role")?.toString() else null
                val hasPosLink = docs.keys.any { it.startsWith("users/$uid/linked_pos_networks/") }
                if (dirRole == "POS_MERCHANT" || hasPosLink) {
                    throw SecurityException("PERMISSION_DENIED: Missing or insufficient permissions (unscoped list on $cleanCol)")
                }
            }
            val prefix = "$cleanCol/"
            return docs.entries
                .filter { (k, _) -> k.startsWith(prefix) && !k.removePrefix(prefix).contains("/") }
                .map { (k, v) -> k.removePrefix(prefix) to v }
        }
        if (segments.size == 3 && segments[0] == "networks" && segments[2] == "access_codes") {
            val netId = segments[1]
            val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated list on $cleanCol")
            val prefix = "$cleanCol/"
            return docs.entries
                .filter { (k, v) ->
                    k.startsWith(prefix) &&
                        !k.removePrefix(prefix).contains("/") &&
                        (v["ownerUid"] == uid || uid == netId)
                }
                .map { (k, v) -> k.removePrefix(prefix) to v }
        }
        throw SecurityException("PERMISSION_DENIED: list forbidden on $cleanCol")
    }

    override suspend fun queryCollection(collectionPath: String, field: String, value: Any): List<Map<String, Any?>> {
        queryCollectionCallCount++
        val cleanCol = collectionPath.trim('/')
        if (enforceStrictWalletRules && cleanCol in setOf("wallet_vouchers", "voucher_transfers")) {
            val uid = authUid?.takeIf { it.isNotBlank() }
                ?: throw SecurityException("PERMISSION_DENIED: unauthenticated queryCollection on $cleanCol")
            val targetVal = value.toString()
            val prefix = "$cleanCol/"
            val matching = docs.entries
                .filter { (k, v) ->
                    k.startsWith(prefix) &&
                        !k.removePrefix(prefix).contains("/") &&
                        v[field]?.toString() == targetVal
                }
                .map { it.value }
            // Verify every matched doc satisfies the POS/Owner/Agent read rule (and deny if POS queries another partyId)
            val isPosQueryFieldAllowed = (cleanCol == "wallet_vouchers" && field in setOf("partyId", "holderId")) ||
                (cleanCol == "voucher_transfers" && field in setOf("partyId", "toHolderId"))
            if (isPosQueryFieldAllowed) {
                // Static check: caller must be linked POS for targetVal on at least one network (or owner/agent)
                val isOwnerOrAgent = !isCallerSubordinateRole() || docs.values.any { d ->
                    val net = d["networkId"]?.toString().orEmpty()
                    net.isNotBlank() && isAuthorizedAgentOfNetwork(net)
                }
                val isLinkedForTarget = docs.entries.any { (k, v) ->
                    (k.startsWith("users/$uid/linked_pos_networks/") &&
                        (v["isActive"] as? Boolean) == true &&
                        v["partyId"]?.toString() == targetVal) ||
                        (authEmailLower() != null &&
                            k == "global_role_directory/${authEmailLower()}" &&
                            (v["isActive"] as? Boolean) == true &&
                            v["role"]?.toString() == "POS_MERCHANT" &&
                            v["partyId"]?.toString() == targetVal)
                }
                if (!isOwnerOrAgent && !isLinkedForTarget) {
                    throw SecurityException("PERMISSION_DENIED: Missing or insufficient permissions for $field==$targetVal")
                }
            }
            for (doc in matching) {
                val netId = doc["networkId"]?.toString().orEmpty()
                val docParty = doc["partyId"]?.toString().orEmpty()
                val docHolder = doc["holderId"]?.toString().orEmpty()
                val docTo = doc["toHolderId"]?.toString().orEmpty()
                val allowed = uid == netId ||
                    isAuthorizedAgentOfNetwork(netId) ||
                    isLinkedPosForParty(netId, docParty) ||
                    (cleanCol == "wallet_vouchers" && isLinkedPosForParty(netId, docHolder)) ||
                    (cleanCol == "voucher_transfers" && isLinkedPosForParty(netId, docTo))
                if (!allowed) {
                    throw SecurityException("PERMISSION_DENIED: Missing or insufficient permissions on $cleanCol doc")
                }
            }
            return matching
        }
        throw SecurityException("PERMISSION_DENIED: queryCollection (list) is forbidden on $collectionPath")
    }

    override suspend fun queryCollectionGroup(collectionId: String, field: String, value: Any): List<Map<String, Any?>> {
        queryCollectionGroupCallCount++
        val uid = authUid ?: throw SecurityException("PERMISSION_DENIED: unauthenticated collectionGroup query on $collectionId")
        val matches = docs.entries
            .filter { (k, _) ->
                val segs = k.split("/")
                segs.size >= 2 && segs[segs.size - 2] == collectionId
            }
            .map { it.value }
            .filter { it[field] == value }
        if (matches.any { it["ownerUid"] != uid }) {
            throw SecurityException("PERMISSION_DENIED: collectionGroup query rejected because resource.data.ownerUid != request.auth.uid")
        }
        return matches
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgentCloudSyncAndRulesTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun clearDevicePrefs() {
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `1 - Owner NOT signed in to Firebase fails syncAccessCodeToCloud with Arabic message and writes zero docs`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = null, authEmail = null)
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        val entry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "وكيل بدون تسجيل جوجل",
            agentEmail = "agent1@gmail.com",
            agentPin = "1234",
            networkId = "owner_at_gmail_com"
        )

        val result = syncManager.syncAccessCodeToCloud("owner_at_gmail_com", entry)
        assertTrue(result.isFailure)
        assertEquals(
            "سجّل دخولك بحساب Google أولاً لتفعيل الوكلاء سحابياً",
            result.exceptionOrNull()?.message
        )
        assertTrue(adapter.docs.isEmpty())
    }

    @Test
    fun `2 & 3 - Owner signed in creates Agent with email+PIN+permissions and Device 2 restores by email automatically`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(
            authUid = "uid_owner_1",
            authEmail = "owner@isp.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        // Owner networkId is email-derived (not equal to Firebase authUid) to reproduce Root Cause A
        val emailDerivedNetId = "owner_at_isp_com"
        val expectedPerms = AgentPermissions(
            canCreateSalesInvoices = true,
            canCollectReceipts = true,
            canCreateDisbursements = false,
            canViewAssignedStock = true,
            canGeneratePosCodes = true
        )

        val agentEntry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "مصطفى الموزع",
            agentEmail = "mosthassan.ye3@gmail.com",
            agentPin = "5678",
            agentPhone = "770011223",
            permissions = expectedPerms,
            networkId = emailDerivedNetId,
            networkName = "شبكة سام اللاسلكية"
        )

        val syncRes = syncManager.syncAccessCodeToCloud(emailDerivedNetId, agentEntry)
        assertTrue("Expected syncAccessCodeToCloud to succeed: ${syncRes.exceptionOrNull()?.message}", syncRes.isSuccess)

        // Verify all THREE documents exist with ownerUid == "uid_owner_1" and migrated networkId == "uid_owner_1"
        val indexDoc = adapter.docs["access_codes_index/${agentEntry.code}"]
        val netDoc = adapter.docs["networks/uid_owner_1/access_codes/${agentEntry.code}"]
        val globalDoc = adapter.docs["global_role_directory/mosthassan.ye3@gmail.com"]

        assertNotNull(indexDoc)
        assertNotNull(netDoc)
        assertNotNull(globalDoc)

        assertEquals("uid_owner_1", indexDoc!!["ownerUid"])
        assertEquals("uid_owner_1", indexDoc["networkId"])
        assertEquals("uid_owner_1", netDoc!!["ownerUid"])
        assertEquals("uid_owner_1", netDoc["networkId"])
        assertEquals("uid_owner_1", globalDoc!!["ownerUid"])
        assertEquals("uid_owner_1", globalDoc["networkId"])

        // Verify plain agentPin is NOT stored in public index or global_role_directory, while agentPinHash IS stored
        assertFalse(indexDoc.containsKey("agentPin"))
        assertFalse(globalDoc.containsKey("agentPin"))
        assertTrue((indexDoc["agentPinHash"] as? String).orEmpty().isNotBlank())
        assertTrue((globalDoc["agentPinHash"] as? String).orEmpty().isNotBlank())

        // Device 2: brand new phone (wiped SharedPreferences, networkId == DEFAULT_ORG)
        clearDevicePrefs()
        adapter.authUid = "uid_agent_device2"
        adapter.authEmail = "mosthassan.ye3@gmail.com"
        adapter.resetCallCounters()

        val device2Auth = AuthManager(context)
        val recoveryRes = device2Auth.recoverOrBindSessionByEmail(
            email = "mosthassan.ye3@gmail.com",
            selectedRole = AppUserRole.DISTRIBUTOR_AGENT,
            networkIdHint = "DEFAULT_ORG",
            cloudIdentityResultLookup = { email -> syncManager.fetchUserEmailIdentityResultFromCloud(email) },
            cloudAccessCodeResultLookup = { netId, code -> syncManager.fetchAccessCodeResultFromCloud(netId, code) }
        )

        assertTrue(recoveryRes.isSuccess)
        val resolution = recoveryRes.getOrThrow()
        assertTrue("Expected RestoredFromCloud but got $resolution", resolution is EmailIdentityResolution.RestoredFromCloud)

        val restoredSession = (resolution as EmailIdentityResolution.RestoredFromCloud).session
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, restoredSession.role)
        assertEquals("uid_owner_1", restoredSession.networkId)
        assertEquals(agentEntry.code, restoredSession.accessCode)
        assertEquals(expectedPerms, restoredSession.agentPermissions)
        assertEquals(0, adapter.queryCollectionCallCount)
        assertEquals(0, adapter.queryCollectionGroupCallCount)
    }

    @Test
    fun `4 - Device 2 agent login with code when owner created agent WITHOUT email uses direct access_codes_index lookup`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = "uid_owner_1", authEmail = "owner@isp.com")
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        val agentEntry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "وكيل بالكود فقط",
            agentEmail = "",
            agentPin = "9876",
            networkId = "owner_custom_net_id",
            networkName = "شبكة النور"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("owner_custom_net_id", agentEntry).isSuccess)
        assertNull(adapter.docs["global_role_directory/"])

        // Device 2: fresh phone where networkId is DEFAULT_ORG
        clearDevicePrefs()
        adapter.authUid = null
        adapter.authEmail = null
        adapter.resetCallCounters()

        val device2Auth = AuthManager(context)
        val loginRes = device2Auth.loginWithAgentInviteCode(
            codeInput = agentEntry.code,
            nameOrPinInput = "9876",
            emailInput = "newagent@gmail.com",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )

        assertTrue("Expected loginWithAgentInviteCode to succeed: ${loginRes.exceptionOrNull()?.message}", loginRes.isSuccess)
        val session = loginRes.getOrThrow()
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, session.role)
        assertEquals("owner_custom_net_id", session.networkId)
        assertEquals(agentEntry.code, session.accessCode)
        assertEquals(0, adapter.queryCollectionCallCount)
        assertEquals(0, adapter.queryCollectionGroupCallCount)
        assertTrue(adapter.getResultCalls.contains("access_codes_index/${agentEntry.code}"))
    }

    @Test
    fun `5 & 6 & 7 - Device 2 distinguishes NotFound, PermissionDenied, and Offline error messages`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = "uid_owner_1", authEmail = "owner@isp.com")
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        clearDevicePrefs()
        val device2Auth = AuthManager(context)

        // Case 5: Wrong code (NotFound)
        val notFoundRes = device2Auth.loginWithAgentInviteCode(
            codeInput = "AGT-ZZZZ",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(notFoundRes.isFailure)
        assertEquals("الكود غير موجود، تأكد منه مع مالك الشبكة", notFoundRes.exceptionOrNull()?.message)

        // Case 6: PermissionDenied on getResult
        adapter.simulatePermissionDeniedOnGet = true
        val permDeniedRes = device2Auth.loginWithAgentInviteCode(
            codeInput = "AGT-ZZZZ",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(permDeniedRes.isFailure)
        assertEquals(
            "تعذر التحقق من الكود بسبب صلاحيات السحابة، أبلغ مالك الشبكة",
            permDeniedRes.exceptionOrNull()?.message
        )
        adapter.simulatePermissionDeniedOnGet = false

        // Case 7: Offline on getResult
        adapter.simulateOffline = true
        val offlineRes = device2Auth.loginWithAgentInviteCode(
            codeInput = "AGT-ZZZZ",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(offlineRes.isFailure)
        assertEquals("لا يوجد اتصال بالإنترنت، حاول لاحقاً", offlineRes.exceptionOrNull()?.message)
        adapter.simulateOffline = false
    }

    @Test
    fun `8 - Owner revokes code updates access_codes_index and global_role_directory and blocks login`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = "uid_owner_1", authEmail = "owner@isp.com")
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        val entry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "وكيل سيتم إيقافه",
            agentEmail = "revoked.agent@gmail.com",
            agentPin = "1111",
            networkId = "NET_OWNER_1"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("NET_OWNER_1", entry).isSuccess)

        // Owner revokes code
        val revokeRes = syncManager.revokeAccessCodeInCloud("NET_OWNER_1", entry.code, entry.email)
        assertTrue("Expected revokeAccessCodeInCloud to succeed: ${revokeRes.exceptionOrNull()?.message}", revokeRes.isSuccess)

        assertEquals(false, adapter.docs["access_codes_index/${entry.code}"]?.get("isActive"))
        assertEquals(false, adapter.docs["networks/NET_OWNER_1/access_codes/${entry.code}"]?.get("isActive"))
        assertEquals(false, adapter.docs["global_role_directory/revoked.agent@gmail.com"]?.get("isActive"))

        // Device 2: attempt login by code and by email
        clearDevicePrefs()
        val device2Auth = AuthManager(context)

        val codeLoginRes = device2Auth.loginWithAgentInviteCode(
            codeInput = entry.code,
            nameOrPinInput = "1111",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(codeLoginRes.isFailure)
        assertEquals(
            "كود الوكيل (${entry.code}) موقوف حالياً من قبل مالك الشبكة.",
            codeLoginRes.exceptionOrNull()?.message
        )

        val emailLoginRes = device2Auth.recoverOrBindSessionByEmail(
            email = "revoked.agent@gmail.com",
            selectedRole = AppUserRole.DISTRIBUTOR_AGENT,
            cloudIdentityResultLookup = { email -> syncManager.fetchUserEmailIdentityResultFromCloud(email) },
            cloudAccessCodeResultLookup = { netId, code -> syncManager.fetchAccessCodeResultFromCloud(netId, code) }
        )
        assertTrue(emailLoginRes.isFailure)
        assertEquals(
            "تم إيقاف صلاحية هذا البريد من قبل مالك الشبكة",
            emailLoginRes.exceptionOrNull()?.message
        )
    }

    @Test
    fun `9 - Attacker user cannot overwrite owner access_codes_index or global_role_directory`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = "uid_owner_1", authEmail = "owner@isp.com")
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        val entry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "وكيل محمي",
            agentEmail = "protected.agent@gmail.com",
            agentPin = "2222",
            permissions = AgentPermissions(canCreateSalesInvoices = true, canCreateDisbursements = false),
            networkId = "NET_OWNER_1"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("NET_OWNER_1", entry).isSuccess)

        // Attacker signs in with different uid & email and tries to overwrite the code or directory entry
        adapter.authUid = "uid_attacker"
        adapter.authEmail = "attacker@evil.com"

        var indexAttackRejected = false
        try {
            adapter.set(
                "access_codes_index/${entry.code}",
                mapOf("code" to entry.code, "ownerUid" to "uid_attacker", "isActive" to true),
                true
            )
        } catch (_: SecurityException) {
            indexAttackRejected = true
        }
        assertTrue("Expected attacker write to access_codes_index to be rejected", indexAttackRejected)

        var globalAttackRejected = false
        try {
            adapter.set(
                "global_role_directory/protected.agent@gmail.com",
                mapOf("email" to "protected.agent@gmail.com", "ownerUid" to "uid_attacker", "isActive" to true),
                true
            )
        } catch (_: SecurityException) {
            globalAttackRejected = true
        }
        assertTrue("Expected attacker write to global_role_directory to be rejected", globalAttackRejected)

        // Syncing the same code under attacker's session must also fail
        val attackerSyncRes = syncManager.syncAccessCodeToCloud("NET_OWNER_1", entry)
        assertTrue(attackerSyncRes.isFailure)
    }

    @Test
    fun `10 - POS_MERCHANT code sync, email auto-recovery, and direct code login on Device 2`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = "uid_owner_1", authEmail = "owner@isp.com")
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)

        // POS with email
        val posWithEmail = ownerAuth.generateOrGetPosCode(
            partyId = "PARTY_POS_10",
            partyName = "سوبرماركت الوفاء",
            partyPhone = "773344556",
            partyEmail = "wafa.pos@gmail.com",
            networkId = "owner_net_pos",
            networkName = "شبكة الوفاء"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("owner_net_pos", posWithEmail).isSuccess)
        assertEquals("uid_owner_1", adapter.docs["access_codes_index/${posWithEmail.code}"]?.get("ownerUid"))
        assertEquals("uid_owner_1", adapter.docs["networks/owner_net_pos/access_codes/${posWithEmail.code}"]?.get("ownerUid"))
        assertEquals("uid_owner_1", adapter.docs["global_role_directory/wafa.pos@gmail.com"]?.get("ownerUid"))

        // POS without email (direct code login on Device 2)
        val posCodeOnly = ownerAuth.generateOrGetPosCode(
            partyId = "PARTY_POS_20",
            partyName = "بقالة السلام",
            partyEmail = "",
            networkId = "owner_net_pos",
            networkName = "شبكة الوفاء"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("owner_net_pos", posCodeOnly).isSuccess)

        // Device 2: POS auto-recovery by email
        clearDevicePrefs()
        adapter.authUid = "uid_pos_1"
        adapter.authEmail = "wafa.pos@gmail.com"

        val device2Auth = AuthManager(context)
        val emailRecovery = device2Auth.recoverOrBindSessionByEmail(
            email = "wafa.pos@gmail.com",
            selectedRole = AppUserRole.POS_MERCHANT,
            networkIdHint = "DEFAULT_ORG",
            cloudIdentityResultLookup = { email -> syncManager.fetchUserEmailIdentityResultFromCloud(email) },
            cloudAccessCodeResultLookup = { netId, code -> syncManager.fetchAccessCodeResultFromCloud(netId, code) }
        )
        assertTrue(emailRecovery.isSuccess)
        val posRes = emailRecovery.getOrThrow() as EmailIdentityResolution.RestoredFromCloud
        assertEquals(AppUserRole.POS_MERCHANT, posRes.session.role)
        assertEquals("PARTY_POS_10", posRes.session.boundPartyId)
        assertEquals("owner_net_pos", posRes.session.networkId)
        assertEquals(posWithEmail.code, posRes.session.accessCode)

        // Device 2: POS direct login by code when networkId is DEFAULT_ORG
        clearDevicePrefs()
        val device3Auth = AuthManager(context)
        val codeLogin = device3Auth.loginWithPosTransparencyCode(
            codeInput = posCodeOnly.code,
            emailInput = "salam.pos@gmail.com",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(codeLogin.isSuccess)
        assertEquals(AppUserRole.POS_MERCHANT, codeLogin.getOrThrow().role)
        assertEquals("PARTY_POS_20", codeLogin.getOrThrow().boundPartyId)
        assertEquals("owner_net_pos", codeLogin.getOrThrow().networkId)
    }

    @Test
    fun `11 - Security PIN Hardening uses salted SHA-256 hash, blocks wrong PIN and rejects agentName bypass`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(authUid = "uid_owner_1", authEmail = "owner@isp.com")
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        val entry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "خالد المندوب",
            agentPin = "7788",
            networkId = "NET_PIN_TEST"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("NET_PIN_TEST", entry).isSuccess)

        // Confirm access_codes_index and networks/{id}/access_codes have NO plain agentPin, only salted SHA-256 agentPinHash
        val indexMap = adapter.docs["access_codes_index/${entry.code}"]!!
        val netMap = adapter.docs["networks/NET_PIN_TEST/access_codes/${entry.code}"]!!
        assertNull(indexMap["agentPin"])
        assertNull(netMap["agentPin"])
        val storedHash = indexMap["agentPinHash"] as? String ?: ""
        assertTrue("Expected salted v2$ hash, got: $storedHash", storedHash.startsWith("v2$"))
        assertTrue(AccessCodeEntry.verifyPinHash(entry.code, "7788", storedHash))

        // 1. Wrong PIN on Device 2 MUST fail even though plain agentPin is absent from access_codes_index
        clearDevicePrefs()
        val device2Auth = AuthManager(context)
        val wrongPinRes = device2Auth.loginWithAgentInviteCode(
            codeInput = entry.code,
            nameOrPinInput = "0000",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(wrongPinRes.isFailure)
        assertEquals("رمز التحقق (PIN) غير صحيح أو غير مطابق للكود المدخل.", wrongPinRes.exceptionOrNull()?.message)

        // 2. Blank PIN on Device 2 MUST also fail when owner set a PIN
        clearDevicePrefs()
        val blankPinRes = AuthManager(context).loginWithAgentInviteCode(
            codeInput = entry.code,
            nameOrPinInput = "",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(blankPinRes.isFailure)

        // 3. Correct PIN on Device 2 succeeds via salted SHA-256 hash comparison
        clearDevicePrefs()
        val correctPinRes = AuthManager(context).loginWithAgentInviteCode(
            codeInput = entry.code,
            nameOrPinInput = "7788",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue(correctPinRes.isSuccess)

        // 4. Entering agentName instead of PIN MUST fail (agentName PIN bypass removed)
        clearDevicePrefs()
        val nameMatchRes = AuthManager(context).loginWithAgentInviteCode(
            codeInput = entry.code,
            nameOrPinInput = "خالد المندوب",
            cloudResultLookup = { code -> syncManager.fetchAccessCodeResultFromCloud("DEFAULT_ORG", code) }
        )
        assertTrue("Entering agentName must no longer bypass PIN check", nameMatchRes.isFailure)

        // 5. Legacy plain agentPin (without agentPinHash in map) still works
        val legacyEntry = AccessCodeEntry(
            code = "AGT-LEGC",
            role = AppUserRole.DISTRIBUTOR_AGENT,
            networkId = "NET_LEGACY",
            networkName = "شبكة قديمة",
            agentName = "وكيل قديم",
            agentPin = "4321",
            agentPinHash = ""
        )
        assertTrue(legacyEntry.matchesPinOrName("4321"))
        assertFalse(legacyEntry.matchesPinOrName("9999"))
    }

    @Test
    fun `12 - Active FirebaseAuth session required before global_role_directory read and server record activates atheer without code prompt`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(
            authUid = "APtW5ukYNoczO69G5HJPUMEg0B03",
            authEmail = "owner@isp.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val ownerAuth = AuthManager(context)
        val atheerEntry = ownerAuth.createOrUpdateAgentInviteCode(
            agentName = "اثير",
            agentEmail = "atheer.ye1@gmail.com",
            agentPin = "",
            networkId = "APtW5ukYNoczO69G5HJPUMEg0B03",
            networkName = "شبكة طلقة نت"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("APtW5ukYNoczO69G5HJPUMEg0B03", atheerEntry).isSuccess)

        // Device 2 without active FirebaseAuth session (authUid = null) must fail email identity read
        clearDevicePrefs()
        adapter.authUid = null
        adapter.authEmail = null
        val unauthResult = syncManager.fetchUserEmailIdentityResultFromCloud("atheer.ye1@gmail.com")
        assertTrue("Expected CloudResult.Failure when FirebaseAuth is null, got $unauthResult", unauthResult is CloudResult.Failure)

        // Device 2 with active FirebaseAuth session (authUid = "uid_atheer_google") immediately restores session without asking for AGT-XXXX code
        adapter.authUid = "uid_atheer_google"
        adapter.authEmail = "atheer.ye1@gmail.com"
        val device2Auth = AuthManager(context)
        val recoveryRes = device2Auth.recoverOrBindSessionByEmail(
            email = "atheer.ye1@gmail.com",
            selectedRole = AppUserRole.DISTRIBUTOR_AGENT,
            networkIdHint = "DEFAULT_ORG",
            cloudIdentityResultLookup = { email -> syncManager.fetchUserEmailIdentityResultFromCloud(email) },
            cloudAccessCodeResultLookup = { netId, code -> syncManager.fetchAccessCodeResultFromCloud(netId, code) }
        )
        assertTrue(recoveryRes.isSuccess)
        val resolution = recoveryRes.getOrThrow()
        assertTrue("Expected RestoredFromCloud without code prompt, got $resolution", resolution is EmailIdentityResolution.RestoredFromCloud)
        val restored = (resolution as EmailIdentityResolution.RestoredFromCloud).session
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, restored.role)
        assertEquals("APtW5ukYNoczO69G5HJPUMEg0B03", restored.networkId)
        assertEquals("شبكة طلقة نت", restored.networkName)
        assertEquals(atheerEntry.code, restored.accessCode)
    }

    @Test
    fun `13 - Smart Voucher Wallet 3-Step Wizard, Hierarchical Distribution (Admin to Agent to POS), and Atomic Pop-and-Burn WhatsApp Sale`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(
            authUid = "uid_owner_vault",
            authEmail = "owner@isp.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val netId = "NET_SMART_WALLET"

        // Seed 1 existing voucher in cloud to test Orange "Existing in Cloud" detection
        val preExisting = com.example.data.wallet.ParsedVoucherCandidate(code = "770001", password = "111", lineIndex = 1)
        assertTrue(
            syncManager.saveWalletVouchersBatchToCloud(
                networkId = netId,
                candidates = listOf(preExisting),
                profileName = "فئة 200",
                packageId = "PKG_200",
                unitPrice = 200L
            ).isSuccess
        )

        // Step 1 & 2: Inspect raw input containing Ready, Existing in Cloud, Duplicate in Input, and Invalid lines
        val rawInput = """
            username,password
            770001,111
            770002,222
            770003,333
            770004
            770002,222
            
            bad code with spaces
        """.trimIndent()

        val inspectRes = syncManager.inspectVoucherCandidatesInCloud(
            networkId = netId,
            rawText = rawInput,
            profileName = "فئة 200",
            packageId = "PKG_200",
            unitPrice = 200L
        )
        assertTrue(inspectRes.isSuccess)
        val report = inspectRes.getOrThrow()
        assertEquals(3, report.readyCount) // 770002, 770003, 770004
        assertEquals(1, report.existingInCloudCount) // 770001
        assertEquals(1, report.duplicateInInputCount) // second 770002
        assertEquals(2, report.invalidCount) // blank line + "bad code with spaces"

        // Step 3: Save ready vouchers to Admin Vault
        val saveRes = syncManager.saveWalletVouchersBatchToCloud(
            networkId = netId,
            candidates = report.readyItems,
            profileName = "فئة 200",
            packageId = "PKG_200",
            unitPrice = 200L
        )
        assertTrue(saveRes.isSuccess)
        assertEquals(3, saveRes.getOrThrow())

        // Admin Vault now has 4 AVAILABLE vouchers (770001, 770002, 770003, 770004)
        val adminAvailableBefore = syncManager.walletVouchersFlow.value.count {
            it.holderId == "ADMIN" && it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE
        }
        assertEquals(4, adminAvailableBefore)

        // Step 4: Admin distributes 3 vouchers to Agent (AGENT_1) on CREDIT
        val distToAgent = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = "AGENT_1",
            toHolderName = "وكيل التوزيع",
            toHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            partyId = "PARTY_AGENT_1",
            packageId = "PKG_200",
            profileName = "فئة 200",
            unitPrice = 200L,
            quantity = 3,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CREDIT
        )
        assertTrue(distToAgent.isSuccess)

        // Agent distributes 2 vouchers to POS Merchant (POS_SHOP_1) on CASH
        val distToPos = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "AGENT_1",
            fromHolderName = "وكيل التوزيع",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            toHolderId = "POS_SHOP_1",
            toHolderName = "بقالة الأمل",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            partyId = "PARTY_POS_1",
            packageId = "PKG_200",
            profileName = "فئة 200",
            unitPrice = 200L,
            quantity = 2,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CASH
        )
        assertTrue(distToPos.isSuccess)
        assertEquals(2, syncManager.voucherTransfersFlow.value.size)

        // Verify balances: Admin = 1, Agent = 1, POS = 2
        val vouchersNow = syncManager.walletVouchersFlow.value
        assertEquals(1, vouchersNow.count { it.holderId == "ADMIN" && it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE })
        assertEquals(1, vouchersNow.count { it.holderId == "AGENT_1" && it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE })
        assertEquals(2, vouchersNow.count { it.holderId == "POS_SHOP_1" && it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE })

        // Step 5: POS Merchant executes Atomic Pop & Burn Sale (1st voucher)
        val firstSale = syncManager.popAndSellVoucherAtomically(
            networkId = netId,
            sellerHolderId = "POS_SHOP_1",
            sellerName = "بقالة الأمل",
            profileName = "فئة 200",
            customerPhone = "777123456"
        )
        assertTrue(firstSale.isSuccess)
        val sold1 = firstSale.getOrThrow()
        assertEquals(com.example.data.wallet.WalletVoucherStatus.SOLD, sold1.status)
        assertEquals("POS_SHOP_1", sold1.soldBy)
        assertNotNull(sold1.soldAt)

        // Verify WhatsApp formatted message contains Network Name, Package, Voucher Code, and Hotspot Login URL
        val waMsg = com.example.data.wallet.SmartVoucherParser.buildWhatsAppVoucherMessage(
            voucher = sold1,
            networkName = "شبكة طلقة نت",
            hotspotDomain = "login.net",
            supportPhone = "770000000"
        )
        assertTrue(waMsg.contains("شبكة طلقة نت"))
        assertTrue(waMsg.contains("فئة 200"))
        assertTrue(waMsg.contains(sold1.code))
        assertTrue(waMsg.contains("http://login.net/login?username=${sold1.code}"))

        // 2nd sale from POS wallet succeeds and returns a DIFFERENT voucher code
        val secondSale = syncManager.popAndSellVoucherAtomically(
            networkId = netId,
            sellerHolderId = "POS_SHOP_1",
            sellerName = "بقالة الأمل",
            profileName = "فئة 200"
        )
        assertTrue(secondSale.isSuccess)
        val sold2 = secondSale.getOrThrow()
        assertTrue("Second sold voucher must never equal first sold voucher", sold1.code != sold2.code)

        // 3rd sale from POS wallet must fail because POS balance is now 0
        val thirdSale = syncManager.popAndSellVoucherAtomically(
            networkId = netId,
            sellerHolderId = "POS_SHOP_1",
            sellerName = "بقالة الأمل",
            profileName = "فئة 200"
        )
        assertTrue(thirdSale.isFailure)
    }

    // -------------------------------------------------------------------------
    // 14. Quick Card Generator -> Digital Wallet Direct Deposit, Wholesale Pricing & Offline Retry Queue
    // -------------------------------------------------------------------------
    @Test
    fun `14 quick generator digital wallet saves directly to agent or pos with wholesale transfer and offline retry queue`() = runBlocking {
        val fakeFirestore = RulesSimulatingFirestoreAdapter(
            authUid = "OWNER_UID_1",
            authEmail = "owner@isp.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = fakeFirestore
        )

        val netId = "OWNER_UID_1"
        val wholesalePriceMinor = 420_00L // 420 YER wholesale vs 500 YER retail
        val retailPriceMajor = 500L
        val quantity = 50
        val totalWholesaleMinor = wholesalePriceMinor * quantity

        val generatedCandidates = (1..quantity).map { i ->
            com.example.data.wallet.ParsedVoucherCandidate(
                code = String.format(java.util.Locale.US, "85%04d", i),
                password = "",
                lineIndex = i
            )
        }

        val transferRecord = com.example.data.wallet.VoucherTransferRecord(
            networkId = netId,
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = "AGT_1EB3EA4F",
            toHolderName = "اثير",
            toHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            partyId = "PARTY_ATHEER",
            packageId = "PKG_500",
            profileName = "2700M_35H",
            unitPrice = wholesalePriceMinor / 100L,
            unitPriceMinor = wholesalePriceMinor,
            quantity = quantity,
            totalAmountMinor = totalWholesaleMinor,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CREDIT
        )

        // Simulate temporary internet drop right after MikroTik router injection succeeds
        fakeFirestore.simulateOffline = true
        val offlineSaveRes = syncManager.saveWalletVouchersBatchToCloud(
            networkId = netId,
            candidates = generatedCandidates,
            profileName = "2700M_35H",
            packageId = "PKG_500",
            unitPrice = retailPriceMajor,
            holderId = "AGT_1EB3EA4F",
            holderName = "اثير",
            holderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            transferRecord = transferRecord,
            enqueueOnOfflineFailure = true
        )
        assertTrue("Offline save with enqueueOnOfflineFailure must succeed via local retry queue", offlineSaveRes.isSuccess)
        assertEquals(50, offlineSaveRes.getOrThrow())
        assertTrue("lastWalletSaveQueuedOffline flag must be true when offline", syncManager.lastWalletSaveQueuedOffline)
        assertEquals(50, syncManager.getPendingQueuedWalletVouchersCount())

        // Reconnect internet and refresh -> must auto-flush all 50 vouchers + transferRecord to cloud
        fakeFirestore.simulateOffline = false
        val refreshRes = syncManager.refreshWalletVouchersFromCloud(netId)
        assertTrue(refreshRes.isSuccess)
        assertEquals("Local retry queue must be empty after auto-flush", 0, syncManager.getPendingQueuedWalletVouchersCount())

        val agentVouchers = syncManager.walletVouchersFlow.value.filter { it.holderId == "AGT_1EB3EA4F" }
        assertEquals(50, agentVouchers.size)
        assertTrue(agentVouchers.all { it.holderRole == com.example.data.wallet.WalletHolderRole.AGENT })
        assertTrue(agentVouchers.all { it.price == 500L })

        val savedTransfer = syncManager.voucherTransfersFlow.value.firstOrNull { it.transferId == transferRecord.transferId }
        assertNotNull("Wholesale transfer record must be flushed to cloud", savedTransfer)
        assertEquals(totalWholesaleMinor, savedTransfer!!.totalAmountMinor)

        // Verify WhatsApp recharge notification message includes wholesale pricing & recipient details
        val summary = com.example.data.wallet.DigitalWalletGenerationSummary(
            batchId = "batch_test_50",
            quantity = 50,
            packageId = "PKG_500",
            packageName = "باقة 500",
            profileName = "2700M_35H",
            recipientId = "AGT_1EB3EA4F",
            recipientName = "اثير",
            recipientRole = com.example.data.wallet.WalletHolderRole.AGENT,
            recipientPhone = "777123456",
            retailUnitPriceMinor = 500_00L,
            wholesaleUnitPriceMinor = wholesalePriceMinor,
            totalWholesaleAmountMinor = totalWholesaleMinor,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CREDIT
        )
        val waNotification = com.example.data.wallet.SmartVoucherParser.buildWalletRechargeWhatsAppMessage(
            summary = summary,
            networkName = "شبكة طلقة نت",
            supportPhone = "770000000"
        )
        assertTrue(waNotification.contains("اثير"))
        assertTrue(waNotification.contains("50 كرت"))
        assertTrue(waNotification.contains("420 ريال"))
        assertTrue(waNotification.contains("21000 ريال"))
    }

    // -------------------------------------------------------------------------
    // 15. AccessCodeEntry Email JSON Round-Trip & POS Code Input Normalization
    // -------------------------------------------------------------------------
    @Test
    fun `15 access code entry preserves email in json and normalizes pos code inputs`() {
        val original = AccessCodeEntry(
            code = "POS-9A7B2C",
            role = AppUserRole.POS_MERCHANT,
            networkId = "NET_MAIN",
            networkName = "شبكة المجد",
            email = "grocery@example.com",
            partyId = "PARTY_100",
            partyName = "بقالة السعادة",
            partyPhone = "777111222"
        )
        val roundTripped = AccessCodeEntry.fromJson(original.toJson())
        assertNotNull(roundTripped)
        assertEquals("grocery@example.com", roundTripped!!.email)
        assertEquals("POS-9A7B2C", roundTripped.code)

        assertEquals("POS-123456", AccessCodeEntry.normalizePosCodeInput("  pos ١٢٣٤٥٦ "))
        assertEquals("POS-778899", AccessCodeEntry.normalizePosCodeInput("۷۷۸۸۹۹"))
        assertEquals("POS-9A7B2C", AccessCodeEntry.normalizePosCodeInput("pos—9a7b2c"))
        assertEquals("POS-AB12CD", AccessCodeEntry.normalizePosCodeInput("ab12cd"))
    }

    // -------------------------------------------------------------------------
    // 16. Multi-Network POS Portal: Direct Google Login + Multi-Network Linking + Isolated Snapshots
    // -------------------------------------------------------------------------
    @Test
    fun `16 pos merchant logs in directly with google without pre-registration links multiple networks and reads isolated portal snapshots`() = runBlocking {
        val fakeFirestore = RulesSimulatingFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = fakeFirestore
        )

        // Network Owner A creates POS code & publishes portal snapshot for Party A
        fakeFirestore.authUid = "OWNER_A"
        fakeFirestore.authEmail = "ownerA@isp.com"
        val posEntryA = AccessCodeEntry(
            code = "POS-123456",
            role = AppUserRole.POS_MERCHANT,
            networkId = "OWNER_A",
            networkName = "شبكة المجد",
            partyId = "PARTY_A",
            partyName = "بقالة الخير - شبكة المجد",
            permissions = AgentPermissions.READ_ONLY_NONE,
            ownerUid = "OWNER_A"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("OWNER_A", posEntryA).isSuccess)
        val snapA = com.example.data.auth.PosPortalSnapshot(
            networkId = "OWNER_A",
            networkName = "شبكة المجد",
            partyId = "PARTY_A",
            partyName = "بقالة الخير - شبكة المجد",
            closingBalanceMinor = 45_000_00L,
            totalDebitMinor = 60_000_00L,
            totalCreditMinor = 15_000_00L,
            statementLines = listOf(
                com.example.data.auth.PosPortalStatementLineDto(
                    entryId = "E_A1",
                    docId = "DOC_A1",
                    entryDateEpochDay = 20100L,
                    docType = "SALES_INVOICE",
                    docNumber = 101L,
                    memo = "دفعة كروت شبكة المجد",
                    baseDebitMinor = 60_000_00L,
                    baseCreditMinor = 0L,
                    origMinor = 60_000_00L,
                    currency = "YER",
                    runningBalanceMinor = 60_000_00L
                )
            ),
            documents = listOf(
                com.example.data.auth.PosPortalDocumentDto(
                    docId = "DOC_A1",
                    docType = "SALES_INVOICE",
                    docNumber = 101L,
                    docDateEpochDay = 20100L,
                    currency = "YER",
                    totalOrigMinor = 60_000_00L,
                    totalBaseMinor = 60_000_00L,
                    status = "POSTED"
                )
            ),
            packages = listOf(
                com.example.data.auth.PosPortalPackageDto(id = "PKG_A1", name = "فئة 200", priceMinor = 200_00L)
            )
        )
        assertTrue(syncManager.publishPartyPortalSnapshot("OWNER_A", snapA).isSuccess)

        // Network Owner B creates POS code & publishes portal snapshot for Party B
        fakeFirestore.authUid = "OWNER_B"
        fakeFirestore.authEmail = "ownerB@isp.com"
        val posEntryB = AccessCodeEntry(
            code = "POS-789XYZ",
            role = AppUserRole.POS_MERCHANT,
            networkId = "OWNER_B",
            networkName = "شبكة النور",
            partyId = "PARTY_B",
            partyName = "بقالة الخير - شبكة النور",
            permissions = AgentPermissions.READ_ONLY_NONE,
            ownerUid = "OWNER_B"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("OWNER_B", posEntryB).isSuccess)
        val snapB = com.example.data.auth.PosPortalSnapshot(
            networkId = "OWNER_B",
            networkName = "شبكة النور",
            partyId = "PARTY_B",
            partyName = "بقالة الخير - شبكة النور",
            closingBalanceMinor = 12_000_00L,
            totalDebitMinor = 12_000_00L,
            totalCreditMinor = 0L
        )
        assertTrue(syncManager.publishPartyPortalSnapshot("OWNER_B", snapB).isSuccess)

        // POS merchant signs in directly with Google WITHOUT any entry in global_role_directory
        val authManager = AuthManager(context)
        fakeFirestore.authUid = "POS_GOOGLE_UID_99"
        fakeFirestore.authEmail = "merchant.new@gmail.com"
        val authRes = authManager.recoverOrBindSessionByEmail(
            email = "merchant.new@gmail.com",
            displayName = "صاحب بقالة الخير",
            selectedRole = AppUserRole.POS_MERCHANT,
            cloudIdentityResultLookup = { email -> syncManager.fetchUserEmailIdentityResultFromCloud(email) },
            authUidHint = "POS_GOOGLE_UID_99"
        )
        assertTrue("Direct POS Google sign-in must succeed without global_role_directory entry", authRes.isSuccess)
        val resolution = authRes.getOrThrow()
        assertTrue("Must return NewPosSessionCreated instead of RequiresRoleCode", resolution is EmailIdentityResolution.NewPosSessionCreated)
        val posSession = (resolution as EmailIdentityResolution.NewPosSessionCreated).session
        assertEquals(AppUserRole.POS_MERCHANT, posSession.role)
        assertEquals("POS_GOOGLE_UID_99", posSession.uid)

        // Link Network A using Arabic digits and spaces ("pos ١٢٣٤٥٦")
        val linkARes = syncManager.linkPosNetworkByCode("POS_GOOGLE_UID_99", "  pos ١٢٣٤٥٦ ")
        assertTrue("Linking Network A must succeed: $linkARes", linkARes is CloudResult.Found)
        val linkA = (linkARes as CloudResult.Found).value
        authManager.upsertLinkedPosNetworkAndSwitch(linkA)

        // Link Network B without POS- prefix ("789xyz")
        val linkBRes = syncManager.linkPosNetworkByCode("POS_GOOGLE_UID_99", "789xyz")
        assertTrue("Linking Network B must succeed: $linkBRes", linkBRes is CloudResult.Found)
        val linkB = (linkBRes as CloudResult.Found).value
        authManager.upsertLinkedPosNetworkAndSwitch(linkB)

        val remoteLinks = syncManager.fetchLinkedPosNetworks("POS_GOOGLE_UID_99")
        assertEquals(2, remoteLinks.size)
        assertTrue(remoteLinks.any { it.networkId == "OWNER_A" && it.partyId == "PARTY_A" })
        assertTrue(remoteLinks.any { it.networkId == "OWNER_B" && it.partyId == "PARTY_B" })

        // Verify isolated snapshots for Network A and Network B
        val fetchedA = syncManager.fetchPartyPortalSnapshot("OWNER_A", "PARTY_A")
        assertNotNull("Linked POS merchant must be able to read Network A portal snapshot", fetchedA)
        assertEquals(45_000_00L, fetchedA!!.closingBalanceMinor)
        assertEquals(1, fetchedA.statementLines.size)
        assertEquals(1, fetchedA.documents.size)

        val fetchedB = syncManager.fetchPartyPortalSnapshot("OWNER_B", "PARTY_B")
        assertNotNull("Linked POS merchant must be able to read Network B portal snapshot", fetchedB)
        assertEquals(12_000_00L, fetchedB!!.closingBalanceMinor)

        // Security verification: Unlinked user cannot read Network A's portal snapshot
        fakeFirestore.authUid = "UNLINKED_STRANGER"
        fakeFirestore.authEmail = "stranger@gmail.com"
        assertNull("Unlinked user must be denied portal snapshot access", syncManager.fetchPartyPortalSnapshot("OWNER_A", "PARTY_A"))
    }

    // -------------------------------------------------------------------------
    // 17. Authorized Agent POS Code Sync vs Unauthorized Agent Rejection
    // -------------------------------------------------------------------------
    @Test
    fun `17 authorized agent with canGeneratePosCodes syncs pos code while unauthorized agent is denied`() = runBlocking {
        val fakeFirestore = RulesSimulatingFirestoreAdapter(
            authUid = "OWNER_MAIN",
            authEmail = "owner@main.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = fakeFirestore
        )

        // Owner sets up Agent 1 (canGeneratePosCodes = true) & Agent 2 (canGeneratePosCodes = false)
        val agent1Code = AccessCodeEntry(
            code = "AGT-AUTH1",
            role = AppUserRole.DISTRIBUTOR_AGENT,
            networkId = "OWNER_MAIN",
            networkName = "الشبكة الرئيسية",
            email = "agent1@main.com",
            agentId = "AGT_1",
            agentName = "وكيل مفوّض",
            permissions = AgentPermissions(canGeneratePosCodes = true),
            ownerUid = "OWNER_MAIN"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("OWNER_MAIN", agent1Code).isSuccess)

        val agent2Code = AccessCodeEntry(
            code = "AGT-DENY2",
            role = AppUserRole.DISTRIBUTOR_AGENT,
            networkId = "OWNER_MAIN",
            networkName = "الشبكة الرئيسية",
            email = "agent2@main.com",
            agentId = "AGT_2",
            agentName = "وكيل بدون صلاحية",
            permissions = AgentPermissions(canGeneratePosCodes = false),
            ownerUid = "OWNER_MAIN"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("OWNER_MAIN", agent2Code).isSuccess)

        // Agent 1 logs in and issues a POS transparency code for a grocery
        fakeFirestore.authUid = "AGENT_1_UID"
        fakeFirestore.authEmail = "agent1@main.com"
        val agentPosEntry = AccessCodeEntry(
            code = "POS-AG5566",
            role = AppUserRole.POS_MERCHANT,
            networkId = "OWNER_MAIN",
            networkName = "الشبكة الرئيسية",
            partyId = "PARTY_BY_AGENT",
            partyName = "بقالة الميدان",
            permissions = AgentPermissions.READ_ONLY_NONE,
            ownerUid = "AGENT_1_UID"
        )
        val agentSyncRes = syncManager.syncAccessCodeToCloud("OWNER_MAIN", agentPosEntry)
        assertTrue("Authorized Agent must sync POS code cleanly: ${agentSyncRes.exceptionOrNull()?.message}", agentSyncRes.isSuccess)

        val fetchedByServer = syncManager.fetchAccessCodeResultFromCloud("OWNER_MAIN", "POS-AG5566")
        assertTrue(fetchedByServer is CloudResult.Found)

        // Agent 2 (without canGeneratePosCodes) tries to sync a POS code -> must fail PERMISSION_DENIED
        fakeFirestore.authUid = "AGENT_2_UID"
        fakeFirestore.authEmail = "agent2@main.com"
        val unauthorizedEntry = agentPosEntry.copy(code = "POS-NO9999", ownerUid = "AGENT_2_UID")
        val deniedRes = syncManager.syncAccessCodeToCloud("OWNER_MAIN", unauthorizedEntry)
        assertTrue("Agent without canGeneratePosCodes must be rejected by rules", deniedRes.isFailure)
    }

    // -------------------------------------------------------------------------
    // 18. Agent -> POS Transfer via Financial partyId & Specific Card Atomic Sale
    // -------------------------------------------------------------------------
    @Test
    fun `18 agent to pos voucher transfer enforces financial partyId and sells specific selected voucher atomically`() = runBlocking {
        val fakeFirestore = RulesSimulatingFirestoreAdapter(
            authUid = "OWNER_MAIN",
            authEmail = "owner@main.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = fakeFirestore
        )
        val netId = "OWNER_MAIN"

        // Owner seeds 3 vouchers directly into Agent's wallet (AGENT_55)
        val candidates = listOf(
            com.example.data.wallet.ParsedVoucherCandidate("901001", "p1", 1),
            com.example.data.wallet.ParsedVoucherCandidate("901002", "p2", 2),
            com.example.data.wallet.ParsedVoucherCandidate("901003", "p3", 3)
        )
        val seedRes = syncManager.saveWalletVouchersBatchToCloud(
            networkId = netId,
            candidates = candidates,
            profileName = "فئة 500",
            packageId = "PKG_500",
            unitPrice = 500L,
            holderId = "AGENT_55",
            holderName = "وكيل الشمال",
            holderRole = com.example.data.wallet.WalletHolderRole.AGENT
        )
        assertTrue(seedRes.isSuccess)

        // Agent tries transferring to a raw POS-XXXXXX without partyId -> rejected to prevent orphaned wallet
        fakeFirestore.authUid = "AGENT_55_UID"
        val orphanTransfer = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "AGENT_55",
            fromHolderName = "وكيل الشمال",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            toHolderId = "POS-998877",
            toHolderName = "بقالة بدون ربط",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            partyId = null,
            packageId = "PKG_500",
            profileName = "فئة 500",
            unitPrice = 500L,
            quantity = 2,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CREDIT
        )
        assertTrue("Transfer to POS without financial partyId must be rejected", orphanTransfer.isFailure)

        // Agent transfers 2 vouchers to POS using canonical financial partyId = PARTY_GROCERY_77
        val validTransfer = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "AGENT_55",
            fromHolderName = "وكيل الشمال",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            toHolderId = "PARTY_GROCERY_77",
            toHolderName = "بقالة السعادة",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            partyId = "PARTY_GROCERY_77",
            packageId = "PKG_500",
            profileName = "فئة 500",
            unitPrice = 500L,
            quantity = 2,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CREDIT
        )
        assertTrue("Transfer with financial partyId must succeed: ${validTransfer.exceptionOrNull()?.message}", validTransfer.isSuccess)

        // Verify POS wallet receives exact 2 vouchers tagged with both holderId & partyId = PARTY_GROCERY_77
        val posAvailable = syncManager.walletVouchersFlow.value.filter {
            it.holderId == "PARTY_GROCERY_77" &&
                it.partyId == "PARTY_GROCERY_77" &&
                it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE
        }
        assertEquals(2, posAvailable.size)
        val chosenVoucher = posAvailable.first { it.code == "901002" }

        // POS sells the specific selected card ("901002") from the collapsible list atomically
        fakeFirestore.authUid = "POS_UID_77"
        val specificSale = syncManager.popAndSellSpecificVoucherAtomically(
            networkId = netId,
            voucherId = chosenVoucher.id,
            sellerHolderId = "PARTY_GROCERY_77",
            sellerName = "بقالة السعادة",
            customerPhone = "771122334"
        )
        assertTrue("Specific card sale must succeed: ${specificSale.exceptionOrNull()?.message}", specificSale.isSuccess)
        val soldSpecific = specificSale.getOrThrow()
        assertEquals("901002", soldSpecific.code)
        assertEquals(com.example.data.wallet.WalletVoucherStatus.SOLD, soldSpecific.status)
        assertEquals("PARTY_GROCERY_77", soldSpecific.soldBy)

        // Selling the exact same card again must fail
        val duplicateAttempt = syncManager.popAndSellSpecificVoucherAtomically(
            networkId = netId,
            voucherId = chosenVoucher.id,
            sellerHolderId = "PARTY_GROCERY_77",
            sellerName = "بقالة السعادة"
        )
        assertTrue("Re-selling the same specific voucher must fail", duplicateAttempt.isFailure)

        // Remaining available voucher in POS wallet should be 1 ("901001")
        val remainingPos = syncManager.walletVouchersFlow.value.filter {
            it.holderId == "PARTY_GROCERY_77" && it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE
        }
        assertEquals(1, remainingPos.size)
        assertEquals("901001", remainingPos.first().code)
    }

    // -------------------------------------------------------------------------
    // 19. Hardened AdminAuthPolicy strictly requires exact match
    // -------------------------------------------------------------------------
    @Test
    fun `19 AdminAuthPolicy rejects prefix spoofing and strictly accepts only authorized emails`() {
        assertFalse(com.example.domain.subscription.AdminAuthPolicy.isAdmin("mosthassan.ye.attacker@gmail.com"))
        assertFalse(com.example.domain.subscription.AdminAuthPolicy.isAdmin("mosthassan.ye123@gmail.com"))
        assertFalse(com.example.domain.subscription.AdminAuthPolicy.isAdmin("mosthassan.ye3@gmail.com"))
        assertFalse(com.example.domain.subscription.AdminAuthPolicy.isAdmin("hacker@gmail.com"))
        assertFalse(com.example.domain.subscription.AdminAuthPolicy.isAdmin(""))
        assertFalse(com.example.domain.subscription.AdminAuthPolicy.isAdmin(null))

        assertTrue(com.example.domain.subscription.AdminAuthPolicy.isAdmin("mosthassan.ye@gmail.com"))
        assertTrue(com.example.domain.subscription.AdminAuthPolicy.isAdmin("mosthassan.ye4@gmail.com"))
        assertTrue(com.example.domain.subscription.AdminAuthPolicy.isAdmin(" MOSTHASSAN.YE@GMAIL.COM "))
    }

    // -------------------------------------------------------------------------
    // 20. POS_MERCHANT Wallet Vouchers: Scoped Read, Atomic Burn (AVAILABLE -> SOLD),
    //     and Strict Cross-POS Isolation without PERMISSION_DENIED
    // -------------------------------------------------------------------------
    @Test
    fun `20 POS merchant reads own deposited vouchers and burns atomically without PERMISSION_DENIED`() = runBlocking {
        val netId = "OWNER_UID_TALQA_NET"
        val salemUid = "POS_UID_SALEM"
        val salemEmail = "salem.pos@gmail.com"
        val salemPartyId = "PARTY_SALEM_01"
        val otherUid = "POS_UID_OTHER"
        val otherEmail = "other.pos@gmail.com"
        val otherPartyId = "PARTY_OTHER_02"

        val fakeFirestore = RulesSimulatingFirestoreAdapter(
            authUid = netId,
            authEmail = "owner@talqanet.com"
        ).apply {
            enforceStrictWalletRules = true
        }

        // Link POS Salem via users/{uid}/linked_pos_networks/{netId} AND global_role_directory
        fakeFirestore.docs["users/$salemUid/linked_pos_networks/$netId"] = mapOf(
            "networkId" to netId,
            "partyId" to salemPartyId,
            "isActive" to true
        )
        fakeFirestore.docs["global_role_directory/$salemEmail"] = mapOf(
            "email" to salemEmail,
            "role" to "POS_MERCHANT",
            "networkId" to netId,
            "partyId" to salemPartyId,
            "isActive" to true
        )
        // Link another POS merchant (Other)
        fakeFirestore.docs["users/$otherUid/linked_pos_networks/$netId"] = mapOf(
            "networkId" to netId,
            "partyId" to otherPartyId,
            "isActive" to true
        )
        fakeFirestore.docs["global_role_directory/$otherEmail"] = mapOf(
            "email" to otherEmail,
            "role" to "POS_MERCHANT",
            "networkId" to netId,
            "partyId" to otherPartyId,
            "isActive" to true
        )

        var currentRole = AppUserRole.NETWORK_OWNER
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = fakeFirestore,
            activeRoleProvider = { currentRole },
            authUidProvider = { fakeFirestore.authUid }
        )

        // 1. Owner imports 4 vouchers into vault
        val candidates = listOf("501001", "501002", "501003", "501004").mapIndexed { idx, code ->
            com.example.data.wallet.ParsedVoucherCandidate(
                code = code,
                password = "",
                lineIndex = idx + 1
            )
        }
        val saveRes = syncManager.saveWalletVouchersBatchToCloud(
            networkId = netId,
            candidates = candidates,
            profileName = "200",
            packageId = "PKG_200",
            unitPrice = 160L
        )
        assertTrue("Owner batch save must succeed: ${saveRes.exceptionOrNull()?.message}", saveRes.isSuccess)

        // 2. Owner distributes 2 vouchers to Salem POS and 1 voucher to Other POS
        val transferToSalem = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = salemPartyId,
            toHolderName = "سالم محمد",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            partyId = salemPartyId,
            profileName = "200",
            packageId = "PKG_200",
            unitPrice = 160L,
            quantity = 2,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CASH
        )
        assertTrue("Deposit to Salem POS must succeed: ${transferToSalem.exceptionOrNull()?.message}", transferToSalem.isSuccess)

        val transferToOther = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = otherPartyId,
            toHolderName = "بقالة أخرى",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            partyId = otherPartyId,
            profileName = "200",
            packageId = "PKG_200",
            unitPrice = 160L,
            quantity = 1,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CASH
        )
        assertTrue("Deposit to Other POS must succeed: ${transferToOther.exceptionOrNull()?.message}", transferToOther.isSuccess)

        // 3. Switch to POS_MERCHANT (Salem) — verify scoped refresh succeeds WITHOUT PERMISSION_DENIED
        //    and returns ONLY Salem's 2 deposited vouchers (never Owner's or Other POS's)
        currentRole = AppUserRole.POS_MERCHANT
        fakeFirestore.authUid = salemUid
        fakeFirestore.authEmail = salemEmail

        val salemRefresh = syncManager.refreshWalletVouchersFromCloud(
            networkId = netId,
            role = AppUserRole.POS_MERCHANT,
            currentUid = salemUid,
            boundPartyId = salemPartyId
        )
        assertTrue(
            "POS_MERCHANT wallet refresh must succeed without PERMISSION_DENIED: ${salemRefresh.exceptionOrNull()?.message}",
            salemRefresh.isSuccess
        )
        val salemVouchers = salemRefresh.getOrThrow()
        assertEquals("Salem must see exactly 2 deposited vouchers", 2, salemVouchers.size)
        assertTrue(salemVouchers.all { it.partyId == salemPartyId && it.holderId == salemPartyId })

        // 4. Salem atomically burns 1 voucher (AVAILABLE -> SOLD) without PERMISSION_DENIED
        val burnRes = syncManager.popAndSellVoucherAtomically(
            networkId = netId,
            sellerHolderId = salemPartyId,
            sellerName = "سالم محمد",
            profileName = "200",
            packageId = "PKG_200",
            customerPhone = "777123456"
        )
        assertTrue(
            "POS_MERCHANT atomic burn (AVAILABLE -> SOLD) must succeed: ${burnRes.exceptionOrNull()?.message}",
            burnRes.isSuccess
        )
        val burned = burnRes.getOrThrow()
        assertEquals(com.example.data.wallet.WalletVoucherStatus.SOLD, burned.status)
        assertEquals(salemPartyId, burned.soldBy)

        // Remaining available for Salem should now be 1
        val availableAfterBurn = syncManager.walletVouchersFlow.value.filter {
            it.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE
        }
        assertEquals(1, availableAfterBurn.size)

        // 5. Cross-POS isolation: Other POS trying to query Salem's partyId OR burn Salem's voucher MUST be denied
        fakeFirestore.authUid = otherUid
        fakeFirestore.authEmail = otherEmail

        val crossPosQuery = syncManager.refreshWalletVouchersFromCloud(
            networkId = netId,
            role = AppUserRole.POS_MERCHANT,
            currentUid = otherUid,
            boundPartyId = salemPartyId
        )
        assertTrue("Other POS must receive PERMISSION_DENIED when querying Salem's partyId", crossPosQuery.isFailure)
        assertTrue(
            crossPosQuery.exceptionOrNull()?.message.orEmpty().contains("PERMISSION_DENIED", ignoreCase = true)
        )

        val crossPosBurn = syncManager.popAndSellSpecificVoucherAtomically(
            networkId = netId,
            voucherId = availableAfterBurn.first().id,
            sellerHolderId = salemPartyId,
            sellerName = "مهاجم"
        )
        assertTrue("Other POS must be denied burning Salem's voucher", crossPosBurn.isFailure)

        // 6. Simulate a brand-new POS merchant logging in strictly via Access Code (`POS-SALEM9`)
        //    with NO pre-existing `linked_pos_networks` or `global_role_directory` entry!
        val codeLoginUid = "POS_UID_CODE_LOGIN"
        val codeLoginPartyId = "PARTY_CODE_99"
        val codeEntry = AccessCodeEntry(
            code = "POS-SALEM9",
            role = AppUserRole.POS_MERCHANT,
            networkId = netId,
            networkName = "شبكة طلقة نت",
            partyId = codeLoginPartyId,
            partyName = "بقالة الكود الجديد",
            isActive = true,
            ownerUid = netId
        )
        // Owner syncs the POS access code & deposits 1 voucher to PARTY_CODE_99
        currentRole = AppUserRole.NETWORK_OWNER
        fakeFirestore.authUid = netId
        fakeFirestore.authEmail = "owner@talqanet.com"
        assertTrue(syncManager.syncAccessCodeToCloud(netId, codeEntry).isSuccess)
        val depositForCodePos = syncManager.distributeWalletVouchersInCloud(
            networkId = netId,
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = codeLoginPartyId,
            toHolderName = "بقالة الكود الجديد",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            partyId = codeLoginPartyId,
            profileName = "200",
            packageId = "PKG_200",
            unitPrice = 160L,
            quantity = 1,
            paymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CASH
        )
        assertTrue("Deposit to code-login POS must succeed", depositForCodePos.isSuccess)

        // New POS device logs in with POS-SALEM9 -> persists users/{uid}/linked_pos_networks/{netId}
        currentRole = AppUserRole.POS_MERCHANT
        fakeFirestore.authUid = codeLoginUid
        fakeFirestore.authEmail = "newpos@gmail.com"
        val authManager = AuthManager(context)
        val loginRes = authManager.loginWithPosTransparencyCode(
            codeInput = "POS-SALEM9",
            emailInput = "newpos@gmail.com",
            cloudResultLookup = { cleanCode -> syncManager.fetchAccessCodeResultFromCloud(netId, cleanCode) }
        )
        assertTrue("POS loginWithPosTransparencyCode must succeed: ${loginRes.exceptionOrNull()?.message}", loginRes.isSuccess)
        val loggedSession = loginRes.getOrThrow()
        assertEquals(codeLoginPartyId, loggedSession.boundPartyId)

        val linkRes = syncManager.ensurePosNetworkLinkInCloud(
            uid = codeLoginUid,
            networkId = loggedSession.networkId,
            networkName = loggedSession.networkName,
            partyId = loggedSession.boundPartyId.orEmpty(),
            partyName = loggedSession.boundPartyName.orEmpty(),
            accessCode = loggedSession.accessCode.orEmpty()
        )
        assertTrue("ensurePosNetworkLinkInCloud must succeed: ${linkRes.exceptionOrNull()?.message}", linkRes.isSuccess)
        val storedLink = fakeFirestore.docs["users/$codeLoginUid/linked_pos_networks/$netId"]
        assertNotNull("users/{uid}/linked_pos_networks/{netId} must exist after code login", storedLink)
        assertEquals(true, storedLink?.get("isActive"))
        assertEquals(codeLoginPartyId, storedLink?.get("partyId"))

        // Now POS reads wallet_vouchers immediately without PERMISSION_DENIED
        val codePosWalletRes = syncManager.refreshWalletVouchersFromCloud(
            networkId = netId,
            role = AppUserRole.POS_MERCHANT,
            currentUid = codeLoginUid,
            boundPartyId = codeLoginPartyId
        )
        assertTrue(
            "Code-logged-in POS must read wallet_vouchers without PERMISSION_DENIED: ${codePosWalletRes.exceptionOrNull()?.message}",
            codePosWalletRes.isSuccess
        )
        assertEquals(1, codePosWalletRes.getOrThrow().size)
        assertEquals(codeLoginPartyId, codePosWalletRes.getOrThrow().first().partyId)

        // 7. Verify firestore.rules explicitly contains direct-field allow list & AVAILABLE -> SOLD guard
        val rulesFile = java.io.File("../firestore.rules").takeIf { it.exists() }
            ?: java.io.File("firestore.rules")
        if (rulesFile.exists()) {
            val rulesText = rulesFile.readText()
            assertTrue(
                "firestore.rules must allow POS wallet_vouchers list via direct partyId/holderId fields",
                rulesText.contains("isLinkedPosForParty(resource.data.networkId, resource.data.partyId)") &&
                    rulesText.contains("isLinkedPosForParty(resource.data.networkId, resource.data.holderId)")
            )
            assertTrue(
                "firestore.rules must validate AVAILABLE -> SOLD transition for POS burn",
                rulesText.contains("resource.data.get('status', '') == 'AVAILABLE'") &&
                    rulesText.contains("request.resource.data.get('status', '') == 'SOLD'")
            )
        }
    }
}



