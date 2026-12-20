package com.example.wifi

import com.example.data.auth.AppUserRole
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.LanHttpResponse
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteSpectrumProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteTargetNeverUsesUplinkPortTest {

    @Test
    fun `RemoteScanTarget fromNetworkDevice ignores uplinkPort and raw interfaceName`() {
        val deviceWithUplinkOnly = NetworkDevice(
            id = "pbe-1",
            name = "PowerBeam M5",
            ipAddress = "10.10.1.50",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            interfaceName = "ether9,bridge-LAN",
            uplinkPort = "ether9",
            wirelessInterface = ""
        )

        val target = RemoteScanTarget.fromNetworkDevice(deviceWithUplinkOnly)
        assertEquals("", target.preferredInterface)

        val deviceWithBoth = deviceWithUplinkOnly.copy(wirelessInterface = "ath0")
        val targetWithWireless = RemoteScanTarget.fromNetworkDevice(deviceWithBoth)
        assertEquals("ath0", targetWithWireless.preferredInterface)
    }

    @Test
    fun `RemoteSpectrumProvider sanitizes comma uplink port instead of throwing SecurityException`() = runTest {
        val ubntTargetWithDirtyIface = RemoteScanTarget(
            id = "dev_pbe_dirty",
            displayName = "PowerBeam M5",
            ipAddress = "10.10.1.51",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = com.example.data.network.DeviceType.ACCESS_POINT,
            managementPort = 22,
            webManagementPort = 80,
            preferredInterface = "ether9,bridge-LAN",
            username = "ubnt",
            hasStoredPassword = true,
            sourceDevice = NetworkDevice(
                id = "pbe_dirty",
                name = "PowerBeam M5",
                ipAddress = "10.10.1.51",
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                credentials = "ubnt",
                password = "secret",
                uplinkPort = "ether9",
                wirelessInterface = ""
            )
        )

        val fakeTransport = object : LanHttpTransport {
            override fun execute(request: com.example.data.wifi.remote.LanHttpRequest): LanHttpResponse {
                return when (request.path) {
                    "/login.cgi" -> LanHttpResponse(
                        statusCode = 200,
                        headers = mapOf("Set-Cookie" to listOf("AIROS_SESSIONID=tok_999; Path=/")),
                        body = "OK"
                    )
                    "/status.cgi" -> LanHttpResponse(
                        statusCode = 200,
                        headers = emptyMap(),
                        body = """{"interfaces":[{"ifname":"ath0"}],"wireless":{"frequency":"5500 MHz","noisef":-94,"chanbw":20,"ccq":980}}"""
                    )
                    "/logout.cgi" -> LanHttpResponse(
                        statusCode = 200,
                        headers = emptyMap(),
                        body = "bye"
                    )
                    else -> LanHttpResponse(
                        statusCode = 404,
                        headers = emptyMap(),
                        body = ""
                    )
                }
            }
        }

        val result = RemoteSpectrumProvider.scanRemoteDevice(
            target = ubntTargetWithDirtyIface,
            band = WifiBand.BAND_5_GHZ,
            activeRole = AppUserRole.NETWORK_OWNER,
            mainRouterProfile = null,
            preferredInterfaceOverride = "ether9,bridge-LAN",
            httpTransport = fakeTransport
        )

        assertTrue("Scan must not fail with PrivateIpGuard interface error: ${result.exceptionOrNull()?.message}", result.isSuccess)
        val payload = result.getOrThrow()
        assertEquals("ath0", payload.noiseFloor.interfaceName)
        assertFalse(payload.detectedInterfaces.any { it.contains("ether9") || it.contains(",") })
    }
}
