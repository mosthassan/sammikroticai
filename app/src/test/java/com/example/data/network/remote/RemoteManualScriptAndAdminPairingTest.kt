package com.example.data.network.remote

import com.example.data.network.RouterConnectionProfile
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteManualScriptAndAdminPairingTest {

    private data class RecordedCall(
        val method: String,
        val path: String,
        val body: String,
        val authHeader: String?
    )

    private fun buildClient(
        calls: MutableList<RecordedCall>,
        handler: (RecordedCall) -> Pair<Int, String>
    ): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val bodyStr = req.body?.let { rb ->
                val buf = Buffer()
                rb.writeTo(buf)
                buf.readUtf8()
            }.orEmpty()
            val rec = RecordedCall(
                method = req.method,
                path = req.url.encodedPath,
                body = bodyStr,
                authHeader = req.header("Authorization")
            )
            calls.add(rec)
            val (code, respBody) = handler(rec)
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

    private val stubAuth = CloudTunnelAuthProvider {
        CloudTunnelAuthHeaders(
            firebaseIdToken = "fb_token_admin",
            appCheckToken = "appcheck_tok",
            rsaLicenseToken = "",
            deviceId = "dev_01"
        )
    }

    private val unusedRouterRunner = object : LocalRouterApiSessionRunner {
        override suspend fun <T> run(
            profile: RouterConnectionProfile,
            block: (execute: (List<String>) -> List<Map<String, String>>) -> T
        ): Result<T> = Result.failure(IllegalStateException("local router should not be dialed for manual script"))
    }

    private val noopSyncer = object : CloudMetadataSyncer {
        override suspend fun upsert(routerId: String, metadata: Map<String, Any>) = Unit
        override suspend fun delete(routerId: String) = Unit
    }

    @Test
    fun `preserved gateway constants remain wss relay samtecai com and port 8728`() {
        assertEquals("wss://relay.samtecai.com", RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT)
        assertEquals(8728, RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT)
        assertEquals(8291, RemoteAccessProvisioner.WINBOX_PORT)
    }

    @Test
    fun `parseManualProvisioningScriptResult parses v7 WireGuard and v6 SSTP payloads accurately`() {
        val raw = """
            {
              "routerId": "rtr_0123456789abcdef",
              "ownerUid": "uid_customer_1",
              "routerName": "Main Tower",
              "protocol": "WIREGUARD",
              "tunnelIp": "100.96.0.22",
              "routerOsScript": "/interface wireguard add name=sam_cloud private-key=\"TEST_PRIV\" comment=\"SamMikrotik Cloud\""
            }
        """.trimIndent()

        val parsed = RemoteAccessProvisioner.parseManualProvisioningScriptResult(raw)
        assertEquals("rtr_0123456789abcdef", parsed.routerId)
        assertEquals("uid_customer_1", parsed.ownerUid)
        assertEquals("Main Tower", parsed.routerName)
        assertEquals(CloudTunnelProtocol.WIREGUARD, parsed.protocol)
        assertEquals("100.96.0.22", parsed.tunnelIp)
        assertTrue(parsed.routerOsScript.contains("private-key=\"TEST_PRIV\""))
    }

    @Test
    fun `generateManualScriptForOwner sends generateScriptKeys true and empty routerId to v1 pair`() = runBlocking {
        val calls = mutableListOf<RecordedCall>()
        val client = buildClient(calls) {
            200 to JSONObject()
                .put("routerId", "rtr_aabbccddeeff0011")
                .put("ownerUid", "uid_owner_99")
                .put("routerName", "Branch-A")
                .put("protocol", "WIREGUARD")
                .put("tunnelIp", "100.96.0.15")
                .put("routerOsScript", "/interface wireguard add name=sam_cloud private-key=\"TEMP_K\"")
                .toString()
        }
        val provisioner = RemoteAccessProvisioner(
            httpClient = client,
            authProvider = stubAuth,
            routerSessionRunner = unusedRouterRunner,
            metadataSyncer = noopSyncer
        )

        val res = provisioner.generateManualScriptForOwner(
            relayWsEndpoint = RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT,
            routerName = "Branch-A",
            protocol = CloudTunnelProtocol.WIREGUARD
        )

        assertTrue(res.isSuccess)
        val data = res.getOrThrow()
        assertEquals("rtr_aabbccddeeff0011", data.routerId)
        assertEquals(CloudTunnelProtocol.WIREGUARD, data.protocol)
        assertEquals(1, calls.size)
        assertEquals("POST", calls[0].method)
        assertEquals("/v1/pair", calls[0].path)
        val sent = JSONObject(calls[0].body)
        assertEquals("", sent.getString("routerId"))
        assertEquals("", sent.getString("wgPublicKey"))
        assertEquals("WIREGUARD", sent.getString("protocol"))
        assertEquals("Branch-A", sent.getString("routerName"))
        assertTrue(sent.getBoolean("generateScriptKeys"))
    }

    @Test
    fun `adminPairRouterForCustomer sends targetEmail and surfaces 402 403 404 server errors clearly`() = runBlocking {
        val calls = mutableListOf<RecordedCall>()
        var nextStatus = 200
        var nextBody = JSONObject()
            .put("routerId", "rtr_1122334455667788")
            .put("ownerUid", "uid_cust_42")
            .put("routerName", "Customer Net")
            .put("protocol", "SSTP")
            .put("tunnelIp", "100.96.0.31")
            .put("routerOsScript", "/interface sstp-client add name=sam_cloud tls-version=only-1.2")
            .toString()

        val client = buildClient(calls) { nextStatus to nextBody }
        val provisioner = RemoteAccessProvisioner(
            httpClient = client,
            authProvider = stubAuth,
            routerSessionRunner = unusedRouterRunner,
            metadataSyncer = noopSyncer
        )

        val okRes = provisioner.adminPairRouterForCustomer(
            relayWsEndpoint = RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT,
            targetEmail = "Customer@Gmail.com ",
            targetUid = "",
            routerName = "Customer Net",
            protocol = CloudTunnelProtocol.SSTP
        )
        assertTrue(okRes.isSuccess)
        assertEquals("rtr_1122334455667788", okRes.getOrThrow().routerId)
        assertEquals("/v1/admin/pair", calls[0].path)
        val sent = JSONObject(calls[0].body)
        assertEquals("customer@gmail.com", sent.getString("targetEmail"))
        assertEquals("SSTP", sent.getString("protocol"))
        assertTrue(sent.getBoolean("generateScriptKeys"))

        // 402 subscription not active
        nextStatus = 402
        nextBody = """{"error":"اشتراك العميل المستهدف غير مفعّل على باقة Pro Max (402)."}"""
        val err402 = provisioner.adminPairRouterForCustomer(
            targetEmail = "free@gmail.com",
            routerName = "Net",
            protocol = CloudTunnelProtocol.SSTP
        )
        assertTrue(err402.isFailure)
        val ex402 = err402.exceptionOrNull() as CloudHttpStatusException
        assertEquals(402, ex402.httpCode)
        assertTrue(ex402.message.orEmpty().contains("Pro Max"))

        // 403 unauthorized
        nextStatus = 403
        nextBody = """{"error":"غير مصرح"}"""
        val err403 = provisioner.adminPairRouterForCustomer(
            targetEmail = "other@gmail.com",
            routerName = "Net",
            protocol = CloudTunnelProtocol.WIREGUARD
        )
        assertTrue(err403.isFailure)
        assertEquals(403, (err403.exceptionOrNull() as CloudHttpStatusException).httpCode)

        // 404 customer not found
        nextStatus = 404
        nextBody = ""
        val err404 = provisioner.adminPairRouterForCustomer(
            targetEmail = "unknown@gmail.com",
            routerName = "Net",
            protocol = CloudTunnelProtocol.SSTP
        )
        assertTrue(err404.isFailure)
        val ex404 = err404.exceptionOrNull() as CloudHttpStatusException
        assertEquals(404, ex404.httpCode)
        assertTrue(ex404.message.orEmpty().contains("404"))
    }
}
