package com.example.data.network.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterProfilesRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteAccessProvisionerTest {

    private data class RecordedHttpCall(
        val method: String,
        val path: String,
        val query: String,
        val body: String,
        val authHeader: String?,
        val appCheckHeader: String?,
        val licenseHeader: String?
    )

    private class FakeCloudMetadataSyncer : CloudMetadataSyncer {
        val upserted = mutableMapOf<String, Map<String, Any>>()
        val deleted = mutableListOf<String>()

        override suspend fun upsert(routerId: String, metadata: Map<String, Any>) {
            upserted[routerId] = metadata
        }

        override suspend fun delete(routerId: String) {
            deleted.add(routerId)
            upserted.remove(routerId)
        }
    }

    private fun buildMockHttpClient(
        calls: MutableList<RecordedHttpCall>,
        handler: (RecordedHttpCall) -> Pair<Int, String>
    ): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val bodyStr = req.body?.let { rb ->
                val buf = Buffer()
                rb.writeTo(buf)
                buf.readUtf8()
            }.orEmpty()
            val recorded = RecordedHttpCall(
                method = req.method,
                path = req.url.encodedPath,
                query = req.url.encodedQuery.orEmpty(),
                body = bodyStr,
                authHeader = req.header("Authorization"),
                appCheckHeader = req.header("X-Firebase-AppCheck"),
                licenseHeader = req.header("X-Sam-License-Token")
            )
            calls.add(recorded)
            val (code, respBody) = handler(recorded)
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("HTTP $code")
                .body(respBody.toResponseBody("application/json; charset=utf-8".toMediaType()))
                .build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build()
    }

    private fun fakeRouterSession(
        handler: (List<String>) -> List<Map<String, String>>
    ): LocalRouterApiSessionRunner = object : LocalRouterApiSessionRunner {
        override suspend fun <T> run(
            profile: RouterConnectionProfile,
            block: (execute: (List<String>) -> List<Map<String, String>>) -> T
        ): Result<T> = Result.success(block(handler))
    }

    private val testAuthProvider = CloudTunnelAuthProvider {
        CloudTunnelAuthHeaders(
            firebaseIdToken = "fb_id_tok_123",
            appCheckToken = "app_chk_tok_456",
            rsaLicenseToken = "rsa.lic.789",
            deviceId = "dev_hw_01"
        )
    }

    @Test
    fun `provisionOneClick on RouterOS v7 configures WireGuard SOCKS firewall masquerade and saves encrypted profile`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(ctx)
        repo.resetForNewTenant()

        val initialProfile = RouterConnectionProfile(
            id = "router-v7-01",
            name = "Main Tower v7",
            connectionType = RouterConnectionType.IP,
            host = "192.168.88.1",
            apiPort = 8728,
            username = "admin",
            password = "SecretRouterPassword!",
            isActive = true,
            isDefault = true
        )
        repo.saveProfile(initialProfile)

        val routerCommands = mutableListOf<List<String>>()
        val sampleCertSha = "a1b2c3d4".repeat(8)
        val fakeRouter = fakeRouterSession { cmd ->
            routerCommands.add(cmd)
            when (cmd.firstOrNull()) {
                "/system/resource/print" -> listOf(mapOf("version" to "7.15.3 (stable)"))
                "/system/identity/print" -> listOf(mapOf("name" to "Tower-Main"))
                "/interface/wireguard/print" -> {
                    if (routerCommands.any { it.firstOrNull() == "/interface/wireguard/add" }) {
                        listOf(mapOf(".id" to "*1", "name" to "sam_cloud", "public-key" to "WG_ROUTER_PUB_KEY_V7=="))
                    } else {
                        emptyList()
                    }
                }
                "/ip/service/print" -> {
                    if (cmd.contains("?=name=api")) {
                        listOf(mapOf(".id" to "*B", "name" to "api", "disabled" to "true", "port" to "8728", "address" to ""))
                    } else {
                        listOf(mapOf(".id" to "*A", "name" to "api-ssl", "certificate" to "none"))
                    }
                }
                "/certificate/print" -> {
                    if (routerCommands.any { it.firstOrNull() == "/certificate/add" }) {
                        listOf(mapOf("name" to "sam_cloud_api_ssl", "fingerprint" to sampleCertSha.uppercase()))
                    } else {
                        emptyList()
                    }
                }
                else -> emptyList()
            }
        }

        val httpCalls = mutableListOf<RecordedHttpCall>()
        val httpClient = buildMockHttpClient(httpCalls) { call ->
            when {
                call.method == "POST" && call.path == "/v1/pair" -> 200 to JSONObject().apply {
                    put("routerId", "router-v7-01")
                    put("protocol", "WIREGUARD")
                    put("tunnelIp", "100.96.0.5")
                    put("tunnelServerIp", "100.96.0.1")
                    put("relayEndpoint", RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT)
                    put("vpnHost", "vpn.samtecai.com")
                    put("wgListenPort", 51820)
                    put("wgServerPublicKey", "WG_SERVER_PUB_KEY==")
                    put("socksPort", 1080)
                    put("socksUsername", "sam_socks_u")
                    put("socksPassword", "sam_socks_pass_99")
                    put("subscriptionTier", "PRO")
                }.toString()

                call.method == "GET" && call.path == "/v1/routers/router-v7-01/status" -> 200 to JSONObject().apply {
                    put("routerId", "router-v7-01")
                    put("tunnelIp", "100.96.0.5")
                    put("protocol", "WIREGUARD")
                    put("isOnline", true)
                    put("latencyMs", 34)
                }.toString()

                else -> 404 to """{"error":"unexpected"}"""
            }
        }

        val metadataSyncer = FakeCloudMetadataSyncer()
        val provisioner = RemoteAccessProvisioner(
            httpClient = httpClient,
            authProvider = testAuthProvider,
            routerSessionRunner = fakeRouter,
            metadataSyncer = metadataSyncer,
            delayFn = { }
        )

        assertEquals("wss://relay.samtecai.com", RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT)
        assertEquals(8728, RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT)

        val stepsSeen = mutableListOf<CloudProvisioningStep>()
        val result = provisioner.provisionOneClick(
            profile = initialProfile,
            relayEndpoint = RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT,
            profilesRepository = repo,
            onStep = { stepsSeen.add(it) }
        )

        assertTrue(result is CloudProvisioningResult.Success)
        val success = result as CloudProvisioningResult.Success
        assertEquals("7.15.3 (stable)", success.routerOsVersion)
        assertTrue(success.isCloudOnlineNow)
        assertEquals(34L, success.cloudLatencyMs)

        // Verify POST /v1/pair payload & headers
        val pairCall = httpCalls.first { it.path == "/v1/pair" }
        assertEquals("Bearer fb_id_tok_123", pairCall.authHeader)
        assertEquals("app_chk_tok_456", pairCall.appCheckHeader)
        assertEquals("rsa.lic.789", pairCall.licenseHeader)
        val pairBody = JSONObject(pairCall.body)
        assertEquals("WIREGUARD", pairBody.getString("protocol"))
        assertEquals("WG_ROUTER_PUB_KEY_V7==", pairBody.getString("wgPublicKey"))
        assertEquals(sampleCertSha, pairBody.getString("routerTlsCertSha256"))

        // Verify v7 WireGuard, strict firewall, SOCKS5 & masquerade commands
        assertTrue(routerCommands.any { it.contains("/interface/wireguard/add") && it.contains("=name=sam_cloud") })
        assertTrue(routerCommands.any {
            it.firstOrNull() == "/interface/wireguard/peers/add" &&
                it.contains("=persistent-keepalive=25s") &&
                it.contains("=allowed-address=100.96.0.1/32")
        })
        assertTrue(routerCommands.any { it.firstOrNull() == "/ip/address/add" && it.contains("=address=100.96.0.5/16") })
        assertTrue(routerCommands.any {
            it.firstOrNull() == "/ip/firewall/filter/add" &&
                it.contains("=in-interface=sam_cloud") &&
                it.contains("=src-address=100.96.0.1/32") &&
                it.contains("=dst-port=8728,8729,8291,1080")
        })
        assertTrue(routerCommands.any {
            it.firstOrNull() == "/ip/firewall/filter/add" &&
                it.contains("=in-interface=sam_cloud") &&
                it.contains("=action=drop")
        })
        assertTrue(routerCommands.any {
            it.firstOrNull() == "/ip/socks/set" &&
                it.contains("=enabled=yes") &&
                it.contains("=version=5")
        })
        assertTrue(routerCommands.any {
            it.firstOrNull() == "/ip/service/set" &&
                it.contains("=.id=*B") &&
                it.contains("=disabled=no") &&
                it.contains("=port=8728")
        })
        assertTrue(routerCommands.any {
            it.firstOrNull() == "/ip/firewall/nat/add" &&
                it.contains("=src-address=100.96.0.1/32") &&
                it.contains("=action=masquerade")
        })

        // Status probe must default to port 8728 (not 8729)
        val statusCall = httpCalls.first { it.path == "/v1/routers/router-v7-01/status" }
        assertTrue(statusCall.query.contains("port=8728"))

        // Verify persisted encrypted profile
        val reloaded = repo.reloadFromDisk()!!
        assertTrue(reloaded.hasCloudRelayConfig)
        assertEquals("router-v7-01", reloaded.cloudRouterId)
        assertEquals("wss://relay.samtecai.com", reloaded.cloudRelayEndpoint)
        assertEquals("WIREGUARD", reloaded.cloudTunnelProtocol)
        assertEquals(sampleCertSha, reloaded.routerTlsCertSha256)
        assertEquals("SecretRouterPassword!", reloaded.password)

        // Verify Firestore metadata excludes passwords/secrets
        val synced = metadataSyncer.upserted["router-v7-01"]!!
        assertEquals("WIREGUARD", synced["protocol"])
        assertFalse(synced.containsKey("password"))
        assertFalse(synced.containsKey("socksPassword"))
        assertFalse(synced.containsKey("sstpSecret"))

        assertEquals(
            listOf(
                CloudProvisioningStep.DETECTING_ROUTER,
                CloudProvisioningStep.PREPARING_ROUTER_KEYS,
                CloudProvisioningStep.PAIRING_WITH_CLOUD,
                CloudProvisioningStep.APPLYING_ROUTER_CONFIG,
                CloudProvisioningStep.SAVING_PROFILE,
                CloudProvisioningStep.VERIFYING_CLOUD_CONNECTION
            ),
            stepsSeen
        )
    }

    @Test
    fun `provisionOneClick on RouterOS v6 configures SSTP client instead of WireGuard`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(ctx)
        repo.resetForNewTenant()

        val initialProfile = RouterConnectionProfile(
            id = "router-v6-01",
            name = "Legacy CCR v6",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            password = "passV6",
            isActive = true
        )
        repo.saveProfile(initialProfile)

        val routerCommands = mutableListOf<List<String>>()
        val fakeRouter = fakeRouterSession { cmd ->
            routerCommands.add(cmd)
            when (cmd.firstOrNull()) {
                "/system/resource/print" -> listOf(mapOf("version" to "6.49.15 (long-term)"))
                "/system/identity/print" -> listOf(mapOf("name" to "CCR-V6"))
                else -> emptyList()
            }
        }

        val httpCalls = mutableListOf<RecordedHttpCall>()
        val httpClient = buildMockHttpClient(httpCalls) { call ->
            when {
                call.method == "POST" && call.path == "/v1/pair" -> 200 to JSONObject().apply {
                    put("routerId", "router-v6-01")
                    put("protocol", "SSTP")
                    put("tunnelIp", "100.96.0.9")
                    put("tunnelServerIp", "100.96.0.1")
                    put("relayEndpoint", "wss://relay.sammikrotik.com")
                    put("vpnHost", "vpn.sammikrotik.com")
                    put("sstpUsername", "sstp_u_6")
                    put("sstpSecret", "sstp_sec_6")
                    put("socksPort", 1080)
                    put("subscriptionTier", "PRO")
                }.toString()

                call.method == "GET" -> 200 to """{"routerId":"router-v6-01","isOnline":true,"latencyMs":48}"""
                else -> 404 to "{}"
            }
        }

        val provisioner = RemoteAccessProvisioner(
            httpClient = httpClient,
            authProvider = testAuthProvider,
            routerSessionRunner = fakeRouter,
            delayFn = { }
        )

        val result = provisioner.provisionOneClick(
            profile = initialProfile,
            relayEndpoint = "wss://relay.sammikrotik.com",
            profilesRepository = repo
        )

        assertTrue(result is CloudProvisioningResult.Success)
        val pairReq = JSONObject(httpCalls.first { it.path == "/v1/pair" }.body)
        assertEquals("SSTP", pairReq.getString("protocol"))
        assertEquals("", pairReq.getString("wgPublicKey"))

        assertTrue(routerCommands.any {
            it.firstOrNull() == "/interface/sstp-client/add" &&
                it.contains("=name=sam_cloud") &&
                it.contains("=connect-to=vpn.sammikrotik.com:443") &&
                it.contains("=user=sstp_u_6") &&
                it.contains("=password=sstp_sec_6") &&
                it.contains("=verify-server-certificate=no") &&
                it.contains("=verify-server-address-from-certificate=no") &&
                it.contains("=tls-version=only-1.2")
        })
        assertFalse(routerCommands.any { it.firstOrNull()?.contains("wireguard") == true })

        val saved = repo.reloadFromDisk()!!
        assertEquals("SSTP", saved.cloudTunnelProtocol)
        assertTrue(saved.cloudTunnelEnabled)
    }

    @Test
    fun `provisionOneClick handles HTTP 402 Payment Required cleanly without mutating router or profile`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(ctx)
        repo.resetForNewTenant()

        val initialProfile = RouterConnectionProfile(
            id = "router-free-01",
            name = "Free Plan Router",
            connectionType = RouterConnectionType.IP,
            host = "192.168.1.1",
            apiPort = 8728,
            username = "admin",
            password = "pw",
            isActive = true,
            cloudTunnelEnabled = false
        )
        repo.saveProfile(initialProfile)

        val routerCommands = mutableListOf<List<String>>()
        val fakeRouter = fakeRouterSession { cmd ->
            routerCommands.add(cmd)
            when (cmd.firstOrNull()) {
                "/system/resource/print" -> listOf(mapOf("version" to "7.14"))
                "/system/identity/print" -> listOf(mapOf("name" to "R-Free"))
                "/interface/wireguard/print" -> listOf(mapOf("name" to "sam_cloud", "public-key" to "KEY_1"))
                else -> emptyList()
            }
        }

        val httpClient = buildMockHttpClient(mutableListOf()) {
            402 to """{"error":"ميزة ربط الراوتر والدخول عن بُعد حصرية لمشتركي الباقة الشاملة Pro Max فقط"}"""
        }

        val provisioner = RemoteAccessProvisioner(
            httpClient = httpClient,
            authProvider = testAuthProvider,
            routerSessionRunner = fakeRouter,
            delayFn = { }
        )

        val result = provisioner.provisionOneClick(
            profile = initialProfile,
            relayEndpoint = "wss://relay.sammikrotik.com",
            profilesRepository = repo
        )

        assertTrue(result is CloudProvisioningResult.SubscriptionRequired402)
        val upgrade = result as CloudProvisioningResult.SubscriptionRequired402
        assertTrue(upgrade.messageArabic.contains("Pro Max"))

        // Must NOT configure peers, firewall, socks, or masquerade
        assertFalse(routerCommands.any { it.firstOrNull() == "/interface/wireguard/peers/add" })
        assertFalse(routerCommands.any { it.firstOrNull() == "/ip/firewall/filter/add" })
        assertFalse(routerCommands.any { it.firstOrNull() == "/ip/socks/set" })

        val untouched = repo.reloadFromDisk()!!
        assertFalse(untouched.cloudTunnelEnabled)
        assertEquals("", untouched.cloudRouterId)
    }

    @Test
    fun `unpairRouter sends DELETE cleans router rules and clears cloud fields on profile`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(ctx)
        repo.resetForNewTenant()

        val pairedProfile = RouterConnectionProfile(
            id = "router-unpair-01",
            name = "Paired Tower",
            connectionType = RouterConnectionType.CLOUD,
            host = "192.168.88.1",
            apiPort = 8729,
            username = "admin",
            password = "pw",
            isActive = true,
            cloudRouterId = "router-unpair-01",
            cloudRelayEndpoint = "wss://relay.sammikrotik.com",
            cloudTunnelEnabled = true,
            cloudTunnelProtocol = "WIREGUARD",
            routerTlsCertSha256 = "abcd"
        )
        repo.saveProfile(pairedProfile)

        val routerCommands = mutableListOf<List<String>>()
        val fakeRouter = fakeRouterSession { cmd ->
            routerCommands.add(cmd)
            when (cmd.firstOrNull()) {
                "/interface/wireguard/print" -> listOf(mapOf(".id" to "*9", "name" to "sam_cloud"))
                "/ip/firewall/nat/print" -> listOf(mapOf(".id" to "*2", "comment" to "SamMikrotik Cloud AP Masquerade"))
                else -> emptyList()
            }
        }

        val httpCalls = mutableListOf<RecordedHttpCall>()
        val httpClient = buildMockHttpClient(httpCalls) {
            200 to """{"removed":true,"routerId":"router-unpair-01"}"""
        }
        val metadataSyncer = FakeCloudMetadataSyncer()
        metadataSyncer.upserted["router-unpair-01"] = mapOf("routerId" to "router-unpair-01")

        val provisioner = RemoteAccessProvisioner(
            httpClient = httpClient,
            authProvider = testAuthProvider,
            routerSessionRunner = fakeRouter,
            metadataSyncer = metadataSyncer,
            delayFn = { }
        )

        val res = provisioner.unpairRouter(pairedProfile, repo)
        assertTrue(res is CloudUnpairResult.Success)
        val ok = res as CloudUnpairResult.Success
        assertTrue(ok.routerCleaned)
        assertEquals(RouterConnectionType.IP, ok.updatedProfile.connectionType)
        assertFalse(ok.updatedProfile.cloudTunnelEnabled)
        assertEquals("", ok.updatedProfile.cloudRouterId)
        assertEquals("", ok.updatedProfile.routerTlsCertSha256)

        assertTrue(httpCalls.any { it.method == "DELETE" && it.path == "/v1/pair/router-unpair-01" })
        assertTrue(routerCommands.any { it.firstOrNull() == "/interface/wireguard/remove" && it.contains("=.id=*9") })
        assertTrue(routerCommands.any { it.firstOrNull() == "/ip/firewall/nat/remove" && it.contains("=.id=*2") })
        assertTrue(metadataSyncer.deleted.contains("router-unpair-01"))
        assertNull(metadataSyncer.upserted["router-unpair-01"])
    }

    @Test
    fun `verifyCloudStatus translates no route to host into clear WireGuard unresponsive error`() = runBlocking {
        val httpCalls = mutableListOf<RecordedHttpCall>()
        val httpClient = buildMockHttpClient(httpCalls) {
            200 to """{"routerId":"r-wg-down","tunnelIp":"100.96.0.10","protocol":"WIREGUARD","isOnline":false,"error":"dial router 100.96.0.10:8728: connect: no route to host"}"""
        }

        val provisioner = RemoteAccessProvisioner(
            httpClient = httpClient,
            authProvider = testAuthProvider,
            routerSessionRunner = fakeRouterSession { emptyList() },
            delayFn = { }
        )

        val status = provisioner.verifyCloudStatus(
            routerId = "r-wg-down",
            relayEndpoint = "wss://relay.samtecai.com"
        )

        assertFalse(status.isOnline)
        assertTrue(httpCalls.single().query.contains("port=8728"))
        val msg = status.errorMessage.orEmpty()
        assertTrue("Expected WireGuard hint in: $msg", msg.contains("WireGuard"))
        assertTrue("Expected no route to host in: $msg", msg.contains("no route to host"))
    }

    @Test
    fun `provisionOneClick reports offline cloudStatusError when status check hits no route to host`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(ctx)
        repo.resetForNewTenant()

        val initialProfile = RouterConnectionProfile(
            id = "router-wg-offline",
            name = "Starlink Unreachable",
            connectionType = RouterConnectionType.IP,
            host = "192.168.88.1",
            apiPort = 8728,
            username = "admin",
            password = "pw",
            isActive = true
        )
        repo.saveProfile(initialProfile)

        val routerCommands = mutableListOf<List<String>>()
        val fakeRouter = fakeRouterSession { cmd ->
            routerCommands.add(cmd)
            when (cmd.firstOrNull()) {
                "/system/resource/print" -> listOf(mapOf("version" to "7.15"))
                "/system/identity/print" -> listOf(mapOf("name" to "Starlink-R"))
                "/interface/wireguard/print" -> listOf(mapOf("name" to "sam_cloud", "public-key" to "KEY_PUB"))
                else -> emptyList()
            }
        }

        val httpClient = buildMockHttpClient(mutableListOf()) { call ->
            if (call.method == "POST" && call.path == "/v1/pair") {
                200 to JSONObject().apply {
                    put("routerId", "router-wg-offline")
                    put("protocol", "WIREGUARD")
                    put("tunnelIp", "100.96.0.12")
                    put("tunnelServerIp", "100.96.0.1")
                    put("relayEndpoint", "wss://relay.samtecai.com")
                    put("vpnHost", "vpn.samtecai.com")
                    put("wgListenPort", 51820)
                    put("wgServerPublicKey", "WG_SERVER_PUB_KEY==")
                    put("socksPort", 1080)
                }.toString()
            } else {
                200 to """{"routerId":"router-wg-offline","isOnline":false,"error":"dial router 100.96.0.12:8728: connect: no route to host"}"""
            }
        }

        val provisioner = RemoteAccessProvisioner(
            httpClient = httpClient,
            authProvider = testAuthProvider,
            routerSessionRunner = fakeRouter,
            delayFn = { }
        )

        val result = provisioner.provisionOneClick(
            profile = initialProfile,
            relayEndpoint = "wss://relay.samtecai.com",
            profilesRepository = repo
        )

        assertTrue(result is CloudProvisioningResult.Success)
        val success = result as CloudProvisioningResult.Success
        assertFalse(success.isCloudOnlineNow)
        assertTrue(success.cloudStatusError.orEmpty().contains("WireGuard"))
        assertTrue(success.cloudStatusError.orEmpty().contains("no route to host"))
    }
}
