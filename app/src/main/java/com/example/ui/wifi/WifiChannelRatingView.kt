package com.example.ui.wifi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.ChannelScore
import com.example.data.wifi.CurrentWifiConnection
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.RecommendationAction
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiBandWidthOption
import kotlin.math.roundToInt
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen

/**
 * Arabic-localized Channel Rating View with:
 * - Current connection banner (no bottom text clipping)
 * - Bandwidth width selector (20 / 40 / 80 MHz)
 * - Interactive Channel Occupancy Heatmap with DFS badges & active channel outline
 * - DFS / CAC Radar warning notice when DFS channels (52..144) are inspected or recommended
 * - Top 3 recommended channels in green capsules + 1-tap "تطبيق القناة على السيكتور ⚡" button
 * - AI RF Advisor trigger button "تحليل الذكاء الاصطناعي للترددات 🤖"
 * - 10-star rating table color-coded: Green (8-10), Gold (5-7), Red (1-4)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WifiChannelRatingView(
    recommendation: ChannelRecommendation?,
    currentConnection: CurrentWifiConnection,
    isScanThrottlingEnabled: Boolean,
    selectedBand: WifiBand,
    onApplyChannelClick: (channel: Int, frequencyMhz: Int) -> Unit = { _, _ -> },
    onAiAdvisorClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    targetWidthMhz: Int = 20,
    onSelectWidthMhz: (Int) -> Unit = {},
    remoteCurrentChannel: Int? = null,
    inspectedChannel: Int? = null,
    onChannelInspected: (Int?) -> Unit = {},
    isRemoteMode: Boolean = false
) {
    val isReady = recommendation != null && recommendation.readiness == EvaluationReadiness.READY_FULL_SCAN
    val scores = recommendation?.allChannelScores ?: emptyList()
    val top3 = remember(recommendation, isReady) {
        if (!isReady) emptyList()
        else {
            val explicit = recommendation?.topRecommendedChannels.orEmpty()
            if (explicit.isNotEmpty()) explicit.take(3)
            else scores.sortedByDescending { it.starRating }.take(3)
        }
    }

    var selectedChannelForApply by remember(top3) {
        mutableStateOf(top3.firstOrNull())
    }

    val widthOptions = remember(selectedBand) {
        if (selectedBand == WifiBand.BAND_2_4_GHZ || selectedBand == WifiBand.SUPERCHANNEL_2G) {
            listOf(
                WifiBandWidthOption.WIDTH_5,
                WifiBandWidthOption.WIDTH_10,
                WifiBandWidthOption.WIDTH_20,
                WifiBandWidthOption.WIDTH_40
            )
        } else {
            listOf(
                WifiBandWidthOption.WIDTH_5,
                WifiBandWidthOption.WIDTH_10,
                WifiBandWidthOption.WIDTH_20,
                WifiBandWidthOption.WIDTH_40,
                WifiBandWidthOption.WIDTH_80,
                WifiBandWidthOption.WIDTH_160
            )
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("wifi_channel_rating_view"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            // 1. Current Connection Header Banner (Local phone Wi-Fi telemetry only — hidden in Remote Mode / CRED-6)
            if (!isRemoteMode && currentConnection.isConnected) {
                CurrentConnectionBanner(currentConnection = currentConnection)
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 2. Width Selector & Recommended Capsules
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "أفضل القنوات الموصى بها",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "${selectedBand.title} • ${targetWidthMhz} MHz",
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }

                // 5 / 10 / 20 / 40 / 80 / 160 MHz Bandwidth selector chips (scroll-safe)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "عرض القناة:",
                        color = Color.LightGray,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(widthOptions, key = { it.mhz }) { opt ->
                            val active = targetWidthMhz == opt.mhz
                            FilterChip(
                                selected = active,
                                onClick = { onSelectWidthMhz(opt.mhz) },
                                label = {
                                    Text(
                                        text = opt.label,
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                                    selectedLabelColor = BrandCyanPrimary
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("chip_width_${opt.mhz}")
                            )
                        }
                    }
                }

                // Honest non-ready banner (fixes C4: never award 10/10 when scan is passive/insufficient/error)
                if (recommendation != null && !isReady) {
                    val bannerColor = if (recommendation.readiness == EvaluationReadiness.ERROR) {
                        SemanticExpenseRed
                    } else {
                        Color(0xFFF59E0B)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = bannerColor.copy(alpha = 0.13f),
                        border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("banner_evaluation_not_ready")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = recommendation.readiness.labelAr,
                                tint = bannerColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = recommendation.readiness.labelAr,
                                    color = bannerColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = recommendation.rationale,
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                }

                // CRED-5: Honest STAY_ON_CURRENT stability banner when current channel is already clean or gain is below hysteresis
                if (isReady && recommendation != null && recommendation.action == RecommendationAction.STAY_ON_CURRENT) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SemanticIncomeGreen.copy(alpha = 0.13f),
                        border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("banner_stay_on_current_channel")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = "القناة الحالية مستقرة",
                                tint = SemanticIncomeGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "ابقَ على CH ${recommendation.recommendedChannel} (مستقرة ✓)",
                                    color = SemanticIncomeGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = recommendation.rationale,
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                }

                if (top3.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("top_recommended_channels_row")
                    ) {
                        items(top3, key = { it.channel }) { score ->
                            val isSelected = selectedChannelForApply?.channel == score.channel
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (isSelected) {
                                    SemanticIncomeGreen.copy(alpha = 0.26f)
                                } else {
                                    SemanticIncomeGreen.copy(alpha = 0.12f)
                                },
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) Color(0xFF00E676) else SemanticIncomeGreen.copy(alpha = 0.65f)
                                ),
                                modifier = Modifier
                                    .clickable {
                                        selectedChannelForApply = score
                                        onChannelInspected(score.channel)
                                    }
                                    .testTag("pill_recommended_ch_${score.channel}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Star,
                                        contentDescription = null,
                                        tint = Color(0xFF00E676),
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "قناة ${score.channel} (${score.frequencyMhz}MHz)",
                                        color = Color(0xFF00E676),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    if (score.isDfs) {
                                        Text(
                                            text = "DFS",
                                            color = Color(0xFFF59E0B),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                    Text(
                                        text = "${score.starRating}/10",
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                // DFS / CAC Notice when active selection or top recommendation uses DFS channels (52..144)
                val showDfsNotice = selectedBand == WifiBand.BAND_5_GHZ && (
                    selectedChannelForApply?.isDfs == true ||
                        recommendation?.hasDfsRecommendation == true
                    )
                if (showDfsNotice) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("banner_dfs_radar_notice")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = null,
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = recommendation?.dfsNoticeArabic
                                    ?: "قنوات DFS (52-144) تتطلب فحص رادار (CAC 60 ثانية) قبل عودة البث عند التطبيق.",
                                color = Color(0xFFFFD54F),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Action Buttons: Apply Channel to Sector + AI RF Advisor
                val targetToApply = selectedChannelForApply ?: top3.firstOrNull()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (targetToApply != null) {
                                onApplyChannelClick(targetToApply.channel, targetToApply.frequencyMhz)
                            }
                        },
                        enabled = targetToApply != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SemanticIncomeGreen,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_apply_channel_to_sector")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (targetToApply != null) {
                                "تطبيق CH ${targetToApply.channel} ⚡"
                            } else {
                                "تطبيق القناة على السيكتور ⚡"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onAiAdvisorClick,
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.75f)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_ai_rf_advisor")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "تحليل الذكاء الاصطناعي 🤖",
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 2.5. Interactive Channel Occupancy Heatmap
            if (scores.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "خريطة إشغال القنوات الحرارية (اضغط لاختيار قناة)",
                    color = Color.LightGray,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("channel_occupancy_heatmap")
                ) {
                    scores.forEach { score ->
                        val isActiveChannel = (!isRemoteMode && currentConnection.isConnected && currentConnection.channel == score.channel) ||
                            (isRemoteMode && remoteCurrentChannel != null && remoteCurrentChannel == score.channel)
                        val isSelected = selectedChannelForApply?.channel == score.channel ||
                            inspectedChannel == score.channel

                        val heatColor = when {
                            score.starRating >= 8 -> SemanticIncomeGreen
                            score.starRating >= 5 -> Color(0xFFF59E0B)
                            else -> SemanticExpenseRed
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = heatColor.copy(alpha = if (isSelected) 0.28f else 0.14f),
                            border = BorderStroke(
                                width = if (isSelected || isActiveChannel) 1.5.dp else 1.dp,
                                color = when {
                                    isActiveChannel -> BrandCyanPrimary
                                    isSelected -> Color.White
                                    else -> heatColor.copy(alpha = 0.5f)
                                }
                            ),
                            modifier = Modifier
                                .clickable {
                                    selectedChannelForApply = score
                                    onChannelInspected(score.channel)
                                }
                                .testTag("heatmap_ch_${score.channel}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "${score.channel}",
                                        color = if (isActiveChannel) BrandCyanPrimary else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                    if (score.isDfs) {
                                        Text(
                                            text = "DFS",
                                            color = Color(0xFFF59E0B),
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 8.sp
                                        )
                                    }
                                }
                                Text(
                                    text = if (score.coChannelCount > 0) "${score.coChannelCount} شبك" else "${score.starRating}★",
                                    color = heatColor,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // 3. Wi-Fi Scan Throttling Notice (Arabic, unobtrusive)
            if (isScanThrottlingEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = BrandCyanPrimary.copy(alpha = 0.8f),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "تقييد المسح في أندرويد مفعّل — يتم الاحتفاظ بآخر قراءة مستقرة",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.LightGray.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 4. Rating Table Column Headers (Fully Arabic)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "عدد\nالشبكات",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.LightGray,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.width(46.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = "رقم القناة",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.LightGray,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.width(102.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = "تقييم القناة",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.LightGray,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(
                color = Color.White.copy(alpha = 0.1f),
                thickness = 1.dp
            )

            Spacer(modifier = Modifier.height(4.dp))

            // 5. Channel Rating Rows
            scores.forEach { score ->
                val isLocalCurrent = !isRemoteMode && currentConnection.isConnected &&
                    currentConnection.channel == score.channel
                val isRemoteCurrent = isRemoteMode && remoteCurrentChannel != null &&
                    remoteCurrentChannel == score.channel
                val isRowSelected = selectedChannelForApply?.channel == score.channel

                ChannelRatingRowItem(
                    score = score,
                    isCurrentNetworkChannel = isLocalCurrent || isRemoteCurrent,
                    currentBadgeLabel = if (isRemoteCurrent) "قناة الجهاز" else "شبكتك الحالية",
                    isSelectedForApply = isRowSelected,
                    onClick = {
                        selectedChannelForApply = score
                        onChannelInspected(score.channel)
                    }
                )
            }
        }
    }
}

@Composable
private fun CurrentConnectionBanner(currentConnection: CurrentWifiConnection) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF1E2836).copy(alpha = 0.72f),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("current_connection_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "الاتصال الحالي",
                    fontSize = 12.sp,
                    color = BrandCyanPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = currentConnection.bssid.ifBlank { "—" },
                    fontSize = 10.sp,
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Line 1: SSID + lock
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = currentConnection.ssid,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = Color(0xFFFFB300),
                    modifier = Modifier.size(13.dp)
                )
            }

            // Line 2: Approx Distance, Frequency, Channel, RSSI
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val distFormatted = String.format(
                        java.util.Locale.US,
                        "%.1fm",
                        currentConnection.distanceMetersApprox.coerceIn(0.5, 99.0)
                    )
                    Text(
                        text = "~$distFormatted (نسبي تقريبي)",
                        fontSize = 10.sp,
                        color = Color(0xFF80D8FF),
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "${currentConnection.frequencyMhz} MHz",
                        fontSize = 11.sp,
                        color = BrandCyanPrimary
                    )
                    Text(
                        text = "قناة ${currentConnection.channel}",
                        fontSize = 11.sp,
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = "${currentConnection.rssiDbm} dBm",
                    fontSize = 11.sp,
                    color = if (currentConnection.rssiDbm >= -70) SemanticIncomeGreen else Color(0xFFFFB300),
                    fontWeight = FontWeight.Bold
                )
            }

            // Line 3: IP Address & Link Speed
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "IP: ${currentConnection.ipAddress.ifBlank { "غير متاح" }}",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = BrandCyanPrimary,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (currentConnection.linkSpeedMbps > 0) {
                    Text(
                        text = "${currentConnection.linkSpeedMbps} Mbps",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = SemanticIncomeGreen,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * Single Row for Channel Rating Table with 3-tier star color gradient:
 * - 8..10 stars -> Green (#00E676)
 * - 5..7 stars  -> Gold (#FFD700)
 * - 1..4 stars  -> Red (SemanticExpenseRed)
 */
@Composable
private fun ChannelRatingRowItem(
    score: ChannelScore,
    isCurrentNetworkChannel: Boolean,
    currentBadgeLabel: String = "شبكتك الحالية",
    isSelectedForApply: Boolean = false,
    onClick: () -> Unit
) {
    val isRowReady = score.evaluationReadiness == EvaluationReadiness.READY_FULL_SCAN
    val starColor = when {
        !isRowReady -> Color(0xFF607D8B)
        score.starRating >= 8 -> Color(0xFF00E676)
        score.starRating >= 5 -> Color(0xFFFFD700)
        else -> SemanticExpenseRed
    }

    val rowBackground = when {
        isCurrentNetworkChannel -> BrandCyanPrimary.copy(alpha = 0.14f)
        isSelectedForApply -> Color.White.copy(alpha = 0.06f)
        else -> Color.Transparent
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag("channel_row_${score.channel}"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. AP Count
            Text(
                text = score.totalApCount.toString(),
                color = BrandCyanPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                modifier = Modifier.width(42.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            // 2. Channel Number + optional "شبكتك الحالية" / "DFS" / "1/6/11" badges
            Column(modifier = Modifier.width(114.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${score.channelWidthMhz}M",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "CH ${score.channel}",
                        color = if (isCurrentNetworkChannel) Color(0xFF00E676) else BrandCyanPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    if (score.isDfs) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (score.dfsCacSeconds >= 600) "DFS 600s" else "DFS",
                            color = if (score.dfsCacSeconds >= 600) SemanticExpenseRed else Color(0xFFF59E0B),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    } else if (score.isNonOverlappingStandard24) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "1/6/11",
                            color = SemanticIncomeGreen,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (isCurrentNetworkChannel) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = BrandCyanPrimary.copy(alpha = 0.22f),
                        border = BorderStroke(0.5.dp, BrandCyanPrimary),
                        modifier = Modifier.testTag("badge_current_network_channel")
                    ) {
                        Text(
                            text = currentBadgeLabel,
                            color = BrandCyanPrimary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            // 3. 10-Star Rating Bar with color tiers (shows dash if not ready)
            if (isRowReady) {
                TenStarRatingBar(
                    stars = score.starRating,
                    starColor = starColor,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = "بانتظار مسح كامل",
                    color = Color.LightGray.copy(alpha = 0.7f),
                    fontSize = 10.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Physical RF Metrics Strip (I+N dBm, CINR dB, Util %, DFS CAC)
        val physParts = buildList {
            score.noisePlusInterferenceDbm?.let { add("I+N ${it.roundToInt()} dBm") }
            score.estimatedCinrDb?.let { add("CINR ${it.roundToInt()} dB") }
            score.measuredUtilizationPercent?.let { add("Util $it%") }
            if (score.isDfs && score.dfsCacSeconds > 0) add("CAC ${score.dfsCacSeconds}s")
        }
        if (physParts.isNotEmpty()) {
            Text(
                text = physParts.joinToString(" • "),
                color = Color.LightGray.copy(alpha = 0.78f),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 48.dp)
            )
        }
    }
}

@Composable
private fun TenStarRatingBar(
    stars: Int,
    starColor: Color,
    modifier: Modifier = Modifier
) {
    val clampedStars = stars.coerceIn(0, 10)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        for (i in 1..10) {
            val filled = i <= clampedStars
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = null,
                tint = if (filled) starColor else Color(0xFF37474F),
                modifier = Modifier
                    .size(14.dp)
                    .padding(horizontal = 0.5.dp)
            )
        }
    }
}
