package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.domain.network.RouterBackupCategory
import com.example.domain.network.RouterBackupFile
import com.example.domain.network.RouterBackupParser
import com.example.domain.network.RouterBackupTab
import com.example.domain.network.RouterStorageLocation
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterBackupManagerScreen(
    onNavigateBack: () -> Unit,
    onOpenRouterLogin: () -> Unit,
    networkNameHint: String? = null,
    modifier: Modifier = Modifier,
    viewModel: RouterBackupManagerViewModel = viewModel()
) {
    BackHandler { onNavigateBack() }

    val uiState by viewModel.uiState.collectAsState()
    var activeTab by rememberSaveable { mutableStateOf(RouterBackupTab.SYSTEM) }
    var createDialogCategory by remember { mutableStateOf<RouterBackupCategory?>(null) }
    var restoreTargetFile by remember { mutableStateOf<RouterBackupFile?>(null) }
    var deleteTargetFile by remember { mutableStateOf<RouterBackupFile?>(null) }

    val systemBackups = remember(uiState.backups) {
        uiState.backups.filter { it.tab == RouterBackupTab.SYSTEM }
    }
    val userManBackups = remember(uiState.backups) {
        uiState.backups.filter { it.tab == RouterBackupTab.USER_MANAGER }
    }
    val visibleBackups = if (activeTab == RouterBackupTab.SYSTEM) systemBackups else userManBackups
    val totalSizeBytes = remember(uiState.backups) { uiState.backups.sumOf { it.sizeBytes } }
    val primaryDisk = uiState.storageLocations.firstOrNull()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "إدارة النسخ الاحتياطي للراوتر",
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
                        modifier = Modifier.testTag("router_backup_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = TextPrimaryDark
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshInventory() },
                        enabled = !uiState.isLoading && !uiState.isActionBusy,
                        modifier = Modifier.testTag("router_backup_refresh_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث قائمة النسخ",
                            tint = BrandCyanPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (uiState.isActionBusy || uiState.isLoading) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = BrandCyanPrimary
                                )
                                Text(
                                    text = uiState.busyMessage ?: "جاري الاتصال بالراوتر وجلب النسخ الاحتياطية...",
                                    color = TextPrimaryDark,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = BrandCyanPrimary
                            )
                        }
                    }
                }
            }

            if (!uiState.statusMessage.isNullOrBlank()) {
                item {
                    Surface(
                        color = StatusOnlineBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = uiState.statusMessage.orEmpty(),
                                color = StatusOnline,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.clearBannerMessages() }) {
                                Text("إخفاء", color = StatusOnline, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            }

            if (!uiState.errorMessage.isNullOrBlank()) {
                item {
                    Surface(
                        color = StatusOfflineBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = uiState.errorMessage.orEmpty(),
                                color = SemanticExpenseRed,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (!uiState.hasActiveRouter) {
                                Button(
                                    onClick = onOpenRouterLogin,
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("فتح بوابة الراوترات", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Router Storage Summary Card
            if (uiState.inventory != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        border = BorderStroke(1.dp, CyberBorder),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = uiState.inventory?.routerIdentity.orEmpty(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimaryDark
                                    )
                                    val osVer = uiState.inventory?.routerOsVersion.orEmpty()
                                    if (osVer.isNotBlank()) {
                                        Text(
                                            text = "RouterOS $osVer • ${uiState.storageLocations.size} وحدة تخزين",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondaryDark
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = BrandCyanPrimary.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "${uiState.backups.size} نسخة • ${RouterBackupParser.formatFileSize(totalSizeBytes)}",
                                        color = BrandCyanPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            if (primaryDisk?.freeSpaceBytes != null) {
                                val isLow = primaryDisk.isLowSpace
                                val diskColor = if (isLow) SemanticWarningAmber else StatusOnline
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isLow) Icons.Default.Warning else Icons.Default.Storage,
                                        contentDescription = null,
                                        tint = diskColor,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "المساحة الحرة بالذاكرة الداخلية: ${RouterBackupParser.formatFileSize(primaryDisk.freeSpaceBytes)}" +
                                            (if (isLow) " (مساحة منخفضة — يُنصح بالحفظ على قرص خارجي)" else ""),
                                        color = diskColor,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Section 1: Create Backup Actions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "إنشاء نسخة احتياطية جديدة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "احفظ إعدادات الراوتر أو قاعدة بيانات User Manager أو سكربت .rsc مباشرة على قرص الراوتر.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryDark
                        )
                    }

                    Button(
                        onClick = { createDialogCategory = RouterBackupCategory.SYSTEM_BACKUP },
                        enabled = !uiState.isActionBusy && uiState.hasActiveRouter,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AiGeminiPurple,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("btn_create_system_backup")
                    ) {
                        Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("إنشاء نسخة النظام (.backup)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }

                    Button(
                        onClick = { createDialogCategory = RouterBackupCategory.USER_MANAGER },
                        enabled = !uiState.isActionBusy && uiState.hasActiveRouter,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0F766E),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("btn_create_userman_backup")
                    ) {
                        Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("إنشاء نسخة User Manager", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }

                    OutlinedButton(
                        onClick = { createDialogCategory = RouterBackupCategory.RSC_SCRIPT },
                        enabled = !uiState.isActionBusy && uiState.hasActiveRouter,
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("btn_create_rsc_export")
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(19.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "تصدير سكربت نصي (.rsc)",
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp
                        )
                    }
                }
            }

            // Section 2: Saved Backups Segmented Switcher
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "النسخ المحفوظة على الراوتر",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = CyberDarkCardElevated,
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BackupSegmentTab(
                                label = "النظام (${systemBackups.size})",
                                icon = Icons.Default.Router,
                                selected = activeTab == RouterBackupTab.SYSTEM,
                                onClick = { activeTab = RouterBackupTab.SYSTEM },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("tab_backups_system")
                            )
                            BackupSegmentTab(
                                label = "User Manager (${userManBackups.size})",
                                icon = Icons.Default.Group,
                                selected = activeTab == RouterBackupTab.USER_MANAGER,
                                onClick = { activeTab = RouterBackupTab.USER_MANAGER },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("tab_backups_userman")
                            )
                        }
                    }
                }
            }

            if (visibleBackups.isEmpty() && !uiState.isLoading) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        border = BorderStroke(1.dp, CyberBorder),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SdStorage,
                                contentDescription = null,
                                tint = TextSecondaryDark,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = if (activeTab == RouterBackupTab.SYSTEM) {
                                    "لا توجد نسخ نظام (.backup أو .rsc) محفوظة حالياً"
                                } else {
                                    "لا توجد نسخ User Manager محفوظة حالياً"
                                },
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp
                            )
                            Text(
                                text = "استخدم أزرار الإنشاء بالأعلى لحفظ نسخة احتياطية آمنة على قرص الراوتر.",
                                color = TextSecondaryDark,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(visibleBackups, key = { index, item -> safeLazyKey("${item.id}_${item.fullName}", index) }) { _, file ->
                    RouterBackupFileCard(
                        file = file,
                        isBusy = uiState.isActionBusy,
                        onRestoreClick = { restoreTargetFile = file },
                        onDeleteClick = { deleteTargetFile = file }
                    )
                }
            }
        }
    }

    // Create Backup Modal Dialog
    createDialogCategory?.let { category ->
        CreateRouterBackupDialog(
            category = category,
            networkNameHint = networkNameHint,
            storageLocations = uiState.storageLocations,
            onDismiss = { createDialogCategory = null },
            onConfirm = { name, diskPrefix, password, dontEncrypt, showSensitive ->
                createDialogCategory = null
                viewModel.createBackup(
                    category = category,
                    rawName = name,
                    storagePrefix = diskPrefix,
                    password = password,
                    dontEncrypt = dontEncrypt,
                    showSensitiveRsc = showSensitive
                )
            }
        )
    }

    // Strict Restore Confirmation Dialog (Requires typing "أوافق")
    restoreTargetFile?.let { target ->
        RestoreRouterBackupDialog(
            file = target,
            onDismiss = { restoreTargetFile = null },
            onConfirmRestore = { password ->
                restoreTargetFile = null
                viewModel.restoreBackup(file = target, password = password)
            }
        )
    }

    // Standard Delete Confirmation Dialog
    deleteTargetFile?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTargetFile = null },
            title = {
                Text("حذف النسخة الاحتياطية", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    text = "هل أنت متأكد من حذف الملف (${target.fullName}) نهائياً من ذاكرة الراوتر؟ لا يمكن التراجع بعد الحذف.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val file = target
                        deleteTargetFile = null
                        viewModel.deleteBackup(file)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dialog_confirm_delete_backup")
                ) {
                    Text("تأكيد الحذف", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTargetFile = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun BackupSegmentTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = if (selected) BrandCyanPrimary else Color.Transparent,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color.Black else TextSecondaryDark,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) Color.Black else TextPrimaryDark,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RouterBackupFileCard(
    file: RouterBackupFile,
    isBusy: Boolean,
    onRestoreClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val badgeColor = when (file.category) {
        RouterBackupCategory.SYSTEM_BACKUP -> AiGeminiPurple
        RouterBackupCategory.RSC_SCRIPT -> MikroTikCyan
        RouterBackupCategory.USER_MANAGER -> SemanticIncomeGreen
    }
    val icon = when (file.category) {
        RouterBackupCategory.SYSTEM_BACKUP -> Icons.Default.Router
        RouterBackupCategory.RSC_SCRIPT -> Icons.Default.Code
        RouterBackupCategory.USER_MANAGER -> Icons.Default.Group
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("backup_card_${file.displayName}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(badgeColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.displayName,
                        color = TextPrimaryDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (file.storageRoot.isNotBlank()) {
                        Text(
                            text = "القرص: ${file.storageRoot}/",
                            color = BrandCyanPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = file.category.labelAr,
                        color = badgeColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Default.CalendarToday, contentDescription = null, tint = TextSecondaryDark, modifier = Modifier.size(14.dp))
                    Text(
                        text = file.creationTime,
                        color = TextSecondaryDark,
                        fontSize = 11.5.sp
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Default.SdStorage, contentDescription = null, tint = TextSecondaryDark, modifier = Modifier.size(14.dp))
                    Text(
                        text = RouterBackupParser.formatFileSize(file.sizeBytes),
                        color = TextPrimaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onRestoreClick,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticIncomeGreen,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (file.category == RouterBackupCategory.RSC_SCRIPT) "استيراد السكربت" else "استعادة هذه النسخة",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onDeleteClick,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "حذف",
                        color = SemanticExpenseRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateRouterBackupDialog(
    category: RouterBackupCategory,
    networkNameHint: String?,
    storageLocations: List<RouterStorageLocation>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, diskPrefix: String, password: String?, dontEncrypt: Boolean, showSensitive: Boolean) -> Unit
) {
    var nameInput by remember {
        mutableStateOf(RouterBackupParser.buildDefaultBackupName(networkNameHint, category))
    }
    var selectedDisk by remember {
        mutableStateOf(storageLocations.firstOrNull()?.pathPrefix.orEmpty())
    }
    var encryptWithPassword by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var showSensitiveRsc by remember { mutableStateOf(true) }

    val activeDiskObj = storageLocations.firstOrNull { it.pathPrefix == selectedDisk }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when (category) {
                    RouterBackupCategory.SYSTEM_BACKUP -> "إنشاء نسخة النظام (.backup)"
                    RouterBackupCategory.USER_MANAGER -> "إنشاء نسخة User Manager"
                    RouterBackupCategory.RSC_SCRIPT -> "تصدير سكربت الإعدادات (.rsc)"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("اسم النسخة (بدون امتداد)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_backup_name")
                )

                // Disk Picker showing available free space + low space warning
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "مكان الحفظ (قرص التخزين)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = BrandCyanPrimary
                    )
                    storageLocations.forEach { disk ->
                        val isSelected = selectedDisk == disk.pathPrefix
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.14f) else CyberDarkSurface,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isSelected -> BrandCyanPrimary
                                    disk.isLowSpace -> SemanticWarningAmber.copy(alpha = 0.6f)
                                    else -> CyberBorder
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { selectedDisk = disk.pathPrefix }
                                .testTag("disk_option_${disk.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedDisk = disk.pathPrefix }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = disk.labelAr,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp,
                                        color = TextPrimaryDark
                                    )
                                    val freeLabel = disk.freeSpaceBytes?.let { free ->
                                        val pctSuffix = disk.freePercent?.let { " ($it%)" }.orEmpty()
                                        "متاح: ${RouterBackupParser.formatFileSize(free)}$pctSuffix"
                                    } ?: "المساحة الحرة غير محددة من الراوتر"
                                    Text(
                                        text = freeLabel,
                                        fontSize = 11.sp,
                                        color = if (disk.isLowSpace) SemanticWarningAmber else TextSecondaryDark,
                                        fontWeight = if (disk.isLowSpace) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    if (activeDiskObj?.isLowSpace == true) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = StatusWarningBg,
                            border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = SemanticWarningAmber, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "تنبيه: المساحة الفارغة في هذا القرص منخفضة جداً، قد يفشل الحفظ إذا امتلأ القرص.",
                                    color = SemanticWarningAmber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                if (category == RouterBackupCategory.SYSTEM_BACKUP) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("تشفير النسخة بكلمة مرور", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                            Text("اختياري لحماية ملف .backup", fontSize = 11.sp, color = TextSecondaryDark)
                        }
                        Switch(
                            checked = encryptWithPassword,
                            onCheckedChange = { encryptWithPassword = it }
                        )
                    }
                    if (encryptWithPassword) {
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("كلمة مرور التشفير") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (category == RouterBackupCategory.RSC_SCRIPT) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CyberDarkSurface,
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "تضمين كلمات المرور الحساسة (show-sensitive)",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = "مهم في RouterOS v7 لتضمين أسرار PPP/Hotspot/VPN داخل ملف .rsc",
                                    fontSize = 10.5.sp,
                                    color = TextSecondaryDark
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Switch(
                                checked = showSensitiveRsc,
                                onCheckedChange = { showSensitiveRsc = it },
                                modifier = Modifier.testTag("toggle_rsc_show_sensitive")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        nameInput,
                        selectedDisk,
                        if (encryptWithPassword) passwordInput else null,
                        !encryptWithPassword,
                        showSensitiveRsc
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dialog_confirm_create_backup")
            ) {
                Text("إنشاء الآن", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء")
            }
        }
    )
}

@Composable
private fun RestoreRouterBackupDialog(
    file: RouterBackupFile,
    onDismiss: () -> Unit,
    onConfirmRestore: (password: String?) -> Unit
) {
    var confirmText by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    val isConfirmed = RouterBackupParser.isRestoreConfirmationValid(confirmText)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = SemanticExpenseRed)
                Text(
                    text = if (file.category == RouterBackupCategory.RSC_SCRIPT) {
                        "تأكيد استيراد سكربت (.rsc)"
                    } else {
                        "تأكيد استعادة النسخة الاحتياطية"
                    },
                    fontWeight = FontWeight.ExtraBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "الملف المختار: ${file.fullName}",
                    fontWeight = FontWeight.Bold,
                    color = BrandCyanPrimary,
                    fontSize = 12.5.sp
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = StatusOfflineBg,
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = when (file.category) {
                            RouterBackupCategory.SYSTEM_BACKUP ->
                                "تحذير حرج: استعادة نسخة النظام ستستبدل إعدادات الراوتر الحالية بالكامل وتقوم بإعادة تشغيل الراوتر فوراً، مما سيؤدي لانقطاع مؤقت للخدمة."
                            RouterBackupCategory.USER_MANAGER ->
                                "تحذير: استعادة قاعدة بيانات User Manager ستستبدل بيانات المشتركين والكروت الحالية في اليوزرمانجر بهذه النسخة."
                            RouterBackupCategory.RSC_SCRIPT ->
                                "تنبيه مهم: الاستيراد المباشر لملفات (.rsc) مخصص لراوتر مهيأ (فارغ) أو لإعدادات غير مكررة؛ تطبيقه على راوتر يحتوي نفس القواعد قد يسبب تعارضاً أو تكراراً."
                        },
                        color = SemanticExpenseRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (file.category == RouterBackupCategory.SYSTEM_BACKUP) {
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("كلمة مرور النسخة (إن كانت مشفرة)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = confirmText,
                    onValueChange = { confirmText = it },
                    label = { Text("اكتب كلمة «أوافق» للتأكيد") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_restore_confirm_keyword")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmRestore(passwordInput.ifBlank { null }) },
                enabled = isConfirmed,
                colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dialog_confirm_restore_backup")
            ) {
                Text("تنفيذ الاستعادة", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء")
            }
        }
    )
}
