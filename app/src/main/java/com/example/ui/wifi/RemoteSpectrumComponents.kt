package com.example.ui.wifi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.DeviceVendorProtocol
import com.example.data.wifi.ChannelChangeRecord
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.CurrentWifiConnection
import com.example.data.wifi.RecommendationAction
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.RegulatoryDomainPreference
import com.example.data.wifi.RegulatoryResolution
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.remote.NoiseFloorQuality
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanIntensity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.data.wifi.remote.SpectrumScanSource
import com.example.domain.network.DeviceSortOption
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

/**
 * Unified top Spectrum & Radio Health Hero Card.
 * Displays spectrum health, active radio telemetry, switchable interface pills when a device
 * exposes multiple wireless radios, best recommended channel + 1-tap apply, and quick access
 * to Channel Change History & Safe Rollback.
 */
@Composable
fun SpectrumOverviewHeroCard(
    scanSource: SpectrumScanSource,
    selectedBand: WifiBand,
    selectedWidthMhz: Int,
    recommendation: ChannelRecommendation?,
    remoteNoiseFloor: RemoteNoiseFloorSnapshot?,
    currentConnection: CurrentWifiConnection,
    availableRemoteInterfaces: List<String>,
    selectedRemoteInterface: String,
    detectedApCount: Int,
    canApplyOrManageHistory: Boolean,
    latestRollbackCandidate: ChannelChangeRecord?,
    historyCount: Int,
    onSelectInterface: (String) -> Unit,
    onQuickApplyRecommended: (channel: Int, frequencyMhz: Int) -> Unit,
    onOpenHistory: () -> Unit,
    onRequestQuickRollback: (ChannelChangeRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val recReady = recommendation != null && recommendation.readiness == EvaluationReadiness.READY_FULL_SCAN
    val healthLabel = when {
        recommendation != null && !recReady -> recommendation.readiness.labelAr
        recommendation != null && recommendation.overallHealthLabel.isNotBlank() -> recommendation.overallHealthLabel
        remoteNoiseFloor != null && remoteNoiseFloor.readiness != EvaluationReadiness.READY_FULL_SCAN ->
            remoteNoiseFloor.readiness.labelAr
        remoteNoiseFloor != null -> remoteNoiseFloor.quality.labelAr
        else -> "جاهز للتحليل"
    }
    val healthColor = when {
        recommendation != null && !recReady -> Color(0xFFF59E0B)
        recReady && recommendation.congestionScore in 0..15 -> SemanticIncomeGreen
        recReady && recommendation.congestionScore in 16..40 -> BrandCyanPrimary
        recReady && recommendation.congestionScore in 41..65 -> Color(0xFFF59E0B)
        recReady -> SemanticExpenseRed
        else -> BrandCyanPrimary
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_spectrum_overview_hero"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.2.dp, healthColor.copy(alpha = 0.48f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = healthColor,
                        modifier = Modifier.size(19.dp)
                    )
                    Column {
                        Text(
                            text = if (scanSource == SpectrumScanSource.REMOTE_DEVICE && remoteNoiseFloor != null) {
                                remoteNoiseFloor.deviceName
                            } else if (currentConnection.isConnected) {
                                currentConnection.ssid
                            } else {
                                "ملخص حالة الطيف"
                            },
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${selectedBand.title} • عرض ${selectedWidthMhz}MHz • $detectedApCount شبكة مرصودة",
                            color = TextSecondaryDark,
                            fontSize = 10.sp
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = healthColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, healthColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = healthLabel,
                        color = healthColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Active Radio Interface Switcher when device exposes multiple radios (wlan1 / wlan2 / phy0-ap0)
            if (scanSource == SpectrumScanSource.REMOTE_DEVICE && availableRemoteInterfaces.size > 1) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("row_remote_interface_switcher")
                ) {
                    itemsIndexed(availableRemoteInterfaces, key = { index, item -> safeLazyKey(item, index) }) { _, iface ->
                        val active = iface.equals(selectedRemoteInterface, ignoreCase = true)
                        CompactFilterPill(
                            label = "واجهة $iface",
                            selected = active,
                            onClick = { onSelectInterface(iface) },
                            testTagName = "chip_iface_$iface"
                        )
                    }
                }
            }

            // Key Telemetry Strip + Recommended Channel Quick Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val activeCh = if (scanSource == SpectrumScanSource.REMOTE_DEVICE) {
                    remoteNoiseFloor?.currentChannel
                } else {
                    currentConnection.takeIf { it.isConnected && it.channel > 0 }?.channel
                }
                val activeFreq = if (scanSource == SpectrumScanSource.REMOTE_DEVICE) {
                    remoteNoiseFloor?.currentFrequencyMhz
                } else {
                    currentConnection.takeIf { it.isConnected && it.frequencyMhz > 0 }?.frequencyMhz
                }

                NoiseMetricTile(
                    label = "القناة الحالية",
                    value = activeCh?.let { "CH $it" + (activeFreq?.let { f -> " ($f)" } ?: "") } ?: "--",
                    modifier = Modifier.weight(1f)
                )
                NoiseMetricTile(
                    label = if (scanSource == SpectrumScanSource.REMOTE_DEVICE) "التشويش الحقيقي" else "قوة الإشارة",
                    value = if (scanSource == SpectrumScanSource.REMOTE_DEVICE) {
                        remoteNoiseFloor?.noiseFloorDbm?.let { "$it dBm" } ?: "--"
                    } else {
                        if (currentConnection.isConnected) "${currentConnection.rssiDbm} dBm" else "--"
                    },
                    modifier = Modifier.weight(0.85f)
                )
                NoiseMetricTile(
                    label = "أفضل توصية",
                    value = when {
                        recReady && recommendation != null && recommendation.action == RecommendationAction.STAY_ON_CURRENT ->
                            "ابقَ على CH ${recommendation.recommendedChannel} ✓"
                        recReady && recommendation != null ->
                            "CH ${recommendation.recommendedChannel} (${recommendation.topRecommendedChannels.firstOrNull()?.starRating ?: "-"}★)"
                        recommendation != null -> "غير مكتمل"
                        else -> "--"
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Quick Actions Footer: 1-Tap Apply Best Channel + Channel History / Rollback
            if (canApplyOrManageHistory && (recReady || historyCount > 0)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (recReady && recommendation != null && recommendation.action == RecommendationAction.SWITCH_RECOMMENDED) {
                        Button(
                            onClick = {
                                onQuickApplyRecommended(
                                    recommendation.recommendedChannel,
                                    recommendation.recommendedFrequencyMhz
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SemanticIncomeGreen,
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_hero_quick_apply")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "تطبيق الأفضل CH ${recommendation.recommendedChannel}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else if (recReady && recommendation != null && recommendation.action == RecommendationAction.STAY_ON_CURRENT) {
                        Surface(
                            color = SemanticIncomeGreen.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("badge_hero_stay_on_current")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "القناة الحالية مستقرة",
                                    tint = SemanticIncomeGreen,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "ابقَ على CH ${recommendation.recommendedChannel} (مستقرة ✓)",
                                    color = SemanticIncomeGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (latestRollbackCandidate != null) {
                        OutlinedButton(
                            onClick = { onRequestQuickRollback(latestRollbackCandidate) },
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.75f)),
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("btn_hero_safe_rollback")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = "تراجع آمن",
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "تراجع CH ${latestRollbackCandidate.previousChannel}",
                                color = Color(0xFFF59E0B),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenHistory,
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .testTag("btn_open_channel_history")
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "سجل القنوات",
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        if (historyCount > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "$historyCount",
                                color = BrandCyanPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Smart Source Switcher placed inside WifiSpectrumScreen:
 * Toggles seamlessly between Local Phone Wi-Fi Scan and Remote Network Device Spectrum Scan.
 */
@Composable
fun SpectrumSourceSwitcherCard(
    selectedSource: SpectrumScanSource,
    canUseRemoteSpectrum: Boolean,
    onSelectSource: (SpectrumScanSource) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!canUseRemoteSpectrum) return

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_spectrum_source_switcher"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.28f))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SourceOptionPill(
                    label = SpectrumScanSource.LOCAL_PHONE.labelAr,
                    icon = Icons.Default.PhoneAndroid,
                    selected = selectedSource == SpectrumScanSource.LOCAL_PHONE,
                    onClick = { onSelectSource(SpectrumScanSource.LOCAL_PHONE) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("source_pill_local_phone")
                )
                SourceOptionPill(
                    label = SpectrumScanSource.REMOTE_DEVICE.labelAr,
                    icon = Icons.Default.CellTower,
                    selected = selectedSource == SpectrumScanSource.REMOTE_DEVICE,
                    onClick = { onSelectSource(SpectrumScanSource.REMOTE_DEVICE) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("source_pill_remote_device")
                )
            }
        }
    }
}

@Composable
private fun SourceOptionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (selected) BrandCyanPrimary else TextSecondaryDark
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) BrandCyanPrimary.copy(alpha = 0.18f) else CyberDarkSurface,
        border = BorderStroke(1.dp, if (selected) BrandCyanPrimary else CyberBorder),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) TextPrimaryDark else TextSecondaryDark,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun vendorShortLabel(vendor: DeviceVendorProtocol): String = when (vendor) {
    DeviceVendorProtocol.MIKROTIK_ROUTEROS -> "MikroTik"
    DeviceVendorProtocol.OPENWRT_KASDA -> "OpenWrt"
    DeviceVendorProtocol.UBIQUITI_AIROS -> "Ubiquiti"
    DeviceVendorProtocol.GENERIC_WEB -> "Web"
}

/**
 * Remote Device Selector & Scan Control Card for MikroTik, OpenWrt (Kasda/360/Xiaomi), and Ubiquiti airOS.
 * Features:
 * - Pinned active device spotlight at the top (no scrolling required to see active device)
 * - Fast inline search (name, partial IP like "88", model, tower location)
 * - Compact vendor filter pills (الكل / MikroTik / OpenWrt / Ubiquiti)
 * - Numeric IPv4 default sorting + flexible sort selector (IP ↑ / IP ↓ / الاسم / النظام)
 * - Full searchable & sortable ModalBottomSheet for large networks
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteDeviceSelectorCard(
    targets: List<RemoteScanTarget>,
    selectedTarget: RemoteScanTarget?,
    selectedBand: WifiBand,
    isScanning: Boolean,
    errorMessage: String?,
    onSelectTarget: (RemoteScanTarget) -> Unit,
    onRefreshTargets: () -> Unit,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
    modifier: Modifier = Modifier,
    allTargetsCount: Int = targets.size,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    selectedVendorFilter: DeviceVendorProtocol? = null,
    onVendorFilterChange: (DeviceVendorProtocol?) -> Unit = {},
    sortOption: DeviceSortOption = DeviceSortOption.IP_ASC,
    onSortOptionChange: (DeviceSortOption) -> Unit = {},
    onClearFilters: () -> Unit = {},
    onEditTarget: ((RemoteScanTarget) -> Unit)? = null,
    onRequestDeepScan: (() -> Unit)? = null
) {
    var showSortMenu by remember { mutableStateOf(false) }
    var showPickerSheet by remember { mutableStateOf(false) }

    val hasActiveFilters = searchQuery.isNotBlank() || selectedVendorFilter != null

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_remote_device_selector"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Radar,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "فحص الطيف والتشويش عن بُعد",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "MikroTik • OpenWrt (Kasda/360/Xiaomi) • Ubiquiti airOS",
                            color = TextSecondaryDark,
                            fontSize = 10.sp
                        )
                    }
                }

                Surface(
                    color = SemanticIncomeGreen.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "حماية RFC1918",
                            tint = SemanticIncomeGreen,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "LAN آمن",
                            color = SemanticIncomeGreen,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (allTargetsCount == 0) {
                Surface(
                    color = CyberDarkSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "لا توجد أجهزة لاسلكية محفوظة أو راوتر رئيسي متصل بعد.",
                            color = TextPrimaryDark,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "أضف أجهزتك من تبويب (الشبكة والأجهزة) أو اربط الراوتر الرئيسي لبدء فحص الطيف عن بُعد.",
                            color = TextSecondaryDark,
                            fontSize = 11.sp
                        )
                        OutlinedButton(
                            onClick = onRefreshTargets,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("تحديث قائمة الأجهزة", fontSize = 11.sp)
                        }
                    }
                }
            } else {
                // 1. Pinned Selected Target Spotlight (Always visible at top without scrolling)
                selectedTarget?.let { active ->
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = BrandCyanPrimary.copy(alpha = 0.13f),
                        border = BorderStroke(1.2.dp, BrandCyanPrimary.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPickerSheet = true }
                            .testTag("card_selected_remote_target_spotlight")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(BrandCyanPrimary.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (active.isMainRouterProfile) Icons.Default.Router else Icons.Default.CellTower,
                                        contentDescription = "الجهاز المحدد حالياً",
                                        tint = BrandCyanPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "المحدد:",
                                            color = BrandCyanPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = active.displayName,
                                            color = TextPrimaryDark,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = active.ipAddress,
                                                color = BrandCyanPrimary,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                        }
                                        Text(
                                            text = "• ${vendorShortLabel(active.vendor)}",
                                            color = TextSecondaryDark,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        val extra = listOf(active.towerLocation, active.model)
                                            .firstOrNull { it.isNotBlank() && it != active.displayName }
                                        if (!extra.isNullOrBlank()) {
                                            Text(
                                                text = "• $extra",
                                                color = TextMutedDark,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (active.hasStoredPassword) {
                                            Icon(
                                                imageVector = Icons.Default.Lock,
                                                contentDescription = "بيانات مشفرة",
                                                tint = SemanticIncomeGreen,
                                                modifier = Modifier.size(11.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (onEditTarget != null && active.sourceDevice != null) {
                                    Surface(
                                        color = CyberDarkSurface,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, CyberBorder),
                                        modifier = Modifier
                                            .heightIn(min = 40.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onEditTarget(active) }
                                            .testTag("btn_edit_selected_remote_target")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "تعديل سريع للجهاز المحدد",
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "تعديل",
                                                color = TextPrimaryDark,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    color = CyberDarkSurface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showPickerSheet = true }
                                        .testTag("btn_open_remote_target_picker_sheet")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.List,
                                            contentDescription = "عرض كل الأجهزة والبحث",
                                            tint = BrandCyanPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "تغيير ($allTargetsCount)",
                                            color = BrandCyanPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Fast Inline Search + Sort Dropdown Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_remote_target_search"),
                        placeholder = {
                            Text(
                                text = "ابحث بالاسم أو IP مثل 88 أو الموديل أو البرج",
                                color = TextMutedDark,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "بحث الأجهزة",
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchQueryChange("") },
                                    modifier = Modifier.testTag("btn_clear_remote_target_search")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "مسح البحث",
                                        tint = TextMutedDark,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = CyberDarkSurface,
                            unfocusedContainerColor = CyberDarkSurface,
                            focusedBorderColor = BrandCyanPrimary,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        )
                    )

                    Box {
                        Surface(
                            color = CyberDarkSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { showSortMenu = true }
                                .testTag("btn_remote_target_sort")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SwapVert,
                                    contentDescription = "فرز الأجهزة",
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = sortOption.shortLabelAr,
                                    color = TextPrimaryDark,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = TextSecondaryDark,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            containerColor = CyberDarkCardElevated
                        ) {
                            DeviceSortOption.entries.forEach { option ->
                                val active = option == sortOption
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.labelAr,
                                            color = if (active) BrandCyanPrimary else TextPrimaryDark,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 12.sp
                                        )
                                    },
                                    trailingIcon = {
                                        if (active) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    },
                                    onClick = {
                                        onSortOptionChange(option)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                // 3. Compact Vendor Quick Filter Pills
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item(key = "vendor_all") {
                        CompactFilterPill(
                            label = if (hasActiveFilters) "الكل (${targets.size}/$allTargetsCount)" else "الكل ($allTargetsCount)",
                            selected = selectedVendorFilter == null,
                            onClick = { onVendorFilterChange(null) },
                            testTagName = "filter_remote_vendor_all"
                        )
                    }
                    item(key = "vendor_mikrotik") {
                        CompactFilterPill(
                            label = "MikroTik",
                            selected = selectedVendorFilter == DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                            onClick = { onVendorFilterChange(DeviceVendorProtocol.MIKROTIK_ROUTEROS) },
                            testTagName = "filter_remote_vendor_mikrotik"
                        )
                    }
                    item(key = "vendor_openwrt") {
                        CompactFilterPill(
                            label = "OpenWrt",
                            selected = selectedVendorFilter == DeviceVendorProtocol.OPENWRT_KASDA,
                            onClick = { onVendorFilterChange(DeviceVendorProtocol.OPENWRT_KASDA) },
                            testTagName = "filter_remote_vendor_openwrt"
                        )
                    }
                    item(key = "vendor_ubiquiti") {
                        CompactFilterPill(
                            label = "Ubiquiti",
                            selected = selectedVendorFilter == DeviceVendorProtocol.UBIQUITI_AIROS,
                            onClick = { onVendorFilterChange(DeviceVendorProtocol.UBIQUITI_AIROS) },
                            testTagName = "filter_remote_vendor_ubiquiti"
                        )
                    }
                }

                // 4. Numeric-IP-Sorted Device Strip
                if (targets.isEmpty()) {
                    Surface(
                        color = CyberDarkSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "لا توجد أجهزة مطابقة لـ \"$searchQuery\"",
                                color = TextSecondaryDark,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onClearFilters,
                                modifier = Modifier.testTag("btn_reset_remote_filters")
                            ) {
                                Text("عرض الكل", color = BrandCyanPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(targets, key = { index, item -> safeLazyKey(item.id, index) }) { _, target ->
                            val isSelected = selectedTarget?.id == target.id
                            val vendorBadge = vendorShortLabel(target.vendor)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.2f) else CyberDarkSurface,
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) BrandCyanPrimary else CyberBorder
                                ),
                                modifier = Modifier
                                    .clickable { onSelectTarget(target) }
                                    .testTag("remote_target_${target.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (target.isMainRouterProfile) Icons.Default.Router else Icons.Default.CellTower,
                                            contentDescription = null,
                                            tint = if (isSelected) BrandCyanPrimary else TextSecondaryDark,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = target.displayName,
                                            color = if (isSelected) TextPrimaryDark else TextSecondaryDark,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(
                                                text = target.ipAddress.ifBlank { "بدون IP" },
                                                color = if (isSelected) BrandCyanPrimary else TextPrimaryDark,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Text(
                                            text = "• $vendorBadge",
                                            color = BrandCyanPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        if (target.hasStoredPassword) {
                                            Icon(
                                                imageVector = Icons.Default.Lock,
                                                contentDescription = "بيانات مشفرة",
                                                tint = SemanticIncomeGreen,
                                                modifier = Modifier.size(11.dp)
                                            )
                                        }
                                    }
                                    val subMeta = listOf(target.towerLocation, target.model)
                                        .filter { it.isNotBlank() && it != target.displayName }
                                        .joinToString(" • ")
                                    if (subMeta.isNotBlank()) {
                                        Text(
                                            text = subMeta,
                                            color = TextMutedDark,
                                            fontSize = 9.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Action Row: Start Scan or Cancel
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onStartScan,
                        enabled = selectedTarget != null && !isScanning,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_start_remote_spectrum_scan")
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                color = Color.Black,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "جاري فحص ${selectedBand.title} عن بُعد...",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "بدء الفحص عن بُعد (${selectedBand.title})",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }

                    if (isScanning) {
                        OutlinedButton(
                            onClick = onCancelScan,
                            border = BorderStroke(1.dp, SemanticExpenseRed),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_cancel_remote_spectrum_scan")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cancel,
                                contentDescription = "إلغاء الفحص",
                                tint = SemanticExpenseRed,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("إلغاء", color = SemanticExpenseRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Explicit Disruptive Deep Scan Trigger (Decision 3: never runs automatically)
                if (onRequestDeepScan != null) {
                    OutlinedButton(
                        onClick = onRequestDeepScan,
                        enabled = selectedTarget != null && !isScanning,
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.78f)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_request_deep_disruptive_scan")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "مسح عميق للترددات",
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "مسح عميق للترددات (قد يفصل ~5–8 ث)",
                            color = Color(0xFFF59E0B),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("banner_remote_spectrum_error")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "خطأ فحص عن بعد",
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = errorMessage,
                            color = SemanticExpenseRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    if (showPickerSheet) {
        RemoteTargetPickerBottomSheet(
            targets = targets,
            allTargetsCount = allTargetsCount,
            selectedTarget = selectedTarget,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            selectedVendorFilter = selectedVendorFilter,
            onVendorFilterChange = onVendorFilterChange,
            sortOption = sortOption,
            onSortOptionChange = onSortOptionChange,
            onClearFilters = onClearFilters,
            onSelectTarget = { chosen ->
                onSelectTarget(chosen)
                showPickerSheet = false
            },
            onEditTarget = onEditTarget?.let { editCb ->
                { chosen ->
                    showPickerSheet = false
                    editCb(chosen)
                }
            },
            onDismiss = { showPickerSheet = false }
        )
    }
}

@Composable
internal fun CompactFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTagName: String
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) BrandCyanPrimary.copy(alpha = 0.2f) else CyberDarkSurface,
        border = BorderStroke(
            width = if (selected) 1.2.dp else 1.dp,
            color = if (selected) BrandCyanPrimary else CyberBorder
        ),
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clickable(onClick = onClick)
            .testTag(testTagName)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) BrandCyanPrimary else TextSecondaryDark,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteTargetPickerBottomSheet(
    targets: List<RemoteScanTarget>,
    allTargetsCount: Int,
    selectedTarget: RemoteScanTarget?,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedVendorFilter: DeviceVendorProtocol?,
    onVendorFilterChange: (DeviceVendorProtocol?) -> Unit,
    sortOption: DeviceSortOption,
    onSortOptionChange: (DeviceSortOption) -> Unit,
    onClearFilters: () -> Unit,
    onSelectTarget: (RemoteScanTarget) -> Unit,
    onEditTarget: ((RemoteScanTarget) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkCardElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "اختيار جهاز الفحص عن بُعد",
                        color = TextPrimaryDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "مرتب رقمياً حسب الـ IP (${targets.size} من $allTargetsCount جهاز)",
                        color = TextSecondaryDark,
                        fontSize = 11.sp
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = TextSecondaryDark)
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_input_remote_target_search"),
                placeholder = {
                    Text(
                        text = "ابحث بالاسم، IP (مثل 88 أو 120)، الموديل، أو موقع البرج",
                        color = TextMutedDark,
                        fontSize = 12.sp
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "مسح", tint = TextMutedDark, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CyberDarkSurface,
                    unfocusedContainerColor = CyberDarkSurface,
                    focusedBorderColor = BrandCyanPrimary,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark
                )
            )

            // Sort options strip
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(DeviceSortOption.entries, key = { it.name }) { opt ->
                    CompactFilterPill(
                        label = opt.shortLabelAr,
                        selected = opt == sortOption,
                        onClick = { onSortOptionChange(opt) },
                        testTagName = "sheet_sort_${opt.name.lowercase()}"
                    )
                }
            }

            // Vendor filter strip
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item(key = "sheet_all") {
                    CompactFilterPill(
                        label = "الكل",
                        selected = selectedVendorFilter == null,
                        onClick = { onVendorFilterChange(null) },
                        testTagName = "sheet_vendor_all"
                    )
                }
                item(key = "sheet_mikrotik") {
                    CompactFilterPill(
                        label = "MikroTik",
                        selected = selectedVendorFilter == DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                        onClick = { onVendorFilterChange(DeviceVendorProtocol.MIKROTIK_ROUTEROS) },
                        testTagName = "sheet_vendor_mikrotik"
                    )
                }
                item(key = "sheet_openwrt") {
                    CompactFilterPill(
                        label = "OpenWrt",
                        selected = selectedVendorFilter == DeviceVendorProtocol.OPENWRT_KASDA,
                        onClick = { onVendorFilterChange(DeviceVendorProtocol.OPENWRT_KASDA) },
                        testTagName = "sheet_vendor_openwrt"
                    )
                }
                item(key = "sheet_ubiquiti") {
                    CompactFilterPill(
                        label = "Ubiquiti",
                        selected = selectedVendorFilter == DeviceVendorProtocol.UBIQUITI_AIROS,
                        onClick = { onVendorFilterChange(DeviceVendorProtocol.UBIQUITI_AIROS) },
                        testTagName = "sheet_vendor_ubiquiti"
                    )
                }
            }

            if (targets.isEmpty()) {
                Surface(
                    color = CyberDarkSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("لا توجد أجهزة مطابقة للبحث الحالي", color = TextSecondaryDark, fontSize = 12.sp)
                        OutlinedButton(onClick = onClearFilters) {
                            Text("مسح الفلتر", color = BrandCyanPrimary, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    itemsIndexed(targets, key = { index, item -> safeLazyKey(item.id, index) }) { _, target ->
                        val isSelected = selectedTarget?.id == target.id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.16f) else CyberDarkSurface,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) BrandCyanPrimary else CyberBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable { onSelectTarget(target) }
                                .testTag("sheet_remote_target_${target.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = if (target.isMainRouterProfile) Icons.Default.Router else Icons.Default.CellTower,
                                        contentDescription = null,
                                        tint = if (isSelected) BrandCyanPrimary else TextSecondaryDark,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = target.displayName,
                                            color = TextPrimaryDark,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                                Text(
                                                    text = target.ipAddress.ifBlank { "بدون IP" },
                                                    color = BrandCyanPrimary,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp
                                                )
                                            }
                                            Text(
                                                text = "• ${vendorShortLabel(target.vendor)}",
                                                color = TextSecondaryDark,
                                                fontSize = 11.sp
                                            )
                                        }
                                        val details = listOf(target.towerLocation, target.model)
                                            .filter { it.isNotBlank() && it != target.displayName }
                                            .joinToString(" • ")
                                        if (details.isNotBlank()) {
                                            Text(
                                                text = details,
                                                color = TextMutedDark,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (target.hasStoredPassword) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = "بيانات مشفرة",
                                            tint = SemanticIncomeGreen,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    if (onEditTarget != null && target.sourceDevice != null) {
                                        IconButton(
                                            onClick = { onEditTarget(target) },
                                            modifier = Modifier
                                                .size(40.dp)
                                                .testTag("btn_sheet_edit_target_${target.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "تعديل سريع للجهاز",
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "محدد حالياً",
                                            tint = BrandCyanPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dedicated Real Noise Floor Card rendered directly above the Spectrum Graph / Channel Rating
 * whenever Remote Device Scan telemetry is active.
 */
@Composable
fun RemoteNoiseFloorCard(
    snapshot: RemoteNoiseFloorSnapshot,
    modifier: Modifier = Modifier
) {
    val qualityColor = when (snapshot.quality) {
        NoiseFloorQuality.EXCELLENT -> SemanticIncomeGreen
        NoiseFloorQuality.GOOD -> BrandCyanPrimary
        NoiseFloorQuality.MODERATE -> Color(0xFFF59E0B)
        NoiseFloorQuality.NOISY -> SemanticExpenseRed
        NoiseFloorQuality.UNKNOWN -> TextSecondaryDark
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_remote_noise_floor"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.2.dp, qualityColor.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(qualityColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "مستوى التشويش الحقيقي",
                            tint = qualityColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "مستوى التشويش الحقيقي (Noise Floor)",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "${snapshot.deviceName} • ${snapshot.interfaceName}",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = snapshot.noiseFloorDbm?.let { "$it dBm" } ?: "-- dBm",
                        color = qualityColor,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        modifier = Modifier.testTag("text_noise_floor_value")
                    )
                    Text(
                        text = snapshot.quality.labelAr,
                        color = qualityColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Metric Chips Row (Frequency/Channel, Bandwidth, CCQ/Utilization)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NoiseMetricTile(
                    label = "القناة الحالية",
                    value = buildString {
                        val ch = snapshot.currentChannel
                        val freq = snapshot.currentFrequencyMhz
                        if (ch != null) append("CH $ch")
                        if (freq != null) {
                            if (isNotEmpty()) append(" · ")
                            append("${freq}MHz")
                        }
                        if (isEmpty()) append("--")
                    },
                    modifier = Modifier.weight(1f)
                )
                NoiseMetricTile(
                    label = "عرض النطاق",
                    value = snapshot.channelWidthMhz?.let { "$it MHz" } ?: "--",
                    modifier = Modifier.weight(0.75f)
                )
                NoiseMetricTile(
                    label = if (snapshot.channelUtilizationPercent != null) "إشغال التردد" else "جودة البث CCQ",
                    value = when {
                        snapshot.channelUtilizationPercent != null -> "${snapshot.channelUtilizationPercent}%"
                        snapshot.txCcqPercent != null -> "${snapshot.txCcqPercent}%"
                        else -> "--"
                    },
                    modifier = Modifier.weight(0.85f)
                )
            }

            // Extra Radio Hardware Metadata Row (Connected Stations, Avg Signal, Stack/Version, Country)
            if (snapshot.connectedStationCount != null || snapshot.avgStationSignalDbm != null ||
                !snapshot.routerOsStack?.labelAr.isNullOrBlank() || !snapshot.countryCode.isNullOrBlank()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (snapshot.connectedStationCount != null) {
                        NoiseMetricTile(
                            label = "العملاء المتصلون",
                            value = "${snapshot.connectedStationCount}" +
                                (snapshot.avgStationSignalDbm?.let { " (${it}dBm)" } ?: ""),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (!snapshot.countryCode.isNullOrBlank()) {
                        NoiseMetricTile(
                            label = "الدولة التنظيمية",
                            value = snapshot.countryCode,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (snapshot.routerOsStack != null) {
                        NoiseMetricTile(
                            label = "حزمة الراديو",
                            value = buildString {
                                append(snapshot.routerOsStack.name.replace("_", " "))
                                if (!snapshot.routerOsVersion.isNullOrBlank()) {
                                    append(" v")
                                    append(snapshot.routerOsVersion)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Stream / !trap Error Alert when hardware scan reported an explicit error
            if (!snapshot.streamTrapError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("banner_stream_trap_error")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "خطأ استجابة الجهاز",
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "رسالة الجهاز (!trap): ${snapshot.streamTrapError}",
                            color = SemanticExpenseRed,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Transport Path & Passive Safety Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lan,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "${snapshot.transportPath.labelAr} • ${snapshot.scanIntensity.labelAr}",
                        color = BrandCyanPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (snapshot.statusNoteArabic.isNotBlank()) {
                    Text(
                        text = snapshot.statusNoteArabic,
                        color = TextMutedDark,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun NoiseMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = CyberDarkSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CyberBorder),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                color = TextMutedDark,
                fontSize = 9.sp,
                maxLines = 1
            )
            Text(
                text = value,
                color = TextPrimaryDark,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Modal bottom sheet presenting the chronological log of applied channel changes
 * with per-record safe rollback actions for eligible records.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelChangeHistorySheet(
    records: List<ChannelChangeRecord>,
    onDismiss: () -> Unit,
    onRequestRollback: (ChannelChangeRecord) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dateFormatter = remember {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkSurface,
        contentColor = TextPrimaryDark
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 18.dp)
                    .testTag("sheet_channel_change_history"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "سجل تغييرات القنوات والتراجع الآمن",
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "${records.size} عملية مسجلة محلياً (بدون حفظ أي كلمات مرور)",
                                color = TextSecondaryDark,
                                fontSize = 11.sp
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = TextSecondaryDark
                        )
                    }
                }

                HorizontalDivider(color = CyberBorder)

                if (records.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = BrandCyanPrimary.copy(alpha = 0.6f),
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = "لا توجد تغييرات قنوات مسجلة بعد",
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "عند تطبيق قناة جديدة على أي جهاز برج أو سيكتور سيظهر هنا سجل التغيير مع إمكانية التراجع الفوري للقناة السابقة.",
                                color = TextSecondaryDark,
                                fontSize = 11.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 440.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(records, key = { index, item -> safeLazyKey(item.id, index) }) { _, rec ->
                            val isRolledBack = !rec.rolledBackByRecordId.isNullOrBlank()
                            val badgeColor = when {
                                rec.isRollback -> Color(0xFFF59E0B)
                                isRolledBack -> TextMutedDark
                                else -> SemanticIncomeGreen
                            }
                            val badgeLabel = when {
                                rec.isRollback -> "عملية تراجع"
                                isRolledBack -> "تم التراجع عنها"
                                else -> "تغيير مطبق"
                            }

                            Card(
                                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("card_history_record_${rec.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = rec.deviceName.ifBlank { rec.deviceIp },
                                                color = TextPrimaryDark,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = buildString {
                                                    append(rec.deviceIp)
                                                    append(" • ")
                                                    append(rec.vendor.labelArabic)
                                                    if (rec.interfaceName.isNotBlank()) {
                                                        append(" • ")
                                                        append(rec.interfaceName)
                                                    }
                                                },
                                                color = TextSecondaryDark,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = badgeColor.copy(alpha = 0.16f),
                                            border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = badgeLabel,
                                                color = badgeColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val prevText = rec.previousChannel?.let { "CH $it" } ?: "--"
                                        Text(
                                            text = "$prevText ➔ CH ${rec.newChannel} (${rec.newFrequencyMhz} MHz • ${rec.channelWidthMhz}MHz)",
                                            color = BrandCyanPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                        Text(
                                            text = dateFormatter.format(Date(rec.timestampEpochMs)),
                                            color = TextMutedDark,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }

                                    if (rec.statusMessage.isNotBlank()) {
                                        Text(
                                            text = rec.statusMessage,
                                            color = TextSecondaryDark,
                                            fontSize = 10.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (rec.canRollback) {
                                        OutlinedButton(
                                            onClick = { onRequestRollback(rec) },
                                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.8f)),
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 38.dp)
                                                .testTag("btn_history_rollback_${rec.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                                contentDescription = null,
                                                tint = Color(0xFFF59E0B),
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "تراجع آمن إلى القناة السابقة CH ${rec.previousChannel} (${rec.previousFrequencyMhz} MHz)",
                                                color = Color(0xFFF59E0B),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Confirmation modal shown before executing any remote channel rollback,
 * displaying PrivateIpGuard verification and optional DFS radar warning.
 */
@Composable
fun SafeRollbackConfirmDialog(
    record: ChannelChangeRecord,
    onConfirmRollback: () -> Unit,
    onDismiss: () -> Unit
) {
    val isPrivateIp = remember(record.deviceIp) {
        PrivateIpGuard.isPrivateRfc1918Ipv4(record.deviceIp)
    }
    val prevChannel = record.previousChannel ?: 0
    val prevFreq = record.previousFrequencyMhz ?: 0
    val isTargetDfs = WifiFrequencyHelper.getBandForChannel(prevChannel) == WifiBand.BAND_5_GHZ &&
        WifiFrequencyHelper.isDfsChannel(prevChannel)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Undo,
                    contentDescription = null,
                    tint = Color(0xFFF59E0B),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "تأكيد التراجع الآمن للقناة السابقة",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "سيتم إعادة (${record.deviceName} - ${record.deviceIp}) من القناة الحالية CH ${record.newChannel} إلى القناة السابقة CH $prevChannel ($prevFreq MHz).",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 18.sp
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isPrivateIp) SemanticIncomeGreen.copy(alpha = 0.12f) else SemanticExpenseRed.copy(alpha = 0.15f),
                    border = BorderStroke(
                        1.dp,
                        if (isPrivateIp) SemanticIncomeGreen.copy(alpha = 0.5f) else SemanticExpenseRed
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isPrivateIp) Icons.Default.Shield else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (isPrivateIp) SemanticIncomeGreen else SemanticExpenseRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isPrivateIp) {
                                "تم التحقق عبر PrivateIpGuard: العنوان ضمن شبكة LAN الخاصة (RFC1918)."
                            } else {
                                "تحذير أمني: العنوان ${record.deviceIp} خارج نطاق الشبكة الخاصة وسيُرفض تنفيذ التراجع."
                            },
                            color = if (isPrivateIp) SemanticIncomeGreen else SemanticExpenseRed,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (isTargetDfs) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = null,
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "تنبيه DFS: القناة السابقة CH $prevChannel تتطلب فحص رادار (CAC) لمدة 60 ثانية قد ينقطع فيها البث مؤقتاً.",
                                color = Color(0xFFF59E0B),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Text(
                    text = "تنبيه: سيتم إعادة تشغيل واجهة الوايرلس لـ 5 ثوانٍ عند التراجع.",
                    color = TextSecondaryDark,
                    fontSize = 11.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmRollback,
                enabled = isPrivateIp,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color.Black
                ),
                modifier = Modifier.testTag("btn_confirm_safe_rollback")
            ) {
                Text("تأكيد التراجع الآن", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = Color.LightGray)
            }
        }
    )
}

/**
 * Transparent data-provenance strip shown above spectrum tabs (C2, C4, L4, M4):
 * displays scan source, mode (SAFE_PASSIVE / DEEP_DISRUPTIVE), regulatory domain & DFS rule,
 * snapshot age/TTL expiry, evaluation readiness, and explicit RouterOS `!trap` errors.
 */
@Composable
fun SpectrumProvenanceBanner(
    scanSource: SpectrumScanSource,
    scanIntensity: RemoteScanIntensity,
    readiness: EvaluationReadiness,
    regulatoryResolution: RegulatoryResolution,
    remoteNoiseFloor: RemoteNoiseFloorSnapshot?,
    snapshotAgeSeconds: Long,
    isSnapshotExpired: Boolean,
    modifier: Modifier = Modifier
) {
    val readinessColor = when (readiness) {
        EvaluationReadiness.READY_FULL_SCAN -> SemanticIncomeGreen
        EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY -> Color(0xFFF59E0B)
        EvaluationReadiness.INSUFFICIENT_DATA -> Color(0xFFFFB300)
        EvaluationReadiness.ERROR -> SemanticExpenseRed
    }
    val hasTrap = !remoteNoiseFloor?.streamTrapError.isNullOrBlank()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberDarkSurface,
        border = BorderStroke(
            1.dp,
            if (hasTrap) SemanticExpenseRed.copy(alpha = 0.7f) else readinessColor.copy(alpha = 0.42f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("banner_spectrum_provenance")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = readiness.labelAr,
                    color = readinessColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (snapshotAgeSeconds > 0L) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isSnapshotExpired) SemanticExpenseRed.copy(alpha = 0.16f) else CyberDarkCardElevated,
                        border = BorderStroke(
                            0.7.dp,
                            if (isSnapshotExpired) SemanticExpenseRed.copy(alpha = 0.7f) else CyberBorder
                        )
                    ) {
                        Text(
                            text = if (isSnapshotExpired) "لقطة قديمة (${snapshotAgeSeconds}ث)" else "منذ ${snapshotAgeSeconds}ث",
                            color = if (isSnapshotExpired) SemanticExpenseRed else TextSecondaryDark,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append(scanSource.labelAr)
                        if (scanSource == SpectrumScanSource.REMOTE_DEVICE) {
                            append(" • ")
                            append(if (scanIntensity == RemoteScanIntensity.DEEP_DISRUPTIVE) "مسح عميق" else "سلبي آمن")
                        }
                    },
                    color = TextSecondaryDark,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (regulatoryResolution.isSuperchannelWarning) {
                        Color(0xFFF59E0B).copy(alpha = 0.16f)
                    } else {
                        BrandCyanPrimary.copy(alpha = 0.13f)
                    },
                    border = BorderStroke(
                        0.7.dp,
                        if (regulatoryResolution.isSuperchannelWarning) {
                            Color(0xFFF59E0B).copy(alpha = 0.65f)
                        } else {
                            BrandCyanPrimary.copy(alpha = 0.45f)
                        }
                    )
                ) {
                    Text(
                        text = regulatoryResolution.shortBadgeAr,
                        color = if (regulatoryResolution.isSuperchannelWarning) Color(0xFFF59E0B) else BrandCyanPrimary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (hasTrap) {
                Text(
                    text = "تنبيه خطأ من الجهاز: ${remoteNoiseFloor?.streamTrapError}",
                    color = SemanticExpenseRed,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Regulatory Domain Selector row (Decision 2: AUTO_FROM_ROUTER, FCC_US, ETSI, SUPERCHANNEL, countries).
 */
@Composable
fun RegulatoryDomainSelectorRow(
    selectedPreference: RegulatoryDomainPreference,
    resolution: RegulatoryResolution,
    onSelectPreference: (RegulatoryDomainPreference) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("section_regulatory_domain_selector"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "النطاق التنظيمي وقواعد DFS:",
                color = TextSecondaryDark,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = resolution.sourceLabelAr,
                color = if (resolution.isSuperchannelWarning) Color(0xFFF59E0B) else BrandCyanPrimary,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(RegulatoryDomainPreference.entries, key = { it.name }) { pref ->
                val isSelected = selectedPreference == pref
                CompactFilterPill(
                    label = pref.labelAr,
                    selected = isSelected,
                    onClick = { onSelectPreference(pref) },
                    testTagName = "chip_reg_${pref.name.lowercase()}"
                )
            }
        }
        if (resolution.isSuperchannelWarning) {
            Text(
                text = "تحذير: Superchannel يتجاوز القنوات القياسية (2312–2732 / 4920–6100 MHz). تحقق من قانونية التردد وتوافق أجهزة العملاء.",
                color = Color(0xFFF59E0B),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/**
 * Strict confirmation gate before executing a disruptive active radio scan (Decision 3).
 * Requires typing exact word "أوافق" before unlocking execution.
 */
@Composable
fun DisruptiveSpectrumScanConfirmDialog(
    targetName: String,
    interfaceName: String,
    vendor: DeviceVendorProtocol,
    initialIncludeNeighborScan: Boolean,
    initialIncludeSpectralScan: Boolean,
    onConfirm: (includeNeighborScan: Boolean, includeSpectralScan: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var confirmInput by remember { mutableStateOf("") }
    var includeNeighborScan by remember { mutableStateOf(initialIncludeNeighborScan) }
    var includeSpectralScan by remember { mutableStateOf(initialIncludeSpectralScan) }
    val isConfirmedText = confirmInput.trim() == "أوافق"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = Color(0xFFF59E0B),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "تأكيد المسح العميق للترددات",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.6f))
                ) {
                    Text(
                        text = "تحذير: سيؤدي المسح العميق على ($targetName" +
                            (if (interfaceName.isNotBlank()) " • واجهة $interfaceName" else "") +
                            ") إلى فصل مؤقت للمشتركين (~5–8 ثوانٍ). إذا كان اتصالك الإداري يمر عبر نفس الواجهة اللاسلكية فقد ينقطع لحظياً.",
                        color = Color(0xFFFFD54F),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (vendor == DeviceVendorProtocol.MIKROTIK_ROUTEROS) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { includeNeighborScan = !includeNeighborScan }
                            .testTag("toggle_include_neighbor_scan")
                    ) {
                        Checkbox(
                            checked = includeNeighborScan,
                            onCheckedChange = { includeNeighborScan = it },
                            colors = CheckboxDefaults.colors(checkedColor = BrandCyanPrimary)
                        )
                        Text(
                            text = "تضمين مسح الشبكات المجاورة (scan)",
                            color = TextPrimaryDark,
                            fontSize = 11.sp
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { includeSpectralScan = !includeSpectralScan }
                            .testTag("toggle_include_spectral_scan")
                    ) {
                        Checkbox(
                            checked = includeSpectralScan,
                            onCheckedChange = { includeSpectralScan = it },
                            colors = CheckboxDefaults.colors(checkedColor = SemanticIncomeGreen)
                        )
                        Text(
                            text = "محاولة المسح الطيفي الحقيقي (spectral-scan لبطاقات Atheros)",
                            color = TextPrimaryDark,
                            fontSize = 11.sp
                        )
                    }
                }

                Text(
                    text = "للمتابعة اكتب كلمة (أوافق) في الحقل أدناه:",
                    color = TextSecondaryDark,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = confirmInput,
                    onValueChange = { confirmInput = it },
                    placeholder = { Text("أوافق", fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(9.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (isConfirmedText) SemanticIncomeGreen else Color(0xFFF59E0B),
                        unfocusedBorderColor = CyberBorder,
                        focusedContainerColor = CyberDarkCardElevated,
                        unfocusedContainerColor = CyberDarkCardElevated
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_confirm_disruptive_scan")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(includeNeighborScan, includeSpectralScan) },
                enabled = isConfirmedText,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_disruptive_scan")
            ) {
                Text("تنفيذ المسح العميق", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("إلغاء", color = Color.LightGray)
            }
        }
    )
}


