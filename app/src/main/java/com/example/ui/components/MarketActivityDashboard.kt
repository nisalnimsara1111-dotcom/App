package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.OsflEngine
import com.example.domain.model.ActivityStatus
import com.example.domain.model.CoinMarketActivity
import com.example.domain.model.MarketRegime
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.ActivityFilterMode
import com.example.ui.viewmodel.ScannerDashboardTab
import com.example.ui.viewmodel.ScannerUiState
import java.util.Locale
import kotlin.math.roundToInt

private val ActivityGold = Color(0xFFE3B341)
private val ActivityCyan = Color(0xFF4FB6D6)
private val ActivityGoldDim = Color(0x24E3B341)
private val ActivityCyanDim = Color(0x244FB6D6)

@Composable
fun activityStatusAccent(status: ActivityStatus): Color = when (status) {
    ActivityStatus.HIGHLY_ACTIVE -> ActivityGold
    ActivityStatus.MOMENTUM_INCREASING -> ActivityCyan
    ActivityStatus.ACTIVE -> OsflTheme.colors.longAccent
    ActivityStatus.MODERATE -> OsflTheme.colors.muted
    ActivityStatus.SLOW_MARKET -> OsflTheme.colors.shortAccent
}

@Composable
fun activityStatusContainer(status: ActivityStatus): Color = when (status) {
    ActivityStatus.HIGHLY_ACTIVE -> ActivityGoldDim
    ActivityStatus.MOMENTUM_INCREASING -> ActivityCyanDim
    ActivityStatus.ACTIVE -> OsflTheme.colors.longDim
    ActivityStatus.MODERATE -> OsflTheme.colors.surfaceElevated
    ActivityStatus.SLOW_MARKET -> OsflTheme.colors.shortDim
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarketActivitySummaryCard(
    state: ScannerUiState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(3.dp))
            .padding(12.dp)
            .testTag("market_activity_dashboard"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MARKET ACTIVITY & REGIME FILTER",
                style = MaterialTheme.typography.labelSmall,
                color = OsflTheme.colors.muted,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (state.totalRankedCount > 0) {
                    "${state.totalRankedCount} ranked"
                } else {
                    "Closed-candle filter"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (state.totalRankedCount > 0) OsflTheme.colors.longAccent else OsflTheme.colors.faint,
            )
        }

        if (state.totalRankedCount == 0) {
            Text(
                text = "Run Scan Binance to rank eligible USDT-M perpetuals by ATR(14)%, RVOL(20), Momentum%, ADX(14), and Market Regime. Slow markets are filtered automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.muted,
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DashboardKpiChip(
                    label = "AVG SCORE",
                    value = "${state.avgActivityScore}/100",
                    valueColor = OsflTheme.colors.fg,
                )
                DashboardKpiChip(
                    label = "ACTIVE COINS",
                    value = "${state.activeRankedCount}/${state.totalRankedCount}",
                    valueColor = OsflTheme.colors.longAccent,
                )
                DashboardKpiChip(
                    label = "TOP REGIME",
                    value = state.dominantRegime?.label ?: "—",
                    valueColor = ActivityCyan,
                )
                DashboardKpiChip(
                    label = "SLOW FILTERED",
                    value = "${state.slowMarketCount}",
                    valueColor = if (state.slowMarketCount > 0) OsflTheme.colors.shortAccent else OsflTheme.colors.muted,
                )
            }

            state.topRankedCoin?.let { leader ->
                val accent = activityStatusAccent(leader.status)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OsflTheme.colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "#1 ${leader.symbol} (${leader.tf})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = OsflTheme.colors.fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = leader.status.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                            ScorePill(score = leader.score, accent = accent)
                        }
                    }
                    ActivityMetricsRow(activity = leader)
                    Text(
                        text = "${leader.regime.label} · ${leader.reason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun ScannerViewTabBar(
    selectedTab: ScannerDashboardTab,
    setupsCount: Int,
    rankedCount: Int,
    onSelectTab: (ScannerDashboardTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.bg)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TabPillButton(
            label = "Entry Signals ($setupsCount)",
            selected = selectedTab == ScannerDashboardTab.SETUPS,
            onClick = { onSelectTab(ScannerDashboardTab.SETUPS) },
            modifier = Modifier
                .weight(1f)
                .testTag("tab_entry_signals"),
        )
        TabPillButton(
            label = "Ranked Coins ($rankedCount)",
            selected = selectedTab == ScannerDashboardTab.RANKED_COINS,
            onClick = { onSelectTab(ScannerDashboardTab.RANKED_COINS) },
            modifier = Modifier
                .weight(1f)
                .testTag("tab_ranked_coins"),
        )
    }
}

@Composable
fun ActivityFilterBar(
    selectedFilter: ActivityFilterMode,
    onSelectFilter: (ActivityFilterMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ActivityFilterMode.entries.forEach { mode ->
            OsflSegChip(
                label = mode.label,
                selected = selectedFilter == mode,
                onClick = { onSelectFilter(mode) },
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .testTag("activity_filter_${mode.name.lowercase(Locale.US)}"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RankedCoinRow(
    rank: Int,
    activity: CoinMarketActivity,
    matchingSetupId: String?,
    onOpenSetup: (String) -> Unit,
) {
    val statusColor = activityStatusAccent(activity.status)
    val statusBg = activityStatusContainer(activity.status)
    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (matchingSetupId != null) {
                Modifier.clickable { onOpenSetup(matchingSetupId) }
            } else {
                Modifier
            },
        )
        .testTag("ranked_coin_row_${activity.symbol}")
        .padding(horizontal = 16.dp, vertical = 12.dp)

    Column(
        modifier = rowModifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "#$rank",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = OsflTheme.colors.faint,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = activity.symbol,
                style = MaterialTheme.typography.titleMedium,
                color = OsflTheme.colors.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = "${activity.tf} · ${OsflEngine.fmtPx(activity.lastPrice, activity.dp)}",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.muted,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(modifier = Modifier.weight(1f))
            ScorePill(score = activity.score, accent = statusColor)
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = activity.status.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .background(statusBg, RoundedCornerShape(2.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Text(
                text = activity.regime.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = OsflTheme.colors.fg,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .background(OsflTheme.colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (matchingSetupId != null) {
                Text(
                    text = "OSFL Entry Ready →",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = OsflTheme.colors.longAccent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .background(OsflTheme.colors.longDim, RoundedCornerShape(2.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        LinearProgressIndicator(
            progress = { (activity.score / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = statusColor,
            trackColor = OsflTheme.colors.surfaceElevated,
        )

        ActivityMetricsRow(activity = activity)

        Text(
            text = "Reason: ${activity.reason}",
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )
    }
    HorizontalDivider(color = OsflTheme.colors.line)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivityMetricsRow(
    activity: CoinMarketActivity,
    modifier: Modifier = Modifier,
) {
    val momColor = when {
        activity.momentumPct >= 0.3 -> OsflTheme.colors.longAccent
        activity.momentumPct <= -0.3 -> OsflTheme.colors.shortAccent
        else -> OsflTheme.colors.muted
    }
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ActivityMetricInline("ATR%", String.format(Locale.US, "%.2f%%", activity.atrPct), OsflTheme.colors.fg)
        ActivityMetricInline(
            "RVOL",
            String.format(Locale.US, "%.2fx", activity.rvol),
            if (activity.rvol >= 1.2) OsflTheme.colors.longAccent else OsflTheme.colors.fg,
        )
        ActivityMetricInline("ADX", "${activity.adx.roundToInt()}", OsflTheme.colors.fg)
        ActivityMetricInline("Mom%", String.format(Locale.US, "%+.2f%%", activity.momentumPct), momColor)
        if (activity.quoteVolume24h > 0.0) {
            ActivityMetricInline("24hVol", OsflEngine.fmtVol(activity.quoteVolume24h), OsflTheme.colors.muted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupActivityInlineStrip(
    activity: CoinMarketActivity,
    modifier: Modifier = Modifier,
) {
    val statusColor = activityStatusAccent(activity.status)
    val statusBg = activityStatusContainer(activity.status)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Activity ${activity.score}/100",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = statusColor,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = activity.status.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .background(statusBg, RoundedCornerShape(2.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
            Text(
                text = activity.regime.label,
                style = MaterialTheme.typography.labelSmall,
                color = OsflTheme.colors.fg,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .background(OsflTheme.colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        ActivityMetricsRow(activity = activity)
        Text(
            text = activity.reason,
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DashboardKpiChip(
    label: String,
    value: String,
    valueColor: Color,
) {
    Column(
        modifier = Modifier
            .widthIn(min = 104.dp)
            .background(OsflTheme.colors.bg, RoundedCornerShape(2.dp))
            .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ScorePill(
    score: Int,
    accent: Color,
) {
    Box(
        modifier = Modifier
            .background(OsflTheme.colors.bg, RoundedCornerShape(2.dp))
            .border(1.dp, accent, RoundedCornerShape(2.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$score",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun TabPillButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .background(
                color = if (selected) OsflTheme.colors.fg else OsflTheme.colors.surface,
                shape = RoundedCornerShape(2.dp),
            )
            .border(
                width = 1.dp,
                color = if (selected) OsflTheme.colors.fg else OsflTheme.colors.line,
                shape = RoundedCornerShape(2.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) OsflTheme.colors.bg else OsflTheme.colors.fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ActivityMetricInline(
    label: String,
    value: String,
    valueColor: Color,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}
