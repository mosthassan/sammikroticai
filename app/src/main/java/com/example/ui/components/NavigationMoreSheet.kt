package com.example.ui.components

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SamSecondaryBlue
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

private data class MoreMenuTile(
    val tabIndex: Int,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val testTag: String
)

/**
 * Organized Grid-Card ModalBottomSheet for the 5th bottom navigation tab ("المزيد").
 * Splits secondary owner modules into two clear domains:
 * 1) المخزون والعملاء والمشتريات
 * 2) التقارير والرقابة المحاسبية
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavigationMoreSheet(
    activeTabIndex: Int,
    canAccessPurchases: Boolean,
    canAccessReports: Boolean,
    canAccessAudit: Boolean,
    onSelectTab: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val operationsAndStock = buildList {
        add(
            MoreMenuTile(
                tabIndex = 6,
                title = "الكروت والباقات",
                subtitle = "الفئات، المخزن، والاستوديو",
                icon = Icons.Default.Style,
                accent = MikroTikCyan,
                testTag = "more_card_packages_studio"
            )
        )
        add(
            MoreMenuTile(
                tabIndex = 5,
                title = "العملاء والبقالات",
                subtitle = "نقاط البيع وكشوفات الذمم",
                icon = Icons.Default.Store,
                accent = SemanticIncomeGreen,
                testTag = "more_card_parties"
            )
        )
        if (canAccessPurchases) {
            add(
                MoreMenuTile(
                    tabIndex = 4,
                    title = "المشتريات والأصول",
                    subtitle = "مشتريات الروابط والأجهزة",
                    icon = Icons.Default.ShoppingCart,
                    accent = SemanticWarningAmber,
                    testTag = "more_card_purchases"
                )
            )
        }
    }

    val reportsAndAudit = buildList {
        if (canAccessReports) {
            add(
                MoreMenuTile(
                    tabIndex = 8,
                    title = "التقارير المالية",
                    subtitle = "الأرباح، التدفق، وحصص الشركاء",
                    icon = Icons.Default.Assessment,
                    accent = SamSecondaryBlue,
                    testTag = "more_card_reports"
                )
            )
        }
        if (canAccessAudit) {
            add(
                MoreMenuTile(
                    tabIndex = 9,
                    title = "الرقابة المحاسبية",
                    subtitle = "اتزان IFRS واليومية والميزان",
                    icon = Icons.Default.Security,
                    accent = AiGeminiPurple,
                    testTag = "more_card_audit"
                )
            )
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkSurface,
        contentColor = TextPrimaryDark,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "أقسام الإدارة والتقارير",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                Text(
                    text = "وصول سريع ومنظم للمخزون والعملاء والتقارير والرقابة المحاسبية",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )
            }

            if (operationsAndStock.isNotEmpty()) {
                MoreSectionLabel(title = "المخزون والعملاء والمشتريات")
                MoreGridCards(
                    items = operationsAndStock,
                    activeTabIndex = activeTabIndex,
                    onSelect = { index ->
                        onDismiss()
                        onSelectTab(index)
                    }
                )
            }

            if (reportsAndAudit.isNotEmpty()) {
                HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                MoreSectionLabel(title = "التقارير والرقابة المحاسبية")
                MoreGridCards(
                    items = reportsAndAudit,
                    activeTabIndex = activeTabIndex,
                    onSelect = { index ->
                        onDismiss()
                        onSelectTab(index)
                    }
                )
            }
        }
    }
}

@Composable
private fun MoreSectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = BrandCyanPrimary
    )
}

@Composable
private fun MoreGridCards(
    items: List<MoreMenuTile>,
    activeTabIndex: Int,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { tile ->
                    val isSelected = activeTabIndex == tile.tabIndex
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) tile.accent.copy(alpha = 0.16f) else CyberDarkCardElevated,
                        border = BorderStroke(
                            width = if (isSelected) 1.4.dp else 1.dp,
                            color = if (isSelected) tile.accent.copy(alpha = 0.75f) else CyberBorder
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 92.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(tile.tabIndex) }
                            .testTag(tile.testTag)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(tile.accent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = tile.icon,
                                        contentDescription = tile.title,
                                        tint = tile.accent,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                                if (isSelected) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = tile.accent.copy(alpha = 0.2f)
                                    ) {
                                        Text(
                                            text = "مفتوح",
                                            color = tile.accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = tile.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimaryDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tile.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondaryDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
