package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Icon
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.auth.AppUserRole
import com.example.data.local.entity.CardPackageEntity
import com.example.ui.cardstudio.CardStudioScreen
import com.example.ui.cardstudio.CardStudioViewModel
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.viewmodel.AppViewModel

/**
 * Dedicated Top-Level Screen for "الكروت والباقات" (Cards, Smart Voucher Wallet & Packages)
 * Integrates:
 * - Smart Voucher Wallet (`PosWalletScreen` - 1-Tap WhatsApp Dispatch)
 * - Hierarchical Voucher Distribution (`DistributeVouchersScreen` - Admin -> Agent -> POS)
 * - 3-Step Admin Voucher Vault Wizard (`AddVouchersWizardScreen`)
 * - Network Package Specifications (`PackagesStockScreen`), Quick Generation & Card Studio.
 */
@Composable
fun CardsAndPackagesMainScreen(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
    initialSubTab: Int = 0
) {
    val activeRole by viewModel.activeRole.collectAsState()
    val canAccessStudio = com.example.data.auth.RoleAccessPolicy.canAccessCardStudioGeneration(activeRole)

    // Agent mode: 0 = PosWalletScreen, 1 = DistributeVouchersScreen, 2 = PackagesStockScreen
    if (!canAccessStudio || activeRole == AppUserRole.DISTRIBUTOR_AGENT) {
        var agentSubTab by rememberSaveable { mutableIntStateOf(0) }
        Column(modifier = modifier.fillMaxSize()) {
            ScrollableTabRow(
                selectedTabIndex = agentSubTab,
                containerColor = CyberDarkCardElevated,
                contentColor = Color.White,
                edgePadding = 12.dp
            ) {
                Tab(
                    selected = agentSubTab == 0,
                    onClick = { agentSubTab = 0 },
                    text = { Text("محفظتي والبيع الفوري ⚡", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    icon = {
                        Icon(
                            Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (agentSubTab == 0) SemanticIncomeGreen else Color.LightGray
                        )
                    },
                    modifier = Modifier.testTag("subtab_agent_pos_wallet")
                )
                Tab(
                    selected = agentSubTab == 1,
                    onClick = { agentSubTab = 1 },
                    text = { Text("تغذية محافظ البقالات 🔄", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    icon = {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (agentSubTab == 1) BrandCyanPrimary else Color.LightGray
                        )
                    },
                    modifier = Modifier.testTag("subtab_agent_distribute_vouchers")
                )
                Tab(
                    selected = agentSubTab == 2,
                    onClick = { agentSubTab = 2 },
                    text = { Text("باقات الشبكة 📦", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                    icon = {
                        Icon(
                            Icons.Default.Inventory,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (agentSubTab == 2) BrandCyanPrimary else Color.LightGray
                        )
                    },
                    modifier = Modifier.testTag("subtab_agent_packages_stock")
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                when (agentSubTab) {
                    0 -> PosWalletScreen(viewModel = viewModel)
                    1 -> DistributeVouchersScreen(viewModel = viewModel)
                    else -> PackagesStockScreen(
                        viewModel = viewModel,
                        onNavigateToCardStudioWithPackage = null
                    )
                }
            }
        }
        return
    }

    // Owner mode:
    // 0 = باقات الكروت (PackagesStockScreen)
    // 1 = إضافة كروت للخزينة (AddVouchersWizardScreen)
    // 2 = تغذية المحافظ (DistributeVouchersScreen)
    // 3 = محفظة البيع الفوري (PosWalletScreen)
    // 4 = توليد الكروت (QuickCardGeneratorScreen)
    // 5 = استوديو التصاميم (CardStudioScreen)
    var subTab by rememberSaveable { mutableIntStateOf(initialSubTab) }
    var selectedPackageForStudio by remember { mutableStateOf<CardPackageEntity?>(null) }
    val cardStudioViewModel: CardStudioViewModel = viewModel()

    Column(modifier = modifier.fillMaxSize()) {
        ScrollableTabRow(
            selectedTabIndex = subTab.coerceIn(0, 5),
            containerColor = CyberDarkCardElevated,
            contentColor = Color.White,
            edgePadding = 10.dp
        ) {
            Tab(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                text = { Text("باقات الكروت 📦", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                icon = {
                    Icon(
                        Icons.Default.Inventory,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = if (subTab == 0) BrandCyanPrimary else Color.LightGray
                    )
                },
                modifier = Modifier.testTag("subtab_packages_stock")
            )
            Tab(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                text = { Text("إضافة للخزينة ☁️", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                icon = {
                    Icon(
                        Icons.Default.CloudUpload,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = if (subTab == 1) SemanticIncomeGreen else Color.LightGray
                    )
                },
                modifier = Modifier.testTag("subtab_add_vouchers_wizard")
            )
            Tab(
                selected = subTab == 2,
                onClick = { subTab = 2 },
                text = { Text("تغذية المحافظ 🔄", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                icon = {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = if (subTab == 2) BrandCyanPrimary else Color.LightGray
                    )
                },
                modifier = Modifier.testTag("subtab_distribute_vouchers")
            )
            Tab(
                selected = subTab == 3,
                onClick = { subTab = 3 },
                text = { Text("محفظة البيع واتساب 💬", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                icon = {
                    Icon(
                        Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = if (subTab == 3) SemanticIncomeGreen else Color.LightGray
                    )
                },
                modifier = Modifier.testTag("subtab_pos_wallet")
            )
            Tab(
                selected = subTab == 4,
                onClick = { subTab = 4 },
                text = { Text("توليد الكروت ⚡", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                icon = {
                    Icon(
                        Icons.Default.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = if (subTab == 4) BrandCyanPrimary else Color.LightGray
                    )
                },
                modifier = Modifier.testTag("subtab_quick_generator")
            )
            Tab(
                selected = subTab == 5,
                onClick = { subTab = 5 },
                text = { Text("استوديو التصاميم 🎴", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                icon = {
                    Icon(
                        Icons.Default.Style,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = if (subTab == 5) BrandCyanPrimary else Color.LightGray
                    )
                },
                modifier = Modifier.testTag("subtab_card_studio")
            )
        }

        Box(modifier = Modifier.fillMaxSize()) {
            when (subTab) {
                0 -> {
                    PackagesStockScreen(
                        viewModel = viewModel,
                        onNavigateToCardStudioWithPackage = { pkg ->
                            selectedPackageForStudio = pkg
                            cardStudioViewModel.selectPackageForGeneration(pkg)
                            subTab = 4 // Switch directly to Quick Generator
                        }
                    )
                }
                1 -> {
                    AddVouchersWizardScreen(
                        viewModel = viewModel,
                        onNavigateToDistribute = { subTab = 2 }
                    )
                }
                2 -> {
                    DistributeVouchersScreen(viewModel = viewModel)
                }
                3 -> {
                    PosWalletScreen(viewModel = viewModel)
                }
                4 -> {
                    QuickCardGeneratorScreen(
                        viewModel = cardStudioViewModel,
                        onNavigateBack = { subTab = 0 },
                        onNavigateToCardStudio = { subTab = 5 },
                        appViewModel = viewModel
                    )
                }
                else -> {
                    CardStudioScreen(
                        onNavigateBack = { subTab = 0 },
                        viewModel = cardStudioViewModel,
                        onGenerateWithTemplate = { subTab = 4 }
                    )
                }
            }
        }
    }
}
