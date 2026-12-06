package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.TradeEntity
import com.example.data.repository.LiveCandleFeed
import com.example.data.repository.LiveFeedSource
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.ChartFitMode
import com.example.ui.viewmodel.ChartOverlays

@Composable
fun LiveFeedStatusPill(
    feedSource: LiveFeedSource,
    modifier: Modifier = Modifier,
) {
    val dotColor = when (feedSource) {
        LiveFeedSource.WEBSOCKET -> OsflTheme.colors.longAccent
        LiveFeedSource.REST_FALLBACK -> OsflTheme.colors.fg
        LiveFeedSource.CONNECTING -> OsflTheme.colors.muted
        LiveFeedSource.OFFLINE -> OsflTheme.colors.faint
    }
    Row(
        modifier = modifier
            .background(OsflTheme.colors.bg, RoundedCornerShape(2.dp))
            .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = feedSource.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = OsflTheme.colors.fg,
        )
    }
}

@Composable
fun TradeInlineChartDrawer(
    trade: TradeEntity,
    feed: LiveCandleFeed,
    onOpenFullChart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liveSpot = feed.candles.lastOrNull()?.c ?: trade.lastPrice
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.bg)
            .border(1.dp, OsflTheme.colors.line)
            .testTag("inline_chart_drawer_${trade.symbol}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OsflTheme.colors.surfaceElevated)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveFeedStatusPill(
                feedSource = feed.feedSource,
                modifier = Modifier.testTag("inline_chart_feed_pill"),
            )
            OutlinedButton(
                onClick = onOpenFullChart,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("open_full_chart_${trade.id}"),
                shape = RoundedCornerShape(2.dp),
                border = BorderStroke(1.dp, OsflTheme.colors.line),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "Full Chart",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.fg,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp),
        ) {
            val usesLiq = trade.notes?.contains("Liquidity", ignoreCase = true) == true
            CandlestickChart(
                setup = null,
                candles = feed.candles,
                overlays = ChartOverlays(
                    pd = false,
                    ifvg = false,
                    breaker = false,
                    hunt = false,
                    rr = true,
                    volume = true,
                ),
                fitMode = ChartFitMode.MODEL,
                tf = trade.tf,
                dp = trade.dp,
                tradeOverlay = TradeChartOverlay(
                    entryPrice = trade.entryPrice,
                    slPrice = trade.slPrice,
                    tpPrice = trade.tpPrice,
                    livePrice = liveSpot,
                    isShort = trade.side == "short",
                    isOpen = trade.isOpen,
                    slLabel = if (usesLiq) "LIQ SL" else "STOP",
                    tpLabel = if (usesLiq) "LIQ TP" else "2R TP",
                ),
                chartKey = "trade_${trade.id}",
                defaultVisibleCount = 60,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
