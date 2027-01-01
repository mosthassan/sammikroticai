package com.example.data.network.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class LocalLoopbackDeviceProxyTest {

    @Test
    fun `rejects unauthenticated requests with 403 without opening upstream`() {
        val upstreamOpens = AtomicInteger(0)
        val proxy = LocalLoopbackDeviceProxy(
            targetIp = "10.10.1.25",
            targetPort = 80
        ) { _, _ ->
            upstreamOpens.incrementAndGet()
            Socket()
        }

        try {
            val conn = URL("http://127.0.0.1:${proxy.localPort}/ubus").openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            assertEquals(403, conn.responseCode)
            assertEquals(0, upstreamOpens.get())
        } finally {
            proxy.close()
        }
    }

    @Test
    fun `rejects non-RFC1918 target IP in constructor`() {
        try {
            LocalLoopbackDeviceProxy("8.8.8.8", 80) { _, _ -> Socket() }
            fail("Expected SecurityException")
        } catch (_: SecurityException) {
            // expected
        }
    }

    @Test
    fun `bootstrap exchanges token for HttpOnly cookie and proxies authenticated POST with header rewriting`() {
        val capturedHeaders = CopyOnWriteArrayList<String>()
        val capturedBody = CopyOnWriteArrayList<String>()

        val upstreamServer = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!upstreamServer.isClosed) {
                val client = try {
                    upstreamServer.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        val input = BufferedInputStream(sock.getInputStream())
                        val reqLine = readLineAscii(input) ?: return@use
                        capturedHeaders.add(reqLine)
                        var contentLen = 0
                        while (true) {
                            val line = readLineAscii(input) ?: break
                            if (line.isEmpty()) break
                            capturedHeaders.add(line)
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val buf = ByteArray(contentLen)
                        var off = 0
                        while (off < contentLen) {
                            val r = input.read(buf, off, contentLen - off)
                            if (r <= 0) break
                            off += r
                        }
                        capturedBody.add(String(buf, StandardCharsets.UTF_8))

                        val respBody = """{"status":"ok"}"""
                        val rawResp = if (reqLine.startsWith("GET /redir")) {
                            "HTTP/1.1 302 Found\r\n" +
                                "Location: https://10.10.1.25:443/index.cgi\r\n" +
                                "Set-Cookie: AIROS_SESSION=xyz; Path=/; Secure\r\n" +
                                "Content-Length: 0\r\nConnection: close\r\n\r\n"
                        } else {
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${respBody.length}\r\nConnection: close\r\n\r\n$respBody"
                        }
                        sock.getOutputStream().write(rawResp.toByteArray(StandardCharsets.UTF_8))
                        sock.getOutputStream().flush()
                    }
                }
            }
        }

        val proxy = LocalLoopbackDeviceProxy(
            targetIp = "10.10.1.25",
            targetPort = 443,
            useHttpsOnLan = true
        ) { _, _ ->
            Socket("127.0.0.1", upstreamServer.localPort)
        }

        try {
            // 1. Bootstrap token exchange
            val bootConn = URL(proxy.launchUrl).openConnection() as HttpURLConnection
            bootConn.instanceFollowRedirects = false
            assertEquals(302, bootConn.responseCode)
            assertEquals("/", bootConn.getHeaderField("Location"))
            val setCookie = bootConn.getHeaderField("Set-Cookie")
            assertTrue(setCookie.contains("${LocalLoopbackDeviceProxy.AUTH_COOKIE_NAME}=${proxy.bootstrapToken}"))
            assertTrue(setCookie.contains("HttpOnly"))
            assertTrue(setCookie.contains("SameSite=Strict"))

            val authCookiePair = setCookie.substringBefore(';')

            // 2. Authenticated POST /ubus via raw TCP socket so restricted headers (Origin/Referer) are sent verbatim
            val jsonBody = """{"jsonrpc":"2.0"}"""
            val rawPostReq = buildString {
                append("POST /ubus HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${proxy.localPort}\r\n")
                append("Cookie: $authCookiePair; sysauth=device_sess_99\r\n")
                append("Origin: http://127.0.0.1:${proxy.localPort}\r\n")
                append("Referer: http://127.0.0.1:${proxy.localPort}/cgi-bin/luci\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ${jsonBody.toByteArray().size}\r\n")
                append("Connection: close\r\n\r\n")
                append(jsonBody)
            }
            val rawPostResponse = Socket("127.0.0.1", proxy.localPort).use { rawSock ->
                rawSock.getOutputStream().write(rawPostReq.toByteArray(StandardCharsets.UTF_8))
                rawSock.getOutputStream().flush()
                rawSock.getInputStream().bufferedReader().readText()
            }
            assertTrue(rawPostResponse.contains("200 OK"))
            assertTrue(rawPostResponse.endsWith("""{"status":"ok"}"""))

            val joinedHeaders = capturedHeaders.joinToString("\n")
            assertTrue(joinedHeaders.contains("Host: 10.10.1.25"))
            assertTrue(joinedHeaders.contains("Origin: https://10.10.1.25"))
            assertTrue(joinedHeaders.contains("Referer: https://10.10.1.25/cgi-bin/luci"))
            assertTrue(joinedHeaders.contains("Cookie: sysauth=device_sess_99"))
            assertFalse("Internal auth cookie must be stripped", joinedHeaders.contains(LocalLoopbackDeviceProxy.AUTH_COOKIE_NAME))
            assertEquals("""{"jsonrpc":"2.0"}""", capturedBody.firstOrNull())

            // 3. Upstream redirect & Secure cookie stripping
            val redirConn = URL("http://127.0.0.1:${proxy.localPort}/redir").openConnection() as HttpURLConnection
            redirConn.instanceFollowRedirects = false
            redirConn.setRequestProperty("Cookie", authCookiePair)
            assertEquals(302, redirConn.responseCode)
            assertEquals("http://127.0.0.1:${proxy.localPort}/index.cgi", redirConn.getHeaderField("Location"))
            val rewrittenSetCookie = redirConn.getHeaderField("Set-Cookie")
            assertTrue(rewrittenSetCookie.contains("AIROS_SESSION=xyz"))
            assertFalse(rewrittenSetCookie.contains("Secure", ignoreCase = true))
        } finally {
            val portBeforeClose = proxy.localPort
            proxy.close()
            assertTrue(proxy.isClosed())
            runCatching { upstreamServer.close() }
            // Verify port is released after close()
            try {
                Socket("127.0.0.1", portBeforeClose).use {
                    fail("Loopback proxy port should be closed")
                }
            } catch (_: Exception) {
                // expected
            }
        }
    }

    @Test
    fun `reuses keep-alive upstream socket across multiple sequential requests`() {
        val upstreamOpens = AtomicInteger(0)
        val upstreamServer = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!upstreamServer.isClosed) {
                val client = try {
                    upstreamServer.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        val input = BufferedInputStream(sock.getInputStream())
                        val out = sock.getOutputStream()
                        var reqNum = 0
                        while (!sock.isClosed) {
                            val reqLine = readLineAscii(input) ?: break
                            while (true) {
                                val line = readLineAscii(input) ?: break
                                if (line.isEmpty()) break
                            }
                            reqNum++
                            val body = "resp-$reqNum-${reqLine.substringBefore(' ')}"
                            val resp = "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: text/plain\r\n" +
                                "Content-Length: ${body.length}\r\n" +
                                "Connection: keep-alive\r\n\r\n$body"
                            out.write(resp.toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                        }
                    }
                }
            }
        }

        val proxy = LocalLoopbackDeviceProxy(
            targetIp = "10.10.0.3",
            targetPort = 80
        ) { _, _ ->
            upstreamOpens.incrementAndGet()
            Socket("127.0.0.1", upstreamServer.localPort)
        }

        try {
            val bootConn = URL(proxy.launchUrl).openConnection() as HttpURLConnection
            bootConn.instanceFollowRedirects = false
            assertEquals(302, bootConn.responseCode)
            val authCookiePair = bootConn.getHeaderField("Set-Cookie").substringBefore(';')

            repeat(3) { idx ->
                val conn = URL("http://127.0.0.1:${proxy.localPort}/asset-$idx.js").openConnection() as HttpURLConnection
                conn.setRequestProperty("Cookie", authCookiePair)
                assertEquals(200, conn.responseCode)
                val body = conn.inputStream.bufferedReader().readText()
                assertTrue("Unexpected body: $body", body.startsWith("resp-${idx + 1}-GET"))
            }

            assertEquals("Keep-alive pool should reuse a single upstream tunnel", 1, upstreamOpens.get())
        } finally {
            proxy.close()
            runCatching { upstreamServer.close() }
        }
    }

    @Test
    fun `retries once on fresh socket when pooled upstream socket was closed by server`() {
        val upstreamOpens = AtomicInteger(0)
        val upstreamServer = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!upstreamServer.isClosed) {
                val client = try {
                    upstreamServer.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        val input = BufferedInputStream(sock.getInputStream())
                        val out = sock.getOutputStream()
                        val reqLine = readLineAscii(input) ?: return@use
                        while (true) {
                            val line = readLineAscii(input) ?: break
                            if (line.isEmpty()) break
                        }
                        val body = "ok:$reqLine"
                        // Claim keep-alive, then immediately close the socket after writing the response
                        val resp = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/plain\r\n" +
                            "Content-Length: ${body.length}\r\n" +
                            "Connection: keep-alive\r\n\r\n$body"
                        out.write(resp.toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    }
                }
            }
        }

        val proxy = LocalLoopbackDeviceProxy(
            targetIp = "10.10.0.3",
            targetPort = 80
        ) { _, _ ->
            upstreamOpens.incrementAndGet()
            Socket("127.0.0.1", upstreamServer.localPort)
        }

        try {
            val bootConn = URL(proxy.launchUrl).openConnection() as HttpURLConnection
            bootConn.instanceFollowRedirects = false
            val authCookiePair = bootConn.getHeaderField("Set-Cookie").substringBefore(';')

            val c1 = URL("http://127.0.0.1:${proxy.localPort}/first").openConnection() as HttpURLConnection
            c1.setRequestProperty("Cookie", authCookiePair)
            assertEquals(200, c1.responseCode)
            assertTrue(c1.inputStream.bufferedReader().readText().contains("/first"))

            // Second request should hit the closed pooled socket, transparently retry once, and succeed
            val c2 = URL("http://127.0.0.1:${proxy.localPort}/second").openConnection() as HttpURLConnection
            c2.setRequestProperty("Cookie", authCookiePair)
            assertEquals(200, c2.responseCode)
            assertTrue(c2.inputStream.bufferedReader().readText().contains("/second"))
            assertEquals(2, upstreamOpens.get())
        } finally {
            proxy.close()
            runCatching { upstreamServer.close() }
        }
    }

    @Test
    fun `returns 502 Arabic HTML page instead of empty response when upstream fails`() {
        val proxy = LocalLoopbackDeviceProxy(
            targetIp = "10.10.0.100",
            targetPort = 80
        ) { _, _ ->
            throw java.io.IOException("SOCKS5 connect failed with reply code 0x01")
        }

        try {
            val bootConn = URL(proxy.launchUrl).openConnection() as HttpURLConnection
            bootConn.instanceFollowRedirects = false
            val authCookiePair = bootConn.getHeaderField("Set-Cookie").substringBefore(';')

            val conn = URL("http://127.0.0.1:${proxy.localPort}/").openConnection() as HttpURLConnection
            conn.setRequestProperty("Cookie", authCookiePair)
            assertEquals(502, conn.responseCode)
            val html = conn.errorStream.bufferedReader(StandardCharsets.UTF_8).readText()
            assertTrue(html.contains("10.10.0.100:80"))
            assertTrue(html.contains("0x01"))
            assertTrue(html.contains("تعذر الوصول إلى الجهاز عبر النفق"))
        } finally {
            proxy.close()
        }
    }

    private fun readLineAscii(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else String(out.toByteArray(), StandardCharsets.ISO_8859_1)
            if (b == '\n'.code) {
                val arr = out.toByteArray()
                val end = if (arr.isNotEmpty() && arr.last() == '\r'.code.toByte()) arr.size - 1 else arr.size
                return String(arr, 0, end, StandardCharsets.ISO_8859_1)
            }
            out.write(b)
        }
    }
}
