package com.example.ui.components

import androidx.annotation.Keep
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.WifiTetheringError
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.auth.AppUserRole
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.SubscriptionLimits
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.WhatsAppDispatcher

private val WhatsAppGreen = Color(0xFF25D366)
private val ipv4SanitizeRegex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?:/\d{1,2})?\b""")
private val macSanitizeRegex = Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")

/**
 * Six ready-to-dispatch engineering consultation topics for network owners.
 */
@Keep
enum class NetworkConsultationTopic(
    val titleAr: String,
    val subtitleAr: String
) {
    MIKROTIK_CONFIG_SECURITY(
        titleAr = "برمجة وتأمين راوتر الميكروتك",
        subtitleAr = "ضبط الجدار الناري، تقسيم الباقات، وإغلاق الثغرات"
    ),
    STARLINK_LOAD_BALANCING(
        titleAr = "دمج خطوط وإنترنت Starlink",
        subtitleAr = "توزيع الأحمال، التحويل التلقائي، واستقرار السرعة"
    ),
    RF_INTERFERENCE_DROPS(
        titleAr = "حل مشاكل التقطيع وتشويش الواي فاي (RF)",
        subtitleAr = "تحسين القنوات وتقليل التشويش ورفع ثبات الإشارة"
    ),
    NETWORK_DESIGN_EXPANSION(
        titleAr = "تصميم أو توسعة شبكة وأبراج جديدة",
        subtitleAr = "تخطيط التغطية، الربط النقطي، وهندسة VLANs"
    ),
    EQUIPMENT_SUPPLY(
        titleAr = "توريد وتجهيز معدات شبكات وميكروتك",
        subtitleAr = "اختيار وتوفير الراوترات والأنتينات وأجهزة البث"
    ),
    ONGOING_SUPPORT_CUSTOM(
        titleAr = "دعم فني وصيانة مستمرة / استشارة مخصصة",
        subtitleAr = "متابعة دورية لحالة الشبكة أو طلب هندسي خاص"
    )
}

/**
 * Strict RBAC + dynamic configuration gate:
 * Consultation card is visible EXCLUSIVELY to `NETWORK_OWNER` when enabled in cloud settings.
 */
fun shouldShowNetworkConsultationCard(
    activeRole: AppUserRole,
    config: DynamicSubscriptionConfig
): Boolean = activeRole == AppUserRole.NETWORK_OWNER && config.consultationEnabled

/**
 * Pure, privacy-safe WhatsApp message generator for engineering consultations.
 * SECURITY CONTRACT: Never includes IP addresses, MAC addresses, router usernames,
 * passwords, ports, or sensitive credentials — strips any accidental IP/MAC tokens.
 */
fun buildNetworkConsultationWhatsAppMessage(
    topic: NetworkConsultationTopic,
    networkName: String,
    devicesCount: Int,
    planLabelAr: String
): String {
    val safeNetworkName = sanitizeConsultationField(networkName)
    val safePlanLabel = sanitizeConsultationField(planLabelAr).ifBlank { "الباقة المجانية" }
    val safeDevicesCount = devicesCount.coerceAtLeast(0)

    return buildString {
        append("مرحباً فريق مهندسي SamMikrotik،\n")
        append("أرغب في استشارة / خدمة هندسية لشبكتي:\n\n")
        append("• نوع الخدمة المطلوبة: ${topic.titleAr}\n")
        if (safeNetworkName.isNotBlank()) {
            append("• اسم الشبكة: $safeNetworkName\n")
        }
        append("• عدد الأجهزة المسجلة: $safeDevicesCount\n")
        append("• الباقة الحالية: $safePlanLabel\n\n")
        append("بانتظار تواصلكم الكريم.")
    }
}

private fun sanitizeConsultationField(raw: String): String {
    return raw
        .replace(ipv4SanitizeRegex, "")
        .replace(macSanitizeRegex, "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(80)
}

private fun topicIcon(topic: NetworkConsultationTopic): ImageVector = when (topic) {
    NetworkConsultationTopic.MIKROTIK_CONFIG_SECURITY -> Icons.Default.Security
    NetworkConsultationTopic.STARLINK_LOAD_BALANCING -> Icons.Default.SatelliteAlt
    NetworkConsultationTopic.RF_INTERFERENCE_DROPS -> Icons.Default.WifiTetheringError
    NetworkConsultationTopic.NETWORK_DESIGN_EXPANSION -> Icons.Default.CellTower
    NetworkConsultationTopic.EQUIPMENT_SUPPLY -> Icons.Default.Router
    NetworkConsultationTopic.ONGOING_SUPPORT_CUSTOM -> Icons.Default.SupportAgent
}

/**
 * Compact, high-trust engineering consultation card ("خبير شبكتك تحت الطلب")
 * opening a 6-topic ModalBottomSheet that dispatches directly via WhatsAppDispatcher.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkConsultationCard(
    networkName: String,
    devicesCount: Int,
    planLabelAr: String,
    consultationWhatsAppNumber: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showTopicSheet by rememberSaveable { mutableStateOf(false) }

    val resolvedPhone = consultationWhatsAppNumber
        .trim()
        .ifBlank { SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { showTopicSheet = true }
            .testTag("card_network_consultation"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    BrandCyanPrimary.copy(alpha = 0.55f),
                    WhatsAppGreen.copy(alpha = 0.65f)
                )
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            BrandCyanPrimary.copy(alpha = 0.08f),
                            WhatsAppGreen.copy(alpha = 0.08f)
                        )
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(BrandCyanPrimary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Engineering,
                        contentDescription = "خبير شبكتك تحت الطلب",
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(23.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "خبير شبكتك تحت الطلب",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = WhatsAppGreen.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "استشارة مباشرة",
                                color = WhatsAppGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "برمجة وتأمين ميكروتك، دمج Starlink، حل التقطيع والتشويش، وتوسعة الشبكات — تواصل مع مهندسينا الآن.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark,
                        lineHeight = 17.sp
                    )
                }
            }

            Button(
                onClick = { showTopicSheet = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = WhatsAppGreen,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(11.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_network_consultation_whatsapp")
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_whatsapp),
                    contentDescription = "واتساب",
                    tint = Color.Black,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "استشِرنا عبر واتساب",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp
                )
            }
        }
    }

    if (showTopicSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTopicSheet = false },
            sheetState = sheetState,
            containerColor = CyberDarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Build,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "كيف يمكن لمهندسينا مساعدتك في شبكتك؟",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                }
                Text(
                    text = "اختر نوع الخدمة لتجهيز رسالتك مباشرة عبر واتساب دون إرسال أي بيانات سرية للراوتر.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )

                NetworkConsultationTopic.entries.forEach { topic ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkCardElevated,
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showTopicSheet = false
                                val message = buildNetworkConsultationWhatsAppMessage(
                                    topic = topic,
                                    networkName = networkName,
                                    devicesCount = devicesCount,
                                    planLabelAr = planLabelAr
                                )
                                WhatsAppDispatcher.sendTextMessage(
                                    context = context,
                                    phoneNumber = resolvedPhone,
                                    message = message,
                                    pickerTitleAr = "تواصل مع مهندسينا عبر واتساب",
                                    pickerSubtitleAr = topic.titleAr
                                )
                            }
                            .testTag("consultation_topic_${topic.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(BrandCyanPrimary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = topicIcon(topic),
                                    contentDescription = topic.titleAr,
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = topic.titleAr,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = topic.subtitleAr,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMutedDark
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = WhatsAppGreen,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}
