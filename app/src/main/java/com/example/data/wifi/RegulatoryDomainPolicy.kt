package com.example.data.wifi

import androidx.annotation.Keep
import java.util.Locale

@Keep
enum class RegulatoryDomainPreference(val labelAr: String, val routerOsCountry: String?) {
    AUTO_FROM_ROUTER("تلقائي من الراوتر (افتراضي)", null),
    FCC_US("FCC — الولايات المتحدة", "united states"),
    ETSI("ETSI — أوروبا / DFS صارم", "etsi"),
    SUPERCHANNEL("Superchannel — ترددات ISP", "superchannel"),
    YEMEN("اليمن (Yemen)", "yemen"),
    SAUDI_ARABIA("السعودية (Saudi Arabia)", "saudi arabia"),
    EGYPT("مصر (Egypt)", "egypt"),
    UAE("الإمارات (UAE)", "united arab emirates"),
    TURKEY("تركيا (Turkey)", "turkey")
}

@Keep
enum class RegulatoryProfile(val labelAr: String) {
    FCC_US("FCC (الولايات المتحدة)"),
    ETSI("ETSI (أوروبا/الإقليمي)"),
    SUPERCHANNEL("Superchannel (مفتوح لروابط PtP)")
}

@Keep
data class RegulatoryResolution(
    val profile: RegulatoryProfile,
    val countryRaw: String?,
    val sourceLabelAr: String,
    val isFallbackToFcc: Boolean = false,
    val isUnknownCountry: Boolean = false,
    val isSuperchannelWarning: Boolean = false
) {
    val shortBadgeAr: String
        get() = when {
            profile == RegulatoryProfile.SUPERCHANNEL -> "Superchannel"
            isFallbackToFcc && !countryRaw.isNullOrBlank() -> "${countryRaw} (احتياطي FCC)"
            isFallbackToFcc -> "FCC (افتراضي)"
            !countryRaw.isNullOrBlank() -> "${profile.name} ($countryRaw)"
            else -> profile.name
        }
}

/**
 * Regulatory domain & DFS CAC/NOP policy per FCC / ETSI EN 301 893 / MikroTik Superchannel rules.
 */
object RegulatoryDomainPolicy {

    private val FCC_COUNTRIES = setOf(
        "united states", "united states3", "fcc", "usa", "us", "canada", "puerto rico"
    )

    private val ETSI_COUNTRIES = setOf(
        "etsi", "europe", "germany", "france", "uk", "united kingdom", "spain", "italy",
        "turkey", "yemen", "saudi arabia", "egypt", "united arab emirates", "uae",
        "jordan", "iraq", "oman", "kuwait", "qatar", "bahrain", "morocco", "algeria",
        "tunisia", "sudan", "netherlands", "poland", "sweden", "norway", "austria",
        "switzerland", "belgium", "portugal", "greece"
    )

    private val SUPERCHANNEL_COUNTRIES = setOf(
        "no_country_set", "superchannel", "debug", "all", "none"
    )

    val ETSI_WEATHER_RADAR_CHANNELS = setOf(120, 124, 128)
    val ALL_DFS_5G_CHANNELS = setOf(
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144
    )

    val STANDARD_24_FCC = (1..11).toList()
    val STANDARD_24_ETSI = (1..13).toList()
    val STANDARD_24_SUPERCHANNEL = (1..14).toList()

    val STANDARD_5_FCC = listOf(
        36, 40, 44, 48,
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144,
        149, 153, 157, 161, 165
    )

    val STANDARD_5_ETSI = listOf(
        36, 40, 44, 48,
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140
    )

    val STANDARD_5_SUPERCHANNEL = listOf(
        36, 40, 44, 48,
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144,
        149, 153, 157, 161, 165, 169, 173, 177
    )

    fun resolve(
        preference: RegulatoryDomainPreference,
        routerCountryRaw: String?
    ): RegulatoryResolution {
        val cleanedRouterCountry = routerCountryRaw?.trim()?.takeIf { it.isNotEmpty() }

        if (preference != RegulatoryDomainPreference.AUTO_FROM_ROUTER) {
            val selectedCountry = preference.routerOsCountry
            return classifyCountry(
                countryRaw = selectedCountry,
                sourceLabelAr = "محدد يدوياً (${preference.labelAr})",
                fallbackWhenNull = RegulatoryProfile.FCC_US
            )
        }

        if (cleanedRouterCountry == null) {
            return RegulatoryResolution(
                profile = RegulatoryProfile.FCC_US,
                countryRaw = "united states",
                sourceLabelAr = "افتراضي FCC (لم يُقرأ country من الجهاز)",
                isFallbackToFcc = true
            )
        }

        return classifyCountry(
            countryRaw = cleanedRouterCountry,
            sourceLabelAr = "مقروء من الجهاز ($cleanedRouterCountry)",
            fallbackWhenNull = RegulatoryProfile.FCC_US
        )
    }

    private fun classifyCountry(
        countryRaw: String?,
        sourceLabelAr: String,
        fallbackWhenNull: RegulatoryProfile
    ): RegulatoryResolution {
        val norm = countryRaw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            norm.isEmpty() -> RegulatoryResolution(
                profile = fallbackWhenNull,
                countryRaw = "united states",
                sourceLabelAr = sourceLabelAr,
                isFallbackToFcc = true
            )
            norm in SUPERCHANNEL_COUNTRIES || norm.contains("superchannel") -> RegulatoryResolution(
                profile = RegulatoryProfile.SUPERCHANNEL,
                countryRaw = countryRaw,
                sourceLabelAr = sourceLabelAr,
                isSuperchannelWarning = true
            )
            norm in FCC_COUNTRIES -> RegulatoryResolution(
                profile = RegulatoryProfile.FCC_US,
                countryRaw = countryRaw,
                sourceLabelAr = sourceLabelAr
            )
            norm in ETSI_COUNTRIES -> RegulatoryResolution(
                profile = RegulatoryProfile.ETSI,
                countryRaw = countryRaw,
                sourceLabelAr = sourceLabelAr
            )
            else -> RegulatoryResolution(
                profile = RegulatoryProfile.FCC_US,
                countryRaw = countryRaw,
                sourceLabelAr = "$sourceLabelAr — بلد غير مدرج (تُطبَّق قواعد احتياطية)",
                isFallbackToFcc = true,
                isUnknownCountry = true
            )
        }
    }

    fun allowed24GhzChannels(profile: RegulatoryProfile): List<Int> = when (profile) {
        RegulatoryProfile.FCC_US -> STANDARD_24_FCC
        RegulatoryProfile.ETSI -> STANDARD_24_ETSI
        RegulatoryProfile.SUPERCHANNEL -> STANDARD_24_SUPERCHANNEL
    }

    fun allowed5GhzChannels(profile: RegulatoryProfile): List<Int> = when (profile) {
        RegulatoryProfile.FCC_US -> STANDARD_5_FCC
        RegulatoryProfile.ETSI -> STANDARD_5_ETSI
        RegulatoryProfile.SUPERCHANNEL -> STANDARD_5_SUPERCHANNEL
    }

    fun isChannelAllowed(channel: Int, band: WifiBand, profile: RegulatoryProfile): Boolean = when (band) {
        WifiBand.BAND_2_4_GHZ -> channel in allowed24GhzChannels(profile)
        WifiBand.BAND_5_GHZ -> channel in allowed5GhzChannels(profile)
        WifiBand.BAND_6_GHZ -> channel in 1..233
        WifiBand.SUPERCHANNEL_2G, WifiBand.SUPERCHANNEL_5G -> profile == RegulatoryProfile.SUPERCHANNEL
    }

    /**
     * Required DFS Channel Availability Check (CAC) duration in seconds.
     * Under ETSI EN 301 893 (and cautious unknown-country mode), weather radar channels
     * 120, 124, 128 (5600-5650 MHz) require 600s (10 min) CAC + 30 min NOP.
     */
    fun dfsCacSeconds(channel: Int, resolution: RegulatoryResolution): Int {
        if (channel !in ALL_DFS_5G_CHANNELS) return 0
        if (resolution.profile == RegulatoryProfile.SUPERCHANNEL) return 0
        return if (
            channel in ETSI_WEATHER_RADAR_CHANNELS &&
            (resolution.profile == RegulatoryProfile.ETSI || resolution.isUnknownCountry)
        ) {
            600
        } else {
            60
        }
    }

    fun dfsCacSecondsForSpan(channels: Collection<Int>, resolution: RegulatoryResolution): Int {
        return channels.maxOfOrNull { dfsCacSeconds(it, resolution) } ?: 0
    }

    fun isWeatherRadarChannel(channel: Int): Boolean = channel in ETSI_WEATHER_RADAR_CHANNELS

    fun buildDfsNoticeArabic(
        channels: Collection<Int>,
        resolution: RegulatoryResolution
    ): String? {
        if (resolution.profile == RegulatoryProfile.SUPERCHANNEL) {
            return "تحذير تنظيمي (Superchannel): الترددات غير القياسية قد لا تتوافق مع هواتف المشتركين ومقيّدة لروابط PtP/CPE فقط."
        }
        val dfsChannels = channels.filter { it in ALL_DFS_5G_CHANNELS }.sorted()
        if (dfsChannels.isEmpty()) return null
        val maxCac = dfsCacSecondsForSpan(dfsChannels, resolution)
        val hasWeather = dfsChannels.any { it in ETSI_WEATHER_RADAR_CHANNELS }
        return when {
            maxCac >= 600 ->
                "تحذير DFS (رادار الطقس 5600–5650 MHz — القنوات ${dfsChannels.joinToString(", ")}): " +
                    "تفرض معايير ${resolution.shortBadgeAr} فحص CAC إلزامي لمدة 10 دقائق (600 ثانية) وحظر NOP لمدة 30 دقيقة عند رصد رادار."
            hasWeather && resolution.profile == RegulatoryProfile.FCC_US ->
                "تحذير DFS/TDWR (القنوات ${dfsChannels.joinToString(", ")}): فحص CAC لمدة 60 ثانية وحظر NOP لمدة 30 دقيقة في FCC؛ " +
                    "تحذير رادار طقس خاص (قد يرتفع إلى 600 ثانية خارج FCC)."
            else ->
                "تحذير DFS (القنوات ${dfsChannels.joinToString(", ")}): يتطلب فحص توفر القناة (CAC) لمدة $maxCac ثانية وقد تنقطع القناة مؤقتاً (NOP لمدة 30 دقيقة) عند رصد رادار."
        }
    }

    fun buildApplyWarningArabic(
        primaryFreqMhz: Int,
        band: WifiBand,
        widthMhz: Int,
        resolution: RegulatoryResolution
    ): String? {
        if (RfMath.isSuperchannelFrequency(primaryFreqMhz) || band == WifiBand.SUPERCHANNEL_2G || band == WifiBand.SUPERCHANNEL_5G) {
            return "تردد Superchannel غير قياسي ($primaryFreqMhz MHz): تأكد من مطابقة بلد العميل ومن القانونية التنظيمية قبل التطبيق."
        }
        if (band == WifiBand.BAND_5_GHZ) {
            val ch = RfMath.frequencyToStandardChannel(primaryFreqMhz) ?: return null
            val spanned = WifiFrequencyHelper.getSpanned5GhzChannels(ch, widthMhz)
            val dfsMsg = buildDfsNoticeArabic(spanned, resolution)
            val allowedMsg = if (!isChannelAllowed(ch, band, resolution.profile)) {
                "القناة $ch ($primaryFreqMhz MHz) خارج القائمة القياسية للمجال ${resolution.shortBadgeAr}. "
            } else ""
            return (allowedMsg + dfsMsg.orEmpty()).trim().takeIf { it.isNotEmpty() }
        }
        if (band == WifiBand.BAND_2_4_GHZ) {
            val ch = RfMath.frequencyToStandardChannel(primaryFreqMhz) ?: return null
            if (!isChannelAllowed(ch, band, resolution.profile)) {
                return "القناة $ch خارج القنوات المسموحة في ${resolution.shortBadgeAr}."
            }
        }
        return null
    }
}
