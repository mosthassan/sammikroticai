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
    val routerTlsCertSha256: String = ""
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

    private val _profiles = MutableStateFlow<List<RouterConnectionProfile>>(loadProfiles())
    val profiles: StateFlow<List<RouterConnectionProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<RouterConnectionProfile?>(
        _profiles.value.find { it.isActive }
    )
    val activeProfile: StateFlow<RouterConnectionProfile?> = _activeProfile.asStateFlow()

    /**
     * Reloads router profiles from disk and decrypts passwords via [RouterCredentialsCryptoHelper].
     * Ensures any external restore or profile update is immediately reflected in memory.
     */
    fun reloadFromDisk(): RouterConnectionProfile? {
        val loaded = loadProfiles()
        _profiles.value = loaded
        val active = loaded.find { it.isActive } ?: loaded.find { it.isDefault } ?: loaded.firstOrNull()
        _activeProfile.value = active
        return active
    }

    /**
     * Returns the unified active router profile. If the cached profile is missing or has an empty
     * password, refreshes from disk once to ensure credentials saved by another screen are loaded.
     */
    fun resolveActiveProfile(): RouterConnectionProfile? {
        val current = _activeProfile.value
        if (current != null && current.password.isNotBlank()) {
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
                    val rawPassword = obj.optString("password", "")
                    if (rawPassword.isNotEmpty() && !com.example.util.RouterCredentialsCryptoHelper.isEncrypted(rawPassword)) {
                        needsMigration = true
                    }
                    val decrypted = com.example.util.RouterCredentialsCryptoHelper.decrypt(rawPassword)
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
                    if (needsMigration) {
                        runCatching { saveProfilesInternal(list) }
                    }
                    list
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
        _profiles.value = emptyList()
        _activeProfile.value = null
    }

    suspend fun saveProfile(profile: RouterConnectionProfile) = withContext(Dispatchers.IO) {
        val current = _profiles.value.toMutableList()
        val index = current.indexOfFirst { it.id == profile.id }
        if (index >= 0) {
            current[index] = profile
        } else {
            current.add(profile)
        }
        saveProfilesInternal(current)
        _profiles.value = current
        if (profile.isActive) {
            _activeProfile.value = profile
        }
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
    }

    suspend fun deleteProfile(profileId: String) = withContext(Dispatchers.IO) {
        val current = _profiles.value.filter { it.id != profileId }
        saveProfilesInternal(current)
        _profiles.value = current
        if (_activeProfile.value?.id == profileId) {
            _activeProfile.value = current.firstOrNull()
        }
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "router_profiles")
    }

    suspend fun setActiveProfile(profileId: String): RouterConnectionProfile? = withContext(Dispatchers.IO) {
        val updated = _profiles.value.map { profile ->
            if (profile.id == profileId) {
                profile.copy(isActive = true, lastConnectedAt = System.currentTimeMillis(), status = DeviceStatus.ONLINE)
            } else {
                profile.copy(isActive = false)
            }
        }
        saveProfilesInternal(updated)
        _profiles.value = updated
        val active = updated.find { it.id == profileId }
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
                saveProfilesInternal(list)
                _profiles.value = list
                _activeProfile.value = list.first()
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
                put("password", if (p.isRememberPassword) com.example.util.RouterCredentialsCryptoHelper.encrypt(p.password) else "")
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
