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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.NoiseFloorQuality
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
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
    onEditTarget: ((RemoteScanTarget) -> Unit)? = null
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
                        items(targets, key = { it.id }) { target ->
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
private fun CompactFilterPill(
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
                    items(targets, key = { it.id }) { target ->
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
