package com.example.data.network.remote

import android.content.Context
import androidx.annotation.Keep
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterProfilesRepository
import com.example.data.wifi.remote.RemoteSecretSanitizer
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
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
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

@Keep
enum class CloudTunnelProtocol(val wireValue: String, val labelArabic: String) {
    WIREGUARD("WIREGUARD", "RouterOS v7 • WireGuard"),
    SSTP("SSTP", "RouterOS v6 • SSTP");

    companion object {
        fun fromWire(raw: String?): CloudTunnelProtocol =
            if (raw.equals("SSTP", ignoreCase = true)) SSTP else WIREGUARD
    }
}

@Keep
enum class CloudProvisioningStep(val labelArabic: String) {
    DETECTING_ROUTER("فحص إصدار RouterOS وتحديد بروتوكول النفق..."),
    PREPARING_ROUTER_KEYS("تهيئة مفاتيح التشفير وشهادة API-SSL على الراوتر..."),
    PAIRING_WITH_CLOUD("تسجيل الراوتر في بوابة كلاود SamMikrotik..."),
    APPLYING_ROUTER_CONFIG("تطبيق إعدادات النفق وجدار الحماية وSOCKS على الراوتر..."),
    SAVING_PROFILE("حفظ ملف الاتصال المشفر والمزامنة السحابية..."),
    VERIFYING_CLOUD_CONNECTION("اختبار جاهزية الاتصال السحابي الفوري...")
}

@Keep
data class CloudPairResponse(
    val routerId: String,
    val protocol: String,
    val tunnelIp: String,
    val tunnelServerIp: String,
    val relayEndpoint: String,
    val vpnHost: String,
    val wgListenPort: Int,
    val wgServerPublicKey: String,
    val sstpUsername: String,
    val sstpSecret: String,
    val socksPort: Int,
    val socksUsername: String,
    val socksPassword: String,
    val subscriptionTier: String,
    val routerOsScript: String
)

@Keep
data class ManualProvisioningScriptResult(
    val routerId: String,
    val ownerUid: String,
    val routerName: String,
    val protocol: CloudTunnelProtocol,
    val tunnelIp: String,
    val routerOsScript: String
)

class CloudHttpStatusException(
    val httpCode: Int,
    message: String
) : IllegalStateException(message)

@Keep
data class SupportPassResult(
    val routerId: String,
    val code: String,
    val ttlHours: Int,
    val expiresAtEpochMs: Long
)

@Keep
data class WinboxSessionResult(
    val routerId: String,
    val publicHost: String,
    val port: Int,
    val winboxAddress: String,
    val expiresAtEpochMs: Long,
    val lockedClientIp: String = ""
)

@Keep
data class CloudRouterStatusResult(
    val routerId: String,
    val tunnelIp: String,
    val protocol: String,
    val isOnline: Boolean,
    val latencyMs: Long?,
    val errorMessage: String? = null,
    val isSubscriptionRequired402: Boolean = false,
    val accessRole: String = "",
    val authorizedEngineerEmails: List<String> = emptyList(),
    val supportPassExpiresAtEpochMs: Long = 0L,
    val activeWinboxSession: WinboxSessionResult? = null
)

sealed class CloudProvisioningResult {
    data class Success(
        val updatedProfile: RouterConnectionProfile,
        val pairResponse: CloudPairResponse,
        val routerOsVersion: String,
        val isCloudOnlineNow: Boolean,
        val cloudLatencyMs: Long?,
        val cloudStatusError: String? = null
    ) : CloudProvisioningResult()

    data class SubscriptionRequired402(
        val messageArabic: String
    ) : CloudProvisioningResult()

    data class Error(
        val messageArabic: String,
        val httpCode: Int? = null
    ) : CloudProvisioningResult()
}

sealed class CloudUnpairResult {
    data class Success(
        val updatedProfile: RouterConnectionProfile,
        val routerCleaned: Boolean
    ) : CloudUnpairResult()

    data class SubscriptionRequired402(
        val messageArabic: String
    ) : CloudUnpairResult()

    data class Error(
        val messageArabic: String,
        val httpCode: Int? = null
    ) : CloudUnpairResult()
}

interface LocalRouterApiSessionRunner {
    suspend fun <T> run(
        profile: RouterConnectionProfile,
        block: (execute: (List<String>) -> List<Map<String, String>>) -> T
    ): Result<T>
}

interface CloudMetadataSyncer {
    suspend fun upsert(routerId: String, metadata: Map<String, Any>)
    suspend fun delete(routerId: String)
}

/**
 * Automated one-click Cloud Relay provisioner operating over an active local LAN MikroTik connection.
 *
 * Workflow:
 * 1) Detects RouterOS major version (`v7` -> WireGuard, `v6` -> SSTP).
 * 2) Generates WireGuard keypair directly on the router (v7) and ensures `api-ssl` (8729) TLS cert + SHA-256 fingerprint.
 * 3) Registers the router via `POST /v1/pair` on `cloud-relay` (Firebase ID Token + App Check + subscription gate).
 * 4) Applies tunnel, firewall (`100.96.0.1/32` only), `/ip/socks` (for behind-router APs), and `srcnat masquerade`.
 * 5) Saves encrypted credentials in [RouterConnectionProfile] + owner Firestore metadata (`users/{uid}/cloud_routers/{routerId}`).
 * 6) Immediately probes `/v1/routers/{routerId}/status` to confirm readiness.
 */
class RemoteAccessProvisioner(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val authProvider: CloudTunnelAuthProvider,
    private val routerSessionRunner: LocalRouterApiSessionRunner = DefaultLocalRouterApiSessionRunner,
    private val metadataSyncer: CloudMetadataSyncer? = null,
    private val allowLocalTestHttp: Boolean = false,
    private val delayFn: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }
) {

    @Volatile
    private var lastAuthSensitiveTokens: List<String> = emptyList()

    private fun sanitizeError(
        raw: String?,
        fallback: String,
        extraSecrets: List<String> = emptyList()
    ): String {
        val combined = lastAuthSensitiveTokens + extraSecrets
        return RemoteSecretSanitizer.redactSecrets(
            rawText = raw.orEmpty(),
            sensitiveTokens = combined,
            redactIpAddresses = false
        ).trim().take(240).ifBlank { fallback }
    }

    private data class PreparedRouterInfo(
        val routerOsVersion: String,
        val identityName: String,
        val protocol: CloudTunnelProtocol,
        val wgPublicKey: String,
        val apiSslCertSha256: String
    )

    private sealed interface HttpApiResponse {
        data class Ok(val code: Int, val body: String) : HttpApiResponse
        data class HttpError(val code: Int, val body: String) : HttpApiResponse
    }

    suspend fun provisionOneClick(
        profile: RouterConnectionProfile,
        relayEndpoint: String,
        profilesRepository: RouterProfilesRepository,
        resolver: SmartAutoRouteResolver? = null,
        socksPort: Int = DEFAULT_SOCKS_PORT,
        onStep: (CloudProvisioningStep) -> Unit = {}
    ): CloudProvisioningResult = withContext(Dispatchers.IO) {
        val cleanRelayWs = try {
            CloudTunnelEndpointValidator.validateRelayEndpoint(
                raw = relayEndpoint,
                allowLocalTestWs = allowLocalTestHttp
            )
        } catch (e: Exception) {
            return@withContext CloudProvisioningResult.Error(
                e.message ?: "رابط بوابة كلاود SamMikrotik غير صالح."
            )
        }

        val httpBase = try {
            toHttpBaseUrl(cleanRelayWs, allowLocalTestHttp = allowLocalTestHttp)
        } catch (e: Exception) {
            return@withContext CloudProvisioningResult.Error(
                e.message ?: "تعذر تحليل رابط بوابة الكلاود."
            )
        }

        val lanHost = profile.effectiveLanHost.ifBlank { profile.host.trim() }
        if (lanHost.isBlank() || profile.connectionType == RouterConnectionType.CLOUD && profile.effectiveLanHost.isBlank()) {
            return@withContext CloudProvisioningResult.Error(
                "يجب الاتصال بالراوتر عبر الشبكة المحلية (IP) لتنفيذ الإقران التلقائي لأول مرة."
            )
        }

        val routerId = resolveProvisioningRouterId(profile.cloudRouterId)
        val safeSocksPort = socksPort.takeIf { it in 1024..65535 } ?: DEFAULT_SOCKS_PORT

        // Step 1 & 2: Inspect RouterOS version, identity, WireGuard pubkey (v7) & api-ssl SHA-256
        onStep(CloudProvisioningStep.DETECTING_ROUTER)
        val prepared = routerSessionRunner.run(profile) { execute ->
            val resource = execute(listOf("/system/resource/print")).firstOrNull().orEmpty()
            val version = resource["version"].orEmpty().ifBlank { "6.0" }
            val protocol = selectProtocolForVersion(version)

            val identity = execute(listOf("/system/identity/print"))
                .firstOrNull()?.get("name").orEmpty()
                .ifBlank { profile.name.ifBlank { lanHost } }

            onStep(CloudProvisioningStep.PREPARING_ROUTER_KEYS)

            val wgPublicKey = if (protocol == CloudTunnelProtocol.WIREGUARD) {
                ensureWireGuardInterfaceAndReadPubKey(execute)
            } else {
                ""
            }

            val certSha = runCatching { ensureApiSslCertAndReadSha256(execute) }.getOrDefault("")
            PreparedRouterInfo(
                routerOsVersion = version,
                identityName = identity,
                protocol = protocol,
                wgPublicKey = wgPublicKey,
                apiSslCertSha256 = certSha
            )
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            val safeErr = sanitizeError(
                err.message,
                "فشل قراءة بيانات الراوتر",
                listOfNotNull(profile.password.takeIf { it.isNotBlank() })
            )
            return@withContext CloudProvisioningResult.Error(
                "تعذر الاتصال المحلي بالراوتر ($lanHost): $safeErr"
            )
        }

        // Step 3: Call POST /v1/pair on cloud-relay
        onStep(CloudProvisioningStep.PAIRING_WITH_CLOUD)
        val pairJson = JSONObject().apply {
            put("routerId", routerId)
            put("routerName", profile.name.ifBlank { prepared.identityName })
            put("protocol", prepared.protocol.wireValue)
            put("wgPublicKey", prepared.wgPublicKey)
            put("socksPort", safeSocksPort)
            put("routerTlsCertSha256", prepared.apiSslCertSha256)
        }

        val pairHttp = try {
            executeAuthenticatedJsonRequest(
                method = "POST",
                url = "$httpBase/v1/pair",
                jsonBody = pairJson.toString()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext CloudProvisioningResult.Error(
                "تعذر الوصول إلى خادم كلاود SamMikrotik: ${sanitizeError(e.message, "تحقق من اتصال الإنترنت")}"
            )
        }

        when (pairHttp) {
            is HttpApiResponse.HttpError -> {
                if (pairHttp.code == 402) {
                    return@withContext CloudProvisioningResult.SubscriptionRequired402(
                        parseServerErrorMessage(pairHttp.body)
                            ?: "ميزة ربط الراوتر والدخول عن بُعد (كلاود SamMikrotik) حصرية لمشتركي الباقة الشاملة Pro Max فقط. يرجى ترقية اشتراكك للمتابعة."
                    )
                }
                if (pairHttp.code == 401 || pairHttp.code == 403) {
                    return@withContext CloudProvisioningResult.Error(
                        messageArabic = "فشل التحقق من هوية الحساب السحابي (${pairHttp.code}). تأكد من تسجيل الدخول بحساب Google المالك.",
                        httpCode = pairHttp.code
                    )
                }
                return@withContext CloudProvisioningResult.Error(
                    messageArabic = parseServerErrorMessage(pairHttp.body)
                        ?: "رفض خادم الكلاود طلب الإقران (${pairHttp.code}).",
                    httpCode = pairHttp.code
                )
            }
            is HttpApiResponse.Ok -> Unit
        }

        val pairResponse = try {
            parsePairResponse(pairHttp.body, fallbackRelay = cleanRelayWs)
        } catch (e: Exception) {
            return@withContext CloudProvisioningResult.Error(
                "استجابة غير صالحة من خادم الكلاود: ${e.message ?: "JSON error"}"
            )
        }

        // Step 4: Configure WireGuard/SSTP tunnel, restricted firewall, SOCKS5, and masquerade on router
        onStep(CloudProvisioningStep.APPLYING_ROUTER_CONFIG)
        routerSessionRunner.run(profile) { execute ->
            applyRouterTunnelConfiguration(
                execute = execute,
                protocol = CloudTunnelProtocol.fromWire(pairResponse.protocol),
                pair = pairResponse
            )
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            val safeErr = sanitizeError(
                err.message,
                "خطأ API",
                listOfNotNull(
                    profile.password.takeIf { it.isNotBlank() },
                    pairResponse.sstpSecret.takeIf { it.isNotBlank() },
                    pairResponse.socksPassword.takeIf { it.isNotBlank() }
                )
            )
            return@withContext CloudProvisioningResult.Error(
                "تم تسجيل الراوتر في الكلاود لكن تعذر تطبيق الأوامر على الراوتر: $safeErr"
            )
        }

        // Step 5: Persist encrypted RouterConnectionProfile + non-secret owner metadata
        onStep(CloudProvisioningStep.SAVING_PROFILE)
        val effectiveWsRelay = runCatching {
            CloudTunnelEndpointValidator.validateRelayEndpoint(
                pairResponse.relayEndpoint.ifBlank { cleanRelayWs },
                allowLocalTestWs = allowLocalTestHttp
            )
        }.getOrDefault(cleanRelayWs)

        val wasActive = profile.isActive || profilesRepository.activeProfile.value?.id == profile.id
        val updatedProfile = profile.copy(
            name = profile.name.ifBlank { prepared.identityName },
            cloudRouterId = pairResponse.routerId,
            cloudRelayEndpoint = effectiveWsRelay,
            cloudTunnelEnabled = true,
            cloudTunnelProtocol = pairResponse.protocol,
            routerTlsCertSha256 = prepared.apiSslCertSha256,
            isActive = wasActive
        )
        profilesRepository.saveProfile(updatedProfile)
        resolver?.clearCache()

        runCatching {
            metadataSyncer?.upsert(
                routerId = pairResponse.routerId,
                metadata = mapOf(
                    "routerId" to pairResponse.routerId,
                    "routerName" to updatedProfile.name,
                    "protocol" to pairResponse.protocol,
                    "tunnelIp" to pairResponse.tunnelIp,
                    "relayEndpoint" to effectiveWsRelay,
                    "socksPort" to pairResponse.socksPort,
                    "routerTlsCertSha256" to prepared.apiSslCertSha256,
                    "updatedAtEpochMs" to System.currentTimeMillis()
                )
            )
        }

        // Step 6: Immediate cloud readiness check (retry briefly while WireGuard/SSTP completes handshake)
        onStep(CloudProvisioningStep.VERIFYING_CLOUD_CONNECTION)
        val probePort = profile.apiPort.takeIf { it in 1..65535 } ?: DEFAULT_CLOUD_API_PORT
        var lastStatus = verifyCloudStatus(
            routerId = pairResponse.routerId,
            relayEndpoint = effectiveWsRelay,
            probePort = probePort
        )
        var attempt = 1
        while (!lastStatus.isOnline && !lastStatus.isSubscriptionRequired402 && attempt < STATUS_PROBE_RETRIES) {
            delayFn(STATUS_PROBE_RETRY_DELAY_MS)
            lastStatus = verifyCloudStatus(
                routerId = pairResponse.routerId,
                relayEndpoint = effectiveWsRelay,
                probePort = probePort
            )
            attempt++
        }

        CloudProvisioningResult.Success(
            updatedProfile = updatedProfile,
            pairResponse = pairResponse,
            routerOsVersion = prepared.routerOsVersion,
            isCloudOnlineNow = lastStatus.isOnline,
            cloudLatencyMs = lastStatus.latencyMs,
            cloudStatusError = if (lastStatus.isOnline) null else lastStatus.errorMessage
        )
    }

    suspend fun verifyCloudStatus(
        routerId: String,
        relayEndpoint: String,
        probePort: Int = DEFAULT_CLOUD_API_PORT,
        supportPass: String = ""
    ): CloudRouterStatusResult = withContext(Dispatchers.IO) {
        val cleanId = routerId.trim()
        if (cleanId.isBlank()) {
            return@withContext CloudRouterStatusResult(
                routerId = cleanId,
                tunnelIp = "",
                protocol = "",
                isOnline = false,
                latencyMs = null,
                errorMessage = "معرّف الراوتر السحابي فارغ."
            )
        }
        val httpBase = try {
            toHttpBaseUrl(relayEndpoint, allowLocalTestHttp = allowLocalTestHttp)
        } catch (e: Exception) {
            return@withContext CloudRouterStatusResult(
                routerId = cleanId,
                tunnelIp = "",
                protocol = "",
                isOnline = false,
                latencyMs = null,
                errorMessage = e.message ?: "رابط البوابة غير صالح."
            )
        }
        val encodedId = URLEncoder.encode(cleanId, "UTF-8").replace("+", "%20")
        val safePort = probePort.takeIf { it in 1..65535 } ?: DEFAULT_CLOUD_API_PORT
        val resp = try {
            executeAuthenticatedJsonRequest(
                method = "GET",
                url = "$httpBase/v1/routers/$encodedId/status?port=$safePort",
                jsonBody = null,
                supportPass = supportPass
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext CloudRouterStatusResult(
                routerId = cleanId,
                tunnelIp = "",
                protocol = "",
                isOnline = false,
                latencyMs = null,
                errorMessage = formatCloudTunnelErrorArabic(
                    rawError = sanitizeError(e.message, "تعذر فحص حالة النفق السحابي."),
                    targetPort = safePort
                )
            )
        }

        when (resp) {
            is HttpApiResponse.HttpError -> CloudRouterStatusResult(
                routerId = cleanId,
                tunnelIp = "",
                protocol = "",
                isOnline = false,
                latencyMs = null,
                errorMessage = formatCloudTunnelErrorArabic(
                    rawError = parseServerErrorMessage(resp.body),
                    httpCode = resp.code,
                    targetPort = safePort
                ),
                isSubscriptionRequired402 = resp.code == 402
            )
            is HttpApiResponse.Ok -> {
                val obj = runCatching { JSONObject(resp.body) }.getOrNull() ?: JSONObject()
                val online = obj.optBoolean("isOnline", false)
                val latency = if (obj.has("latencyMs") && !obj.isNull("latencyMs")) obj.optLong("latencyMs") else null
                val rawErr = obj.optString("error").takeIf { it.isNotBlank() }
                val engineers = buildList {
                    val arr = obj.optJSONArray("authorizedEngineerEmails")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i).trim()
                            if (item.isNotBlank()) add(item)
                        }
                    }
                }
                val activeWb = obj.optJSONObject("activeWinboxSession")?.let { wb ->
                    parseWinboxSession(wb, cleanId)
                }
                CloudRouterStatusResult(
                    routerId = obj.optString("routerId", cleanId),
                    tunnelIp = obj.optString("tunnelIp", ""),
                    protocol = obj.optString("protocol", ""),
                    isOnline = online,
                    latencyMs = latency,
                    errorMessage = if (online) {
                        null
                    } else {
                        formatCloudTunnelErrorArabic(
                            rawError = rawErr,
                            targetPort = safePort
                        )
                    },
                    accessRole = obj.optString("accessRole", ""),
                    authorizedEngineerEmails = engineers,
                    supportPassExpiresAtEpochMs = obj.optLong("supportPassExpiresAtEpochMs", 0L),
                    activeWinboxSession = activeWb
                )
            }
        }
    }

    suspend fun createSupportPass(
        routerId: String,
        relayEndpoint: String,
        ttlHours: Int
    ): Result<SupportPassResult> = withContext(Dispatchers.IO) {
        val cleanId = routerId.trim()
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف الراوتر السحابي فارغ."))
        val httpBase = runCatching { toHttpBaseUrl(relayEndpoint, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val encodedId = URLEncoder.encode(cleanId, "UTF-8").replace("+", "%20")
        val body = JSONObject().put("ttlHours", ttlHours).toString()
        val resp = runCatching {
            executeAuthenticatedJsonRequest("POST", "$httpBase/v1/routers/$encodedId/support-pass", body)
        }.getOrElse { return@withContext Result.failure(it) }
        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                IllegalStateException(parseServerErrorMessage(resp.body) ?: "تعذر إنشاء تصريح الدعم الفني (${resp.code}).")
            )
            is HttpApiResponse.Ok -> runCatching {
                val obj = JSONObject(resp.body)
                SupportPassResult(
                    routerId = obj.optString("routerId", cleanId),
                    code = obj.optString("code"),
                    ttlHours = obj.optInt("ttlHours", ttlHours),
                    expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L)
                )
            }
        }
    }

    suspend fun revokeSupportPass(
        routerId: String,
        relayEndpoint: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = routerId.trim()
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف الراوتر السحابي فارغ."))
        val httpBase = runCatching { toHttpBaseUrl(relayEndpoint, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val encodedId = URLEncoder.encode(cleanId, "UTF-8").replace("+", "%20")
        val resp = runCatching {
            executeAuthenticatedJsonRequest("DELETE", "$httpBase/v1/routers/$encodedId/support-pass", null)
        }.getOrElse { return@withContext Result.failure(it) }
        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                IllegalStateException(parseServerErrorMessage(resp.body) ?: "تعذر إلغاء التصريح (${resp.code}).")
            )
            is HttpApiResponse.Ok -> Result.success(Unit)
        }
    }

    suspend fun updateAuthorizedEngineers(
        routerId: String,
        relayEndpoint: String,
        emails: List<String>
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val cleanId = routerId.trim()
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف الراوتر السحابي فارغ."))
        val httpBase = runCatching { toHttpBaseUrl(relayEndpoint, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val encodedId = URLEncoder.encode(cleanId, "UTF-8").replace("+", "%20")
        val arr = JSONArray()
        emails.map { it.trim().lowercase(Locale.US) }.filter { it.isNotBlank() }.distinct().forEach { arr.put(it) }
        val body = JSONObject().put("emails", arr).toString()
        val resp = runCatching {
            executeAuthenticatedJsonRequest("PUT", "$httpBase/v1/routers/$encodedId/engineers", body)
        }.getOrElse { return@withContext Result.failure(it) }
        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                IllegalStateException(parseServerErrorMessage(resp.body) ?: "تعذر تحديث قائمة المهندسين (${resp.code}).")
            )
            is HttpApiResponse.Ok -> runCatching {
                val obj = JSONObject(resp.body)
                val outArr = obj.optJSONArray("emails") ?: JSONArray()
                buildList {
                    for (i in 0 until outArr.length()) {
                        val e = outArr.optString(i).trim()
                        if (e.isNotBlank()) add(e)
                    }
                }
            }
        }
    }

    suspend fun openWinboxSession(
        routerId: String,
        relayEndpoint: String,
        ttlMinutes: Int = 60
    ): Result<WinboxSessionResult> = withContext(Dispatchers.IO) {
        val cleanId = routerId.trim()
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف الراوتر السحابي فارغ."))
        val httpBase = runCatching { toHttpBaseUrl(relayEndpoint, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val encodedId = URLEncoder.encode(cleanId, "UTF-8").replace("+", "%20")
        val body = JSONObject().put("ttlMinutes", ttlMinutes).toString()
        val resp = runCatching {
            executeAuthenticatedJsonRequest("POST", "$httpBase/v1/routers/$encodedId/winbox-session", body)
        }.getOrElse { return@withContext Result.failure(it) }
        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                IllegalStateException(parseServerErrorMessage(resp.body) ?: "تعذر فتح جلسة WinBox المؤقتة (${resp.code}).")
            )
            is HttpApiResponse.Ok -> runCatching {
                parseWinboxSession(JSONObject(resp.body), cleanId)
                    ?: throw IllegalStateException("استجابة غير صالحة لرابط WinBox.")
            }
        }
    }

    suspend fun closeWinboxSession(
        routerId: String,
        relayEndpoint: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = routerId.trim()
        if (cleanId.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف الراوتر السحابي فارغ."))
        val httpBase = runCatching { toHttpBaseUrl(relayEndpoint, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val encodedId = URLEncoder.encode(cleanId, "UTF-8").replace("+", "%20")
        val resp = runCatching {
            executeAuthenticatedJsonRequest("DELETE", "$httpBase/v1/routers/$encodedId/winbox-session", null)
        }.getOrElse { return@withContext Result.failure(it) }
        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                IllegalStateException(parseServerErrorMessage(resp.body) ?: "تعذر إغلاق جلسة WinBox (${resp.code}).")
            )
            is HttpApiResponse.Ok -> Result.success(Unit)
        }
    }

    /**
     * One-step manual provisioning script generation for network owners who are currently
     * away from their local LAN. Requests ephemeral WireGuard keys on the server for v7
     * (never persisted on the server) or static SSTP credentials for v6.
     */
    suspend fun generateManualScriptForOwner(
        relayWsEndpoint: String = DEFAULT_CLOUD_RELAY_ENDPOINT,
        routerName: String,
        protocol: CloudTunnelProtocol
    ): Result<ManualProvisioningScriptResult> = withContext(Dispatchers.IO) {
        val cleanRelay = relayWsEndpoint.trim().ifBlank { DEFAULT_CLOUD_RELAY_ENDPOINT }
        val httpBase = runCatching { toHttpBaseUrl(cleanRelay, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val cleanName = routerName.trim().ifBlank { "MikroTik Router" }
        val payload = JSONObject()
            .put("routerId", "")
            .put("routerName", cleanName)
            .put("protocol", protocol.wireValue)
            .put("wgPublicKey", "")
            .put("generateScriptKeys", true)
            .toString()

        val resp = try {
            executeAuthenticatedJsonRequest(
                method = "POST",
                url = "$httpBase/v1/pair",
                jsonBody = payload
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext Result.failure(
                IllegalStateException(
                    "تعذر التواصل مع خادم بوابة الكلاود: ${sanitizeError(e.message, "تحقق من اتصال الإنترنت")}"
                )
            )
        }

        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                CloudHttpStatusException(
                    httpCode = resp.code,
                    message = formatManualPairError(resp.code, resp.body, isAdmin = false)
                )
            )
            is HttpApiResponse.Ok -> runCatching {
                parseManualProvisioningScriptResult(
                    rawJson = resp.body,
                    fallbackRouterName = cleanName,
                    fallbackProtocol = protocol
                )
            }
        }
    }

    /**
     * Super Admin remote pairing endpoint (`POST /v1/admin/pair`).
     * Pairs a router on the server for a target Pro Max customer by email or UID and returns
     * a ready-to-paste one-step RouterOS v6/v7 script.
     */
    suspend fun adminPairRouterForCustomer(
        relayWsEndpoint: String = DEFAULT_CLOUD_RELAY_ENDPOINT,
        targetEmail: String,
        targetUid: String = "",
        routerName: String,
        protocol: CloudTunnelProtocol
    ): Result<ManualProvisioningScriptResult> = withContext(Dispatchers.IO) {
        val cleanEmail = targetEmail.trim().lowercase(Locale.ROOT)
        val cleanUid = targetUid.trim()
        if (cleanEmail.isBlank() && cleanUid.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("يرجى إدخال بريد العميل أو معرّف الحساب (UID).")
            )
        }
        val cleanRelay = relayWsEndpoint.trim().ifBlank { DEFAULT_CLOUD_RELAY_ENDPOINT }
        val httpBase = runCatching { toHttpBaseUrl(cleanRelay, allowLocalTestHttp) }
            .getOrElse { return@withContext Result.failure(it) }
        val cleanName = routerName.trim().ifBlank { "MikroTik Router" }
        val payload = JSONObject()
            .put("targetUid", cleanUid)
            .put("targetEmail", cleanEmail)
            .put("routerName", cleanName)
            .put("protocol", protocol.wireValue)
            .put("wgPublicKey", "")
            .put("generateScriptKeys", true)
            .toString()

        val resp = try {
            executeAuthenticatedJsonRequest(
                method = "POST",
                url = "$httpBase/v1/admin/pair",
                jsonBody = payload
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext Result.failure(
                IllegalStateException(
                    "تعذر التواصل مع خادم بوابة الكلاود: ${sanitizeError(e.message, "تحقق من اتصال الإنترنت")}"
                )
            )
        }

        when (resp) {
            is HttpApiResponse.HttpError -> Result.failure(
                CloudHttpStatusException(
                    httpCode = resp.code,
                    message = formatManualPairError(resp.code, resp.body, isAdmin = true)
                )
            )
            is HttpApiResponse.Ok -> runCatching {
                parseManualProvisioningScriptResult(
                    rawJson = resp.body,
                    fallbackRouterName = cleanName,
                    fallbackProtocol = protocol
                )
            }
        }
    }

    suspend fun unpairRouter(
        profile: RouterConnectionProfile,
        profilesRepository: RouterProfilesRepository,
        resolver: SmartAutoRouteResolver? = null
    ): CloudUnpairResult = withContext(Dispatchers.IO) {
        val routerId = profile.cloudRouterId.trim()
        val relay = profile.cloudRelayEndpoint.ifBlank { DEFAULT_CLOUD_RELAY_ENDPOINT }

        if (routerId.isNotBlank() && relay.isNotBlank()) {
            val httpBase = try {
                toHttpBaseUrl(relay, allowLocalTestHttp = allowLocalTestHttp)
            } catch (e: Exception) {
                return@withContext CloudUnpairResult.Error(e.message ?: "رابط البوابة غير صالح.")
            }
            val encodedId = URLEncoder.encode(routerId, "UTF-8").replace("+", "%20")
            val resp = try {
                executeAuthenticatedJsonRequest(
                    method = "DELETE",
                    url = "$httpBase/v1/pair/$encodedId",
                    jsonBody = null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withContext CloudUnpairResult.Error(
                    "تعذر التواصل مع الخادم لإلغاء الربط: ${sanitizeError(e.message, "تحقق من الإنترنت", listOfNotNull(profile.password.takeIf { it.isNotBlank() }))}"
                )
            }

            if (resp is HttpApiResponse.HttpError) {
                if (resp.code == 402) {
                    return@withContext CloudUnpairResult.SubscriptionRequired402(
                        parseServerErrorMessage(resp.body)
                            ?: "يرجى الترقية أو تجديد الباقة الشاملة Pro Max لإدارة إعدادات النفق السحابي."
                    )
                }
                if (resp.code != 404) {
                    return@withContext CloudUnpairResult.Error(
                        messageArabic = parseServerErrorMessage(resp.body)
                            ?: "فشل إلغاء الربط في الخادم السحابي (${resp.code}).",
                        httpCode = resp.code
                    )
                }
            }
        }

        // Best-effort cleanup on local router if reachable over LAN
        val routerCleaned = if (profile.effectiveLanHost.isNotBlank()) {
            routerSessionRunner.run(profile) { execute ->
                cleanupRouterTunnelConfiguration(execute)
            }.isSuccess
        } else {
            false
        }

        val wasActive = profile.isActive || profilesRepository.activeProfile.value?.id == profile.id
        val fallbackType = if (profile.connectionType == RouterConnectionType.CLOUD && profile.effectiveLanHost.isNotBlank()) {
            RouterConnectionType.IP
        } else {
            profile.connectionType
        }
        val clearedProfile = profile.copy(
            connectionType = fallbackType,
            cloudRouterId = "",
            cloudTunnelEnabled = false,
            cloudTunnelProtocol = "",
            routerTlsCertSha256 = "",
            isActive = wasActive
        )
        profilesRepository.saveAndMergeProfile(clearedProfile, allowClearCloudConfig = true)
        resolver?.clearCache()
        ActiveTunnelRegistry.closeAllActiveTunnels("cloud_unpaired")

        if (routerId.isNotBlank()) {
            runCatching { metadataSyncer?.delete(routerId) }
        }

        CloudUnpairResult.Success(
            updatedProfile = clearedProfile,
            routerCleaned = routerCleaned
        )
    }

    private fun executeAuthenticatedJsonRequest(
        method: String,
        url: String,
        jsonBody: String?,
        supportPass: String = ""
    ): HttpApiResponse {
        val auth = authProvider.resolveAuthHeadersBlocking()
        val cleanSupportPass = supportPass.trim()
        lastAuthSensitiveTokens = auth.sensitiveTokens() + listOfNotNull(cleanSupportPass.takeIf { it.isNotBlank() })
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
        if (cleanSupportPass.isNotBlank()) {
            builder.header("X-Sam-Support-Pass", cleanSupportPass)
        }

        when (method) {
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> builder.put((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "DELETE" -> builder.delete()
            else -> builder.get()
        }

        httpClient.newCall(builder.build()).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            return if (response.isSuccessful) {
                HttpApiResponse.Ok(response.code, rawBody)
            } else {
                HttpApiResponse.HttpError(response.code, rawBody)
            }
        }
    }

    private fun ensureWireGuardInterfaceAndReadPubKey(
        execute: (List<String>) -> List<Map<String, String>>
    ): String {
        var existing = runCatching {
            execute(listOf("/interface/wireguard/print", "?=name=$TUNNEL_INTERFACE_NAME"))
        }.getOrDefault(emptyList())

        if (existing.isEmpty()) {
            execute(
                listOf(
                    "/interface/wireguard/add",
                    "=name=$TUNNEL_INTERFACE_NAME",
                    "=comment=$COMMENT_MAIN"
                )
            )
            existing = execute(listOf("/interface/wireguard/print", "?=name=$TUNNEL_INTERFACE_NAME"))
        }

        val pubKey = existing.firstOrNull()?.get("public-key").orEmpty().trim()
        require(pubKey.isNotBlank()) {
            "لم يرجع الراوتر مفتاح WireGuard العام للواجهة $TUNNEL_INTERFACE_NAME."
        }
        return pubKey
    }

    private fun ensureApiSslCertAndReadSha256(
        execute: (List<String>) -> List<Map<String, String>>
    ): String {
        val services = execute(listOf("/ip/service/print", "?=name=api-ssl"))
        val apiSslRow = services.firstOrNull().orEmpty()
        val apiSslId = apiSslRow[".id"].orEmpty()
        val currentCertName = apiSslRow["certificate"].orEmpty().trim()
            .takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) }

        val allCerts = runCatching { execute(listOf("/certificate/print")) }.getOrDefault(emptyList())
        var chosenCert = currentCertName?.let { target ->
            allCerts.firstOrNull { it["name"].equals(target, ignoreCase = true) }
        } ?: allCerts.firstOrNull { it["name"].equals(API_SSL_CERT_NAME, ignoreCase = true) }

        if (chosenCert == null) {
            runCatching {
                execute(
                    listOf(
                        "/certificate/add",
                        "=name=$API_SSL_CERT_NAME",
                        "=common-name=$API_SSL_CERT_NAME",
                        "=key-size=2048",
                        "=days-valid=3650",
                        "=key-usage=tls-server"
                    )
                )
                execute(listOf("/certificate/sign", "=numbers=$API_SSL_CERT_NAME"))
            }
            val updatedCerts = runCatching {
                execute(listOf("/certificate/print", "?=name=$API_SSL_CERT_NAME"))
            }.getOrDefault(emptyList())
            chosenCert = updatedCerts.firstOrNull()
        }

        val chosenName = chosenCert?.get("name")?.takeIf { it.isNotBlank() }
        if (apiSslId.isNotBlank() && chosenName != null) {
            runCatching {
                execute(
                    listOf(
                        "/ip/service/set",
                        "=.id=$apiSslId",
                        "=certificate=$chosenName",
                        "=disabled=no"
                    )
                )
            }
        }
        return normalizeCertSha256(chosenCert?.get("fingerprint"))
    }

    private fun applyRouterTunnelConfiguration(
        execute: (List<String>) -> List<Map<String, String>>,
        protocol: CloudTunnelProtocol,
        pair: CloudPairResponse
    ) {
        val srvIp = pair.tunnelServerIp.ifBlank { DEFAULT_TUNNEL_SERVER_IP }

        when (protocol) {
            CloudTunnelProtocol.WIREGUARD -> {
                val serverPubKey = pair.wgServerPublicKey.trim()
                require(serverPubKey.isNotBlank() && serverPubKey != "REPLACE_WITH_WG_PUBLIC_KEY") {
                    "مفتاح WireGuard العام للخادم السحابي غير مهيأ على البوابة."
                }
                removeByComment(execute, "/interface/wireguard/peers", setOf(COMMENT_PEER))
                execute(
                    listOf(
                        "/interface/wireguard/peers/add",
                        "=interface=$TUNNEL_INTERFACE_NAME",
                        "=public-key=$serverPubKey",
                        "=endpoint-address=${pair.vpnHost}",
                        "=endpoint-port=${pair.wgListenPort}",
                        "=allowed-address=$srvIp/32",
                        "=persistent-keepalive=25s",
                        "=comment=$COMMENT_PEER"
                    )
                )
                removeByComment(execute, "/ip/address", setOf(COMMENT_TUNNEL_ADDR))
                execute(
                    listOf(
                        "/ip/address/add",
                        "=address=${pair.tunnelIp}/16",
                        "=interface=$TUNNEL_INTERFACE_NAME",
                        "=comment=$COMMENT_TUNNEL_ADDR"
                    )
                )
            }

            CloudTunnelProtocol.SSTP -> {
                val existingSstp = runCatching {
                    execute(listOf("/interface/sstp-client/print", "?=name=$TUNNEL_INTERFACE_NAME"))
                }.getOrDefault(emptyList())
                for (row in existingSstp) {
                    val id = row[".id"].orEmpty()
                    if (id.isNotBlank()) {
                        runCatching {
                            execute(listOf("/interface/sstp-client/remove", "=.id=$id"))
                        }
                    }
                }
                val sstpBaseCmd = listOf(
                    "/interface/sstp-client/add",
                    "=name=$TUNNEL_INTERFACE_NAME",
                    "=connect-to=${pair.vpnHost}:443",
                    "=user=${pair.sstpUsername}",
                    "=password=${pair.sstpSecret}",
                    "=verify-server-certificate=no",
                    "=verify-server-address-from-certificate=no",
                    "=disabled=no",
                    "=comment=$COMMENT_MAIN"
                )
                val sstpWithTls12 = runCatching {
                    execute(sstpBaseCmd + "=tls-version=only-1.2")
                }.isSuccess
                if (!sstpWithTls12) {
                    execute(sstpBaseCmd)
                }
            }
        }

        // Ensure RouterOS API service is enabled on port 8728 (and allow tunnel server IP if address list is restricted)
        ensureRouterApiServiceEnabled(execute, srvIp)

        // Strict firewall isolation: ONLY allow 8728, 8729, 8291 (WinBox), and socksPort from 100.96.0.1/32
        removeByComment(
            execute,
            "/ip/firewall/filter",
            setOf(COMMENT_FW_ALLOW, COMMENT_FW_DROP)
        )
        execute(
            listOf(
                "/ip/firewall/filter/add",
                "=chain=input",
                "=in-interface=$TUNNEL_INTERFACE_NAME",
                "=src-address=$srvIp/32",
                "=protocol=tcp",
                "=dst-port=8728,8729,$WINBOX_PORT,${pair.socksPort}",
                "=action=accept",
                "=place-before=0",
                "=comment=$COMMENT_FW_ALLOW"
            )
        )
        execute(
            listOf(
                "/ip/firewall/filter/add",
                "=chain=input",
                "=in-interface=$TUNNEL_INTERFACE_NAME",
                "=action=drop",
                "=comment=$COMMENT_FW_DROP"
            )
        )

        // Enable SOCKS5 proxy scoped strictly to the relay tunnel IP
        if (protocol == CloudTunnelProtocol.WIREGUARD) {
            val v7SocksOk = runCatching {
                execute(
                    listOf(
                        "/ip/socks/set",
                        "=enabled=yes",
                        "=port=${pair.socksPort}",
                        "=version=5",
                        "=auth-method=password"
                    )
                )
            }.isSuccess
            if (!v7SocksOk) {
                execute(
                    listOf(
                        "/ip/socks/set",
                        "=enabled=yes",
                        "=port=${pair.socksPort}"
                    )
                )
            }
            if (pair.socksUsername.isNotBlank() && pair.socksPassword.isNotBlank()) {
                runCatching {
                    val existingUsers = execute(
                        listOf("/ip/socks/users/print", "?=name=${pair.socksUsername}")
                    )
                    for (row in existingUsers) {
                        val id = row[".id"].orEmpty()
                        if (id.isNotBlank()) {
                            execute(listOf("/ip/socks/users/remove", "=.id=$id"))
                        }
                    }
                    execute(
                        listOf(
                            "/ip/socks/users/add",
                            "=name=${pair.socksUsername}",
                            "=password=${pair.socksPassword}"
                        )
                    )
                }
            }
        } else {
            // RouterOS v6 fallback
            val sstpSocksV5 = runCatching {
                execute(
                    listOf(
                        "/ip/socks/set",
                        "=enabled=yes",
                        "=port=${pair.socksPort}",
                        "=version=5"
                    )
                )
            }.isSuccess
            if (!sstpSocksV5) {
                execute(
                    listOf(
                        "/ip/socks/set",
                        "=enabled=yes",
                        "=port=${pair.socksPort}"
                    )
                )
            }
        }

        runCatching {
            removeByComment(execute, "/ip/socks/access", setOf(COMMENT_SOCKS_ALLOW, COMMENT_SOCKS_DENY))
            execute(
                listOf(
                    "/ip/socks/access/add",
                    "=src-address=$srvIp/32",
                    "=action=allow",
                    "=comment=$COMMENT_SOCKS_ALLOW"
                )
            )
            execute(
                listOf(
                    "/ip/socks/access/add",
                    "=src-address=0.0.0.0/0",
                    "=action=deny",
                    "=comment=$COMMENT_SOCKS_DENY"
                )
            )
        }

        // Src-NAT Masquerade so APs/switches reply cleanly to the tunnel server
        removeByComment(execute, "/ip/firewall/nat", setOf(COMMENT_NAT_MASQ))
        execute(
            listOf(
                "/ip/firewall/nat/add",
                "=chain=srcnat",
                "=src-address=$srvIp/32",
                "=action=masquerade",
                "=comment=$COMMENT_NAT_MASQ"
            )
        )
    }

    private fun ensureRouterApiServiceEnabled(
        execute: (List<String>) -> List<Map<String, String>>,
        tunnelServerIp: String
    ) {
        runCatching {
            val rows = execute(listOf("/ip/service/print", "?=name=api"))
            val apiRow = rows.firstOrNull() ?: return@runCatching
            val apiId = apiRow[".id"].orEmpty()
            if (apiId.isBlank()) return@runCatching

            val cmd = mutableListOf(
                "/ip/service/set",
                "=.id=$apiId",
                "=disabled=no",
                "=port=$DEFAULT_CLOUD_API_PORT"
            )
            val existingAddr = apiRow["address"].orEmpty().trim()
            if (existingAddr.isNotBlank() &&
                !existingAddr.contains(tunnelServerIp) &&
                !existingAddr.contains("100.96.0.0/16")
            ) {
                cmd.add("=address=$existingAddr,$tunnelServerIp/32")
            }
            execute(cmd)
        }
        // Enable WinBox service strictly for temporary sam_cloud bridge (tunnel firewall restricts to srvIp/32)
        runCatching {
            val wbRows = execute(listOf("/ip/service/print", "?=name=winbox"))
            val wbRow = wbRows.firstOrNull() ?: return@runCatching
            val wbId = wbRow[".id"].orEmpty()
            if (wbId.isBlank()) return@runCatching
            val wbCmd = mutableListOf(
                "/ip/service/set",
                "=.id=$wbId",
                "=disabled=no"
            )
            val existingAddr = wbRow["address"].orEmpty().trim()
            if (existingAddr.isNotBlank() &&
                !existingAddr.contains(tunnelServerIp) &&
                !existingAddr.contains("100.96.0.0/16")
            ) {
                wbCmd.add("=address=$existingAddr,$tunnelServerIp/32")
            }
            execute(wbCmd)
        }
    }

    private fun cleanupRouterTunnelConfiguration(
        execute: (List<String>) -> List<Map<String, String>>
    ) {
        removeByComment(execute, "/ip/firewall/nat", setOf(COMMENT_NAT_MASQ))
        removeByComment(execute, "/ip/firewall/filter", setOf(COMMENT_FW_ALLOW, COMMENT_FW_DROP))
        removeByComment(execute, "/ip/socks/access", setOf(COMMENT_SOCKS_ALLOW, COMMENT_SOCKS_DENY))
        runCatching {
            val socksUsers = execute(listOf("/ip/socks/users/print"))
            for (row in socksUsers) {
                val id = row[".id"].orEmpty()
                val name = row["name"].orEmpty().trim()
                if (id.isNotBlank() && name.startsWith("sam_", ignoreCase = true)) {
                    runCatching { execute(listOf("/ip/socks/users/remove", "=.id=$id")) }
                }
            }
        }
        runCatching {
            execute(listOf("/ip/socks/set", "=enabled=no"))
        }
        removeByComment(execute, "/ip/address", setOf(COMMENT_TUNNEL_ADDR))
        removeByComment(execute, "/interface/wireguard/peers", setOf(COMMENT_PEER))

        runCatching {
            val wgList = execute(listOf("/interface/wireguard/print", "?=name=$TUNNEL_INTERFACE_NAME"))
            for (row in wgList) {
                val id = row[".id"].orEmpty()
                if (id.isNotBlank()) execute(listOf("/interface/wireguard/remove", "=.id=$id"))
            }
        }
        runCatching {
            val sstpList = execute(listOf("/interface/sstp-client/print", "?=name=$TUNNEL_INTERFACE_NAME"))
            for (row in sstpList) {
                val id = row[".id"].orEmpty()
                if (id.isNotBlank()) execute(listOf("/interface/sstp-client/remove", "=.id=$id"))
            }
        }
    }

    private fun removeByComment(
        execute: (List<String>) -> List<Map<String, String>>,
        path: String,
        comments: Set<String>
    ) {
        val rows = runCatching { execute(listOf("$path/print")) }.getOrDefault(emptyList())
        for (row in rows) {
            val c = row["comment"].orEmpty().trim()
            val id = row[".id"].orEmpty()
            if (id.isNotBlank() && c in comments) {
                runCatching { execute(listOf("$path/remove", "=.id=$id")) }
            }
        }
    }

    companion object {
        const val DEFAULT_CLOUD_RELAY_ENDPOINT = "wss://relay.samtecai.com"
        const val DEFAULT_CLOUD_API_PORT = 8728
        const val WINBOX_PORT = 8291
        const val DEFAULT_TUNNEL_SERVER_IP = "100.96.0.1"
        const val DEFAULT_SOCKS_PORT = 1080
        const val API_SSL_PORT = 8729
        const val TUNNEL_INTERFACE_NAME = "sam_cloud"
        const val API_SSL_CERT_NAME = "sam_cloud_api_ssl"

        private const val COMMENT_MAIN = "SamMikrotik Cloud"
        private const val COMMENT_PEER = "SamMikrotik Cloud Peer"
        private const val COMMENT_TUNNEL_ADDR = "SamMikrotik Cloud Tunnel"
        private const val COMMENT_FW_ALLOW = "SamMikrotik Cloud Relay"
        private const val COMMENT_FW_DROP = "SamMikrotik Cloud Block Unsolicited"
        private const val COMMENT_SOCKS_ALLOW = "SamMikrotik Cloud SOCKS Allow"
        private const val COMMENT_SOCKS_DENY = "SamMikrotik Cloud SOCKS Deny"
        private const val COMMENT_NAT_MASQ = "SamMikrotik Cloud AP Masquerade"

        private const val STATUS_PROBE_RETRIES = 3
        private const val STATUS_PROBE_RETRY_DELAY_MS = 1_200L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
        private val SECURE_RANDOM = SecureRandom()

        fun generateFreshCloudRouterId(): String {
            val bytes = ByteArray(8)
            SECURE_RANDOM.nextBytes(bytes)
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return "rtr_$hex"
        }

        internal fun parseWinboxSession(obj: JSONObject, fallbackRouterId: String): WinboxSessionResult? {
            val addr = obj.optString("winboxAddress").trim()
            val port = obj.optInt("port", 0)
            if (addr.isBlank() || port <= 0) return null
            return WinboxSessionResult(
                routerId = obj.optString("routerId", fallbackRouterId),
                publicHost = obj.optString("publicHost"),
                port = port,
                winboxAddress = addr,
                expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                lockedClientIp = obj.optString("lockedClientIp")
            )
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        fun createDefault(context: Context): RemoteAccessProvisioner {
            val appCtx = context.applicationContext ?: context
            return RemoteAccessProvisioner(
                httpClient = defaultHttpClient(),
                authProvider = FirebaseCloudTunnelAuthProvider { appCtx },
                routerSessionRunner = DefaultLocalRouterApiSessionRunner,
                metadataSyncer = FirestoreOwnerCloudMetadataSyncer(appCtx)
            )
        }

        fun parseRouterOsMajorVersion(versionRaw: String): Int {
            val clean = versionRaw.trim()
            val match = Regex("^(\\d+)").find(clean) ?: return 6
            return match.groupValues[1].toIntOrNull() ?: 6
        }

        fun selectProtocolForVersion(versionRaw: String): CloudTunnelProtocol =
            if (parseRouterOsMajorVersion(versionRaw) >= 7) {
                CloudTunnelProtocol.WIREGUARD
            } else {
                CloudTunnelProtocol.SSTP
            }

        fun normalizeCertSha256(raw: String?): String {
            val cleaned = raw.orEmpty()
                .replace(":", "")
                .replace(" ", "")
                .trim()
                .lowercase(Locale.ROOT)
            return if (SHA256_HEX_REGEX.matches(cleaned)) cleaned else ""
        }

        fun sanitizeRouterId(raw: String): String {
            val trimmed = raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
            return when {
                trimmed.isBlank() -> generateFreshCloudRouterId()
                trimmed.length < 3 -> "rtr_$trimmed"
                else -> trimmed
            }
        }

        fun toHttpBaseUrl(
            relayWsEndpoint: String,
            allowLocalTestHttp: Boolean = false
        ): String {
            val cleanWs = CloudTunnelEndpointValidator.validateRelayEndpoint(
                raw = relayWsEndpoint,
                allowLocalTestWs = allowLocalTestHttp
            )
            return when {
                cleanWs.startsWith("wss://", ignoreCase = true) ->
                    "https://" + cleanWs.substring(6)
                allowLocalTestHttp && cleanWs.startsWith("ws://", ignoreCase = true) ->
                    "http://" + cleanWs.substring(5)
                else -> throw SecurityException("يُسمح فقط باتصالات HTTPS/WSS المشفرة.")
            }
        }

        internal fun parsePairResponse(rawJson: String, fallbackRelay: String): CloudPairResponse {
            val obj = JSONObject(rawJson)
            return CloudPairResponse(
                routerId = obj.optString("routerId"),
                protocol = obj.optString("protocol", "WIREGUARD"),
                tunnelIp = obj.optString("tunnelIp"),
                tunnelServerIp = obj.optString("tunnelServerIp", DEFAULT_TUNNEL_SERVER_IP),
                relayEndpoint = obj.optString("relayEndpoint", fallbackRelay).ifBlank { fallbackRelay },
                vpnHost = obj.optString("vpnHost"),
                wgListenPort = obj.optInt("wgListenPort", 51820),
                wgServerPublicKey = obj.optString("wgServerPublicKey"),
                sstpUsername = obj.optString("sstpUsername"),
                sstpSecret = obj.optString("sstpSecret"),
                socksPort = obj.optInt("socksPort", DEFAULT_SOCKS_PORT),
                socksUsername = obj.optString("socksUsername"),
                socksPassword = obj.optString("socksPassword"),
                subscriptionTier = obj.optString("subscriptionTier"),
                routerOsScript = obj.optString("routerOsScript")
            )
        }

        internal fun parseServerErrorMessage(rawBody: String): String? {
            if (rawBody.isBlank()) return null
            val parsed = runCatching { JSONObject(rawBody).optString("error") }.getOrNull()
            return parsed?.takeIf { it.isNotBlank() } ?: rawBody.trim().take(220)
        }

        fun parseManualProvisioningScriptResult(
            rawJson: String,
            fallbackRouterName: String = "",
            fallbackProtocol: CloudTunnelProtocol = CloudTunnelProtocol.SSTP
        ): ManualProvisioningScriptResult {
            val obj = JSONObject(rawJson)
            val routerId = obj.optString("routerId").trim()
            val script = obj.optString("routerOsScript").trim()
            if (routerId.isBlank() || script.isBlank()) {
                throw IllegalStateException("استجابة الخادم غير مكتملة (معرّف الراوتر أو السكربت مفقود).")
            }
            val rawProto = obj.optString("protocol").trim()
            val protocol = if (rawProto.isBlank()) fallbackProtocol else CloudTunnelProtocol.fromWire(rawProto)
            return ManualProvisioningScriptResult(
                routerId = routerId,
                ownerUid = obj.optString("ownerUid").trim(),
                routerName = obj.optString("routerName").trim().ifBlank { fallbackRouterName.trim() },
                protocol = protocol,
                tunnelIp = obj.optString("tunnelIp").trim(),
                routerOsScript = script
            )
        }

        internal fun formatManualPairError(
            code: Int,
            rawBody: String,
            isAdmin: Boolean
        ): String {
            val serverMsg = parseServerErrorMessage(rawBody)
            if (!serverMsg.isNullOrBlank()) return serverMsg
            return when (code) {
                402 -> if (isAdmin) {
                    "اشتراك العميل المستهدف غير مفعّل على باقة Pro Max (402)."
                } else {
                    "ميزة توليد سكربت الوصول عن بُعد حصرية لمشتركي الباقة الشاملة Pro Max فقط (402)."
                }
                403 -> if (isAdmin) {
                    "غير مصرح: هذه العملية مخصصة لحساب السوبر أدمن الموثّق فقط (403)."
                } else {
                    "رفضت البوابة السحابية المصادقة (403): تحقق من صلاحية الحساب."
                }
                404 -> "العميل غير مسجّل في السحابة بهذا البريد الإلكتروني (404)."
                else -> "فشل التفعيل السحابي على الخادم ($code)."
            }
        }

        fun resolveProvisioningRouterId(existingCloudRouterId: String?): String {
            val candidate = existingCloudRouterId.orEmpty().trim()
            val usable = candidate.takeIf {
                it.isNotBlank() && !it.equals("default-router-1", ignoreCase = true)
            } ?: generateFreshCloudRouterId()
            return sanitizeRouterId(usable)
        }

        fun formatCloudTunnelErrorArabic(
            rawError: String?,
            httpCode: Int? = null,
            targetPort: Int = DEFAULT_CLOUD_API_PORT
        ): String {
            val cleanRaw = rawError.orEmpty()
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .trim()
                .take(260)
            val lower = cleanRaw.lowercase(Locale.ROOT)
            return when {
                lower.contains("no route to host") ||
                    lower.contains("host is unreachable") ||
                    lower.contains("network is unreachable") ||
                    lower.contains("no route") -> {
                    "نفق WireGuard غير مستجيب حالياً (no route to host). تأكد من اتصال الراوتر بالإنترنت، وصحة المفتاح العام للسيرفر، وتفعيل واجهة sam_cloud مع persistent-keepalive=25s."
                }
                lower.contains("connection refused") -> {
                    "نفق WireGuard متصل لكن منفذ API ($targetPort) مرفوض (connection refused). تأكد من تفعيل /ip service set api disabled=no port=$targetPort والسماح بالمنفذ في الجدار الناري لواجهة sam_cloud."
                }
                lower.contains("deadline exceeded") ||
                    lower.contains("i/o timeout") ||
                    lower.contains("timed out") -> {
                    "نفق WireGuard غير مستجيب حالياً (انتهت مهلة الوصول إلى الراوتر عبر النفق). تحقق من اتصال الإنترنت في الراوتر ومنفذ UDP 51820."
                }
                httpCode == 402 -> cleanRaw.ifBlank {
                    "ميزة ربط الراوتر والدخول عن بُعد حصرية لمشتركي الباقة الشاملة Pro Max فقط (402)."
                }
                httpCode == 401 || httpCode == 403 -> cleanRaw.ifBlank {
                    "رفضت البوابة السحابية المصادقة ($httpCode): تحقق من تسجيل الدخول وصلاحية الحساب."
                }
                httpCode == 404 ->
                    "الراوتر غير مسجل أو غير متصل حالياً بالنفق السحابي (404)."
                httpCode in listOf(502, 503, 504) -> {
                    val detailSuffix = if (cleanRaw.isNotBlank()) "\n($cleanRaw)" else ""
                    "نفق WireGuard / الراوتر غير مستجيب حالياً عبر البوابة السحابية ($httpCode).$detailSuffix"
                }
                cleanRaw.isNotBlank() -> cleanRaw
                else -> "نفق WireGuard غير مستجيب حالياً. تأكد من اتصال الراوتر بالإنترنت وتفعيل واجهة sam_cloud."
            }
        }
    }
}

private object DefaultLocalRouterApiSessionRunner : LocalRouterApiSessionRunner {
    override suspend fun <T> run(
        profile: RouterConnectionProfile,
        block: (execute: (List<String>) -> List<Map<String, String>>) -> T
    ): Result<T> {
        val localHost = profile.effectiveLanHost.ifBlank { profile.host.trim() }
        val apiPort = profile.apiPort.takeIf { it in 1..65535 } ?: 8728
        val httpPort = profile.webPort.takeIf { it in 1..65535 } ?: 80
        val username = profile.username.ifBlank { "admin" }
        // Always open a direct local socket during pairing/unpairing so LAN config commands
        // execute directly even before the Cloud tunnel is online.
        val directClient = MikrotikApiClient(
            host = localHost,
            apiPort = apiPort,
            httpPort = httpPort,
            username = username,
            password = profile.password
        )
        return directClient.runApiSession(readTimeoutMs = 15_000, block = block)
    }
}

private class FirestoreOwnerCloudMetadataSyncer(
    private val context: Context
) : CloudMetadataSyncer {

    override suspend fun upsert(routerId: String, metadata: Map<String, Any>) {
        if (routerId.isBlank()) return
        runCatching {
            if (FirebaseApp.getApps(context).isEmpty()) return
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            val docRef = FirebaseFirestore.getInstance()
                .collection("users")
                .document(uid)
                .collection("cloud_routers")
                .document(routerId)
            Tasks.await(docRef.set(metadata, SetOptions.merge()), 4_000L, TimeUnit.MILLISECONDS)
        }
    }

    override suspend fun delete(routerId: String) {
        if (routerId.isBlank()) return
        runCatching {
            if (FirebaseApp.getApps(context).isEmpty()) return
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            val docRef = FirebaseFirestore.getInstance()
                .collection("users")
                .document(uid)
                .collection("cloud_routers")
                .document(routerId)
            Tasks.await(docRef.delete(), 4_000L, TimeUnit.MILLISECONDS)
        }
    }
}
