package com.example.wifi

import com.example.data.network.ChannelApplierService
import com.example.data.network.ChannelApplyResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class BandMismatchRejectedForAllVendorsTest {

    @Test
    fun `applying 2_4 GHz channel 2442 MHz to 5 GHz device is rejected early for ALL vendors without connecting`() = runTest {
        val vendors = listOf(
            DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            DeviceVendorProtocol.UBIQUITI_AIROS,
            DeviceVendorProtocol.OPENWRT_KASDA,
            DeviceVendorProtocol.GENERIC_WEB
        )

        for (vendor in vendors) {
            val device5g = NetworkDevice(
                id = "dev-${vendor.name}",
                name = "PowerBeam M5 (${vendor.name})",
                ipAddress = "10.10.1.99",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = vendor,
                model = "PowerBeam M5 400",
                frequency = "5500 MHz",
                credentials = "admin",
                password = "secret"
            )

            val result = ChannelApplierService.applyChannel(
                device = device5g,
                channel = 7,
                frequencyMhz = 2442,
                mainRouterProfile = null
            )

            assertTrue(
                "Expected early ChannelApplyResult.Error for vendor=$vendor, got $result",
                result is ChannelApplyResult.Error
            )
            val errMsg = (result as ChannelApplyResult.Error).messageArabic
            assertTrue(
                "Error message must explain band mismatch for vendor=$vendor: $errMsg",
                errMsg.contains("لا يطابق نطاق الجهاز")
            )
        }
    }

    @Test
    fun `applying 5 GHz channel 5500 MHz to 2_4 GHz device is rejected early for ALL vendors`() = runTest {
        for (vendor in DeviceVendorProtocol.entries) {
            val device24g = NetworkDevice(
                id = "dev24-${vendor.name}",
                name = "Rocket M2 (${vendor.name})",
                ipAddress = "10.10.1.100",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = vendor,
                model = "Rocket M2",
                frequency = "2437 MHz",
                credentials = "admin",
                password = "secret"
            )

            val result = ChannelApplierService.applyChannel(
                device = device24g,
                channel = 100,
                frequencyMhz = 5500,
                mainRouterProfile = null
            )

            assertTrue(
                "Expected early ChannelApplyResult.Error for 2.4 GHz vendor=$vendor, got $result",
                result is ChannelApplyResult.Error
            )
            val errMsg = (result as ChannelApplyResult.Error).messageArabic
            assertTrue(errMsg.contains("لا يطابق نطاق الجهاز"))
        }
    }
}
