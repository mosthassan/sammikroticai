package com.example.data.network

import android.content.Context
import android.util.Base64
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.core.util.AtomicFile
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.UUID

@Keep
enum class RouterConnectionType(val labelArabic: String) {
    IP("عنوان (IP)"),
    DOMAIN("رابط (Domain)"),
    CLOUD("كلاود SamMikrotik")
}

@Keep
enum class RouterLinkMode(val labelArabic: String) {
    LOCAL_ONLY("محلي (LAN)"),
    CLOUD_ONLY("سحابي (عن بُعد)"),
    DUAL("تلقائي (محلي + عن بُعد)")
}

@Keep
enum class RouterLinkFilter(val labelArabic: String) {
    ALL("الكل"),
    LOCAL("محلي (LAN)"),
    CLOUD("عن بُعد (Cloud)");

    fun matches(profile: RouterConnectionProfile): Boolean = when (this) {
        ALL -> true
        LOCAL -> profile.hasLanEndpoint
        CLOUD -> profile.hasCloudRelayConfig
    }
}

@Keep
enum class RouterConnectMode(val labelArabic: String) {
    /** Existing resolver behavior (explicit CLOUD skips LAN probe). */
    AUTO("تلقائي"),
    /** Quick-connect smart path: tries LAN first on dual routers and falls back to Cloud Relay. */
    AUTO_PREFER_LAN("تلقائي (محلي ثم سحابي)"),
    /** Forces direct LAN connection to effectiveLanHost without using Cloud Relay. */
    LOCAL_ONLY("دخول محلي"),
    /** Forces Cloud Relay tunnel even when a LAN host is available. */
    CLOUD_ONLY("دخول عن بُعد")
}

@Keep
data class RouterConnectionProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val connectionType: RouterConnectionType = RouterConnectionType.IP,
    val host: String = "",
    val routerMac: String = "",
    val apiPort: Int = 8728,
    val webPort: Int = 80,
    val username: String = "",
    val password: String = "",
    val isRememberPassword: Boolean = true,
    val syncDatabaseOnLogin: Boolean = true,
    val ignoreSessionsOnSync: Boolean = false,
    val radiusHost: String = "",
    val isDefault: Boolean = false,
    val isActive: Boolean = false,
    val lastLatencyMs: Long? = null,
    val status: DeviceStatus = DeviceStatus.UNCHECKED,
    val lastConnectedAt: Long? = null,
    val cloudRouterId: String = "",
    val cloudRelayEndpoint: String = "",
    val cloudTunnelEnabled: Boolean = false,
    val cloudTunnelProtocol: String = "",
    val routerTlsCertSha256: String = "",
    /** Transient support pass code for one-off remote engineer sessions (never persisted to disk). */
    val cloudSupportPass: String = ""
) {
    val hasCloudRelayConfig: Boolean
        get() = (cloudTunnelEnabled || connectionType == RouterConnectionType.CLOUD) &&
            cloudRouterId.isNotBlank() &&
            cloudRelayEndpoint.isNotBlank()

    val isConnectable: Boolean
        get() = host.isNotBlank() || hasCloudRelayConfig

    val effectiveLanHost: String
        get() = host.trim().takeIf {
            connectionType != RouterConnectionType.CLOUD ||
                com.example.data.wifi.remote.PrivateIpGuard.isPrivateRfc1918Ipv4(it)
        }.orEmpty()

    val hasLanEndpoint: Boolean
        get() = effectiveLanHost.isNotBlank()

    val linkMode: RouterLinkMode
        get() = when {
            hasLanEndpoint && hasCloudRelayConfig -> RouterLinkMode.DUAL
            !hasLanEndpoint && hasCloudRelayConfig -> RouterLinkMode.CLOUD_ONLY
            else -> RouterLinkMode.LOCAL_ONLY
        }

    val shortCloudId: String
        get() {
            val clean = cloudRouterId.trim()
            if (clean.isEmpty()) return ""
            return if (clean.length <= 12) clean else "${clean.take(4)}…${clean.takeLast(6)}"
        }

    fun connectionPathLabelAr(): String = when (linkMode) {
        RouterLinkMode.LOCAL_ONLY -> {
            val addr = effectiveLanHost.ifBlank { host.trim().ifBlank { "غير محدد" } }
            "مسار الاتصال: محلي • $addr:$apiPort"
        }
        RouterLinkMode.CLOUD_ONLY -> {
            val shortId = shortCloudId
            if (shortId.isNotBlank()) {
                "مسار الاتصال: عن بُعد • عبر كلاود SamMikrotik ($shortId)"
            } else {
                "مسار الاتصال: عن بُعد • عبر كلاود SamMikrotik"
            }
        }
        RouterLinkMode.DUAL -> {
            val shortSuffix = if (shortCloudId.isNotBlank()) " • $shortCloudId" else ""
            "متاح: محلي ($effectiveLanHost:$apiPort) + عن بُعد (كلاود$shortSuffix)"
        }
    }

    fun credentialsBindingStatusAr(): String = when (linkMode) {
        RouterLinkMode.DUAL -> "حالة الربط: محفوظ تلقائياً (محلي + سحابي)"
        RouterLinkMode.CLOUD_ONLY -> "حالة الربط: سحابي فقط"
        RouterLinkMode.LOCAL_ONLY -> "حالة الربط: محلي فقط"
    }
}

/**
 * Pure, deterministic deduplication & merging engine for [RouterConnectionProfile].
 * Prevents duplicate cards for the same router (e.g. LAN + Cloud entries sharing the same
 * Cloud Router ID or the same LAN host:port + compatible username), while strictly keeping
 * distinct cloud routers (different non-blank cloudRouterIds) separate.
 */
object RouterProfileDeduplicator {

    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun areSameRouter(a: RouterConnectionProfile, b: RouterConnectionProfile): Boolean {
        if (a.id.isNotBlank() && b.id.isNotBlank() && a.id == b.id) return true

        val aCloud = a.cloudRouterId.trim()
        val bCloud = b.cloudRouterId.trim()
        if (aCloud.isNotEmpty() && bCloud.isNotEmpty()) {
            // Two explicit Cloud Router IDs identify the router authoritatively.
            return aCloud.equals(bCloud, ignoreCase = true)
        }

        // Legacy cloud record where cloudRouterId may only have been stored inside host.
        if (aCloud.isNotEmpty() &&
            b.connectionType == RouterConnectionType.CLOUD &&
            b.host.trim().equals(aCloud, ignoreCase = true)
        ) {
            return true
        }
        if (bCloud.isNotEmpty() &&
            a.connectionType == RouterConnectionType.CLOUD &&
            a.host.trim().equals(bCloud, ignoreCase = true)
        ) {
            return true
        }

        // Two routers with different known hardware MACs are never the same physical router.
        val aMac = a.routerMac.trim()
        val bMac = b.routerMac.trim()
        if (aMac.isNotEmpty() && bMac.isNotEmpty() && !aMac.equals(bMac, ignoreCase = true)) {
            return false
        }

        val aLan = a.effectiveLanHost.trim()
        val bLan = b.effectiveLanHost.trim()
        if (aLan.isNotEmpty() && bLan.isNotEmpty() &&
            aLan.equals(bLan, ignoreCase = true) &&
            a.apiPort == b.apiPort
        ) {
            val aUser = a.username.trim()
            val bUser = b.username.trim()
            val userMatches = aUser.isEmpty() || bUser.isEmpty() || aUser.equals(bUser, ignoreCase = true)
            if (!userMatches) return false

            val singleSidedCloud = (aCloud.isNotEmpty() && bCloud.isEmpty()) ||
                (bCloud.isNotEmpty() && aCloud.isEmpty())
            val bothHaveMacAndMatch = aMac.isNotEmpty() && bMac.isNotEmpty() && aMac.equals(bMac, ignoreCase = true)
            if (bothHaveMacAndMatch) return true

            val aGeneric = isGenericName(a.name, a)
            val bGeneric = isGenericName(b.name, b)
            val bothNonGeneric = !aGeneric && !bGeneric
            val namesMatch = a.name.trim().equals(b.name.trim(), ignoreCase = true)
            val bothHavePassword = a.password.isNotBlank() && b.password.isNotBlank()
            val passwordsConflict = bothHavePassword && a.password != b.password

            if (passwordsConflict) return false
            if (bothNonGeneric && !namesMatch) return false

            return if (singleSidedCloud) {
                // Allow single-sided cloud merge when legacy generic name matches OR same custom name + compatible password.
                !bothNonGeneric || (namesMatch && !passwordsConflict)
            } else {
                true
            }
        }
        return false
    }

    fun isGenericName(name: String, profile: RouterConnectionProfile): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return true
        if (UUID_REGEX.matches(clean)) return true
        val genericCandidates = listOf(
            profile.host.trim(),
            profile.effectiveLanHost.trim(),
            profile.cloudRouterId.trim(),
            "${profile.host.trim()}:${profile.apiPort}",
            "${profile.effectiveLanHost.trim()}:${profile.apiPort}"
        )
        return genericCandidates.any { it.isNotEmpty() && clean.equals(it, ignoreCase = true) }
    }

    fun mergeProfiles(
        existing: RouterConnectionProfile,
        incoming: RouterConnectionProfile,
        preferIncomingFields: Boolean = true,
        allowClearCloudConfig: Boolean = false
    ): RouterConnectionProfile {
        val preferred = if (preferIncomingFields) incoming else existing
        val fallback = if (preferIncomingFields) existing else incoming

        val mergedName = when {
            !isGenericName(preferred.name, preferred) -> preferred.name.trim()
            !isGenericName(fallback.name, fallback) -> fallback.name.trim()
            else -> preferred.name.trim().ifBlank { fallback.name.trim() }
        }

        val mergedLanHost = preferred.effectiveLanHost.trim()
            .ifBlank { fallback.effectiveLanHost.trim() }

        val mergedCloudRouterId = if (allowClearCloudConfig && !incoming.hasCloudRelayConfig && !incoming.cloudTunnelEnabled) {
            ""
        } else {
            preferred.cloudRouterId.trim()
                .ifBlank { fallback.cloudRouterId.trim() }
                .ifBlank {
                    listOf(preferred, fallback).firstOrNull {
                        it.connectionType == RouterConnectionType.CLOUD && it.effectiveLanHost.isBlank() && it.host.isNotBlank()
                    }?.host?.trim().orEmpty()
                }
        }

        val mergedCloudRelay = if (allowClearCloudConfig && !incoming.hasCloudRelayConfig && !incoming.cloudTunnelEnabled) {
            incoming.cloudRelayEndpoint.trim()
        } else {
            preferred.cloudRelayEndpoint.trim()
                .ifBlank { fallback.cloudRelayEndpoint.trim() }
        }

        val hasCloudEvidence = if (allowClearCloudConfig && !incoming.hasCloudRelayConfig && !incoming.cloudTunnelEnabled) {
            false
        } else {
            incoming.hasCloudRelayConfig || existing.hasCloudRelayConfig ||
                incoming.cloudTunnelEnabled || existing.cloudTunnelEnabled ||
                incoming.connectionType == RouterConnectionType.CLOUD || existing.connectionType == RouterConnectionType.CLOUD
        }
        val mergedCloudEnabled = hasCloudEvidence && mergedCloudRouterId.isNotBlank() && mergedCloudRelay.isNotBlank()

        val mergedHost = when {
            mergedLanHost.isNotBlank() -> mergedLanHost
            mergedCloudRouterId.isNotBlank() -> mergedCloudRouterId
            else -> preferred.host.trim().ifBlank { fallback.host.trim() }
        }

        val mergedConnectionType = when {
            mergedLanHost.isBlank() && mergedCloudEnabled -> RouterConnectionType.CLOUD
            mergedLanHost.isNotBlank() && !mergedCloudEnabled -> {
                if (preferred.connectionType == RouterConnectionType.DOMAIN ||
                    fallback.connectionType == RouterConnectionType.DOMAIN
                ) {
                    RouterConnectionType.DOMAIN
                } else {
                    RouterConnectionType.IP
                }
            }
            else -> {
                // Dual router: preserve explicit DOMAIN if present on either side, otherwise keep preferred non-destructive type.
                if (preferred.connectionType == RouterConnectionType.DOMAIN ||
                    fallback.connectionType == RouterConnectionType.DOMAIN
                ) {
                    RouterConnectionType.DOMAIN
                } else if (preferred.connectionType == RouterConnectionType.CLOUD && fallback.connectionType == RouterConnectionType.IP && !preferIncomingFields) {
                    RouterConnectionType.IP
                } else {
                    preferred.connectionType
                }
            }
        }

        val explicitForgetPassword = preferIncomingFields && !incoming.isRememberPassword
        val mergedPassword = when {
            explicitForgetPassword -> ""
            else -> preferred.password.ifBlank { fallback.password }
        }
        val mergedUsername = preferred.username.trim().ifBlank { fallback.username.trim() }
        val mergedMac = preferred.routerMac.trim().ifBlank { fallback.routerMac.trim() }
        val mergedRadius = preferred.radiusHost.trim().ifBlank { fallback.radiusHost.trim() }
        val mergedProtocol = if (allowClearCloudConfig && !mergedCloudEnabled) {
            ""
        } else {
            preferred.cloudTunnelProtocol.trim().ifBlank { fallback.cloudTunnelProtocol.trim() }
        }
        val mergedCert = if (allowClearCloudConfig && !mergedCloudEnabled) {
            ""
        } else {
            preferred.routerTlsCertSha256.trim().ifBlank { fallback.routerTlsCertSha256.trim() }
        }
        val mergedApiPort = preferred.apiPort.takeIf { it in 1..65535 }
            ?: fallback.apiPort.takeIf { it in 1..65535 }
            ?: 8728
        val mergedWebPort = preferred.webPort.takeIf { it in 1..65535 }
            ?: fallback.webPort.takeIf { it in 1..65535 }
            ?: 80

        val useIncomingStatus = preferIncomingFields &&
            (incoming.status != DeviceStatus.UNCHECKED || incoming.lastLatencyMs != null)
        val mergedStatus: DeviceStatus
        val mergedLatency: Long?
        val mergedLastConnectedAt: Long?

        if (useIncomingStatus) {
            mergedStatus = incoming.status
            mergedLatency = incoming.lastLatencyMs
            mergedLastConnectedAt = maxNullableLong(existing.lastConnectedAt, incoming.lastConnectedAt)
        } else {
            val pick = selectRicherHealthProfile(existing, incoming)
            mergedStatus = pick.status
            mergedLatency = pick.lastLatencyMs
            mergedLastConnectedAt = maxNullableLong(existing.lastConnectedAt, incoming.lastConnectedAt)
        }

        val mergedRememberPassword = when {
            explicitForgetPassword -> false
            mergedPassword.isNotBlank() -> preferred.isRememberPassword || fallback.isRememberPassword
            else -> preferred.isRememberPassword
        }

        return RouterConnectionProfile(
            id = existing.id.ifBlank { incoming.id.ifBlank { UUID.randomUUID().toString() } },
            name = mergedName,
            connectionType = mergedConnectionType,
            host = mergedHost,
            routerMac = mergedMac,
            apiPort = mergedApiPort,
            webPort = mergedWebPort,
            username = mergedUsername,
            password = mergedPassword,
            isRememberPassword = mergedRememberPassword,
            syncDatabaseOnLogin = preferred.syncDatabaseOnLogin,
            ignoreSessionsOnSync = preferred.ignoreSessionsOnSync,
            radiusHost = mergedRadius,
            isDefault = existing.isDefault || incoming.isDefault,
            isActive = existing.isActive || incoming.isActive,
            lastLatencyMs = mergedLatency,
            status = mergedStatus,
            lastConnectedAt = mergedLastConnectedAt,
            cloudRouterId = mergedCloudRouterId,
            cloudRelayEndpoint = mergedCloudRelay,
            cloudTunnelEnabled = mergedCloudEnabled,
            cloudTunnelProtocol = mergedProtocol,
            routerTlsCertSha256 = mergedCert
        )
    }

    private fun selectRicherHealthProfile(
        a: RouterConnectionProfile,
        b: RouterConnectionProfile
    ): RouterConnectionProfile {
        val aOnline = a.status == DeviceStatus.ONLINE
        val bOnline = b.status == DeviceStatus.ONLINE
        if (aOnline != bOnline) return if (aOnline) a else b

        val aTime = a.lastConnectedAt ?: 0L
        val bTime = b.lastConnectedAt ?: 0L
        if (aTime != bTime) return if (aTime > bTime) a else b

        val aChecked = a.status != DeviceStatus.UNCHECKED
        val bChecked = b.status != DeviceStatus.UNCHECKED
        if (aChecked != bChecked) return if (aChecked) a else b

        if (a.lastLatencyMs != null && b.lastLatencyMs == null) return a
        if (b.lastLatencyMs != null && a.lastLatencyMs == null) return b
        return a
    }

    private fun maxNullableLong(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }

    /**
     * Collapses all duplicate entries in [profiles] while preserving first-seen order.
     * Ensures at most one profile remains marked `isActive = true`.
     */
    fun deduplicateProfiles(profiles: List<RouterConnectionProfile>): List<RouterConnectionProfile> {
        if (profiles.size <= 1) return profiles
        val result = mutableListOf<RouterConnectionProfile>()
        for (candidate in profiles) {
            val matchIndex = result.indexOfFirst { areSameRouter(it, candidate) }
            if (matchIndex >= 0) {
                val merged = mergeProfiles(
                    existing = result[matchIndex],
                    incoming = candidate,
                    preferIncomingFields = false
                )
                result[matchIndex] = merged
            } else {
                result.add(candidate)
            }
        }
        return normalizeActiveFlag(result)
    }

    /**
     * Upserts [incoming] into [existingList] merging any matching entries (including bridging
     * two legacy entries that now match the same cloudRouterId or LAN host).
     * Returns the updated list and the final merged profile.
     */
    fun upsertAndMerge(
        existingList: List<RouterConnectionProfile>,
        incoming: RouterConnectionProfile,
        allowClearCloudConfig: Boolean = false
    ): Pair<List<RouterConnectionProfile>, RouterConnectionProfile> {
        val result = existingList.toMutableList()
        val matchingIndices = result.indices.filter { areSameRouter(result[it], incoming) }
        val merged: RouterConnectionProfile = if (matchingIndices.isEmpty()) {
            result.add(incoming)
            incoming
        } else {
            val primaryIdx = matchingIndices.first()
            var acc = mergeProfiles(
                existing = result[primaryIdx],
                incoming = incoming,
                preferIncomingFields = true,
                allowClearCloudConfig = allowClearCloudConfig
            )
            // Merge any additional legacy duplicates matched by the incoming record.
            for (extraIdx in matchingIndices.drop(1).asReversed()) {
                acc = mergeProfiles(
                    existing = acc,
                    incoming = result[extraIdx],
                    preferIncomingFields = false,
                    allowClearCloudConfig = allowClearCloudConfig
                )
                result.removeAt(extraIdx)
            }
            // If incoming explicitly set isActive = true, it becomes the sole active router.
            val finalMerged = if (incoming.isActive) acc.copy(isActive = true) else acc
            result[primaryIdx] = finalMerged
            finalMerged
        }
        val normalized = if (incoming.isActive) {
            result.map { it.copy(isActive = it.id == merged.id) }
        } else {
            normalizeActiveFlag(result)
        }
        val finalProfile = normalized.firstOrNull { it.id == merged.id } ?: merged
        return normalized to finalProfile
    }

    private fun normalizeActiveFlag(list: List<RouterConnectionProfile>): List<RouterConnectionProfile> {
        val activeIndices = list.indices.filter { list[it].isActive }
        if (activeIndices.size <= 1) return list
        val winnerIdx = activeIndices.maxByOrNull { list[it].lastConnectedAt ?: 0L } ?: activeIndices.first()
        return list.mapIndexed { idx, p ->
            if (p.isActive && idx != winnerIdx) p.copy(isActive = false) else p
        }
    }
}

@Keep
data class ConnectionTestResult(
    val success: Boolean,
    val latencyMs: Long,
    val message: String,
    val errorCode: String? = null
)

class RouterProfilesRepository(context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val profilesFile = File(appContext.filesDir, "router_connection_profiles.json")
    private val prefs = appContext.getSharedPreferences("sammikrotik_router_profiles_prefs", Context.MODE_PRIVATE)
    private data class EphemeralSessionCreds(
        val password: String? = null,
        val cloudSupportPass: String = ""
    )

    private val preservedEncryptedPasswords = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val ephemeralSessionCreds = java.util.concurrent.ConcurrentHashMap<String, EphemeralSessionCreds>()

    private val _profiles = MutableStateFlow<List<RouterConnectionProfile>>(loadProfiles())
    val profiles: StateFlow<List<RouterConnectionProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<RouterConnectionProfile?>(
        _profiles.value.find { it.isActive }
    )
    val activeProfile: StateFlow<RouterConnectionProfile?> = _activeProfile.asStateFlow()

    private fun applyEphemeralCreds(profile: RouterConnectionProfile?): RouterConnectionProfile? {
        if (profile == null) return null
        val creds = ephemeralSessionCreds[profile.id] ?: return profile
        val effectivePassword = if (!profile.isRememberPassword && !creds.password.isNullOrEmpty()) {
            creds.password
        } else {
            profile.password
        }
        val effectiveSupportPass = creds.cloudSupportPass.ifBlank { profile.cloudSupportPass }
        return profile.copy(
            password = effectivePassword,
            cloudSupportPass = effectiveSupportPass
        )
    }

    /**
     * Stores transient session-only credentials (temporary support pass and/or non-remembered password)
     * strictly in memory for the active router session. Never persisted to disk or backups.
     */
    fun setEphemeralSessionCreds(
        profileId: String,
        sessionPassword: String?,
        cloudSupportPass: String?,
        clearOthers: Boolean = true
    ) {
        val cleanId = profileId.trim()
        if (cleanId.isBlank()) return
        if (clearOthers) {
            ephemeralSessionCreds.keys.removeAll { it != cleanId }
        }
        val cleanSupport = cloudSupportPass.orEmpty().trim()
        val cleanPass = sessionPassword?.takeIf { it.isNotEmpty() }
        if (cleanPass == null && cleanSupport.isEmpty()) {
            ephemeralSessionCreds.remove(cleanId)
        } else {
            ephemeralSessionCreds[cleanId] = EphemeralSessionCreds(
                password = cleanPass,
                cloudSupportPass = cleanSupport
            )
        }
        val current = _activeProfile.value
        if (current != null && current.id == cleanId) {
            _activeProfile.value = applyEphemeralCreds(current)
        }
    }

    /**
     * Clears transient in-memory session credentials (on logout, disconnect, or router switch).
     */
    fun clearEphemeralSessionCreds(profileId: String? = null) {
        if (profileId.isNullOrBlank()) {
            ephemeralSessionCreds.clear()
        } else {
            ephemeralSessionCreds.remove(profileId.trim())
        }
        val current = _activeProfile.value
        if (current != null && (profileId.isNullOrBlank() || current.id == profileId.trim())) {
            val stored = _profiles.value.find { it.id == current.id } ?: current
            _activeProfile.value = stored.copy(
                password = if (stored.isRememberPassword) stored.password else "",
                cloudSupportPass = ""
            )
        }
    }

    /**
     * Reloads router profiles from disk and decrypts passwords via [RouterCredentialsCryptoHelper].
     * Ensures any external restore or profile update is immediately reflected in memory.
     */
    fun reloadFromDisk(): RouterConnectionProfile? {
        val loaded = loadProfiles()
        _profiles.value = loaded
        val active = applyEphemeralCreds(
            loaded.find { it.isActive } ?: loaded.find { it.isDefault } ?: loaded.firstOrNull()
        )
        _activeProfile.value = active
        return active
    }

    /**
     * Returns the unified active router profile. If the cached profile is missing or has an empty
     * password, refreshes from disk once to ensure credentials saved by another screen are loaded.
     */
    fun resolveActiveProfile(): RouterConnectionProfile? {
        val current = applyEphemeralCreds(_activeProfile.value)
        if (current != null && (current.password.isNotBlank() || current.cloudSupportPass.isNotBlank())) {
            return current
        }
        val reloaded = reloadFromDisk()
        return reloaded ?: current
    }

    private fun loadProfiles(): List<RouterConnectionProfile> {
        return try {
            if (profilesFile.exists()) {
                val array = JSONArray(profilesFile.readText())
                val list = mutableListOf<RouterConnectionProfile>()
                var needsMigration = false
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val profileId = obj.optString("id", UUID.randomUUID().toString())
                    val rawPassword = obj.optString("password", "")
                    val isEnc = com.example.util.RouterCredentialsCryptoHelper.isEncrypted(rawPassword)
                    if (rawPassword.isNotEmpty() && !isEnc) {
                        needsMigration = true
                    }
                    val decrypted = com.example.util.RouterCredentialsCryptoHelper.decrypt(rawPassword)
                    if (isEnc && decrypted.isEmpty()) {
                        // Preserve original ciphertext on transient KeyStore failure so auto-saves never wipe it.
                        preservedEncryptedPasswords[profileId] = rawPassword
                    } else if (decrypted.isNotEmpty()) {
                        preservedEncryptedPasswords.remove(profileId)
                    }
                    list.add(
                        RouterConnectionProfile(
                            id = profileId,
                            name = obj.optString("name", ""),
                            connectionType = runCatching {
                                RouterConnectionType.valueOf(obj.optString("connectionType", "IP"))
                            }.getOrDefault(RouterConnectionType.IP),
                            host = obj.optString("host", ""),
                            routerMac = obj.optString("routerMac", ""),
                            apiPort = obj.optInt("apiPort", 8728),
                            webPort = obj.optInt("webPort", 80),
                            username = obj.optString("username", ""),
                            password = decrypted,
                            isRememberPassword = obj.optBoolean("isRememberPassword", true),
                            syncDatabaseOnLogin = obj.optBoolean("syncDatabaseOnLogin", true),
                            ignoreSessionsOnSync = obj.optBoolean("ignoreSessionsOnSync", false),
                            radiusHost = obj.optString("radiusHost", ""),
                            isDefault = obj.optBoolean("isDefault", i == 0),
                            isActive = obj.optBoolean("isActive", i == 0),
                            lastLatencyMs = if (obj.has("lastLatencyMs")) obj.getLong("lastLatencyMs") else null,
                            status = runCatching {
                                DeviceStatus.valueOf(obj.optString("status", "UNCHECKED"))
                            }.getOrDefault(DeviceStatus.UNCHECKED),
                            lastConnectedAt = if (obj.has("lastConnectedAt")) obj.getLong("lastConnectedAt") else null,
                            cloudRouterId = obj.optString("cloudRouterId", ""),
                            cloudRelayEndpoint = obj.optString("cloudRelayEndpoint", ""),
                            cloudTunnelEnabled = obj.optBoolean("cloudTunnelEnabled", false),
                            cloudTunnelProtocol = obj.optString("cloudTunnelProtocol", ""),
                            routerTlsCertSha256 = obj.optString("routerTlsCertSha256", "")
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    val deduplicated = RouterProfileDeduplicator.deduplicateProfiles(list)
                    val hadDuplicates = deduplicated.size != list.size
                    if (needsMigration || hadDuplicates) {
                        runCatching { saveProfilesInternal(deduplicated) }
                    }
                    if (hadDuplicates) {
                        runCatching {
                            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
                        }
                    }
                    deduplicated
                } else emptyList()
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Clears all stored router profiles and credentials when switching tenant accounts or signing out.
     */
    fun resetForNewTenant() {
        runCatching { if (profilesFile.exists()) profilesFile.delete() }
        runCatching { prefs.edit().clear().commit() }
        preservedEncryptedPasswords.clear()
        ephemeralSessionCreds.clear()
        _profiles.value = emptyList()
        _activeProfile.value = null
    }

    suspend fun saveProfile(profile: RouterConnectionProfile) {
        saveAndMergeProfile(profile, allowClearCloudConfig = false)
    }

    suspend fun saveAndMergeProfile(
        profile: RouterConnectionProfile,
        allowClearCloudConfig: Boolean = false
    ): RouterConnectionProfile = withContext(Dispatchers.IO) {
        val sanitizedIncoming = profile.copy(
            password = if (profile.isRememberPassword) profile.password else "",
            cloudSupportPass = ""
        )
        val (updatedList, merged) = RouterProfileDeduplicator.upsertAndMerge(
            existingList = _profiles.value,
            incoming = sanitizedIncoming,
            allowClearCloudConfig = allowClearCloudConfig
        )
        if (!profile.isRememberPassword || profile.password.isNotBlank()) {
            preservedEncryptedPasswords.remove(profile.id)
            preservedEncryptedPasswords.remove(merged.id)
        }
        saveProfilesInternal(updatedList)
        _profiles.value = updatedList
        val currentActive = _activeProfile.value
        when {
            merged.isActive -> _activeProfile.value = applyEphemeralCreds(merged)
            currentActive != null && (currentActive.id == merged.id || RouterProfileDeduplicator.areSameRouter(currentActive, merged)) -> {
                _activeProfile.value = applyEphemeralCreds(updatedList.find { it.id == merged.id } ?: merged)
            }
        }
        runCatching {
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
        }
        merged
    }

    suspend fun deleteProfile(profileId: String) = withContext(Dispatchers.IO) {
        ephemeralSessionCreds.remove(profileId)
        val current = _profiles.value.filter { it.id != profileId }
        saveProfilesInternal(current)
        _profiles.value = current
        if (_activeProfile.value?.id == profileId) {
            _activeProfile.value = applyEphemeralCreds(current.firstOrNull())
        }
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
    }

    suspend fun setActiveProfile(profileId: String): RouterConnectionProfile? = withContext(Dispatchers.IO) {
        ephemeralSessionCreds.keys.removeAll { it != profileId }
        val updated = _profiles.value.map { profile ->
            if (profile.id == profileId) {
                profile.copy(isActive = true, lastConnectedAt = System.currentTimeMillis(), status = DeviceStatus.ONLINE)
            } else {
                profile.copy(isActive = false)
            }
        }
        saveProfilesInternal(updated)
        _profiles.value = updated
        val active = applyEphemeralCreds(updated.find { it.id == profileId })
        _activeProfile.value = active
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
        active
    }

    suspend fun testConnection(host: String, port: Int): ConnectionTestResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        try {
            val socket = Socket()
            socket.connect(InetSocketAddress(host, port), 1500)
            val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            socket.close()
            ConnectionTestResult(
                success = true,
                latencyMs = latency,
                message = "تم الاتصال الحقيقي بمنفذ الراوتر $port بنجاح - سرعة الاستجابة: ${latency}ms"
            )
        } catch (e: Exception) {
            val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            ConnectionTestResult(
                success = false,
                latencyMs = latency,
                message = "تعذر الاتصال بمنفذ الراوتر $host:$port (${e.message ?: "فشل فحص المنفذ"}). تأكد من اتصال الجهاز بشبكة الراوتر.",
                errorCode = e.javaClass.simpleName
            )
        }
    }

    fun exportEncryptedBackup(): String {
        val array = JSONArray()
        for (p in _profiles.value) {
            val obj = JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("connectionType", p.connectionType.name)
                put("host", p.host)
                put("routerMac", p.routerMac)
                put("apiPort", p.apiPort)
                put("webPort", p.webPort)
                put("username", p.username)
                put("password", if (p.isRememberPassword) com.example.util.RouterCredentialsCryptoHelper.encrypt(p.password) else "")
                put("isRememberPassword", p.isRememberPassword)
                put("syncDatabaseOnLogin", p.syncDatabaseOnLogin)
                put("ignoreSessionsOnSync", p.ignoreSessionsOnSync)
                put("radiusHost", p.radiusHost)
                put("isDefault", p.isDefault)
                put("cloudRouterId", p.cloudRouterId)
                put("cloudRelayEndpoint", p.cloudRelayEndpoint)
                put("cloudTunnelEnabled", p.cloudTunnelEnabled)
                put("cloudTunnelProtocol", p.cloudTunnelProtocol)
                put("routerTlsCertSha256", p.routerTlsCertSha256)
            }
            array.put(obj)
        }
        val wrapper = JSONObject().apply {
            put("app", "SamMikrotik")
            put("version", "2.0.1")
            put("type", "ROUTER_PROFILES_ENCRYPTED_BACKUP")
            put("timestamp", System.currentTimeMillis())
            put("payload", Base64.encodeToString(array.toString().toByteArray(), Base64.NO_WRAP))
        }
        return wrapper.toString(2)
    }

    suspend fun restoreEncryptedBackup(jsonString: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val wrapper = JSONObject(jsonString)
            val payload = wrapper.getString("payload")
            val decodedJson = String(Base64.decode(payload, Base64.DEFAULT))
            val array = JSONArray(decodedJson)
            val list = mutableListOf<RouterConnectionProfile>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    RouterConnectionProfile(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", ""),
                        connectionType = runCatching {
                            RouterConnectionType.valueOf(obj.optString("connectionType", "IP"))
                        }.getOrDefault(RouterConnectionType.IP),
                        host = obj.optString("host", ""),
                        routerMac = obj.optString("routerMac", ""),
                        apiPort = obj.optInt("apiPort", 8728),
                        webPort = obj.optInt("webPort", 80),
                        username = obj.optString("username", ""),
                        password = com.example.util.RouterCredentialsCryptoHelper.decrypt(obj.optString("password", "")),
                        isRememberPassword = obj.optBoolean("isRememberPassword", true),
                        syncDatabaseOnLogin = obj.optBoolean("syncDatabaseOnLogin", true),
                        ignoreSessionsOnSync = obj.optBoolean("ignoreSessionsOnSync", false),
                        radiusHost = obj.optString("radiusHost", ""),
                        isDefault = obj.optBoolean("isDefault", i == 0),
                        isActive = i == 0,
                        lastLatencyMs = 10L,
                        status = DeviceStatus.ONLINE,
                        cloudRouterId = obj.optString("cloudRouterId", ""),
                        cloudRelayEndpoint = obj.optString("cloudRelayEndpoint", ""),
                        cloudTunnelEnabled = obj.optBoolean("cloudTunnelEnabled", false),
                        cloudTunnelProtocol = obj.optString("cloudTunnelProtocol", ""),
                        routerTlsCertSha256 = obj.optString("routerTlsCertSha256", "")
                    )
                )
            }
            if (list.isNotEmpty()) {
                val deduplicated = RouterProfileDeduplicator.deduplicateProfiles(list)
                saveProfilesInternal(deduplicated)
                _profiles.value = deduplicated
                _activeProfile.value = deduplicated.find { it.isActive } ?: deduplicated.first()
                runCatching {
                    com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
                }
                true
            } else false
        } catch (_: Exception) {
            false
        }
    }

    private fun saveProfilesInternal(list: List<RouterConnectionProfile>) {
        val array = JSONArray()
        for (p in list) {
            val obj = JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("connectionType", p.connectionType.name)
                put("host", p.host)
                put("routerMac", p.routerMac)
                put("apiPort", p.apiPort)
                put("webPort", p.webPort)
                put("username", p.username)
                val storedPassword = when {
                    !p.isRememberPassword -> ""
                    p.password.isNotEmpty() -> com.example.util.RouterCredentialsCryptoHelper.encrypt(p.password)
                    else -> preservedEncryptedPasswords[p.id].orEmpty()
                }
                put("password", storedPassword)
                put("isRememberPassword", p.isRememberPassword)
                put("syncDatabaseOnLogin", p.syncDatabaseOnLogin)
                put("ignoreSessionsOnSync", p.ignoreSessionsOnSync)
                put("radiusHost", p.radiusHost)
                put("isDefault", p.isDefault)
                put("isActive", p.isActive)
                put("lastLatencyMs", p.lastLatencyMs ?: 12L)
                put("status", p.status.name)
                put("lastConnectedAt", p.lastConnectedAt ?: 0L)
                put("cloudRouterId", p.cloudRouterId)
                put("cloudRelayEndpoint", p.cloudRelayEndpoint)
                put("cloudTunnelEnabled", p.cloudTunnelEnabled)
                put("cloudTunnelProtocol", p.cloudTunnelProtocol)
                put("routerTlsCertSha256", p.routerTlsCertSha256)
            }
            array.put(obj)
        }
        val atomic = AtomicFile(profilesFile)
        var fos: java.io.FileOutputStream? = null
        try {
            fos = atomic.startWrite()
            fos.write(array.toString(2).toByteArray(StandardCharsets.UTF_8))
            fos.flush()
            atomic.finishWrite(fos)
        } catch (e: Exception) {
            if (fos != null) atomic.failWrite(fos)
            throw e
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: RouterProfilesRepository? = null

        fun getInstance(context: Context): RouterProfilesRepository {
            val appCtx = context.applicationContext ?: context
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: RouterProfilesRepository(appCtx).also { INSTANCE = it }
            }
        }
    }
}
