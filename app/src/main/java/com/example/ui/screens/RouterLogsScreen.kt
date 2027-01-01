package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.domain.network.RouterLogDomain
import com.example.domain.network.RouterLogEntry
import com.example.domain.network.RouterLogSeverity
import com.example.domain.network.RouterLogsParser
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterLogsScreen(
    onNavigateBack: () -> Unit,
    onOpenRouterLogin: () -> Unit,
    onAnalyzeLogWithSamAi: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RouterLogsViewModel = viewModel()
) {
    BackHandler { onNavigateBack() }

    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSeverity by rememberSaveable { mutableStateOf<RouterLogSeverity?>(null) }
    var selectedDomain by rememberSaveable { mutableStateOf(RouterLogDomain.ALL) }
    var expandedLogId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        viewModel.setScreenVisible(true)
        onDispose {
            viewModel.setScreenVisible(false)
        }
    }

    val severityCounts by remember(uiState.entries) {
        derivedStateOf {
            mapOf(
                RouterLogSeverity.ERROR to uiState.entries.count { it.severity == RouterLogSeverity.ERROR },
                RouterLogSeverity.WARNING to uiState.entries.count { it.severity == RouterLogSeverity.WARNING },
                RouterLogSeverity.CRITICAL to uiState.entries.count { it.severity == RouterLogSeverity.CRITICAL }
            )
        }
    }

    val filteredLogs by remember(uiState.entries, searchQuery, selectedSeverity, selectedDomain) {
        derivedStateOf {
            RouterLogsParser.filterLogs(
                entries = uiState.entries,
                query = searchQuery,
                severityFilter = selectedSeverity,
                domainFilter = selectedDomain
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "سجلات الميكروتك الحية",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (uiState.activeRouterLabel.isNotBlank()) {
                            Text(
                                text = uiState.activeRouterLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandCyanPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("router_logs_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = TextPrimaryDark
                        )
                    }
                },
                actions = {
                    // Live / Pause Polling Pill
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (uiState.isLivePolling) StatusOnline.copy(alpha = 0.16f) else CyberDarkCardElevated,
                        border = BorderStroke(
                            1.dp,
                            if (uiState.isLivePolling) StatusOnline.copy(alpha = 0.65f) else CyberBorder
                        ),
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { viewModel.toggleLivePolling() }
                            .testTag("router_logs_live_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (uiState.isLivePolling) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (uiState.isLivePolling) "إيقاف التحديث الحي" else "تشغيل التحديث الحي",
                                tint = if (uiState.isLivePolling) StatusOnline else TextSecondaryDark,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (uiState.isLivePolling) "مباشر" else "متوقف",
                                color = if (uiState.isLivePolling) StatusOnline else TextSecondaryDark,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    IconButton(
                        onClick = { viewModel.refreshLogs(silent = false) },
                        modifier = Modifier.testTag("router_logs_refresh_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث السجلات الآن",
                            tint = BrandCyanPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. Live Executive Telemetry Header (Logs Count | CPU % | Uptime)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(SamPrimaryBlue, Color(0xFF0B1F42))
                            )
                        )
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    val cpuColor = when {
                        uiState.cpuLoadPercent >= 85 -> SemanticExpenseRed
                        uiState.cpuLoadPercent >= 65 -> SemanticWarningAmber
                        else -> StatusOnline
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TelemetryHeaderMetric(
                            icon = Icons.Default.ListAlt,
                            iconTint = SemanticWarningAmber,
                            label = "السجلات",
                            value = if (uiState.totalOnRouter > uiState.entries.size) {
                                "${uiState.entries.size}/${uiState.totalOnRouter}"
                            } else {
                                "${uiState.entries.size}"
                            },
                            valueColor = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryHeaderMetric(
                            icon = Icons.Default.Memory,
                            iconTint = cpuColor,
                            label = "المعالج",
                            value = "${uiState.cpuLoadPercent}%",
                            valueColor = cpuColor,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryHeaderMetric(
                            icon = Icons.Default.Schedule,
                            iconTint = MikroTikCyan,
                            label = "وقت التشغيل",
                            value = uiState.uptime,
                            valueColor = Color.White,
                            modifier = Modifier.weight(1.1f)
                        )
                    }
                }
            }

            if (!uiState.autoPausedReason.isNullOrBlank()) {
                Surface(
                    color = StatusWarningBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = uiState.autoPausedReason.orEmpty(),
                            color = SemanticWarningAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (uiState.loadedLimit > RouterLogsParser.DEFAULT_LIVE_LOG_LIMIT) {
                            TextButton(onClick = { viewModel.returnToLiveCompactLimit() }) {
                                Text("العودة للمباشر (250)", color = BrandCyanPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 2. Quick Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("بحث سريع بالرسالة أو الـ IP أو رقم الكرت...", fontSize = 12.5.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = BrandCyanPrimary) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "مسح البحث", tint = TextSecondaryDark)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    unfocusedBorderColor = CyberBorder,
                    focusedContainerColor = CyberDarkCardElevated,
                    unfocusedContainerColor = CyberDarkCardElevated
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .testTag("router_logs_search_input")
            )

            // 3. Severity Filter Chips Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedSeverity == null,
                    onClick = { selectedSeverity = null },
                    label = { Text("الكل (${uiState.entries.size})", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.2f),
                        selectedLabelColor = BrandCyanPrimary
                    ),
                    modifier = Modifier.testTag("logs_filter_all")
                )
                FilterChip(
                    selected = selectedSeverity == RouterLogSeverity.ERROR,
                    onClick = {
                        selectedSeverity = if (selectedSeverity == RouterLogSeverity.ERROR) null else RouterLogSeverity.ERROR
                    },
                    label = { Text("الأخطاء (${severityCounts[RouterLogSeverity.ERROR] ?: 0})", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SemanticExpenseRed.copy(alpha = 0.2f),
                        selectedLabelColor = SemanticExpenseRed
                    ),
                    modifier = Modifier.testTag("logs_filter_error")
                )
                FilterChip(
                    selected = selectedSeverity == RouterLogSeverity.WARNING,
                    onClick = {
                        selectedSeverity = if (selectedSeverity == RouterLogSeverity.WARNING) null else RouterLogSeverity.WARNING
                    },
                    label = { Text("التحذيرات (${severityCounts[RouterLogSeverity.WARNING] ?: 0})", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SemanticWarningAmber.copy(alpha = 0.2f),
                        selectedLabelColor = SemanticWarningAmber
                    ),
                    modifier = Modifier.testTag("logs_filter_warning")
                )
                FilterChip(
                    selected = selectedSeverity == RouterLogSeverity.CRITICAL,
                    onClick = {
                        selectedSeverity = if (selectedSeverity == RouterLogSeverity.CRITICAL) null else RouterLogSeverity.CRITICAL
                    },
                    label = { Text("حرج (${severityCounts[RouterLogSeverity.CRITICAL] ?: 0})", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFB91C1C).copy(alpha = 0.25f),
                        selectedLabelColor = Color(0xFFFCA5A5)
                    ),
                    modifier = Modifier.testTag("logs_filter_critical")
                )
            }

            // 4. Domain / Topic Quick Filter Chips Row
            val domains = listOf(
                RouterLogDomain.ALL,
                RouterLogDomain.HOTSPOT,
                RouterLogDomain.DHCP,
                RouterLogDomain.SYSTEM,
                RouterLogDomain.FIREWALL,
                RouterLogDomain.WIRELESS,
                RouterLogDomain.ACCOUNT
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                domains.forEach { domain ->
                    val isSelected = selectedDomain == domain
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) AiGeminiPurple.copy(alpha = 0.2f) else CyberDarkCardElevated,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) AiGeminiPurple else CyberBorder
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selectedDomain = domain }
                            .testTag("logs_domain_${domain.name.lowercase()}")
                    ) {
                        Text(
                            text = domain.labelAr,
                            color = if (isSelected) AiGeminiPurple else TextSecondaryDark,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 5. Logs Feed
            when {
                uiState.isLoading && uiState.entries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(color = BrandCyanPrimary)
                            Text("جاري تحميل سجلات الميكروتك الحية...", color = TextSecondaryDark, fontSize = 13.sp)
                        }
                    }
                }

                !uiState.errorMessage.isNullOrBlank() && uiState.entries.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StatusOfflineBg),
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Error, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(32.dp))
                                Text(
                                    text = uiState.errorMessage.orEmpty(),
                                    color = SemanticExpenseRed,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { viewModel.refreshLogs(silent = false) },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("إعادة المحاولة", color = Color.Black, fontWeight = FontWeight.Bold)
                                    }
                                    if (!uiState.hasActiveRouter) {
                                        OutlinedButton(
                                            onClick = onOpenRouterLogin,
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("بوابة الراوترات")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                filteredLogs.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "لا توجد سجلات مطابقة لمعايير البحث أو الفلترة الحالية.",
                            color = TextSecondaryDark,
                            fontSize = 13.sp
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(filteredLogs, key = { index, item -> safeLazyKey(item.id, index) }) { _, entry ->
                            RouterLogEntryCard(
                                entry = entry,
                                isExpanded = expandedLogId == entry.id,
                                onToggleExpand = {
                                    expandedLogId = if (expandedLogId == entry.id) null else entry.id
                                },
                                onAnalyzeWithSamAi = {
                                    val prompt = RouterLogsParser.buildSanitizedSamAiPrompt(
                                        entry = entry,
                                        routerName = uiState.activeRouterLabel.ifBlank { "MikroTik" }
                                    )
                                    onAnalyzeLogWithSamAi(prompt)
                                },
                                onCopy = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val copyText = "[${entry.rawTime}] (${entry.cleanTopics.joinToString(",")}) ${entry.message}"
                                    cm?.setPrimaryClip(ClipData.newPlainText("MikroTik Log", copyText))
                                    Toast.makeText(context, "تم نسخ السجل إلى الحافظة", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }

                        if (uiState.hasMoreOlderLogs) {
                            item {
                                OutlinedButton(
                                    onClick = { viewModel.loadOlderLogs() },
                                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.65f)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_load_older_logs")
                                ) {
                                    Icon(Icons.Default.History, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "عرض السجلات الأقدم (إجمالي بالراوتر: ${uiState.totalOnRouter})",
                                        color = BrandCyanPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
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

@Composable
private fun TelemetryHeaderMetric(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(18.dp))
        Text(text = label, color = Color(0xFFCBD5E1), fontSize = 10.5.sp)
        Text(
            text = value,
            color = valueColor,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 13.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RouterLogEntryCard(
    entry: RouterLogEntry,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onAnalyzeWithSamAi: () -> Unit,
    onCopy: () -> Unit
) {
    val accentColor = when (entry.severity) {
        RouterLogSeverity.CRITICAL -> Color(0xFFEF4444)
        RouterLogSeverity.ERROR -> SemanticExpenseRed
        RouterLogSeverity.WARNING -> SemanticWarningAmber
        RouterLogSeverity.INFO -> MikroTikCyan
    }
    val severityIcon = when (entry.severity) {
        RouterLogSeverity.CRITICAL -> Icons.Default.ReportProblem
        RouterLogSeverity.ERROR -> Icons.Default.Error
        RouterLogSeverity.WARNING -> Icons.Default.Warning
        RouterLogSeverity.INFO -> Icons.Default.Info
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(
            width = if (isExpanded) 1.3.dp else 1.dp,
            color = if (isExpanded) accentColor.copy(alpha = 0.7f) else CyberBorder
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onToggleExpand() }
            .testTag("log_entry_card_${entry.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = severityIcon,
                        contentDescription = entry.severity.labelAr,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Render technical RouterOS log line cleanly LTR inside RTL UI
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = entry.message.ifBlank { "(رسالة فارغة)" },
                        color = TextPrimaryDark,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = if (isExpanded) 10 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    entry.cleanTopics.take(3).forEach { topic ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.13f)
                        ) {
                            Text(
                                text = topic,
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AccessTime,
                        contentDescription = null,
                        tint = TextSecondaryDark,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = entry.relativeTimeAr,
                        color = TextSecondaryDark,
                        fontSize = 11.sp
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onAnalyzeWithSamAi,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AiGeminiPurple,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1.35f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_analyze_log_with_sam_ai")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "تحليل مع مساعد سام",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onCopy,
                            border = BorderStroke(1.dp, CyberBorder),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(0.75f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_copy_log_entry")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("نسخ", color = TextPrimaryDark, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
