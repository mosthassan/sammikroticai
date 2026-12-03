package com.example.domain.network

import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import com.example.data.wifi.remote.RemoteScanTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSortingAndSearchTest {

    @Test
    fun parseAndCompareIpv4NumericOrdersOctetByOctetWithInvalidAtEnd() {
        val shuffled = listOf(
            "10.0.1.1",
            "",
            "10.0.0.88",
            "192.168.1.100",
            "not-an-ip",
            "10.0.0.2",
            "10.0.0.10",
            "192.168.1.5",
            "10.0.0.256",
            "0.0.0.0",
            "255.255.255.255"
        )

        val sortedAsc = shuffled.sortedWith { a, b ->
            DeviceSortingAndSearch.compareIpv4Numeric(a, b, descending = false)
        }

        // Valid IPs strictly in true numeric IPv4 order first
        assertEquals(
            listOf(
                "0.0.0.0",
                "10.0.0.2",
                "10.0.0.10",
                "10.0.0.88",
                "10.0.1.1",
                "192.168.1.5",
                "192.168.1.100",
                "255.255.255.255"
            ),
            sortedAsc.take(8)
        )
        // Invalid / blank entries strictly at the end
        assertEquals(Long.MAX_VALUE, DeviceSortingAndSearch.parseIpv4ToSortableLong("not-an-ip"))
        assertEquals(Long.MAX_VALUE, DeviceSortingAndSearch.parseIpv4ToSortableLong("10.0.0.256"))
        assertEquals(Long.MAX_VALUE, DeviceSortingAndSearch.parseIpv4ToSortableLong(""))
        assertEquals("", sortedAsc.last())

        // Descending mode reverses valid IPs while STILL keeping invalid/blank at the end
        val sortedDesc = shuffled.sortedWith { a, b ->
            DeviceSortingAndSearch.compareIpv4Numeric(a, b, descending = true)
        }
        assertEquals(
            listOf(
                "255.255.255.255",
                "192.168.1.100",
                "192.168.1.5",
                "10.0.1.1",
                "10.0.0.88",
                "10.0.0.10",
                "10.0.0.2",
                "0.0.0.0"
            ),
            sortedDesc.take(8)
        )
        assertEquals("", sortedDesc.last())
    }

    @Test
    fun parseIpv4HandlesPortAndCidrSuffixesCleanly() {
        val withPort = DeviceSortingAndSearch.parseIpv4ToSortableLong("10.0.0.2:8728")
        val withCidr = DeviceSortingAndSearch.parseIpv4ToSortableLong("10.0.0.10/24")
        val plain = DeviceSortingAndSearch.parseIpv4ToSortableLong("10.0.0.88")

        assertTrue(withPort < withCidr)
        assertTrue(withCidr < plain)
        assertTrue(plain < Long.MAX_VALUE)
    }

    @Test
    fun networkDevicesSortByIpNameAndProtocolWithNumericTieBreaker() {
        val d88 = NetworkDevice(
            id = "1",
            name = "AP88",
            ipAddress = "10.0.0.88",
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            model = "Kasda KT",
            towerLocation = "برج الشمال",
            macAddress = "AA:BB:CC:11:22:88",
            status = DeviceStatus.ONLINE
        )
        val d2 = NetworkDevice(
            id = "2",
            name = "Core Router",
            ipAddress = "10.0.0.2",
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            model = "CCR2004",
            towerLocation = "المقر الرئيسي",
            macAddress = "D4:01:C3:AA:BB:02",
            status = DeviceStatus.ONLINE
        )
        val d10 = NetworkDevice(
            id = "3",
            name = "Sector-10",
            ipAddress = "10.0.0.10",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            model = "Rocket Prism 5AC",
            towerLocation = "برج الجنوب",
            macAddress = "78:8A:20:00:00:10",
            status = DeviceStatus.WARNING
        )
        val dNoIp = NetworkDevice(
            id = "4",
            name = "Draft AP",
            ipAddress = "",
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            status = DeviceStatus.UNCHECKED
        )
        val d101 = NetworkDevice(
            id = "5",
            name = "Bridge-101",
            ipAddress = "10.0.1.1",
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            status = DeviceStatus.ONLINE
        )

        val list = listOf(d88, dNoIp, d101, d10, d2)

        // Default: IP_ASC
        val byIpAsc = DeviceSortingAndSearch.filterAndSortNetworkDevices(list)
        assertEquals(listOf("10.0.0.2", "10.0.0.10", "10.0.0.88", "10.0.1.1", ""), byIpAsc.map { it.ipAddress })

        // NAME_ASC
        val byName = DeviceSortingAndSearch.filterAndSortNetworkDevices(list, sortOption = DeviceSortOption.NAME_ASC)
        assertEquals(listOf("AP88", "Bridge-101", "Core Router", "Draft AP", "Sector-10"), byName.map { it.name })

        // PROTOCOL: MikroTik (2 then 101) -> OpenWrt (88 then blank) -> Ubiquiti (10)
        val byProto = DeviceSortingAndSearch.filterAndSortNetworkDevices(list, sortOption = DeviceSortOption.PROTOCOL)
        assertEquals(listOf("2", "5", "1", "4", "3"), byProto.map { it.id })
    }

    @Test
    fun networkDevicesSearchMatchesPartialIpNameModelMacAndTowerLocation() {
        val devices = listOf(
            NetworkDevice(
                id = "1",
                name = "AP88-North",
                ipAddress = "10.0.0.88",
                vendor = DeviceVendorProtocol.OPENWRT_KASDA,
                model = "360T7M",
                macAddress = "AA:BB:CC:DD:EE:88",
                towerLocation = "برج الشمال",
                status = DeviceStatus.ONLINE
            ),
            NetworkDevice(
                id = "2",
                name = "Sector-West",
                ipAddress = "10.0.0.120",
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                model = "Rocket M5",
                macAddress = "11:22:33:44:55:66",
                towerLocation = "برج الغرب",
                status = DeviceStatus.WARNING
            )
        )

        assertEquals(listOf("1"), DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, query = "88").map { it.id })
        assertEquals(listOf("2"), DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, query = "120").map { it.id })
        assertEquals(listOf("1"), DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, query = "ap88").map { it.id })
        assertEquals(listOf("2"), DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, query = "rocket").map { it.id })
        assertEquals(listOf("1"), DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, query = "aabbcc").map { it.id })
        assertEquals(listOf("2"), DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, query = "برج الغرب").map { it.id })
        assertEquals(
            listOf("2"),
            DeviceSortingAndSearch.filterAndSortNetworkDevices(devices, statusFilter = DeviceStatus.WARNING).map { it.id }
        )
    }

    @Test
    fun remoteTargetsFilterByQueryAndVendorWhilePreservingNumericIpOrder() {
        val t88 = RemoteScanTarget.fromNetworkDevice(
            NetworkDevice(
                id = "88",
                name = "AP88",
                ipAddress = "10.0.0.88",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.OPENWRT_KASDA,
                model = "Kasda KT",
                towerLocation = "برج المدينة"
            )
        )
        val t10 = RemoteScanTarget.fromNetworkDevice(
            NetworkDevice(
                id = "10",
                name = "AP10",
                ipAddress = "10.0.0.10",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.OPENWRT_KASDA,
                model = "360T7M",
                towerLocation = "برج السوق"
            )
        )
        val t2 = RemoteScanTarget.fromNetworkDevice(
            NetworkDevice(
                id = "2",
                name = "MikroTik-Core",
                ipAddress = "10.0.0.2",
                deviceType = DeviceType.ROUTER,
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                model = "RB4011",
                towerLocation = "المركز"
            )
        )
        val t120 = RemoteScanTarget.fromNetworkDevice(
            NetworkDevice(
                id = "120",
                name = "Ubnt-Sector",
                ipAddress = "10.0.0.120",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                model = "LiteBeam 5AC",
                towerLocation = "برج المدينة"
            )
        )

        val all = listOf(t120, t88, t10, t2)

        // Default numeric IP order
        assertEquals(
            listOf("10.0.0.2", "10.0.0.10", "10.0.0.88", "10.0.0.120"),
            DeviceSortingAndSearch.filterAndSortRemoteTargets(all).map { it.ipAddress }
        )

        // Vendor filter OpenWrt stays numerically sorted (10 before 88)
        assertEquals(
            listOf("10.0.0.10", "10.0.0.88"),
            DeviceSortingAndSearch.filterAndSortRemoteTargets(
                all,
                vendorFilter = DeviceVendorProtocol.OPENWRT_KASDA
            ).map { it.ipAddress }
        )

        // Partial IP query "120"
        assertEquals(
            listOf("dev_120"),
            DeviceSortingAndSearch.filterAndSortRemoteTargets(all, query = "120").map { it.id }
        )

        // Tower location query "برج المدينة" returns 88 before 120
        assertEquals(
            listOf("10.0.0.88", "10.0.0.120"),
            DeviceSortingAndSearch.filterAndSortRemoteTargets(all, query = "برج المدينة").map { it.ipAddress }
        )
    }

    @Test
    fun neighborsSortNumericallyByIpv4() {
        val neighbors = listOf(
            RouterNeighborDevice("n1", "AP-100", "10.0.0.100", "", "MikroTik", "", "ether1", "", ""),
            RouterNeighborDevice("n2", "AP-5", "10.0.0.5", "", "MikroTik", "", "ether1", "", ""),
            RouterNeighborDevice("n3", "AP-NoIP", "", "", "MikroTik", "", "ether1", "", ""),
            RouterNeighborDevice("n4", "AP-12", "10.0.0.12", "", "MikroTik", "", "ether1", "", "")
        )

        val sorted = DeviceSortingAndSearch.sortNeighbors(neighbors, DeviceSortOption.IP_ASC)
        assertEquals(listOf("10.0.0.5", "10.0.0.12", "10.0.0.100", ""), sorted.map { it.ipAddress })
    }
}
