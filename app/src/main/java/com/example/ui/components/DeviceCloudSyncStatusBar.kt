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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.DeviceCloudSyncState
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

/**
 * Unified compact cloud sync & router reachability status bar shared across:
 * - Network Devices & Hub screens
 * - Live Device Monitor & Neighbors screen
 * - WiFi Spectrum Inspector screen
 *
 * Keeps local devices immediately visible and actionable even when the router is unreachable
 * (Phase 1.4 offline-first guarantee) while showing explicit sync status and 1-tap retry.
 */
@Composable
fun DeviceCloudSyncStatusBar(
    cloudSyncState: DeviceCloudSyncState,
    isRouterReachable: Boolean?,
    activeRouterHost: String,
    lastSyncTimeText: String,
    onRetrySync: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasSyncError = !cloudSyncState.lastError.isNullOrBlank() && !cloudSyncState.isSyncing && !cloudSyncState.isCloudSynced
    val syncAccent = when {
        cloudSyncState.isSyncing -> MikroTikCyan
        cloudSyncState.isCloudSynced -> StatusOnline
        hasSyncError -> SemanticExpenseRed
        else -> SemanticWarningAmber
    }
    val showRouterUnavailable = isRouterReachable == false || activeRouterHost.isBlank()

    Surface(
        color = CyberDarkCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasSyncError) SemanticExpenseRed.copy(alpha = 0.55f) else CyberBorder
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("device_cloud_sync_status_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                    if (cloudSyncState.isSyncing) {
                        CircularProgressIndicator(
                            color = MikroTikCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = when {
                                cloudSyncState.isCloudSynced -> Icons.Default.CloudDone
                                hasSyncError -> Icons.Default.CloudOff
                                else -> Icons.Default.CloudSync
                            },
                            contentDescription = "حالة المزامنة السحابية للأجهزة",
                            tint = syncAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = cloudSyncState.statusLabel,
                            color = syncAccent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (hasSyncError) {
                            Text(
                                text = cloudSyncState.lastError.orEmpty(),
                                color = TextSecondaryDark,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    color = syncAccent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, syncAccent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !cloudSyncState.isSyncing) { onRetrySync() }
                        .testTag("btn_unified_sync_devices_retry")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = when {
                                cloudSyncState.isSyncing -> "جارٍ..."
                                hasSyncError -> "إعادة المحاولة"
                                cloudSyncState.isCloudSynced -> "مزامنة"
                                else -> "مزامنة الآن"
                            },
                            color = syncAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (showRouterUnavailable) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SemanticWarningAmber.copy(alpha = 0.10f))
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                        .testTag("badge_router_unavailable"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(SemanticWarningAmber)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Router,
                            contentDescription = "الراوتر غير متاح",
                            tint = SemanticWarningAmber,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "الراوتر غير متاح — عرض الأجهزة المحفوظة محلياً",
                            color = TextPrimaryDark,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "آخر فحص: $lastSyncTimeText",
                        color = TextSecondaryDark,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
