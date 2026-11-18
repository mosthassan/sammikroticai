package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.RouterInterfaceOption
import com.example.data.network.SmartEngineerToolType
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartEngineerScreen(
    viewModel: AppViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onNavigateBack)

    val activeProfile by viewModel.activeRouterProfile.collectAsState()
    val state by viewModel.smartEngineerState.collectAsState()
    val diagnosticsState by viewModel.networkDiagnosticsState.collectAsState()
    val liveInterfaces by viewModel.liveInterfaces.collectAsState()

    // 0: تشخيص الشبكة الميداني (الطبيب الذكي - قراءة فقط), 1: أدوات الهندسة والصيانة
    var selectedSectionTab by rememberSaveable { mutableIntStateOf(0) }
    var pendingConfirmTool by remember { mutableStateOf<SmartEngineerToolType?>(null) }
    var showMultiWanWizard by remember { mutableStateOf(false) }
    var showSafeFixPreviewDialog by remember { mutableStateOf(false) }

    // Lifecycle-aware guard: periodic diagnostics runs ONLY while this screen & tab are visible
    DisposableEffect(selectedSectionTab) {
        viewModel.setNetworkDiagnosticsScreenVisible(selectedSectionTab == 0)
        onDispose {
            viewModel.setNetworkDiagnosticsScreenVisible(false)
        }
    }

    val availableInterfaces = remember(state.routerInterfaces, liveInterfaces) {
        if (state.routerInterfaces.isNotEmpty()) {
            state.routerInterfaces
        } else {
            liveInterfaces.map {
                RouterInterfaceOption(
                    name = it.name,
                    type = it.category.name,
                    running = it.isRunning,
                    macAddress = it.macAddress
                )
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            modifier = modifier
                .fillMaxSize()
                .background(CyberDarkCanvas),
            containerColor = CyberDarkCanvas,
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Engineering,
                                contentDescription = "مهندس سام الذكي",
                                tint = MikroTikCyan,
                                modifier = Modifier.size(24.dp)
                            )
                            Column {
                                Text(
                                    text = "مهندس سام الذكي",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = activeProfile?.let { "${it.name} (${it.host})" } ?: "لا يوجد راوتر نشط",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (activeProfile != null) MikroTikCyan else SemanticExpenseRed
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("btn_smart_engineer_back")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "رجوع",
                                tint = TextPrimaryDark
                            )
                        }
                    },
                    actions = {
                        state.auditReport?.let { report ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MikroTikCyan.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.5f)),
                                modifier = Modifier.padding(end = 10.dp)
                            ) {
                                Text(
                                    text = report.majorVersion.labelAr,
                                    color = MikroTikCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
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
                    .background(CyberDarkCanvas),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TabRow(
                    selectedTabIndex = selectedSectionTab,
                    containerColor = CyberDarkSurface,
                    contentColor = MikroTikCyan,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Tab(
                        selected = selectedSectionTab == 0,
                        onClick = { selectedSectionTab = 0 },
                        modifier = Modifier.testTag("smart_engineer_tab_diagnostics"),
                        text = {
                            Text(
                                text = "تشخيص الشبكة الميداني",
                                fontWeight = if (selectedSectionTab == 0) FontWeight.ExtraBold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }
                    )
                    Tab(
                        selected = selectedSectionTab == 1,
                        onClick = { selectedSectionTab = 1 },
                        modifier = Modifier.testTag("smart_engineer_tab_tools"),
                        text = {
                            Text(
                                text = "أدوات الهندسة والصيانة",
                                fontWeight = if (selectedSectionTab == 1) FontWeight.ExtraBold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }
                    )
                }

                if (selectedSectionTab == 0) {
                    NetworkDiagnosticsTabContent(
                        state = diagnosticsState,
                        routerHost = activeProfile?.host,
                        onRunScanNow = { viewModel.runNetworkDiagnosticsScan() },
                        onToggleAutoRefresh = { viewModel.setNetworkDiagnosticsAutoRefresh(it) },
                        onToggleShowDiff = { viewModel.toggleShowDiffWithHealthy() },
                        onToggleTrustedMac = { viewModel.toggleDiagnosticTrustedMac(it) },
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                    if (!state.errorMessage.isNullOrBlank()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SemanticExpenseRed.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_engineer_error_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = "خطأ",
                                        tint = SemanticExpenseRed,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = state.errorMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimaryDark
                                    )
                                }
                            }
                        }
                    } else if (!state.statusMessage.isNullOrBlank()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SemanticIncomeGreen.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_engineer_status_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = "حالة التنفيذ",
                                        tint = SemanticIncomeGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = state.statusMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimaryDark
                                    )
                                }
                            }
                        }
                    }

                    // Mandatory Production Safety Backup Warning Banner
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SemanticWarningAmber.copy(alpha = 0.14f),
                            border = BorderStroke(1.5.dp, SemanticWarningAmber.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("smart_engineer_backup_warning_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = "تحذير النسخة الاحتياطية",
                                    tint = SemanticWarningAmber,
                                    modifier = Modifier.size(26.dp)
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "تنبيه هام قبل أي تعديل",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = SemanticWarningAmber
                                    )
                                    Text(
                                        text = "يجب أخذ نسخة احتياطية للراوتر قبل إجراء أي أمر أو تعديل على الشبكة الحية.",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimaryDark
                                    )
                                }
                            }
                        }
                    }

                    // Section 1: 1-Click AI Health Audit
                    item {
                        SmartEngineerAuditHeroCard(
                            routerHost = activeProfile?.host,
                            report = state.auditReport,
                            isAuditing = state.isAuditing,
                            isAutoFixing = state.isAutoFixing,
                            isBusy = state.isBusy,
                            onRunAudit = { viewModel.runSmartEngineerHealthAudit() },
                            onAutoFix = { showSafeFixPreviewDialog = true }
                        )
                    }

                    // Section 2 Header: 7 Engineering Tools
                    item {
                        Column(
                            modifier = Modifier.padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "أدوات الصيانة والهندسة الذكية (بضغطة زر)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "أوامر RouterOS متقدمة متوافقة مع الإصدارين v6 و v7 مع تأكيد قبل التطبيق.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark
                            )
                        }
                    }

                    items(SmartEngineerToolType.entries, key = { it.name }) { tool ->
                        SmartEngineerToolCard(
                            tool = tool,
                            isRunningThisTool = state.runningTool == tool,
                            isBusy = state.isBusy,
                            onActionClick = {
                                if (tool.requiresWizard) {
                                    showMultiWanWizard = true
                                } else {
                                    pendingConfirmTool = tool
                                }
                            }
                        )
                    }

                    // Section 3: Execution Log
                    item {
                        SmartEngineerExecutionLogCard(
                            logs = state.executionLogs,
                            onClearLogs = { viewModel.clearSmartEngineerExecutionLogs() }
                        )
                    }
                    }
                }
            }
        }
    }

    pendingConfirmTool?.let { tool ->
        ConfirmSmartEngineerToolDialog(
            tool = tool,
            onConfirm = {
                pendingConfirmTool = null
                viewModel.executeSmartEngineerTool(tool)
            },
            onDismiss = { pendingConfirmTool = null }
        )
    }

    if (showMultiWanWizard) {
        MultiWanPccWizardDialog(
            availableInterfaces = availableInterfaces,
            onExecute = { wan1, wan2 ->
                showMultiWanWizard = false
                viewModel.executeSmartEngineerTool(
                    tool = SmartEngineerToolType.MULTI_WAN_PCC,
                    wan1 = wan1,
                    wan2 = wan2
                )
            },
            onDismiss = { showMultiWanWizard = false }
        )
    }

    if (showSafeFixPreviewDialog) {
        val proposals = state.auditReport?.buildSafeFixProposals().orEmpty()
        if (proposals.isNotEmpty()) {
            SafeFixPreviewDialog(
                proposals = proposals,
                onConfirmSelected = { selected ->
                    showSafeFixPreviewDialog = false
                    viewModel.executeSelectedSmartEngineerFixes(selected)
                },
                onDismiss = { showSafeFixPreviewDialog = false }
            )
        } else {
            showSafeFixPreviewDialog = false
        }
    }
}
