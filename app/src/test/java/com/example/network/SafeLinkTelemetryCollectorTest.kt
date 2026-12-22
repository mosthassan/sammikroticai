package com.example.network

import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.LanHttpResponse
import com.example.data.wifi.remote.LanHttpTransport
import com.example.domain.network.SafeLinkTelemetryCollector
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SafeLinkTelemetryCollectorTest {

    @Test
    fun `Ubiquiti passive collector reads status cgi only, NEVER calls survey json cgi, and ALWAYS logs out`() = runTest {
        val paths = mutableListOf<String>()
        val transport = object : LanHttpTransport {
            override fun execute(request: LanHttpRequest): LanHttpResponse {
                paths.add(request.path)
                return when (request.path) {
                    "/login.cgi" -> LanHttpResponse(
                        200,
                        mapOf("Set-Cookie" to listOf("AIROS_SESSIONID=tok_pass; Path=/")),
                        "OK"
                    )
                    "/status.cgi" -> LanHttpResponse(
                        200,
                        emptyMap(),
                        """{"interfaces":[{"ifname":"ath0"}],"wireless":{"frequency":"5500 MHz","noisef":-88,"chanbw":20,"ccq":760,"signal":-64,"count":16,"polling":{"quality":78,"capacity":42}}}"""
                    )
                    "/logout.cgi" -> LanHttpResponse(200, emptyMap(), "bye")
                    else -> LanHttpResponse(404, emptyMap(), "")
                }
            }
        }
        val device = NetworkDevice(
            id = "dev_ubnt_passive",
            name = "PowerBeam 5AC",
            ipAddress = "10.0.0.101",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            credentials = "ubnt"
        )

        val result = SafeLinkTelemetryCollector.collectForDevice(
            device = device,
            mainRouterClient = null,
            devicePassword = "secret",
            httpTransport = transport
        )
        assertTrue(result.isSuccess)
        val sample = result.getOrThrow()
        assertEquals(-88, sample.noiseFloorDbm)
        assertEquals(76, sample.txCcqPercent)
        assertEquals(-64, sample.avgStationSignalDbm)
        assertEquals(78, sample.airmaxQualityPercent)
        assertEquals(42, sample.airmaxCapacityPercent)
        assertEquals(16, sample.connectedClientsCount)
        assertFalse("Disruptive survey.json.cgi must NEVER be called", paths.any { it.contains("survey") })
        assertEquals("/logout.cgi", paths.last())
    }

    @Test
    fun `OpenWrt passive collector reads info and assoclist only, NEVER calls iwinfo scan, and ALWAYS destroys session`() = runTest {
        val bodies = mutableListOf<String>()
        val transport = object : LanHttpTransport {
            override fun execute(request: LanHttpRequest): LanHttpResponse {
                val body = request.body.orEmpty()
                bodies.add(body)
                return when {
                    body.contains("\"login\"") ->
                        LanHttpResponse(200, emptyMap(), """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sid_123"}]}""")
                    body.contains("\"devices\"") ->
                        LanHttpResponse(200, emptyMap(), """{"jsonrpc":"2.0","id":2,"result":[0,{"devices":["phy0-ap0"]}]}""")
                    body.contains("\"info\"") ->
                        LanHttpResponse(200, emptyMap(), """{"jsonrpc":"2.0","id":3,"result":[0,{"frequency":2437,"channel":6,"noise":-90,"htmode":"HT20","quality":60,"quality_max":70}]}""")
                    body.contains("\"assoclist\"") ->
                        LanHttpResponse(
                            200,
                            emptyMap(),
                            """{"jsonrpc":"2.0","id":4,"result":[0,{"results":[{"signal":-62,"tx":{"packets":800,"retries":200}},{"signal":-66,"tx":{"packets":900,"retries":100}}]}]}"""
                        )
                    body.contains("\"destroy\"") ->
                        LanHttpResponse(200, emptyMap(), """{"jsonrpc":"2.0","id":5,"result":[0]}""")
                    else -> LanHttpResponse(404, emptyMap(), "")
                }
            }
        }
        val device = NetworkDevice(
            id = "dev_owrt_passive",
            name = "Kasda Tower",
            ipAddress = "192.168.10.22",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            credentials = "root"
        )

        val result = SafeLinkTelemetryCollector.collectForDevice(
            device = device,
            mainRouterClient = null,
            devicePassword = "secret",
            httpTransport = transport
        )
        assertTrue(result.isSuccess)
        val sample = result.getOrThrow()
        assertEquals(-90, sample.noiseFloorDbm)
        assertEquals(6, sample.channel)
        assertEquals(2, sample.connectedClientsCount)
        assertEquals(-64, sample.avgStationSignalDbm)
        assertNotNull(sample.hwRetriesPercent)
        assertTrue(sample.hwRetriesPercent!! in 10..20)
        assertFalse("Disruptive iwinfo.scan must NEVER be called", bodies.any { it.contains("\"scan\"") })
        assertTrue("session.destroy must always run in finally", bodies.last().contains("\"destroy\""))
    }

    @Test
    fun `PrivateIpGuard blocks public IP targets in SafeLinkTelemetryCollector`() = runTest {
        val publicDevice = NetworkDevice(
            id = "dev_public",
            name = "Public Host",
            ipAddress = "8.8.8.8",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS
        )
        val result = SafeLinkTelemetryCollector.collectForDevice(
            device = publicDevice,
            mainRouterClient = null,
            devicePassword = "secret"
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
    }
}
