package com.example.wifi

import com.example.data.wifi.RegulatoryDomainPolicy
import com.example.data.wifi.RegulatoryDomainPreference
import com.example.data.wifi.RegulatoryProfile
import com.example.data.wifi.RfMath
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RfMathAndRegulatoryTest {

    @Test
    fun `6 GHz frequency to channel and reverse conversion matches IEEE 802_11ax`() {
        assertEquals(2, RfMath.frequencyToStandardChannel(5935))
        assertEquals(1, RfMath.frequencyToStandardChannel(5955))
        assertEquals(33, RfMath.frequencyToStandardChannel(6115))
        assertEquals(233, RfMath.frequencyToStandardChannel(7115))
        assertEquals(WifiBand.BAND_6_GHZ, RfMath.frequencyToBand(5955))
        assertEquals(WifiBand.BAND_6_GHZ, RfMath.frequencyToBand(6115))
        assertEquals(5935, RfMath.channelToFrequency(2, WifiBand.BAND_6_GHZ))
        assertEquals(5955, RfMath.channelToFrequency(1, WifiBand.BAND_6_GHZ))
        assertEquals(6115, RfMath.channelToFrequency(33, WifiBand.BAND_6_GHZ))
        assertEquals(7115, RfMath.channelToFrequency(233, WifiBand.BAND_6_GHZ))
    }

    @Test
    fun `Superchannel frequencies in 2_3-2_7 and 4_9-6_1 GHz are recognized without crashing`() {
        assertTrue(RfMath.isSupportedRfFrequency(2312))
        assertTrue(RfMath.isSupportedRfFrequency(4920))
        assertTrue(RfMath.isSupportedRfFrequency(5920))
        assertTrue(RfMath.isSupportedRfFrequency(6040))
        assertTrue(RfMath.isSuperchannelFrequency(2312))
        assertTrue(RfMath.isSuperchannelFrequency(4920))
        assertTrue(RfMath.isSuperchannelFrequency(5920))
        assertFalse(RfMath.isSuperchannelFrequency(6040))
        assertEquals(WifiBand.SUPERCHANNEL_2G, RfMath.frequencyToBand(2312))
        assertEquals(WifiBand.SUPERCHANNEL_5G, RfMath.frequencyToBand(4920))
        assertEquals(WifiBand.BAND_6_GHZ, RfMath.frequencyToBand(6040))
        assertFalse(RfMath.isSupportedRfFrequency(100))
        assertFalse(RfMath.isSupportedRfFrequency(9999))
    }

    @Test
    fun `channelToFrequency returns null for invalid channels instead of fake fallback (L1)`() {
        assertNull(WifiFrequencyHelper.channelToFrequency(0, WifiBand.BAND_2_4_GHZ))
        assertNull(WifiFrequencyHelper.channelToFrequency(15, WifiBand.BAND_2_4_GHZ))
        assertNull(WifiFrequencyHelper.channelToFrequency(1, WifiBand.BAND_5_GHZ))
        assertNull(WifiFrequencyHelper.channelToFrequency(999, WifiBand.BAND_5_GHZ))
        assertEquals(2484, WifiFrequencyHelper.channelToFrequency(14, WifiBand.BAND_2_4_GHZ))
        assertEquals(5180, WifiFrequencyHelper.channelToFrequency(36, WifiBand.BAND_5_GHZ))
    }

    @Test
    fun `dBm to mW linear power summation and median helpers are physically exact`() {
        val mw = RfMath.dbmToMw(-30.0)
        assertEquals(0.001, mw, 1e-6)
        assertEquals(-30.0, RfMath.mwToDbm(mw), 1e-4)

        // Two equal powers add +3.01 dB
        val summed = RfMath.sumPowersDbm(listOf(-60.0, -60.0))
        assertTrue(abs(summed - (-56.99)) < 0.05)

        // Median ignores outliers (M1): (-95 + -94) / 2.0 = -94.5 -> roundToInt() = -94
        assertEquals(-94, RfMath.medianDbm(listOf(-96, -95, -94, -40)))
        assertEquals(-95, RfMath.medianDbm(listOf(-97, -95, -40)))
        assertNull(RfMath.medianDbm(emptyList()))
    }

    @Test
    fun `thermal noise floor scales by +3 dB per bandwidth doubling`() {
        val nf20 = RfMath.defaultThermalNoiseFloorDbm(20)
        val nf40 = RfMath.defaultThermalNoiseFloorDbm(40)
        val nf80 = RfMath.defaultThermalNoiseFloorDbm(80)
        assertTrue(abs(nf20 - (-95.0)) < 0.3)
        assertTrue(abs((nf40 - nf20) - 3.01) < 0.1)
        assertTrue(abs((nf80 - nf40) - 3.01) < 0.1)
    }

    @Test
    fun `OFDM spectral mask and exact edge-to-edge overlap math behave accurately`() {
        assertEquals(0.0, RfMath.ofdmSpectralMaskDbr(0.0, 20), 0.01)
        assertEquals(-20.0, RfMath.ofdmSpectralMaskDbr(11.0, 20), 0.05)
        assertEquals(-28.0, RfMath.ofdmSpectralMaskDbr(20.0, 20), 0.05)
        assertTrue(RfMath.ofdmSpectralMaskDbr(30.0, 20) <= -39.9)

        // Exact edge-to-edge 5180/20 (5170..5190) and 5200/20 (5190..5210) -> NOT passband overlap (ACI)
        assertFalse(RfMath.hasPassbandOverlap(5180.0, 20, 5200.0, 20))
        // 80 MHz centered at 5210 (5170..5250) DOES overlap 5220/20 (5210..5230) -> CCI
        assertTrue(RfMath.hasPassbandOverlap(5210.0, 80, 5220.0, 20))

        val selfCoupling = RfMath.computeSpectralMaskCouplingFactor(5180.0, 20, 5180.0, 20)
        val adjCoupling = RfMath.computeSpectralMaskCouplingFactor(5180.0, 20, 5200.0, 20)
        assertTrue(selfCoupling > 0.95)
        assertTrue(adjCoupling < 0.05)
    }

    @Test
    fun `RegulatoryDomainPolicy enforces FCC fallback, ETSI 600s weather radar CAC, and Superchannel warning`() {
        val autoEmpty = RegulatoryDomainPolicy.resolve(RegulatoryDomainPreference.AUTO_FROM_ROUTER, null)
        assertEquals(RegulatoryProfile.FCC_US, autoEmpty.profile)
        assertTrue(autoEmpty.isFallbackToFcc)
        assertEquals(60, RegulatoryDomainPolicy.dfsCacSeconds(120, autoEmpty))

        val etsi = RegulatoryDomainPolicy.resolve(RegulatoryDomainPreference.ETSI, "germany")
        assertEquals(RegulatoryProfile.ETSI, etsi.profile)
        assertEquals(600, RegulatoryDomainPolicy.dfsCacSeconds(120, etsi))
        assertEquals(600, RegulatoryDomainPolicy.dfsCacSeconds(124, etsi))
        assertEquals(600, RegulatoryDomainPolicy.dfsCacSeconds(128, etsi))
        assertEquals(60, RegulatoryDomainPolicy.dfsCacSeconds(100, etsi))
        assertEquals(0, RegulatoryDomainPolicy.dfsCacSeconds(36, etsi))
        val etsiWarning = RegulatoryDomainPolicy.buildApplyWarningArabic(
            primaryFreqMhz = 5600,
            band = WifiBand.BAND_5_GHZ,
            widthMhz = 20,
            resolution = etsi
        )
        assertNotNull(etsiWarning)
        assertTrue(etsiWarning!!.contains("600"))

        val autoSuper = RegulatoryDomainPolicy.resolve(RegulatoryDomainPreference.AUTO_FROM_ROUTER, "no_country_set")
        assertEquals(RegulatoryProfile.SUPERCHANNEL, autoSuper.profile)
        assertTrue(autoSuper.isSuperchannelWarning)
        assertTrue(RegulatoryDomainPolicy.allowed24GhzChannels(autoSuper.profile).contains(14))
    }

    @Test
    fun `RouterOs channel descriptor exact regex parses Ceee eeeC Ce and plain 20mhz (C1)`() {
        val p1 = RfMath.parseRouterOsChannelDescriptor("5180/20-Ceee/ac")
        assertNotNull(p1)
        assertEquals(5180, p1!!.primaryFreqMhz)
        assertEquals(80, p1.widthMhz)
        assertEquals(5210, p1.centerFreq0Mhz)
        assertEquals("Ceee", p1.extensionLayout)

        val p2 = RfMath.parseRouterOsChannelDescriptor("5240/20-eeeC/ac")
        assertNotNull(p2)
        assertEquals(5240, p2!!.primaryFreqMhz)
        assertEquals(80, p2.widthMhz)
        assertEquals(5210, p2.centerFreq0Mhz)
        assertEquals("eeeC", p2.extensionLayout)

        val p3 = RfMath.parseRouterOsChannelDescriptor("2440/20-Ce/n")
        assertNotNull(p3)
        assertEquals(2440, p3!!.primaryFreqMhz)
        assertEquals(40, p3.widthMhz)
        assertEquals(2450, p3.centerFreq0Mhz)

        val p4 = RfMath.parseRouterOsChannelDescriptor("5805/20/ac")
        assertNotNull(p4)
        assertEquals(5805, p4!!.primaryFreqMhz)
        assertEquals(20, p4.widthMhz)
        assertEquals(5805, p4.centerFreq0Mhz)
    }
}
