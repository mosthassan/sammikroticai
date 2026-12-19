package com.example.data.network.remote

import com.example.data.auth.AppUserRole
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.OpenWrtUbusSpectrumAdapter
import com.example.data.wifi.remote.RemoteScanIntensity
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.data.wifi.remote.RemoteSpectrumProvider
import com.example.data.wifi.remote.UbiquitiAirOsSpectrumAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TunneledLanHttpTransportTest {

    @Test
    fun `rejects non-RFC1918 public IPs before opening tunnel socket`() {
        var opened = false
        val transport = TunneledLanHttpTransport { _, _, _, _, _ ->
            opened = true
            Socket()
        }

        try {
            transport.execute(LanHttpRequest(host = "8.8.8.8", port = 80, path = "/ubus"))
            fail("Expected SecurityException for public IP")
        } catch (_: SecurityException) {
            assertFalse("Socket must not open for non-RFC1918 target", opened)
        }
    }

    @Test
    fun `executes OpenWrt ubus spectrum scan without SSH over TunneledLanHttpTransport`() = runBlocking {
        val observedTargets = CopyOnWriteArrayList<String>()
        val server = startHttpLoopbackResponder { _, body ->
            val respJson = when {
                body.contains("\"login\"") ->
                    """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sess123456"}]}"""
                body.contains("\"devices\"") ->
                    """{"jsonrpc":"2.0","id":2,"result":[0,{"devices":["phy0-ap0"]}]}"""
                body.contains("\"info\"") ->
                    """{"jsonrpc":"2.0","id":3,"result":[0,{"frequency":2437,"channel":6,"noise":-94,"htmode":"HT20","quality":65,"quality_max":70}]}"""
                body.contains("\"scan\"") ->
                    """{"jsonrpc":"2.0","id":4,"result":[0,{"results":[{"ssid":"NeighborNet","bssid":"AA:BB:CC:DD:EE:01","channel":6,"frequency":2437,"signal":-68,"encryption":{"enabled":true,"wpa":[2],"authentication":["psk"]}}]}]}"""
                body.contains("\"destroy\"") ->
                    """{"jsonrpc":"2.0","id":99,"result":[0,{}]}"""
                else -> """{"jsonrpc":"2.0","id":0,"result":[4]}"""
            }
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respJson.toByteArray().size}\r\nConnection: close\r\n\r\n$respJson"
        }

        try {
            val transport = TunneledLanHttpTransport { host, port, tlsUnwrap, _, _ ->
                observedTargets.add("$host:$port:tls=$tlsUnwrap")
                Socket("127.0.0.1", server.localPort)
            }
            val device = NetworkDevice(
                id = "ap-openwrt-no-ssh",
                name = "Sector Kasda No-SSH",
                ipAddress = "10.20.30.10",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.OPENWRT_KASDA,
                credentials = "root",
                password = "secret",
                webManagementPort = 80
            )
            val result = RemoteSpectrumProvider.scanRemoteDevice(
                target = RemoteScanTarget.fromNetworkDevice(device),
                band = WifiBand.BAND_2_4_GHZ,
                activeRole = AppUserRole.NETWORK_OWNER,
                httpTransport = transport,
                scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
            ).getOrThrow()

            assertEquals(RemoteScanTransportPath.CLOUD_RELAY_TUNNEL, result.noiseFloor.transportPath)
            assertEquals(-94, result.noiseFloor.noiseFloorDbm)
            assertEquals(1, result.accessPoints.size)
            assertEquals("NeighborNet", result.accessPoints.first().ssid)
            assertTrue(observedTargets.all { it == "10.20.30.10:80:tls=false" })
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun `executes Ubiquiti airOS HTTPS scan with tlsUnwrapLan enabled over TunneledLanHttpTransport`() = runBlocking {
        val observedTargets = CopyOnWriteArrayList<String>()
        val server = startHttpLoopbackResponder { path, _ ->
            when {
                path.startsWith("/login.cgi") ->
                    "HTTP/1.1 200 OK\r\nSet-Cookie: AIROS_SESSIONID=abc123; Path=/; Secure\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK"
                path.startsWith("/status.cgi") -> {
                    val body = """{"wireless":{"frequency":"5500 MHz","channel":100,"noisef":-92,"chanbw":20,"ccq":980},"interfaces":[{"ifname":"ath0"}]}"""
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                }
                path.startsWith("/survey.json.cgi") -> {
                    val body = """[{"mac":"00:11:22:33:44:55","essid":"TowerSouth","frequency":"5500","channel":100,"signal_level":-61,"chanbw":20,"encryption":"WPA2"}]"""
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                }
                else ->
                    "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            }
        }

        try {
            val transport = TunneledLanHttpTransport { host, port, tlsUnwrap, _, _ ->
                observedTargets.add("$host:$port:tls=$tlsUnwrap")
                Socket("127.0.0.1", server.localPort)
            }
            val device = NetworkDevice(
                id = "ap-ubnt-443",
                name = "Rocket 5AC",
                ipAddress = "172.16.5.20",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                credentials = "ubnt",
                password = "secret",
                webManagementPort = 443
            )
            val result = UbiquitiAirOsSpectrumAdapter.scan(
                target = RemoteScanTarget.fromNetworkDevice(device),
                band = WifiBand.BAND_5_GHZ,
                httpTransport = transport,
                scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
            )

            assertEquals(RemoteScanTransportPath.CLOUD_RELAY_TUNNEL, result.noiseFloor.transportPath)
            assertEquals(-92, result.noiseFloor.noiseFloorDbm)
            assertEquals(1, result.accessPoints.size)
            assertTrue(observedTargets.all { it == "172.16.5.20:443:tls=true" })
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun `blocks non-RFC1918 redirect Location headers returned over tunnel`() {
        val server = startHttpLoopbackResponder { _, _ ->
            "HTTP/1.1 302 Found\r\nLocation: https://evil.example.com/phish\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        }
        try {
            val transport = TunneledLanHttpTransport { _, _, _, _, _ ->
                Socket("127.0.0.1", server.localPort)
            }
            try {
                transport.execute(LanHttpRequest(host = "192.168.88.20", port = 80, path = "/"))
                fail("Expected SecurityException on external redirect")
            } catch (_: SecurityException) {
                // expected
            }
        } finally {
            runCatching { server.close() }
        }
    }

    private fun startHttpLoopbackResponder(
        handler: (path: String, body: String) -> String
    ): ServerSocket {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        val input = BufferedInputStream(sock.getInputStream())
                        val reqLine = readLineAscii(input) ?: return@use
                        val path = reqLine.split(" ").getOrElse(1) { "/" }
                        var contentLen = 0
                        while (true) {
                            val line = readLineAscii(input) ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val bodyBytes = ByteArray(contentLen)
                        var off = 0
                        while (off < contentLen) {
                            val r = input.read(bodyBytes, off, contentLen - off)
                            if (r <= 0) break
                            off += r
                        }
                        val rawResp = handler(path, String(bodyBytes, StandardCharsets.UTF_8))
                        sock.getOutputStream().write(rawResp.toByteArray(StandardCharsets.UTF_8))
                        sock.getOutputStream().flush()
                    }
                }
            }
        }
        return server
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
