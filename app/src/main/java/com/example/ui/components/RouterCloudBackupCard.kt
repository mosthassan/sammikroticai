package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.sync.RouterCloudBackupMeta
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prominent Material 3 card for Encrypted MikroTik RouterOS Configuration & Vouchers Cloud Backup
 * (`users/{uid}/router_backups/{routerId}`, Overwrite-Latest policy).
 *
 * Shared cleanly between `CloudSyncSheet` and `MikrotikOperationsScreen`.
 */
@Composable
fun RouterCloudBackupCard(
    backupMeta: RouterCloudBackupMeta?,
    activeRouterName: String?,
    isBusy: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    onBackupNow: () -> Unit,
    onExportRsc: () -> Unit,
    modifier: Modifier = Modifier,
    darkSurfaceStyle: Boolean = false,
    isPullingFullRsc: Boolean = false,
    fullRscErrorMessage: String? = null,
    onPullFullTextRsc: (() -> Unit)? = null
) {
    val dateFormatter = remember {
        SimpleDateFormat("yyyy-MM-dd • HH:mm", Locale.US)
    }
    val containerColor = if (darkSurfaceStyle) Color(0xFF132238) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    val primaryTextColor = if (darkSurfaceStyle) Color(0xFFF8FAFC) else MaterialTheme.colorScheme.onSurface
    val secondaryTextColor = if (darkSurfaceStyle) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_router_cloud_backup"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(BrandCyanPrimary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Router,
                            contentDescription = "نسخة احتياطية لإعدادات الراوتر والكروت",
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "نسخة احتياطية لإعدادات الراوتر والكروت",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = primaryTextColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = SemanticIncomeGreen,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "مشفر بـ AES-256-GCM • ملف (.rsc)",
                                fontSize = 11.sp,
                                color = SemanticIncomeGreen,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Last saved backup summary box
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (darkSurfaceStyle) Color(0xFF0B1628) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.22f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (backupMeta != null) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = backupMeta.identity,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = primaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = BrandCyanPrimary.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = backupMeta.sizeKbFormatted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandCyanPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Text(
                            text = "الموديل: ${backupMeta.boardName}" +
                                if (backupMeta.routerOsVersion.isNotBlank()) " • v${backupMeta.routerOsVersion}" else "",
                            fontSize = 11.sp,
                            color = secondaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val dateLabel = if (backupMeta.savedAtEpochMs > 0L) {
                                dateFormatter.format(Date(backupMeta.savedAtEpochMs))
                            } else {
                                "غير محدد"
                            }
                            Text(
                                text = "آخر حفظ: $dateLabel",
                                fontSize = 11.sp,
                                color = secondaryTextColor
                            )
                            Text(
                                text = "${backupMeta.hotspotUsersCount} كرت • ${backupMeta.hotspotProfilesCount} باقة",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BrandCyanPrimary
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "لا توجد نسخة سحابية محفوظة للراوتر بعد",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryTextColor
                        )
                        Text(
                            text = if (!activeRouterName.isNullOrBlank()) {
                                "الراوتر النشط: $activeRouterName — اضغط للحفظ المشفر الآن."
                            } else {
                                "اتصل براوتر MikroTik لحفظ إعداداته وكروته بأمان في السحابة."
                            },
                            fontSize = 11.sp,
                            color = secondaryTextColor
                        )
                    }
                }
            }

            // Overwrite-Latest storage policy hint
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = SemanticWarningAmber,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "سياسة توفير المساحة: الحفظ الجديد يستبدل النسخة السابقة تلقائياً بعد نجاح التشفير فقط.",
                    fontSize = 11.sp,
                    color = secondaryTextColor
                )
            }

            // Status / Error feedback banners
            if (!statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticIncomeGreen.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SemanticIncomeGreen,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SemanticExpenseRed,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            if (!fullRscErrorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = fullRscErrorMessage,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SemanticExpenseRed,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Action Buttons
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onBackupNow,
                    enabled = !isBusy && !isPullingFullRsc,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandCyanPrimary,
                        contentColor = Color(0xFF041424)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_backup_router_to_cloud")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF041424)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جارٍ السحب والتشفير...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    } else {
                        Icon(
                            imageVector = Icons.Default.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("حفظ وتحديث نسخة الراوتر سحابياً", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }

                if (onPullFullTextRsc != null) {
                    Button(
                        onClick = onPullFullTextRsc,
                        enabled = !isPullingFullRsc && !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SemanticIncomeGreen,
                            contentColor = Color(0xFF041424)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_pull_full_router_rsc_text")
                    ) {
                        if (isPullingFullRsc) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF041424)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جارٍ سحب النسخة النصية الكاملة...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        } else {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "أخذ نسخة نصية كاملة (.rsc) — حفظ أو مشاركة",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onExportRsc,
                    enabled = !isBusy && !isPullingFullRsc && backupMeta != null,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (backupMeta != null) BrandCyanPrimary.copy(alpha = 0.7f) else secondaryTextColor.copy(alpha = 0.3f)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (backupMeta != null) BrandCyanPrimary else secondaryTextColor
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_export_router_backup_rsc")
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("استعادة / تصدير ملف (.rsc)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}
