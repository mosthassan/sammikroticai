package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.subscription.SubscriptionStatus
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticWarningAmber

/**
 * Non-blocking 80% Capacity & Grace-Period motivational banner shown on Dashboard, Sales, and Network Devices.
 */
@Composable
fun SubscriptionCapacityBanner(
    subscriptionStatus: SubscriptionStatus,
    monthlyInvoicesCount: Int,
    devicesCount: Int,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val invoiceThreshold = (SubscriptionLimits.FREE_MAX_MONTHLY_INVOICES * SubscriptionLimits.CAPACITY_WARNING_PERCENT) / 100 // 120
    val deviceThreshold = 2 // >= 2 of 3 devices (67% -> 80% rounded up for small cap 3)

    val isPaidActive = subscriptionStatus.isPro && !subscriptionStatus.isExpired

    if (subscriptionStatus.isGracePeriod && !subscriptionStatus.isExpired) {
        val remDays = subscriptionStatus.remainingDays ?: 0L
        Card(
            modifier = modifier
                .fillMaxWidth()
                .testTag("banner_subscription_grace_period"),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF2D1B06)),
            border = BorderStroke(1.dp, SemanticWarningAmber)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = SemanticWarningAmber,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "انتهى اشتراكك — فترة سماح مجانية ($remDays يوم متبقي)",
                            color = SemanticWarningAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "عملك مستمر دون انقطاع. جدّد الاشتراك قبل انتهاء فترة السماح للحفاظ على المزايا الاحترافية.",
                            color = Color(0xFFFDE68A),
                            fontSize = 11.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onUpgradeClick,
                    border = BorderStroke(1.dp, SemanticWarningAmber),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SemanticWarningAmber),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("تجديد", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    if (isPaidActive) return

    val showInvoiceWarning = monthlyInvoicesCount >= invoiceThreshold
    val showDeviceWarning = devicesCount >= deviceThreshold
    if (!showInvoiceWarning && !showDeviceWarning && !subscriptionStatus.isEmergencyExtensionActive) return

    val accentColor = if (monthlyInvoicesCount >= SubscriptionLimits.FREE_MAX_MONTHLY_INVOICES ||
        devicesCount >= SubscriptionLimits.FREE_MAX_DEVICES
    ) {
        SemanticExpenseRed
    } else {
        SemanticWarningAmber
    }

    val headline = when {
        subscriptionStatus.isEmergencyExtensionActive ->
            "وضع الطوارئ مفعّل (48 ساعة) — يمكنك إتمام فواتيرك بحرية"
        showInvoiceWarning ->
            "استهلكت $monthlyInvoicesCount من ${SubscriptionLimits.FREE_MAX_MONTHLY_INVOICES} فاتورة هذا الشهر!"
        else ->
            "اقتربت من حد الأجهزة: $devicesCount من ${SubscriptionLimits.FREE_MAX_DEVICES} أجهزة"
    }

    val subtext = if (showInvoiceWarning) {
        "بادر بالترقية إلى Pro للحصول على فواتير غير محدودة ونسخ سحابي تلقائي بدون علامة مائية."
    } else {
        "قم بالترقية لإضافة راوترات وأجهزة شبكات غير محدودة ومراقبة لحظية متكاملة."
    }

    val progress = if (showInvoiceWarning) {
        (monthlyInvoicesCount.toFloat() / SubscriptionLimits.FREE_MAX_MONTHLY_INVOICES).coerceIn(0f, 1f)
    } else {
        (devicesCount.toFloat() / SubscriptionLimits.FREE_MAX_DEVICES).coerceIn(0f, 1f)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("banner_capacity_warning_80"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF151E2E)),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.TrendingUp,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = headline,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = subtext,
                            color = Color.LightGray,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onUpgradeClick,
                    border = BorderStroke(1.dp, Color(0xFFFFD700)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFFD700)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("btn_banner_upgrade_now")
                ) {
                    Icon(
                        imageVector = Icons.Default.WorkspacePremium,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("ترقية", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = accentColor,
                trackColor = BrandCyanPrimary.copy(alpha = 0.15f)
            )
        }
    }
}
