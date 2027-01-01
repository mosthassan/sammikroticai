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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.notifications.AppNotification
import com.example.data.notifications.NotificationType
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class NotificationFilter(val titleAr: String) {
    ALL("الكل"),
    UNREAD("غير مقروء"),
    NETWORK_INFRA("أجهزة الشبكة"),
    ORDERS("الطلبات والكروت"),
    COMPLAINTS("الشكاوى"),
    FINANCIAL("المخزون والمالية")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationCenterScreen(
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onDeepLink: (target: String, referenceId: String?) -> Unit
) {
    BackHandler(onBack = onBack)

    val notifications by viewModel.notifications.collectAsState()
    val unreadCount by viewModel.unreadNotificationsCount.collectAsState()
    var selectedFilter by rememberSaveable { mutableStateOf(NotificationFilter.ALL) }

    val filteredNotifications = remember(notifications, selectedFilter) {
        notifications.filter { item ->
            val type = item.notificationType()
            when (selectedFilter) {
                NotificationFilter.ALL -> true
                NotificationFilter.UNREAD -> !item.isRead
                NotificationFilter.NETWORK_INFRA -> type == NotificationType.DEVICE_OUTAGE ||
                    type == NotificationType.DEVICE_RECOVERY ||
                    type == NotificationType.DEVICE_RF_DEGRADATION ||
                    type == NotificationType.DEVICE_RF_RECOVERED
                NotificationFilter.ORDERS -> type == NotificationType.POS_ORDER || type == NotificationType.VOUCHER_APPROVED
                NotificationFilter.COMPLAINTS -> type == NotificationType.COMPLAINT
                NotificationFilter.FINANCIAL -> type == NotificationType.LOW_STOCK ||
                    type == NotificationType.SUBSCRIPTION_ALERT ||
                    type == NotificationType.FINANCIAL_ALERT
            }
        }
    }

    Scaffold(
        containerColor = CyberDarkSurface,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = CyberDarkCardElevated
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("btn_notifications_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "مركز الإشعارات",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (unreadCount > 0) "$unreadCount إشعار غير مقروء" else "جميع الإشعارات مقروءة",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (unreadCount > 0) BrandCyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (unreadCount > 0) {
                        TextButton(
                            onClick = { viewModel.markAllNotificationsRead() },
                            modifier = Modifier.testTag("btn_mark_all_notifications_read")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = "تحديد الكل كمقروء",
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "تحديد الكل كمقروء",
                                color = BrandCyanPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(NotificationFilter.entries) { filter ->
                    val isSelected = selectedFilter == filter
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedFilter = filter },
                        label = {
                            Text(
                                text = filter.titleAr,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.2f),
                            selectedLabelColor = BrandCyanPrimary,
                            containerColor = CyberDarkCardElevated
                        ),
                        modifier = Modifier.testTag("filter_notifications_${filter.name.lowercase(Locale.ROOT)}")
                    )
                }
            }

            if (filteredNotifications.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(BrandCyanPrimary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsNone,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        Text(
                            text = if (selectedFilter == NotificationFilter.UNREAD) {
                                "لا توجد إشعارات غير مقروءة"
                            } else {
                                "لا توجد إشعارات حالياً"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "ستظهر هنا تنبيهات طلبات الكروت، الشكاوى، الاشتراكات، وانخفاض مخزون الباقات فور وصولها.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("notifications_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(filteredNotifications, key = { index, notification -> safeLazyKey(notification.id, index) }) { _, notification ->
                        NotificationItemCard(
                            notification = notification,
                            onClick = {
                                if (!notification.isRead) {
                                    viewModel.markNotificationRead(notification.id)
                                }
                                if (notification.deepLinkTarget.isNotBlank()) {
                                    onDeepLink(
                                        notification.deepLinkTarget,
                                        notification.referenceId.takeIf { it.isNotBlank() }
                                    )
                                }
                            }
                        )
                    }
                    item { Spacer(modifier = Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun NotificationItemCard(
    notification: AppNotification,
    onClick: () -> Unit
) {
    val type = notification.notificationType()
    val (icon, accentColor) = notificationVisuals(type)
    val isUnread = !notification.isRead

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("notification_item_${notification.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isUnread) CyberDarkCardElevated else CyberDarkCardElevated.copy(alpha = 0.65f)
        ),
        border = BorderStroke(
            width = if (isUnread) 1.2.dp else 1.dp,
            color = if (isUnread) accentColor.copy(alpha = 0.55f) else CyberBorderSubtle
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = type.labelAr,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        color = accentColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = type.labelAr,
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = formatRelativeArabicTime(notification.createdAtEpochMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isUnread) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                        }
                    }
                }

                Text(
                    text = notification.title.ifBlank { type.labelAr },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isUnread) FontWeight.ExtraBold else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (notification.body.isNotBlank()) {
                    Text(
                        text = notification.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun notificationVisuals(type: NotificationType): Pair<ImageVector, Color> {
    return when (type) {
        NotificationType.POS_ORDER -> Icons.Default.ShoppingCart to BrandCyanPrimary
        NotificationType.COMPLAINT -> Icons.Default.ReportProblem to SemanticExpenseRed
        NotificationType.VOUCHER_APPROVED -> Icons.Default.Verified to SemanticIncomeGreen
        NotificationType.SUBSCRIPTION_ALERT -> Icons.Default.WorkspacePremium to AiGeminiPurple
        NotificationType.LOW_STOCK -> Icons.Default.Inventory2 to SemanticWarningAmber
        NotificationType.FINANCIAL_ALERT -> Icons.Default.AccountBalanceWallet to MikroTikPrimary
        NotificationType.DEVICE_OUTAGE -> Icons.Default.WifiOff to SemanticExpenseRed
        NotificationType.DEVICE_RECOVERY -> Icons.Default.Router to SemanticIncomeGreen
        NotificationType.DEVICE_RF_DEGRADATION -> Icons.Default.ReportProblem to SemanticWarningAmber
        NotificationType.DEVICE_RF_RECOVERED -> Icons.Default.Router to SemanticIncomeGreen
    }
}

private fun formatRelativeArabicTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val diffMs = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        minutes < 1L -> "الآن"
        minutes < 60L -> "منذ $minutes د"
        hours < 24L -> "منذ $hours س"
        days < 7L -> "منذ $days يوم"
        else -> SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(epochMs))
    }
}
