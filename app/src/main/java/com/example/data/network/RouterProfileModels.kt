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
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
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
    val name: String = "10.0.0.1",
    val connectionType: RouterConnectionType = RouterConnectionType.IP,
    val host: String = "10.0.0.1",
    val routerMac: String = "",
    val apiPort: Int = 8728,
    val webPort: Int = 80,
    val username: String = "admin",
    val password: String = "",
    val isRememberPassword: Boolean = true,
    val syncDatabaseOnLogin: Boolean = true,
    val ignoreSessionsOnSync: Boolean = false,
    val radiusHost: String = "",
    val isDefault: Boolean = false,
    val isActive: Boolean = false,
    val lastLatencyMs: Long? = null,
    val status: DeviceStatus = DeviceStatus.UNCHECKED,
    val lastConnectedAt: Long? = null
)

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
                            name = obj.optString("name", "10.0.0.1"),
                            connectionType = runCatching {
                                RouterConnectionType.valueOf(obj.optString("connectionType", "IP"))
                            }.getOrDefault(RouterConnectionType.IP),
                            host = obj.optString("host", "10.0.0.1"),
                            routerMac = obj.optString("routerMac", ""),
                            apiPort = obj.optInt("apiPort", 8728),
                            webPort = obj.optInt("webPort", 80),
                            username = obj.optString("username", "admin"),
                            password = decrypted,
                            isRememberPassword = obj.optBoolean("isRememberPassword", true),
                            syncDatabaseOnLogin = obj.optBoolean("syncDatabaseOnLogin", true),
                            ignoreSessionsOnSync = obj.optBoolean("ignoreSessionsOnSync", false),
                            radiusHost = obj.optString("radiusHost", ""),
                            isDefault = obj.optBoolean("isDefault", i == 0),
                            isActive = obj.optBoolean("isActive", i == 0),
                            lastLatencyMs = if (obj.has("lastLatencyMs")) obj.getLong("lastLatencyMs") else 14L,
                            status = runCatching {
                                DeviceStatus.valueOf(obj.optString("status", "ONLINE"))
                            }.getOrDefault(DeviceStatus.ONLINE),
                            lastConnectedAt = if (obj.has("lastConnectedAt")) obj.getLong("lastConnectedAt") else null
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    if (needsMigration) {
                        runCatching { saveProfilesInternal(list) }
                    }
                    list
                } else createDefaultProfiles()
            } else {
                createDefaultProfiles()
            }
        } catch (_: Exception) {
            createDefaultProfiles()
        }
    }

    private fun createDefaultProfiles(): List<RouterConnectionProfile> {
        val defaultList = listOf(
            RouterConnectionProfile(
                id = "default-router-1",
                name = "10.0.0.1",
                connectionType = RouterConnectionType.IP,
                host = "10.0.0.1",
                apiPort = 8728,
                webPort = 80,
                username = "admin",
                password = "",
                isRememberPassword = true,
                syncDatabaseOnLogin = true,
                ignoreSessionsOnSync = false,
                isDefault = false,
                isActive = false,
                lastLatencyMs = null,
                status = DeviceStatus.UNCHECKED
            ),
            RouterConnectionProfile(
                id = "default-router-2",
                name = "راوتر الهوتسبوت الفرعي",
                connectionType = RouterConnectionType.IP,
                host = "192.168.88.1",
                apiPort = 8728,
                webPort = 80,
                username = "admin",
                password = "",
                isRememberPassword = true,
                syncDatabaseOnLogin = true,
                ignoreSessionsOnSync = false,
                isDefault = false,
                isActive = false,
                lastLatencyMs = null,
                status = DeviceStatus.UNCHECKED
            )
        )
        saveProfilesInternal(defaultList)
        return defaultList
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
    }

    suspend fun deleteProfile(profileId: String) = withContext(Dispatchers.IO) {
        val current = _profiles.value.filter { it.id != profileId }
        saveProfilesInternal(current)
        _profiles.value = current
        if (_activeProfile.value?.id == profileId) {
            _activeProfile.value = current.firstOrNull()
        }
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
                put("password", com.example.util.RouterCredentialsCryptoHelper.encrypt(p.password))
                put("isRememberPassword", p.isRememberPassword)
                put("syncDatabaseOnLogin", p.syncDatabaseOnLogin)
                put("ignoreSessionsOnSync", p.ignoreSessionsOnSync)
                put("radiusHost", p.radiusHost)
                put("isDefault", p.isDefault)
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
                        name = obj.optString("name", "10.0.0.1"),
                        connectionType = runCatching {
                            RouterConnectionType.valueOf(obj.optString("connectionType", "IP"))
                        }.getOrDefault(RouterConnectionType.IP),
                        host = obj.optString("host", "10.0.0.1"),
                        routerMac = obj.optString("routerMac", ""),
                        apiPort = obj.optInt("apiPort", 8728),
                        webPort = obj.optInt("webPort", 80),
                        username = obj.optString("username", "admin"),
                        password = com.example.util.RouterCredentialsCryptoHelper.decrypt(obj.optString("password", "")),
                        isRememberPassword = obj.optBoolean("isRememberPassword", true),
                        syncDatabaseOnLogin = obj.optBoolean("syncDatabaseOnLogin", true),
                        ignoreSessionsOnSync = obj.optBoolean("ignoreSessionsOnSync", false),
                        radiusHost = obj.optString("radiusHost", ""),
                        isDefault = obj.optBoolean("isDefault", i == 0),
                        isActive = i == 0,
                        lastLatencyMs = 10L,
                        status = DeviceStatus.ONLINE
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
                put("password", com.example.util.RouterCredentialsCryptoHelper.encrypt(p.password))
                put("isRememberPassword", p.isRememberPassword)
                put("syncDatabaseOnLogin", p.syncDatabaseOnLogin)
                put("ignoreSessionsOnSync", p.ignoreSessionsOnSync)
                put("radiusHost", p.radiusHost)
                put("isDefault", p.isDefault)
                put("isActive", p.isActive)
                put("lastLatencyMs", p.lastLatencyMs ?: 12L)
                put("status", p.status.name)
                put("lastConnectedAt", p.lastConnectedAt ?: 0L)
            }
            array.put(obj)
        }
        profilesFile.writeText(array.toString(2))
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
