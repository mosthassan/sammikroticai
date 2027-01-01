package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.OuiVendorLookup
import com.example.data.network.SubnetRange
import com.example.domain.network.DeepDiscoveredCandidate
import com.example.domain.network.DeepDiscoverySnapshot
import com.example.domain.network.DiscoverySourceType
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

private val NanoBadgeAmber = Color(0xFFF59E0B)
private val NanoBadgePurple = Color(0xFFA855F7)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeepDiscoveryTabSection(
    snapshot: DeepDiscoverySnapshot?,
    isLoading: Boolean,
    errorMessage: String?,
    searchQuery: String,
    configuredSubnets: List<SubnetRange>,
    approvedSubnet: String,
    pingSweepProgress: Pair<Int, Int>?,
    onRefresh: () -> Unit,
    onStartPingSweep: (String) -> Unit,
    onCancelPingSweep: () -> Unit,
    onDocumentCandidate: (DeepDiscoveredCandidate) -> Unit,
    onOpenInBrowser: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // 0: Infrastructure only (default), 1: Behind non-WDS Nano, 2: Unregistered Infra, 3: All
    var selectedFilter by remember { mutableIntStateOf(0) }
    var showPingSweepPanel by remember { mutableStateOf(false) }

    val availableSubnets = remember(snapshot, configuredSubnets, approvedSubnet) {
        buildList {
            snapshot?.routerSubnets?.forEach { add(it) }
            configuredSubnets.map { it.cidr.trim() }.filter { it.contains("/") }.forEach { add(it) }
            if (approvedSubnet.contains("/")) add(approvedSubnet.trim())
        }.distinct()
    }
    var targetSweepCidr by remember(availableSubnets) {
        mutableStateOf(availableSubnets.firstOrNull() ?: "10.0.0.0/24")
    }

    val allCandidates = snapshot?.candidates.orEmpty()
    val filteredCandidates = remember(allCandidates, searchQuery, selectedFilter) {
        allCandidates.filter { c ->
            val matchesFilter = when (selectedFilter) {
                0 -> c.isInfrastructureLikely
                1 -> c.isBehindNonWdsBridge
                2 -> c.isInfrastructureLikely && !c.isAlreadyRegistered
                else -> true
            }
            val matchesQuery = searchQuery.isBlank() ||
                c.ipAddress.contains(searchQuery, ignoreCase = true) ||
                c.macAddress.contains(searchQuery, ignoreCase = true) ||
                c.suggestedName.contains(searchQuery, ignoreCase = true) ||
                c.vendorName.contains(searchQuery, ignoreCase = true) ||
                c.interfaceName.contains(searchQuery, ignoreCase = true) ||
                c.comment.contains(searchQuery, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val isSweeping = pingSweepProgress != null

    Column(modifier = modifier.fillMaxSize()) {
        // Header Bar with Deep Discovery Refresh & Ping Sweep Toggle
        Surface(
            color = Color(0xFF0C243C),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color(0xFF1E3A5F)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radar,
                            contentDescription = null,
                            tint = MikroTikCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (isLoading) {
                                    "جاري دمج جداول الراوتر (جيران + ARP + DHCP + Bypassed)..."
                                } else {
                                    "الاكتشاف العميق متعدد المصادر"
                                },
                                color = TextPrimaryDark,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = if (snapshot != null) {
                                val cpuPart = snapshot.routerCpuLoad?.let { " • CPU $it%" }.orEmpty()
                                "بنية تحتية: ${snapshot.infraCandidateCount} • خلف نانو: ${snapshot.hiddenBehindNanoCount} • معزول: ${snapshot.subscriberFilteredCount}$cpuPart"
                            } else {
                                "يكشف الأكسسات المخفية خلف روابط NanoStation بدون WDS"
                            }
                            Text(
                                text = subtitle,
                                color = TextSecondaryDark,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = if (showPingSweepPanel || isSweeping) NanoBadgeAmber.copy(alpha = 0.2f) else CyberDarkCardElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (showPingSweepPanel || isSweeping) NanoBadgeAmber else CyberBorder),
                            modifier = Modifier
                                .clickable { showPingSweepPanel = !showPingSweepPanel }
                                .testTag("btn_toggle_ping_sweep_panel")
                        ) {
                            Text(
                                text = if (isSweeping) "جاري المسح" else "مسح Ping",
                                color = if (showPingSweepPanel || isSweeping) NanoBadgeAmber else MikroTikCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("btn_refresh_deep_discovery")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "تحديث الاكتشاف العميق",
                                tint = MikroTikCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Optional Management-Subnet Ping Sweep Panel
                AnimatedVisibility(visible = showPingSweepPanel || isSweeping) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CyberDarkSurface)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "مسح رنج الإدارة (Ping من الراوتر لإيقاظ الأكسسات الساكنة خلف النانو):",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (availableSubnets.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(availableSubnets) { cidr ->
                                    val selected = targetSweepCidr.equals(cidr, ignoreCase = true)
                                    Surface(
                                        color = if (selected) MikroTikCyan.copy(alpha = 0.2f) else CyberDarkCardElevated,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, if (selected) MikroTikCyan else CyberBorder),
                                        modifier = Modifier.clickable(enabled = !isSweeping) {
                                            targetSweepCidr = cidr
                                        }
                                    ) {
                                        Text(
                                            text = cidr,
                                            color = if (selected) MikroTikCyan else TextPrimaryDark,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = targetSweepCidr,
                                onValueChange = { targetSweepCidr = it },
                                enabled = !isSweeping,
                                singleLine = true,
                                label = { Text("رنج الإدارة (CIDR)", fontSize = 11.sp) },
                                placeholder = { Text("10.0.0.0/24", fontSize = 11.sp) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_ping_sweep_cidr"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MikroTikCyan,
                                    unfocusedBorderColor = CyberBorder,
                                    focusedTextColor = TextPrimaryDark,
                                    unfocusedTextColor = TextPrimaryDark,
                                    focusedContainerColor = CyberDarkCardElevated,
                                    unfocusedContainerColor = CyberDarkCardElevated
                                )
                            )

                            if (isSweeping) {
                                Button(
                                    onClick = onCancelPingSweep,
                                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_cancel_ping_sweep")
                                ) {
                                    Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("إيقاف", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = { onStartPingSweep(targetSweepCidr.trim()) },
                                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_start_ping_sweep")
                                ) {
                                    Text("بدء المسح", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (pingSweepProgress != null) {
                            val (done, total) = pingSweepProgress
                            val fraction = com.example.ui.components.safeProgressRatio(done, total)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "جاري فحص العناوين عبر الراوتر ($done / $total)...",
                                    color = NanoBadgeAmber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = NanoBadgeAmber,
                                    trackColor = Color(0xFF1E293B)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Filter Chips Row
        val infraCount = allCandidates.count { it.isInfrastructureLikely }
        val behindNanoCount = allCandidates.count { it.isBehindNonWdsBridge }
        val unregisteredInfraCount = allCandidates.count { it.isInfrastructureLikely && !it.isAlreadyRegistered }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                DeepFilterPill(
                    label = "البنية التحتية ($infraCount)",
                    selected = selectedFilter == 0,
                    accent = MikroTikCyan,
                    onClick = { selectedFilter = 0 }
                )
            }
            item {
                DeepFilterPill(
                    label = "خلف نانو بدون WDS ($behindNanoCount)",
                    selected = selectedFilter == 1,
                    accent = NanoBadgeAmber,
                    onClick = { selectedFilter = 1 }
                )
            }
            item {
                DeepFilterPill(
                    label = "غير مسجل ($unregisteredInfraCount)",
                    selected = selectedFilter == 2,
                    accent = StatusOnline,
                    onClick = { selectedFilter = 2 }
                )
            }
            item {
                DeepFilterPill(
                    label = "الكل (${allCandidates.size})",
                    selected = selectedFilter == 3,
                    accent = NanoBadgePurple,
                    onClick = { selectedFilter = 3 }
                )
            }
        }

        // Error Banner
        if (!errorMessage.isNullOrBlank()) {
            Surface(
                color = SemanticExpenseRed.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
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
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(errorMessage, color = TextPrimaryDark, fontSize = 11.sp)
                    }
                    OutlinedButton(
                        onClick = onRefresh,
                        border = BorderStroke(1.dp, SemanticExpenseRed)
                    ) {
                        Text("إعادة", color = SemanticExpenseRed, fontSize = 11.sp)
                    }
                }
            }
        }

        // Candidate List
        if (filteredCandidates.isEmpty() && !isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Lan, contentDescription = null, tint = TextMutedDark, modifier = Modifier.size(44.dp))
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (snapshot == null) {
                            "اضغط تحديث لبدء الاكتشاف العميق من الراوتر"
                        } else if (selectedFilter == 1) {
                            "لم يتم رصد أجهزة تشترك بنفس الماك خلف نانو حالياً — جرّب مسح رنج الإدارة (Ping)."
                        } else {
                            "لا توجد أجهزة مطابقة للتصفية الحالية"
                        },
                        color = TextSecondaryDark,
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                itemsIndexed(filteredCandidates, key = { index, item -> safeLazyKey(item.ipAddress, index) }) { _, candidate ->
                    DeepCandidateCard(
                        candidate = candidate,
                        onCopyIp = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("IP", candidate.ipAddress))
                            Toast.makeText(context, "تم نسخ ${candidate.ipAddress}", Toast.LENGTH_SHORT).show()
                        },
                        onDocument = { onDocumentCandidate(candidate) },
                        onOpenInBrowser = { onOpenInBrowser(candidate.ipAddress) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DeepFilterPill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.2f) else CyberDarkCardElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) accent else CyberBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) accent else TextSecondaryDark,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeepCandidateCard(
    candidate: DeepDiscoveredCandidate,
    onCopyIp: () -> Unit,
    onDocument: () -> Unit,
    onOpenInBrowser: () -> Unit
) {
    val borderColor = when {
        candidate.isBehindNonWdsBridge -> NanoBadgeAmber.copy(alpha = 0.65f)
        candidate.isAlreadyRegistered -> StatusOnline.copy(alpha = 0.45f)
        else -> CyberBorder
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Row: Name + Registration Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (candidate.isBehindNonWdsBridge) NanoBadgeAmber.copy(alpha = 0.18f)
                                else MikroTikCyan.copy(alpha = 0.16f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (candidate.isBehindNonWdsBridge) Icons.Default.WifiTethering else Icons.Default.Router,
                            contentDescription = null,
                            tint = if (candidate.isBehindNonWdsBridge) NanoBadgeAmber else MikroTikCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = candidate.registeredDeviceName ?: candidate.suggestedName,
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subLine = buildString {
                            if (candidate.vendorName != OuiVendorLookup.UNKNOWN_VENDOR_AR) {
                                append(candidate.vendorName)
                            }
                            if (candidate.interfaceName.isNotBlank()) {
                                if (isNotEmpty()) append(" • ")
                                append("المنفذ: ${candidate.interfaceName}")
                            }
                        }
                        if (subLine.isNotBlank()) {
                            Text(
                                text = subLine,
                                color = TextSecondaryDark,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Surface(
                    color = if (candidate.isAlreadyRegistered) StatusOnline.copy(alpha = 0.16f) else MikroTikPrimary.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (candidate.isAlreadyRegistered) StatusOnline else MikroTikPrimary)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (candidate.isAlreadyRegistered) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusOnline, modifier = Modifier.size(12.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = if (candidate.isAlreadyRegistered) "مسجل" else "جديد",
                            color = if (candidate.isAlreadyRegistered) StatusOnline else MikroTikCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Behind Non-WDS NanoStation Alert Pill
            if (candidate.isBehindNonWdsBridge) {
                Surface(
                    color = NanoBadgeAmber.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, NanoBadgeAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(NanoBadgeAmber)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "خلف رابط نانو بدون WDS (ARP-NAT · ${candidate.sharedBridgeMacCount} عناوين تشترك بنفس الماك)",
                            color = NanoBadgeAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // IP & MAC Strip
            Surface(
                color = Color(0xFF0F172A),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = candidate.ipAddress,
                            color = MikroTikCyan,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        IconButton(
                            onClick = onCopyIp,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "نسخ IP", tint = TextMutedDark, modifier = Modifier.size(14.dp))
                        }
                    }

                    if (candidate.macAddress.isNotBlank()) {
                        Text(
                            text = candidate.macAddress,
                            color = TextSecondaryDark,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // Source Badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                candidate.sources.forEach { src ->
                    val srcColor = when (src) {
                        DiscoverySourceType.NEIGHBOR -> StatusOnline
                        DiscoverySourceType.HOTSPOT_BYPASS -> NanoBadgePurple
                        DiscoverySourceType.DHCP_LEASE -> MikroTikCyan
                        DiscoverySourceType.PING_SWEEP -> NanoBadgeAmber
                        else -> Color(0xFF94A3B8)
                    }
                    Surface(
                        color = srcColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, srcColor.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = src.labelArabic,
                            color = srcColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                if (candidate.arpStatusLabel.isNotBlank()) {
                    Surface(
                        color = CyberDarkSurface,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, CyberBorder)
                    ) {
                        Text(
                            text = candidate.arpStatusLabel,
                            color = TextSecondaryDark,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            // Action Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!candidate.isAlreadyRegistered) {
                    Button(
                        onClick = onDocument,
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .testTag("btn_document_candidate_${candidate.ipAddress}")
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("توثيق الجهاز", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = onOpenInBrowser,
                    border = BorderStroke(1.dp, CyberBorder),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(if (candidate.isAlreadyRegistered) 1f else 0.75f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("فتح بالمتصفح", color = MikroTikCyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
