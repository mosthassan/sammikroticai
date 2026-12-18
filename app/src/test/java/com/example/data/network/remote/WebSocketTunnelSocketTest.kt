package com.example.data.network.remote

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class WebSocketTunnelSocketTest {

    @After
    fun tearDown() {
        ActiveTunnelRegistry.closeAllActiveTunnels("test_cleanup")
    }

    @Test
    fun `validates wss endpoints and rejects insecure ws or invalid SSRF targets`() {
        val validUrl = CloudTunnelEndpointValidator.buildTunnelWebSocketUrl(
            CloudTunnelTarget(
                routerId = "router-abc-123",
                relayEndpoint = "https://bad".replace("https", "wss") + ".example.com/",
                targetHost = "10.0.0.25",
                targetPort = 443,
                tlsUnwrapLan = true,
                routerTlsCertSha256 = "DEAD:BEEF"
            )
        )
        assertTrue(validUrl.startsWith("wss://bad.example.com/v1/tunnel/router-abc-123?"))
        assertTrue(validUrl.contains("targetHost=10.0.0.25"))
        assertTrue(validUrl.contains("targetPort=443"))
        assertTrue(validUrl.contains("tlsUnwrapLan=true"))

        // Reject cleartext ws:// in production mode
        try {
            CloudTunnelEndpointValidator.validateRelayEndpoint("ws://relay.example.com")
            fail("Expected SecurityException for ws://")
        } catch (_: SecurityException) {
            // expected
        }

        // Reject public IPs, metadata IPs, and SMTP ports
        listOf("8.8.8.8", "169.254.169.254", "127.0.0.1", "100.64.0.1").forEach { badHost ->
            try {
                CloudTunnelEndpointValidator.validateTunnelTarget(badHost, 80)
                fail("Expected SecurityException for $badHost")
            } catch (_: SecurityException) {
                // expected
            }
        }
        listOf(25, 465, 587).forEach { badPort ->
            try {
                CloudTunnelEndpointValidator.validateTunnelTarget("192.168.1.10", badPort)
                fail("Expected SecurityException for port $badPort")
            } catch (_: SecurityException) {
                // expected
            }
        }
        // ROUTER_SELF is permitted
        CloudTunnelEndpointValidator.validateTunnelTarget(CloudTunnelTarget.ROUTER_SELF_HOST, 8729)
    }

    @Test
    fun `transfers bidirectional binary frames and splits writes over 16KB`() {
        val sentFrames = CopyOnWriteArrayList<ByteString>()
        var capturedListener: WebSocketListener? = null
        var capturedRequest: Request? = null

        val fakeWs = FakeWebSocket(onSendBytes = { bytes -> sentFrames.add(bytes); true })
        val factory = WebSocket.Factory { req, listener ->
            capturedRequest = req
            capturedListener = listener
            val dummyResp = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(fakeWs, dummyResp)
            fakeWs
        }

        val socket = WebSocketTunnelSocket(
            target = CloudTunnelTarget(
                routerId = "r-1",
                relayEndpoint = "wss://eu1.sammikrotik.test",
                targetHost = CloudTunnelTarget.ROUTER_SELF_HOST,
                targetPort = 8729
            ),
            authProvider = {
                CloudTunnelAuthHeaders(
                    firebaseIdToken = "secret-id-token",
                    appCheckToken = "secret-appcheck",
                    rsaLicenseToken = "RSA.TOKEN",
                    deviceId = "SAM-1234"
                )
            },
            webSocketFactory = factory
        ).connectBlocking()

        assertEquals("Bearer secret-id-token", capturedRequest?.header("Authorization"))
        assertEquals("secret-appcheck", capturedRequest?.header("X-Firebase-AppCheck"))
        assertEquals("RSA.TOKEN", capturedRequest?.header("X-Sam-License-Token"))
        assertEquals("SAM-1234", capturedRequest?.header("X-Sam-Device-Id"))

        // Write 40 KB (> 16 KB frame max -> should split into 16k + 16k + 8k)
        val outbound = ByteArray(40 * 1024) { (it % 251).toByte() }
        socket.getOutputStream().write(outbound)
        assertEquals(3, sentFrames.size)
        assertEquals(16 * 1024, sentFrames[0].size)
        assertEquals(16 * 1024, sentFrames[1].size)
        assertEquals(8 * 1024, sentFrames[2].size)

        // Simulate inbound chunks + read back fully
        val listener = capturedListener!!
        listener.onMessage(fakeWs, ByteString.of(*outbound.copyOfRange(0, 1000)))
        listener.onMessage(fakeWs, ByteString.of(*outbound.copyOfRange(1000, outbound.size)))
        listener.onClosing(fakeWs, 1000, "done")

        val readBuf = socket.getInputStream().readBytes()
        assertArrayEquals(outbound, readBuf)
        socket.close()
    }

    @Test
    fun `enforces soTimeout with SocketTimeoutException when no frames arrive`() {
        val fakeWs = FakeWebSocket()
        val factory = WebSocket.Factory { req, listener ->
            val dummyResp = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(fakeWs, dummyResp)
            fakeWs
        }

        val socket = WebSocketTunnelSocket(
            target = CloudTunnelTarget("r-timeout", "wss://eu1.sammikrotik.test"),
            authProvider = { CloudTunnelAuthHeaders() },
            initialReadTimeoutMs = 80,
            webSocketFactory = factory
        ).connectBlocking()

        try {
            socket.getInputStream().read()
            fail("Expected SocketTimeoutException")
        } catch (_: SocketTimeoutException) {
            // expected
        } finally {
            socket.close()
        }
    }

    @Test
    fun `triggers inbound 1MB backpressure guard and outbound 512KB stall timeout`() {
        val fakeWs = FakeWebSocket()
        lateinit var capturedListener: WebSocketListener
        val factory = WebSocket.Factory { req, listener ->
            capturedListener = listener
            val dummyResp = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(fakeWs, dummyResp)
            fakeWs
        }

        val socket = WebSocketTunnelSocket(
            target = CloudTunnelTarget("r-bp", "wss://eu1.sammikrotik.test"),
            authProvider = { CloudTunnelAuthHeaders() },
            writeTimeoutMs = 150,
            webSocketFactory = factory
        ).connectBlocking()

        // Outbound backpressure stall test
        fakeWs.simulatedQueueSize.set(WebSocketTunnelSocket.MAX_OUTBOUND_QUEUE_BYTES + 1024L)
        try {
            socket.getOutputStream().write(byteArrayOf(1, 2, 3))
            fail("Expected SocketTimeoutException on outbound queue stall")
        } catch (_: SocketTimeoutException) {
            // expected
        }
        fakeWs.simulatedQueueSize.set(0L)

        // Inbound 1MB backpressure guard test
        val chunk = ByteString.of(*ByteArray(256 * 1024))
        repeat(5) {
            capturedListener.onMessage(fakeWs, chunk)
        }
        assertTrue(fakeWs.closeCodes.contains(1008))
        socket.close()
    }

    @Test
    fun `closeAllActiveTunnels immediately unblocks waiting reader threads`() {
        val fakeWs = FakeWebSocket()
        val factory = WebSocket.Factory { req, listener ->
            val dummyResp = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(fakeWs, dummyResp)
            fakeWs
        }

        val socket = WebSocketTunnelSocket(
            target = CloudTunnelTarget("r-active", "wss://eu1.sammikrotik.test"),
            authProvider = { CloudTunnelAuthHeaders() },
            initialReadTimeoutMs = 10_000,
            webSocketFactory = factory
        ).connectBlocking()

        assertTrue(ActiveTunnelRegistry.activeCount() >= 1)
        val readResult = AtomicInteger(-99)
        val readerDone = CountDownLatch(1)
        thread {
            readResult.set(runCatching { socket.getInputStream().read() }.getOrDefault(-2))
            readerDone.countDown()
        }

        Thread.sleep(40)
        ActiveTunnelRegistry.closeAllActiveTunnels("network_switched")
        assertTrue(readerDone.await(2, TimeUnit.SECONDS))
        assertEquals(-1, readResult.get())
        assertTrue(socket.isClosed)
        assertFalse(socket.isConnected)
        assertEquals(0, ActiveTunnelRegistry.activeCount())
    }

    @Test
    fun `redacts auth tokens from connect failure messages`() {
        val secretJwt = "eyJhbGciOiJIUzI1NiJ9.super_secret_payload.sig"
        val factory = WebSocket.Factory { req, listener ->
            val fakeWs = FakeWebSocket()
            listener.onFailure(fakeWs, IOException("handshake failed with $secretJwt"), null)
            fakeWs
        }

        val socket = WebSocketTunnelSocket(
            target = CloudTunnelTarget("r-redact", "wss://eu1.sammikrotik.test"),
            authProvider = { CloudTunnelAuthHeaders(firebaseIdToken = secretJwt) },
            webSocketFactory = factory
        )

        try {
            socket.connectBlocking()
            fail("Expected IOException")
        } catch (ex: IOException) {
            val msg = ex.message.orEmpty()
            assertFalse("Token leaked in error message: $msg", msg.contains(secretJwt))
            assertTrue(msg.contains("<REDACTED>"))
        }
    }

    @Test
    fun `translates 502 no route to host body into clear WireGuard unresponsive message`() {
        val factory = WebSocket.Factory { req, listener ->
            val fakeWs = FakeWebSocket()
            val badGateway = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(502)
                .message("Bad Gateway")
                .body(
                    """{"code":502,"error":"tunnel target unreachable: dial router 100.96.0.10:8728: connect: no route to host"}"""
                        .toResponseBody(null)
                )
                .build()
            listener.onFailure(fakeWs, IOException("502 Bad Gateway"), badGateway)
            fakeWs
        }

        val socket = WebSocketTunnelSocket(
            target = CloudTunnelTarget(
                routerId = "r-wg",
                relayEndpoint = "wss://relay.samtecai.com",
                targetPort = 8728
            ),
            authProvider = { CloudTunnelAuthHeaders() },
            webSocketFactory = factory
        )

        try {
            socket.connectBlocking()
            fail("Expected IOException")
        } catch (ex: IOException) {
            val msg = ex.message.orEmpty()
            assertTrue("Expected WireGuard hint in: $msg", msg.contains("WireGuard"))
            assertTrue("Expected no route to host in: $msg", msg.contains("no route to host"))
        }
    }

    private class FakeWebSocket(
        private val onSendBytes: (ByteString) -> Boolean = { true }
    ) : WebSocket {
        val simulatedQueueSize = AtomicLong(0L)
        val closeCodes = CopyOnWriteArrayList<Int>()

        override fun request(): Request = Request.Builder().url("https://localhost/").build()
        override fun queueSize(): Long = simulatedQueueSize.get()
        override fun send(text: String): Boolean = true
        override fun send(bytes: ByteString): Boolean = onSendBytes(bytes)
        override fun close(code: Int, reason: String?): Boolean {
            closeCodes.add(code)
            return true
        }
        override fun cancel() {}
    }
}
