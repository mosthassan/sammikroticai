package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BrandCyanOnPrimary
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.SigningDiagnosticsReport

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SigningDiagnosticsSheet(
    report: SigningDiagnosticsReport,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    fun copyValue(label: String, value: String) {
        if (value.isBlank()) return
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, "تم نسخ $label", Toast.LENGTH_SHORT).show()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkSurface,
        contentColor = TextPrimaryDark,
        modifier = Modifier.testTag("signing_diagnostics_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(BrandCyanPrimary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fingerprint,
                            contentDescription = "فحص بصمة SHA-1",
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "تشخيص بصمة التطبيق (SHA-1) والربط",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "فحص فعلي للشهادة النشطة على هذا الهاتف وملف Firebase",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_close_signing_diagnostics")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "إغلاق التشخيص",
                        tint = TextSecondaryDark
                    )
                }
            }

            // Status Banner
            val matched = report.isRuntimeSha1MatchedInBundledConfig
            val statusColor = if (matched) SemanticIncomeGreen else SemanticExpenseRed
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = statusColor.copy(alpha = 0.14f),
                border = BorderStroke(1.2.dp, statusColor.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("signing_match_status_banner")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (matched) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (matched) {
                                "البصمة الفعلية مطابقة لملف google-services.json المدمج"
                            } else {
                                "عدم تطابق بين بصمة التشغيل الحالية وملف google-services.json المدمج"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = statusColor
                        )
                        Text(
                            text = if (matched) {
                                "إذا استمر الخطأ Error 10 من Google Play رغم التطابق، راجع خطوات OAuth Consent Screen و Web Client ID بالأسفل."
                            } else {
                                "في نسخ Google Play، يقوم المتجر بإعادة توقيع التطبيق بشهادة App Signing. يجب إضافة SHA-1 أدناه في Firebase Console ثم إعادة تنزيل google-services.json وتحديثه قبل بناء AAB جديد."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimaryDark.copy(alpha = 0.9f),
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            // Package Name & Project Card
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                border = BorderStroke(1.dp, CyberBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "معرّف الحزمة النشط (Package Name)",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondaryDark
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = BrandCyanPrimary.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "v${report.versionName} (${report.versionCode})",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandCyanPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = report.packageName,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = BrandCyanPrimary
                    )
                    Text(
                        text = "مشروع Firebase: ${report.firebaseProjectId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark
                    )
                    if (report.bundledPackageNames.isNotEmpty()) {
                        Text(
                            text = "الحزم المسجلة داخل الملف المدمج: ${report.bundledPackageNames.joinToString(" • ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticWarningAmber
                        )
                    }
                }
            }

            // Runtime SHA-1 Card
            DiagnosticCopyableValueCard(
                title = "بصمة التوقيع الفعلية على هذا الجهاز (Runtime SHA-1)",
                subtitle = "أضف هذه البصمة إلى تطبيق Android في Firebase Console ثم أعد تنزيل google-services.json",
                value = report.runtimeSha1ColonSeparated,
                badgeText = if (matched) "مطابق محلياً" else "غير موجود في الملف المدمج",
                badgeColor = statusColor,
                buttonTag = "btn_copy_runtime_sha1",
                onCopy = { copyValue("بصمة SHA-1", report.runtimeSha1ColonSeparated) }
            )

            // Runtime SHA-256 Card
            DiagnosticCopyableValueCard(
                title = "بصمة SHA-256 الفعلية",
                subtitle = "يُنصح بإضافتها أيضاً لروابط التطبيق والتحقق الكامل",
                value = report.runtimeSha256ColonSeparated,
                badgeText = null,
                badgeColor = BrandCyanPrimary,
                buttonTag = "btn_copy_runtime_sha256",
                onCopy = { copyValue("بصمة SHA-256", report.runtimeSha256ColonSeparated) }
            )

            // Active Web Client ID Card
            DiagnosticCopyableValueCard(
                title = "معرّف عميل الويب النشط (Web Client ID - Type 3)",
                subtitle = "المصدر المستخدم حالياً: ${report.webClientIdSource.labelAr}",
                value = report.activeWebClientId,
                badgeText = report.webClientIdSource.labelAr,
                badgeColor = BrandCyanPrimary,
                buttonTag = "btn_copy_web_client_id",
                onCopy = { copyValue("Web Client ID", report.activeWebClientId) }
            )

            // Bundled Cert Hashes Card
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                border = BorderStroke(1.dp, CyberBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "البصمات المسجلة داخل الملف المدمج لهذه الحزمة (${report.bundledCertHashesColonSeparated.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                    }
                    if (report.bundledCertHashesColonSeparated.isEmpty()) {
                        Text(
                            text = "لا توجد شهادات SHA-1 مسجلة للحزمة (${report.packageName}) داخل الملف المدمج.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SemanticExpenseRed
                        )
                    } else {
                        report.bundledCertHashesColonSeparated.forEachIndexed { idx, hash ->
                            Text(
                                text = "${idx + 1}. $hash",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (hash.equals(report.runtimeSha1ColonSeparated, ignoreCase = true)) {
                                    SemanticIncomeGreen
                                } else {
                                    TextSecondaryDark
                                }
                            )
                        }
                    }
                }
            }

            // Actionable Error 10 Checklist
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0C1F38)),
                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "قائمة التحقق لحل Error 10 نهائياً في Google Play",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = BrandCyanPrimary
                    )
                    HorizontalDivider(color = CyberBorder)
                    ChecklistItem(
                        number = "1",
                        text = "تحقق في Firebase Console من إضافة بصمة SHA-1 المنسوخة أعلاه (وهي بصمة App Signing من Play Console) داخل تطبيق Android الخاص بالحزمة: ${report.packageName} (وليس الحزمة المنتهية بحرف k)."
                    )
                    ChecklistItem(
                        number = "2",
                        text = "بعد إضافة البصمة في Firebase، قم بتنزيل ملف google-services.json الجديد واستبدله في المسارين: app/google-services.json و app/src/main/assets/google-services.json ثم صدّر نسخة AAB جديدة."
                    )
                    ChecklistItem(
                        number = "3",
                        text = "في Google Cloud Console، تأكد من إعداد شاشة موافقة OAuth (OAuth Consent Screen) وجعل حالتها In production (أو إضافة حسابات الاختبار تحت Testing) وتطابق Web Client ID."
                    )
                    ChecklistItem(
                        number = "4",
                        text = "تأكد أن البصمة ليست مضافة لمشروع Firebase آخر مختلف عن المشروع النشط (${report.firebaseProjectId})."
                    )
                }
            }

            // Bottom Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_refresh_signing_diagnostics")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "إعادة الفحص",
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandCyanPrimary,
                        contentColor = BrandCyanOnPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_done_signing_diagnostics")
                ) {
                    Text(
                        text = "تم",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticCopyableValueCard(
    title: String,
    subtitle: String,
    value: String,
    badgeText: String?,
    badgeColor: Color,
    buttonTag: String,
    onCopy: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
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
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark,
                    modifier = Modifier.weight(1f)
                )
                if (!badgeText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = badgeColor.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondaryDark,
                lineHeight = 16.sp
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = CyberDarkSurface,
                border = BorderStroke(1.dp, CyberBorder.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = value.ifBlank { "-" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = TextPrimaryDark,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onCopy,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(buttonTag)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "نسخ $title",
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistItem(
    number: String,
    text: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            shape = CircleShape,
            color = BrandCyanPrimary.copy(alpha = 0.18f),
            modifier = Modifier.size(22.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = number,
                    color = BrandCyanPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimaryDark.copy(alpha = 0.92f),
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f)
        )
    }
}
