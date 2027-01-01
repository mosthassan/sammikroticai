package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.ClientConnectionSource
import com.example.data.network.NetworkRepository
import com.example.data.network.VlanConnectedClient
import com.example.data.network.VlanTelemetryCard
import com.example.data.network.VlanTelemetrySnapshot
import com.example.domain.network.VlanTelemetryService
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private enum class VlanFilterOption(val label: String) {
    ALL("جميع الفيلانات"),
    RUNNING("النشطة فقط"),
    TOP_LOAD("الأعلى سحباً"),
    MOST_CLIENTS("الأكثر متصلين")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VlanMonitorTabSection(
    snapshot: VlanTelemetrySnapshot?,
    isLoading: Boolean,
    errorMessage: String?,
    searchQuery: String,
    networkRepository: NetworkRepository,
    onRefreshRequested: (forceRefresh: Boolean) -> Unit
) {
    var selectedFilter by remember { mutableStateOf(VlanFilterOption.ALL) }
    var selectedVlanForSheet by remember { mutableStateOf<VlanTelemetryCard?>(null) }
    var cacheAgeSec by remember { mutableLongStateOf(0L) }

    LaunchedEffect(snapshot?.capturedAtEpochMs) {
        val capturedAt = snapshot?.capturedAtEpochMs ?: return@LaunchedEffect
        while (isActive) {
            cacheAgeSec = ((System.currentTimeMillis() - capturedAt) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    // Live single-VLAN traffic polling ONLY when the owner opens a specific VLAN detail sheet
    var liveDlMbps by remember(selectedVlanForSheet?.name) { mutableStateOf(selectedVlanForSheet?.liveDownloadMbps ?: 0.0) }
    var liveUlMbps by remember(selectedVlanForSheet?.name) { mutableStateOf(selectedVlanForSheet?.liveUploadMbps ?: 0.0) }
    LaunchedEffect(selectedVlanForSheet?.name) {
        val targetName = selectedVlanForSheet?.name ?: return@LaunchedEffect
        while (isActive) {
            val (dl, ul) = networkRepository.sampleVlanLiveSpeed(targetName)
            liveDlMbps = dl
            liveUlMbps = ul
            delay(1_200L)
        }
    }

    val displayedVlans = remember(snapshot, searchQuery, selectedFilter) {
        val list = snapshot?.vlans.orEmpty().filter { vlan ->
            val q = searchQuery.trim()
            if (q.isBlank()) true else {
                vlan.name.contains(q, ignoreCase = true) ||
                    vlan.vlanId.toString().contains(q) ||
                    vlan.parentInterface.contains(q, ignoreCase = true) ||
                    vlan.comment.contains(q, ignoreCase = true) ||
                    (vlan.linkedAccessPointName?.contains(q, ignoreCase = true) == true) ||
                    vlan.connectedClients.any { client ->
                        client.displayName.contains(q, ignoreCase = true) ||
                            client.ipAddress.contains(q, ignoreCase = true) ||
                            client.macAddress.contains(q, ignoreCase = true)
                    }
            }
        }
        when (selectedFilter) {
            VlanFilterOption.ALL -> list
            VlanFilterOption.RUNNING -> list.filter { it.isActiveHealthy }
            VlanFilterOption.TOP_LOAD -> list.sortedByDescending { it.totalTrafficBytes }
            VlanFilterOption.MOST_CLIENTS -> list.sortedByDescending { it.totalConnectedCount }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 1. Smart Cache & CPU Guard Header Card
        Surface(
            color = CyberDarkSurface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CyberBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vlan_smart_cache_header")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = null,
                            tint = Color(0xFFA855F7),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = if (snapshot != null) {
                                    "${snapshot.vlans.size} فيلان (${snapshot.runningVlansCount} نشط) • ${snapshot.totalUniqueClients} متصل فعلي (بدون تكرار)"
                                } else if (isLoading) {
                                    "جاري فحص الفيلانات والمتصلين..."
                                } else {
                                    "مراقبة الفيلانات والأكسسات"
                                },
                                color = TextPrimaryDark,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val cacheText = if (snapshot != null) {
                                val ttlLeft = (VlanTelemetryService.CACHE_TTL_MS / 1000L - cacheAgeSec).coerceAtLeast(0L)
                                val cpuNote = if (snapshot.cpuLoadPercent >= 80) " • معالج ${snapshot.cpuLoadPercent}% ⚠️" else " • معالج ${snapshot.cpuLoadPercent}%"
                                if (ttlLeft > 0) "كاش ذكي (صالح $ttlLeft ث)$cpuNote" else "انتهت مهلة الكاش (اضغط تحديث)$cpuNote"
                            } else {
                                "كاش ذكي 25 ثانية لحماية معالج الراوتر"
                            }
                            Text(
                                text = cacheText,
                                color = if ((snapshot?.cpuLoadPercent ?: 0) >= 80) SemanticWarningAmber else TextSecondaryDark,
                                fontSize = 10.sp
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { onRefreshRequested(true) },
                        enabled = !isLoading,
                        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.7f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("btn_refresh_vlan_telemetry")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الفيلانات", tint = MikroTikCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تحديث", color = MikroTikCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VlanFilterOption.entries.forEach { opt ->
                        FilterChip(
                            selected = selectedFilter == opt,
                            onClick = { selectedFilter = opt },
                            label = { Text(opt.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7C3AED),
                                selectedLabelColor = Color.White,
                                containerColor = CyberDarkCardElevated,
                                labelColor = TextSecondaryDark
                            ),
                            modifier = Modifier.testTag("vlan_filter_${opt.name}")
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                color = SemanticExpenseRed.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = errorMessage,
                        color = SemanticExpenseRed,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onRefreshRequested(true) },
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("إعادة", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (displayedVlans.isEmpty() && !isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null,
                        tint = TextMutedDark,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = if (snapshot == null) {
                            "اضغط تحديث لجلب الفيلانات والمتصلين من الراوتر"
                        } else {
                            "لا توجد شبكات VLAN مطابقة في الراوتر النشط"
                        },
                        color = TextSecondaryDark,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                itemsIndexed(displayedVlans, key = { index, item -> safeLazyKey(item.id, index) }) { _, vlan ->
                    VlanTelemetryItemCard(
                        vlan = vlan,
                        onClick = { selectedVlanForSheet = vlan }
                    )
                }
            }
        }
    }

    selectedVlanForSheet?.let { vlan ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedVlanForSheet = null },
            sheetState = sheetState,
            containerColor = CyberDarkSurface,
            contentColor = TextPrimaryDark
        ) {
            VlanDetailBottomSheetContent(
                vlan = vlan,
                liveDownloadMbps = liveDlMbps,
                liveUploadMbps = liveUlMbps,
                onClose = { selectedVlanForSheet = null }
            )
        }
    }
}

@Composable
private fun VlanTelemetryItemCard(
    vlan: VlanTelemetryCard,
    onClick: () -> Unit
) {
    val accent = when {
        vlan.isDisabled -> StatusOffline
        vlan.isRunning -> StatusOnline
        else -> SemanticWarningAmber
    }
    val statusText = when {
        vlan.isDisabled -> "معطّل"
        vlan.isRunning -> "متصل (Running)"
        else -> "بلا ارتباط (Down)"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("vlan_card_${vlan.name}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, if (vlan.isActiveHealthy) CyberBorder else accent.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header: VLAN tag, Name, Running status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = Color(0xFF7C3AED).copy(alpha = 0.22f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFA855F7).copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = if (vlan.vlanId > 0) "VLAN ${vlan.vlanId}" else "VLAN",
                            color = Color(0xFFD8B4FE),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = vlan.name,
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = buildString {
                            append("المنفذ الأب: ${vlan.parentInterface}")
                            if (vlan.comment.isNotBlank()) append(" • ${vlan.comment}")
                        }
                        Text(
                            text = subtitle,
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(statusText, color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Linked AP Badge if discovered
            if (!vlan.linkedAccessPointName.isNullOrBlank()) {
                Surface(
                    color = MikroTikCyan.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "الأكسس المرتبط: ${vlan.linkedAccessPointName}" +
                                if (!vlan.linkedAccessPointIp.isNullOrBlank()) " (${vlan.linkedAccessPointIp})" else "",
                            color = MikroTikCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Metrics Grid: Connected Users (Deduped), Download TX, Upload RX, Uptime
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val clientSubText = buildString {
                    if (vlan.hasHotspotServer) {
                        append("Hotspot نشط فقط")
                    } else {
                        append("نشط لحظياً")
                    }
                    if (vlan.waitingDhcpCount > 0) {
                        append(" • بالانتظار ${vlan.waitingDhcpCount}")
                    }
                }
                VlanMiniStatBox(
                    icon = Icons.Default.Devices,
                    label = "المتصلون الفعليون",
                    value = "${vlan.totalConnectedCount} متصل",
                    subValue = clientSubText,
                    accent = MikroTikCyan,
                    modifier = Modifier.weight(1.1f)
                )
                VlanMiniStatBox(
                    icon = Icons.Default.ArrowDownward,
                    label = "السحب (TX)",
                    value = formatBytesCompact(vlan.downloadBytes),
                    subValue = if (vlan.liveDownloadMbps > 0.0) "${vlan.liveDownloadMbps} Mbps" else "انقر للسرعة اللحظية",
                    accent = SemanticIncomeGreen,
                    modifier = Modifier.weight(1f)
                )
                VlanMiniStatBox(
                    icon = Icons.Default.ArrowUpward,
                    label = "الرفع (RX)",
                    value = formatBytesCompact(vlan.uploadBytes),
                    subValue = if (vlan.liveUploadMbps > 0.0) "${vlan.liveUploadMbps} Mbps" else "تراكمي",
                    accent = SemanticWarningAmber,
                    modifier = Modifier.weight(0.9f)
                )
            }

            // Uptime / Last Link Up Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = TextMutedDark, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "التشغيل/آخر ربط: ${vlan.lastLinkUpTime} • انقطاعات: ${vlan.linkDowns}",
                        color = TextMutedDark,
                        fontSize = 10.sp
                    )
                }
                Text(
                    text = "عرض المتصلين والسرعة ←",
                    color = MikroTikCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun VlanMiniStatBox(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    subValue: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = CyberDarkSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(12.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(label, color = TextSecondaryDark, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(value, color = TextPrimaryDark, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(subValue, color = accent, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun VlanDetailBottomSheetContent(
    vlan: VlanTelemetryCard,
    liveDownloadMbps: Double,
    liveUploadMbps: Double,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${vlan.name} (VLAN ${vlan.vlanId})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                Text(
                    text = "مراقبة فورية مخصصة لهذا الفيلان فقط • المنفذ الأب: ${vlan.parentInterface}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MikroTikCyan
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("btn_close_vlan_sheet")
            ) {
                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = TextPrimaryDark)
            }
        }

        // Real-Time Live Speed Meter for this single VLAN
        Surface(
            color = CyberDarkCardElevated,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Speed, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("السحب اللحظي (TX)", color = TextSecondaryDark, fontSize = 11.sp)
                    }
                    Text(
                        text = "$liveDownloadMbps Mbps",
                        color = SemanticIncomeGreen,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                    Text("إجمالي: ${formatBytesCompact(vlan.downloadBytes)}", color = TextMutedDark, fontSize = 10.sp)
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = SemanticWarningAmber, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("الرفع اللحظي (RX)", color = TextSecondaryDark, fontSize = 11.sp)
                    }
                    Text(
                        text = "$liveUploadMbps Mbps",
                        color = SemanticWarningAmber,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                    Text("إجمالي: ${formatBytesCompact(vlan.uploadBytes)}", color = TextMutedDark, fontSize = 10.sp)
                }
            }
        }

        HorizontalDivider(color = CyberBorder)

        val activeTitle = if (vlan.hasHotspotServer) {
            "المتصلون الفعليون (${vlan.totalConnectedCount} — Hotspot نشط حصرياً):"
        } else {
            "المتصلون الفعليون (${vlan.totalConnectedCount} — نشط لحظياً بدون تكرار):"
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 20.dp)
        ) {
            item(key = "active_header") {
                Text(
                    text = activeTitle,
                    color = TextPrimaryDark,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }

            if (vlan.connectedClients.isEmpty()) {
                item(key = "active_empty") {
                    Surface(
                        color = CyberDarkCardElevated,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (vlan.hasHotspotServer) {
                                "لا توجد جلسات Hotspot نشطة على هذا الفيلان حالياً."
                            } else {
                                "لا توجد أجهزة نشطة لحظياً على هذا الفيلان حالياً."
                            },
                            color = TextSecondaryDark,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                itemsIndexed(vlan.connectedClients, key = { index, item -> safeLazyKey("active_${item.dedupeKey}", index) }) { _, client ->
                    VlanClientRow(client = client, isWaiting = false)
                }
            }

            if (vlan.waitingDhcpClients.isNotEmpty()) {
                item(key = "waiting_divider") {
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = CyberBorder)
                }
                item(key = "waiting_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "أجهزة DHCP بالانتظار (غير نشطة) (${vlan.waitingDhcpClients.size}):",
                            color = SemanticWarningAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "أجهزة لم تسجل دخول Hotspot أو لم تُرصد خلال آخر 3 دقائق (لا تُضاف لعداد المتصلين).",
                            color = TextMutedDark,
                            fontSize = 10.sp
                        )
                    }
                }
                itemsIndexed(vlan.waitingDhcpClients, key = { index, item -> safeLazyKey("waiting_${item.dedupeKey}", index) }) { _, client ->
                    VlanClientRow(client = client, isWaiting = true)
                }
            }
        }
    }
}

@Composable
private fun VlanClientRow(
    client: VlanConnectedClient,
    isWaiting: Boolean = false
) {
    val badgeColor = if (isWaiting) {
        TextMutedDark
    } else {
        when (client.source) {
            ClientConnectionSource.HOTSPOT -> SemanticIncomeGreen
            ClientConnectionSource.HOTSPOT_DHCP -> MikroTikCyan
            ClientConnectionSource.BRIDGE_HOST -> Color(0xFF38BDF8)
            ClientConnectionSource.DHCP -> Color(0xFF60A5FA)
            ClientConnectionSource.ARP -> SemanticWarningAmber
        }
    }

    Surface(
        color = if (isWaiting) CyberDarkSurface else CyberDarkCardElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (isWaiting) CyberBorder.copy(alpha = 0.6f) else CyberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Router, contentDescription = null, tint = badgeColor, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = client.displayName,
                        color = if (isWaiting) TextSecondaryDark else TextPrimaryDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "IP: ${client.ipAddress.ifBlank { "-" }} • MAC: ${client.macAddress.ifBlank { "-" }}",
                        color = TextSecondaryDark,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                    val meta = buildString {
                        if (client.uptime != "-") {
                            append(if (isWaiting) "آخر ظهور: ${client.uptime}" else "المدة: ${client.uptime}")
                        }
                        if (client.totalBytes > 0L) {
                            if (isNotEmpty()) append(" • ")
                            append("استهلاك: ${formatBytesCompact(client.totalBytes)}")
                        }
                    }
                    if (meta.isNotBlank()) {
                        Text(meta, color = TextMutedDark, fontSize = 10.sp)
                    }
                }
            }

            Surface(
                color = badgeColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
            ) {
                Text(
                    text = if (isWaiting) "بالانتظار" else client.source.labelArabic,
                    color = badgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
    }
}

private fun formatBytesCompact(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", safe / 1_073_741_824.0)
        safe >= 1_048_576L -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
        safe >= 1_024L -> String.format(Locale.US, "%.1f KB", safe / 1_024.0)
        else -> "$safe B"
    }
}
