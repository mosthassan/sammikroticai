package com.example.data.network.remote

import android.content.Context
import androidx.annotation.Keep
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.RemoteSecretSanitizer
import com.example.domain.network.RfDegradationWatchdog
import com.example.domain.wifi.WirelessInterfaceSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

@Keep
data class CloudWatchdogTargetPayload(
    val deviceId: String,
    val deviceName: String,
    val deviceIp: String,
    val interfaceName: String = "",
    val probePort: Int = 80
)

sealed class CloudWatchdogConfigResult {
    data class Success(val messageArabic: String, val enabled: Boolean) : CloudWatchdogConfigResult()
    data class SubscriptionRequired(val messageArabic: String) : CloudWatchdogConfigResult()
    data class Error(val messageArabic: String) : CloudWatchdogConfigResult()
}

/**
 * Provisions or disables the Pro Max 24/7 Cloud Watchdog on `cloud-relay`.
 *
 * Security guarantees:
 * - NEVER sends the owner's MikroTik admin (`write`/`full`) credentials to `cloud-relay`.
 * - Creates a dedicated least-privilege RouterOS user `sam-watchdog-ro` bound strictly to
 *   group `sam-watchdog-ro-grp` (`policy=read,api,test`) and tunnel server IP `100.96.0.1/32`,
 *   with a fresh 24-character [SecureRandom] password.
 * - Transmits only the read-only credentials over HTTPS to `POST /v1/watchdog/configure`,
 *   where `cloud-relay` encrypts them at rest using AES-256-GCM.
 */
object CloudWatchdogProvisioner {

    const val RO_USERNAME = "sam-watchdog-ro"
    const val RO_GROUP_NAME = "sam-watchdog-ro-grp"
    const val RO_POLICY = "read,api,test"
    const val RO_COMMENT = "SamMikrotik Cloud Watchdog RO"
    private const val TUNNEL_SERVER_CIDR = "100.96.0.1/32"
    private const val PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val WATCHABLE_RF_TYPES = setOf(
        DeviceType.ACCESS_POINT,
        DeviceType.ROUTER,
        DeviceType.STATION,
        DeviceType.ANTENNA
    )

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    suspend fun enableCloudWatchdog(
        context: Context,
        profile: RouterConnectionProfile,
        devices: List<NetworkDevice>
    ): CloudWatchdogConfigResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext ?: context
        val routerId = profile.cloudRouterId.trim()
        if (!profile.hasCloudRelayConfig || routerId.isBlank()) {
            return@withContext CloudWatchdogConfigResult.Error(
                "يجب ربط الراوتر بكلاود SamMikrotik أولاً قبل تفعيل المراقبة السحابية 24/7."
            )
        }

        val relayEndpoint = profile.cloudRelayEndpoint.ifBlank {
            RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
        }
        val httpBase = try {
            RemoteAccessProvisioner.toHttpBaseUrl(relayEndpoint)
        } catch (e: Exception) {
            return@withContext CloudWatchdogConfigResult.Error(
                e.message ?: "رابط البوابة السحابية غير صالح."
            )
        }

        val roPassword = generateSecureRoPassword()
        val apiPort = profile.apiPort.takeIf { it in 1..65535 } ?: 8728

        // Step 1: Provision least-privilege read-only user on the MikroTik router.
        val routerSetupResult = provisionReadOnlyUserOnRouter(appCtx, profile, roPassword)
        if (routerSetupResult.isFailure) {
            val cleanErr = RemoteSecretSanitizer.redactSecrets(
                rawText = routerSetupResult.exceptionOrNull()?.message.orEmpty(),
                sensitiveTokens = listOf(roPassword, profile.password),
                redactIpAddresses = false
            ).take(180)
            return@withContext CloudWatchdogConfigResult.Error(
                "تعذر إنشاء مستخدم القراءة فقط ($RO_USERNAME) على الراوتر: ${cleanErr.ifBlank { "تحقق من اتصال الراوتر وصلاحيات المدير" }}"
            )
        }

        // Step 2: Build RFC1918 wireless target list for Tier 1 RTT/Jitter probing.
        val targets = devices
            .filter { it.deviceType in WATCHABLE_RF_TYPES && PrivateIpGuard.isPrivateRfc1918Ipv4(it.ipAddress) }
            .take(32)
            .map { dev ->
                val resolvedProbePort = when (dev.vendor) {
                    DeviceVendorProtocol.MIKROTIK_ROUTEROS ->
                        dev.managementPort.takeIf { it in 1..65535 } ?: 8728
                    DeviceVendorProtocol.UBIQUITI_AIROS,
                    DeviceVendorProtocol.OPENWRT_KASDA ->
                        dev.webManagementPort.takeIf { it in 1..65535 } ?: 80
                    else ->
                        dev.webManagementPort.takeIf { it in 1..65535 }
                            ?: dev.managementPort.takeIf { it in 1..65535 }
                            ?: 80
                }
                CloudWatchdogTargetPayload(
                    deviceId = dev.id,
                    deviceName = dev.name.ifBlank { dev.ipAddress },
                    deviceIp = dev.ipAddress.trim(),
                    interfaceName = WirelessInterfaceSanitizer.pick(dev.wirelessInterface).orEmpty(),
                    probePort = resolvedProbePort
                )
            }

        val payloadJson = JSONObject().apply {
            put("routerId", routerId)
            put("enabled", true)
            put("roUsername", RO_USERNAME)
            put("roPassword", roPassword)
            put("apiPort", apiPort)
            val arr = JSONArray()
            targets.forEach { t ->
                arr.put(
                    JSONObject().apply {
                        put("deviceId", t.deviceId)
                        put("deviceName", t.deviceName)
                        put("deviceIp", t.deviceIp)
                        put("probePort", t.probePort)
                        if (t.interfaceName.isNotBlank()) {
                            put("interfaceName", t.interfaceName)
                        }
                    }
                )
            }
            put("targets", arr)
        }.toString()

        // Step 3: Push encrypted configuration to cloud-relay /v1/watchdog/configure.
        val url = "${httpBase.trimEnd('/')}/v1/watchdog/configure"
        val httpResult = executeAuthenticatedRequest(
            context = appCtx,
            method = "POST",
            url = url,
            jsonBody = payloadJson,
            sensitiveTokens = listOf(roPassword, profile.password)
        )

        when (httpResult) {
            is ApiCallResult.Success -> {
                RfDegradationWatchdog.setCloudWatchdogConfigured(appCtx, enabled = true, routerId = routerId)
                CloudWatchdogConfigResult.Success(
                    messageArabic = "تم تفعيل المراقبة السحابية 24/7 بحساب قراءة فقط ($RO_USERNAME) لـ ${targets.size} جهاز لاسلكي.",
                    enabled = true
                )
            }
            is ApiCallResult.HttpError -> {
                if (httpResult.code == 402) {
                    CloudWatchdogConfigResult.SubscriptionRequired(
                        httpResult.messageArabic.ifBlank {
                            "المراقبة السحابية 24/7 حصرية لمشتركي الباقة الشاملة Pro Max فقط."
                        }
                    )
                } else {
                    CloudWatchdogConfigResult.Error(httpResult.messageArabic)
                }
            }
            is ApiCallResult.Failure -> CloudWatchdogConfigResult.Error(httpResult.messageArabic)
        }
    }

    suspend fun disableCloudWatchdog(
        context: Context,
        profile: RouterConnectionProfile?
    ): CloudWatchdogConfigResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext ?: context
        val routerId = profile?.cloudRouterId?.trim().orEmpty()
        if (profile != null && profile.hasCloudRelayConfig && routerId.isNotBlank()) {
            val relayEndpoint = profile.cloudRelayEndpoint.ifBlank {
                RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
            }
            val httpBase = runCatching {
                RemoteAccessProvisioner.toHttpBaseUrl(relayEndpoint)
            }.getOrNull()
            if (!httpBase.isNullOrBlank()) {
                val encodedRouterId = URLEncoder.encode(routerId, "UTF-8")
                val url = "${httpBase.trimEnd('/')}/v1/watchdog/configure?routerId=$encodedRouterId"
                val httpResult = executeAuthenticatedRequest(
                    context = appCtx,
                    method = "DELETE",
                    url = url,
                    jsonBody = null,
                    sensitiveTokens = listOf(profile.password)
                )
                if (httpResult is ApiCallResult.HttpError && httpResult.code !in setOf(404, 200, 204)) {
                    return@withContext CloudWatchdogConfigResult.Error(httpResult.messageArabic)
                }
                if (httpResult is ApiCallResult.Failure) {
                    return@withContext CloudWatchdogConfigResult.Error(httpResult.messageArabic)
                }
            }
            // Best-effort cleanup of the read-only watchdog user on the router.
            runCatching { removeReadOnlyUserFromRouter(appCtx, profile) }
        }

        RfDegradationWatchdog.setCloudWatchdogConfigured(appCtx, enabled = false, routerId = routerId)
        CloudWatchdogConfigResult.Success(
            messageArabic = "تم إيقاف المراقبة السحابية 24/7 ومسح بيانات الفحص من الخادم.",
            enabled = false
        )
    }

    internal fun generateSecureRoPassword(length: Int = 24): String {
        val random = SecureRandom()
        return buildString(length) {
            repeat(length) {
                append(PASSWORD_ALPHABET[random.nextInt(PASSWORD_ALPHABET.length)])
            }
        }
    }

    private suspend fun provisionReadOnlyUserOnRouter(
        context: Context,
        profile: RouterConnectionProfile,
        roPassword: String
    ): Result<Unit> = runCatching {
        val client = MikrotikClientFactory.createForProfile(profile, context)
        client.runApiSession(readTimeoutMs = 12_000) { execute ->
            // 1. Ensure least-privilege read-only group exists (`read,api,test` only — no write/full/sensitive)
            val existingGroups = runCatching {
                execute(listOf("/user/group/print", "?=name=$RO_GROUP_NAME"))
            }.getOrDefault(emptyList())
            val groupId = existingGroups.firstOrNull()?.get(".id").orEmpty()
            if (groupId.isBlank()) {
                execute(
                    listOf(
                        "/user/group/add",
                        "=name=$RO_GROUP_NAME",
                        "=policy=$RO_POLICY",
                        "=comment=$RO_COMMENT"
                    )
                )
            } else {
                execute(
                    listOf(
                        "/user/group/set",
                        "=.id=$groupId",
                        "=policy=$RO_POLICY",
                        "=comment=$RO_COMMENT"
                    )
                )
            }

            // 2. Ensure dedicated read-only user exists locked to tunnel server IP 100.96.0.1/32
            val existingUsers = runCatching {
                execute(listOf("/user/print", "?=name=$RO_USERNAME"))
            }.getOrDefault(emptyList())
            val userId = existingUsers.firstOrNull()?.get(".id").orEmpty()
            if (userId.isBlank()) {
                execute(
                    listOf(
                        "/user/add",
                        "=name=$RO_USERNAME",
                        "=group=$RO_GROUP_NAME",
                        "=password=$roPassword",
                        "=address=$TUNNEL_SERVER_CIDR",
                        "=comment=$RO_COMMENT",
                        "=disabled=no"
                    )
                )
            } else {
                execute(
                    listOf(
                        "/user/set",
                        "=.id=$userId",
                        "=group=$RO_GROUP_NAME",
                        "=password=$roPassword",
                        "=address=$TUNNEL_SERVER_CIDR",
                        "=comment=$RO_COMMENT",
                        "=disabled=no"
                    )
                )
            }
        }.getOrThrow()
    }

    private suspend fun removeReadOnlyUserFromRouter(
        context: Context,
        profile: RouterConnectionProfile
    ) {
        val client = MikrotikClientFactory.createForProfile(profile, context)
        client.runApiSession(readTimeoutMs = 8_000) { execute ->
            val users = runCatching {
                execute(listOf("/user/print", "?=name=$RO_USERNAME"))
            }.getOrDefault(emptyList())
            users.forEach { row ->
                val id = row[".id"].orEmpty()
                if (id.isNotBlank()) {
                    runCatching { execute(listOf("/user/remove", "=.id=$id")) }
                }
            }
        }
    }

    private sealed interface ApiCallResult {
        data object Success : ApiCallResult
        data class HttpError(val code: Int, val messageArabic: String) : ApiCallResult
        data class Failure(val messageArabic: String) : ApiCallResult
    }

    private fun executeAuthenticatedRequest(
        context: Context,
        method: String,
        url: String,
        jsonBody: String?,
        sensitiveTokens: List<String>
    ): ApiCallResult {
        return try {
            val authProvider = FirebaseCloudTunnelAuthProvider { context }
            val auth = authProvider.resolveAuthHeadersBlocking()
            val allSensitive = sensitiveTokens + auth.sensitiveTokens()
            val builder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
            if (auth.firebaseIdToken.isNotBlank()) {
                builder.header("Authorization", "Bearer ${auth.firebaseIdToken}")
            }
            if (auth.appCheckToken.isNotBlank()) {
                builder.header("X-Firebase-AppCheck", auth.appCheckToken)
            }
            if (auth.rsaLicenseToken.isNotBlank()) {
                builder.header("X-Sam-License-Token", auth.rsaLicenseToken)
            }
            if (auth.deviceId.isNotBlank()) {
                builder.header("X-Sam-Device-Id", auth.deviceId)
            }
            when (method) {
                "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
                "DELETE" -> builder.delete()
                else -> builder.get()
            }
            defaultHttpClient.newCall(builder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    ApiCallResult.Success
                } else {
                    val serverMsg = RemoteAccessProvisioner.parseServerErrorMessage(rawBody).orEmpty()
                    val clean = RemoteSecretSanitizer.redactSecrets(
                        rawText = serverMsg,
                        sensitiveTokens = allSensitive,
                        redactIpAddresses = false
                    ).take(220)
                    ApiCallResult.HttpError(
                        code = response.code,
                        messageArabic = clean.ifBlank { "تعذر حفظ إعدادات المراقبة السحابية (${response.code})." }
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val clean = RemoteSecretSanitizer.redactSecrets(
                rawText = e.message.orEmpty(),
                sensitiveTokens = sensitiveTokens,
                redactIpAddresses = false
            ).take(200)
            ApiCallResult.Failure(
                "تعذر الاتصال ببوابة الكلاود لتحديث المراقبة السحابية: ${clean.ifBlank { "تحقق من الإنترنت" }}"
            )
        }
    }
}
