package com.example.ui.wifi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.DeviceVendorProtocol
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.NoiseFloorQuality
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.data.wifi.remote.SpectrumScanSource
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

/**
 * Remote Device Selector & Scan Control Card for MikroTik, OpenWrt (Kasda/360/Xiaomi), and Ubiquiti airOS.
 */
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
    modifier: Modifier = Modifier
) {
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

            if (targets.isEmpty()) {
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
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("تحديث قائمة الأجهزة", fontSize = 11.sp)
                        }
                    }
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(targets, key = { it.id }) { target ->
                        val isSelected = selectedTarget?.id == target.id
                        val vendorBadge = when (target.vendor) {
                            DeviceVendorProtocol.MIKROTIK_ROUTEROS -> "MikroTik"
                            DeviceVendorProtocol.OPENWRT_KASDA -> "OpenWrt"
                            DeviceVendorProtocol.UBIQUITI_AIROS -> "Ubiquiti"
                            DeviceVendorProtocol.GENERIC_WEB -> "Web"
                        }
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
                                    Text(
                                        text = vendorBadge,
                                        color = BrandCyanPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "• ${target.ipAddress}",
                                        color = TextMutedDark,
                                        fontSize = 10.sp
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
                        text = snapshot.transportPath.labelAr,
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
