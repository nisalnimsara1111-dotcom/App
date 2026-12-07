package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.TradeEntity
import com.example.data.preferences.TradeMode
import com.example.data.preferences.TradeRiskMode
import com.example.data.repository.LiveCandleFeed
import com.example.data.trading.TradeManager
import com.example.domain.engine.OsflEngine
import com.example.ui.components.ApiErrorDiagnosticBanner
import com.example.ui.components.OsflSegChip
import com.example.ui.components.TradeInlineChartDrawer
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.TradesUiState
import com.example.ui.viewmodel.TradesViewModel
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun TradesScreen(
    viewModel: TradesViewModel,
    onOpenSetupDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var showLiveConfirmDialog by remember { mutableStateOf(false) }
    var showApiKeyDialog by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onScreenResumed()
    }

    // Live price polling while Trades tab is visible and open trades or Live mode are active
    LaunchedEffect(state.settings.tradeMode, state.openTrades.size) {
        if (state.openTrades.isNotEmpty() || state.settings.tradeMode == TradeMode.LIVE) {
            while (true) {
                viewModel.refreshLivePrices()
                delay(5_000L)
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(OsflTheme.colors.bg),
        contentAlignment = Alignment.TopCenter,
    ) {
        val wide = maxWidth >= 840.dp
        val listModifier = if (wide) {
            Modifier.widthIn(max = 860.dp).fillMaxSize()
        } else {
            Modifier.fillMaxSize()
        }

        LazyColumn(
            modifier = listModifier,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Execution Book",
                            style = MaterialTheme.typography.displaySmall,
                            color = OsflTheme.colors.fg,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Paper simulates Binance USD-M Futures · Live trades Binance USD-M Mainnet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = OsflTheme.colors.muted,
                        )
                    }
                    IconButton(
                        onClick = viewModel::refreshLivePrices,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("trades_refresh_btn"),
                    ) {
                        if (state.runtimeStatus.isRefreshingPrices) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = OsflTheme.colors.fg,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh live prices",
                                tint = OsflTheme.colors.fg,
                            )
                        }
                    }
                }
            }

            item(key = "mode_selector") {
                TradeModeCard(
                    state = state,
                    onSelectMode = { target ->
                        when (target) {
                            TradeMode.OFF, TradeMode.PAPER -> viewModel.setTradeMode(target)
                            TradeMode.LIVE -> {
                                if (!state.settings.hasApiKeys) {
                                    showApiKeyDialog = true
                                } else {
                                    showLiveConfirmDialog = true
                                }
                            }
                        }
                    },
                    onSelectRiskMode = viewModel::setTradeRiskMode,
                    onOpenApiKeyDialog = { showApiKeyDialog = true },
                    onResetPaper = viewModel::resetPaperWallet,
                )
            }

            item(key = "kpi_card") {
                TradesSummaryCard(state = state)
            }

            if (state.runtimeStatus.apiError != null) {
                item(key = "api_error_banner") {
                    ApiErrorDiagnosticBanner(
                        apiError = state.runtimeStatus.apiError!!,
                        useTestnet = state.settings.useBinanceTestnet,
                        onRetry = viewModel::retryLiveConnection,
                        onRecheckIp = viewModel::refreshPublicIp,
                        onDismiss = viewModel::dismissApiError,
                        isVerifying = state.runtimeStatus.isVerifyingCredentials || state.runtimeStatus.isRefreshingPrices,
                        onEditKeys = { showApiKeyDialog = true },
                    )
                }
            } else if (!state.runtimeStatus.lastErrorMessage.isNullOrBlank()) {
                item(key = "error_status") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OsflTheme.colors.shortDim)
                            .border(1.dp, OsflTheme.colors.shortAccent)
                            .padding(12.dp),
                    ) {
                        Text(
                            text = state.runtimeStatus.lastErrorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = OsflTheme.colors.fg,
                        )
                    }
                }
            } else if (state.runtimeStatus.lastStatusMessage.isNotBlank()) {
                item(key = "info_status") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OsflTheme.colors.surface)
                            .border(1.dp, OsflTheme.colors.line)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = state.runtimeStatus.lastStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = OsflTheme.colors.muted,
                        )
                    }
                }
            }

            item(key = "open_heading") {
                Text(
                    text = "OPEN POSITIONS (${state.openTrades.size}/${state.settings.maxConcurrentTrades})",
                    style = MaterialTheme.typography.labelSmall,
                    color = OsflTheme.colors.faint,
                )
            }

            if (state.openTrades.isEmpty()) {
                item(key = "open_empty") {
                    EmptyTradesBox(
                        title = "No open positions",
                        subtitle = if (state.settings.tradeMode == TradeMode.OFF) {
                            "Switch Trading Mode to Paper or Live to auto-execute qualifying active SHORT setups."
                        } else {
                            "Active ${if (state.settings.sellOnlyTrades) "SHORT " else ""}setups discovered by Scanner will fill at live Binance price (max ${state.settings.maxConcurrentTrades} open)."
                        },
                    )
                }
            } else {
                items(items = state.openTrades, key = { it.id }) { trade ->
                    val expanded = state.expandedTradeId == trade.id
                    OpenTradeCard(
                        trade = trade,
                        isChartExpanded = expanded,
                        chartFeed = if (expanded) state.expandedChartFeed else LiveCandleFeed(),
                        onToggleChart = { viewModel.toggleExpandChart(trade.id) },
                        onOpenSetup = { onOpenSetupDetail(trade.setupId) },
                        onCloseTrade = { viewModel.closeTrade(trade.id) },
                    )
                }
            }

            item(key = "closed_heading") {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "TRADE HISTORY (${state.closedTrades.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = OsflTheme.colors.faint,
                )
            }

            if (state.closedTrades.isEmpty()) {
                item(key = "closed_empty") {
                    EmptyTradesBox(
                        title = "No closed trades yet",
                        subtitle = "Completed 2R targets, SL stops, and manual exits appear here.",
                    )
                }
            } else {
                items(items = state.closedTrades, key = { it.id }) { trade ->
                    val expanded = state.expandedTradeId == trade.id
                    ClosedTradeCard(
                        trade = trade,
                        isChartExpanded = expanded,
                        chartFeed = if (expanded) state.expandedChartFeed else LiveCandleFeed(),
                        onToggleChart = { viewModel.toggleExpandChart(trade.id) },
                        onOpenSetup = { onOpenSetupDetail(trade.setupId) },
                    )
                }
            }
        }
    }

    if (showLiveConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showLiveConfirmDialog = false },
            containerColor = OsflTheme.colors.surface,
            titleContentColor = OsflTheme.colors.fg,
            title = { Text("Enable Live Binance Trading?") },
            text = {
                Text(
                    text = "Live mode places real Binance USD-M Futures (Mainnet) orders:\n" +
                        "• Margin: $${formatUsdt(state.settings.marginPerTradeUsdt)} per trade @ ${state.settings.tradeLeverage}x isolated\n" +
                        "• Max concurrent: ${state.settings.maxConcurrentTrades} open trades\n" +
                        "• Direction: ${if (state.settings.sellOnlyTrades) "SELL (Short) only" else "Long & Short"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.muted,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLiveConfirmDialog = false
                        viewModel.setTradeMode(TradeMode.LIVE)
                    },
                    modifier = Modifier.testTag("confirm_live_trade_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OsflTheme.colors.shortAccent,
                        contentColor = OsflTheme.colors.onShort,
                    ),
                ) {
                    Text("Enable Live Mode")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLiveConfirmDialog = false }) {
                    Text("Cancel", color = OsflTheme.colors.muted)
                }
            },
        )
    }

    if (showApiKeyDialog) {
        BinanceApiKeyPromptDialog(
            onDismiss = { showApiKeyDialog = false },
            onSave = { key, secret ->
                viewModel.saveAndVerifyApiKeys(key, secret)
                viewModel.setTradeMode(TradeMode.LIVE)
                showApiKeyDialog = false
            },
        )
    }
}

@Composable
private fun TradeModeCard(
    state: TradesUiState,
    onSelectMode: (TradeMode) -> Unit,
    onSelectRiskMode: (TradeRiskMode) -> Unit,
    onOpenApiKeyDialog: () -> Unit,
    onResetPaper: () -> Unit,
) {
    val settings = state.settings
    val riskSummary = if (settings.tradeRiskMode == TradeRiskMode.PREV_LIQUIDITY) "PREV LIQ" else "1:2 R:R"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "EXECUTION MODE",
                style = MaterialTheme.typography.labelSmall,
                color = OsflTheme.colors.faint,
            )
            Text(
                text = "${if (settings.sellOnlyTrades) "SELL ONLY" else "ALL SIDES"} · $riskSummary · $${formatUsdt(settings.marginPerTradeUsdt)} · ${settings.tradeLeverage}x",
                style = MaterialTheme.typography.labelSmall,
                color = OsflTheme.colors.muted,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TradeMode.entries.forEach { mode ->
                val selectedBg = when (mode) {
                    TradeMode.OFF -> OsflTheme.colors.fg
                    TradeMode.PAPER -> OsflTheme.colors.longAccent
                    TradeMode.LIVE -> OsflTheme.colors.shortAccent
                }
                val selectedFg = when (mode) {
                    TradeMode.OFF -> OsflTheme.colors.bg
                    TradeMode.PAPER -> OsflTheme.colors.onLong
                    TradeMode.LIVE -> OsflTheme.colors.onShort
                }
                OsflSegChip(
                    label = mode.label,
                    selected = settings.tradeMode == mode,
                    onClick = { onSelectMode(mode) },
                    selectedBg = selectedBg,
                    selectedFg = selectedFg,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("trade_mode_${mode.wire}"),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "SL / TP",
                style = MaterialTheme.typography.labelSmall,
                color = OsflTheme.colors.faint,
            )
            TradeRiskMode.entries.forEach { rMode ->
                OsflSegChip(
                    label = rMode.label,
                    selected = settings.tradeRiskMode == rMode,
                    onClick = { onSelectRiskMode(rMode) },
                    compact = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("risk_mode_${rMode.wire}"),
                )
            }
        }

        HorizontalDivider(color = OsflTheme.colors.line)

        if (settings.tradeMode == TradeMode.LIVE) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Binance USD-M Futures (Mainnet)",
                        style = MaterialTheme.typography.titleSmall,
                        color = OsflTheme.colors.fg,
                    )
                    Text(
                        text = state.runtimeStatus.liveBalanceUsdt?.let {
                            "Available: $${formatUsdt(it)} USDT"
                        } ?: if (settings.hasApiKeys) {
                            "API keys saved · tap refresh to sync balance"
                        } else {
                            "API keys required"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.muted,
                    )
                }
                OutlinedButton(
                    onClick = onOpenApiKeyDialog,
                    modifier = Modifier.testTag("trades_config_keys_btn"),
                    shape = RoundedCornerShape(2.dp),
                    border = BorderStroke(1.dp, OsflTheme.colors.line),
                ) {
                    Text("API Keys", color = OsflTheme.colors.fg)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Paper Wallet Balance",
                        style = MaterialTheme.typography.titleSmall,
                        color = OsflTheme.colors.fg,
                    )
                    Text(
                        text = "$${formatUsdt(settings.paperBalanceUsdt)} USDT (live Binance USD-M Futures)",
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.longAccent,
                    )
                }
                OutlinedButton(
                    onClick = onResetPaper,
                    modifier = Modifier.testTag("trades_reset_paper_btn"),
                    shape = RoundedCornerShape(2.dp),
                    border = BorderStroke(1.dp, OsflTheme.colors.line),
                ) {
                    Text("Reset $100", color = OsflTheme.colors.fg)
                }
            }
        }
    }
}

@Composable
private fun TradesSummaryCard(state: TradesUiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SummaryStat(
            label = "NET UNREAL",
            value = TradeManager.formatSignedUsdt(state.totalUnrealizedPnlUsdt),
            valueColor = pnlColor(state.totalUnrealizedPnlUsdt),
            modifier = Modifier.weight(1f),
        )
        SummaryStat(
            label = "NET REAL",
            value = TradeManager.formatSignedUsdt(state.totalRealizedPnlUsdt),
            valueColor = pnlColor(state.totalRealizedPnlUsdt),
            modifier = Modifier.weight(1f),
        )
        SummaryStat(
            label = "FEES",
            value = "-$${TradeManager.formatFee(state.totalFeesUsdt)}",
            valueColor = OsflTheme.colors.muted,
            modifier = Modifier.weight(0.95f),
        )
        SummaryStat(
            label = "W / L",
            value = "${state.winCount} / ${state.lossCount}",
            valueColor = OsflTheme.colors.fg,
            modifier = Modifier.weight(0.75f),
        )
    }
}

@Composable
private fun SummaryStat(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(OsflTheme.colors.bg)
            .border(1.dp, OsflTheme.colors.line)
            .padding(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenTradeCard(
    trade: TradeEntity,
    isChartExpanded: Boolean,
    chartFeed: LiveCandleFeed,
    onToggleChart: () -> Unit,
    onOpenSetup: () -> Unit,
    onCloseTrade: () -> Unit,
) {
    val px: (Double) -> String = { OsflEngine.fmtPx(it, trade.dp) }
    val usesLiq = trade.notes?.contains("Liquidity", ignoreCase = true) == true
    val isShort = trade.side == "short"
    val liveTick = if (isChartExpanded) chartFeed.candles.lastOrNull()?.c ?: trade.lastPrice else trade.lastPrice
    val entryFee = if (trade.feeUsdt > 0.0) trade.feeUsdt else TradeManager.estimateLegFeeUsdt(trade.entryPrice, trade.quantity)
    val estTotalFee = entryFee + TradeManager.estimateLegFeeUsdt(liveTick, trade.quantity)
    val liveUnrealized = if (isChartExpanded && chartFeed.candles.isNotEmpty()) {
        TradeManager.computeNetUnrealizedPnlUsdt(trade.side, trade.entryPrice, liveTick, trade.quantity, entryFee)
    } else {
        trade.unrealizedPnlUsdt
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .clickable(onClick = onOpenSetup)
            .testTag("open_trade_card_${trade.symbol}")
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = trade.grade,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = OsflTheme.colors.fg,
                modifier = Modifier
                    .background(OsflTheme.colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Text(
                text = trade.symbol,
                style = MaterialTheme.typography.titleMedium,
                color = OsflTheme.colors.fg,
            )
            Text(
                text = "${trade.tf} ${trade.side.uppercase()}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = if (isShort) OsflTheme.colors.shortAccent else OsflTheme.colors.longAccent,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = TradeManager.formatSignedUsdt(liveUnrealized),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = pnlColor(liveUnrealized),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TradeMetric("Entry", px(trade.entryPrice))
            TradeMetric("Live", px(liveTick))
            TradeMetric(if (usesLiq) "Liq SL" else "Stop", px(trade.slPrice), OsflTheme.colors.shortAccent)
            TradeMetric(if (usesLiq) "Liq TP" else "2R TP", px(trade.tpPrice), OsflTheme.colors.longAccent)
            TradeMetric("Margin", "$${formatUsdt(trade.marginUsdt)} (${trade.leverage}x)")
            TradeMetric("Est Fee", "-$${TradeManager.formatFee(estTotalFee)}", OsflTheme.colors.muted)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val protectionBadge = if (trade.mode == TradeMode.LIVE.wire) {
                val slState = if (trade.slOrderId != null) "SL✓" else "SL~"
                val tpState = if (trade.tpOrderId != null) "TP✓" else "TP~"
                " · $slState $tpState"
            } else {
                ""
            }
            Text(
                text = "${trade.mode.uppercase()} · ${formatTime(trade.openedAtMs)}$protectionBadge",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.faint,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onToggleChart,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("toggle_chart_${trade.id}"),
                shape = RoundedCornerShape(2.dp),
                border = BorderStroke(1.dp, if (isChartExpanded) OsflTheme.colors.longAccent else OsflTheme.colors.line),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CandlestickChart,
                    contentDescription = "Toggle live chart",
                    tint = if (isChartExpanded) OsflTheme.colors.longAccent else OsflTheme.colors.fg,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = if (isChartExpanded) "Hide" else "Chart",
                    color = if (isChartExpanded) OsflTheme.colors.longAccent else OsflTheme.colors.fg,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = onCloseTrade,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("close_trade_${trade.id}"),
                shape = RoundedCornerShape(2.dp),
                border = BorderStroke(1.dp, OsflTheme.colors.shortAccent),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Close", color = OsflTheme.colors.shortAccent, style = MaterialTheme.typography.bodySmall)
            }
        }

        AnimatedVisibility(visible = isChartExpanded) {
            TradeInlineChartDrawer(
                trade = trade,
                feed = chartFeed,
                onOpenFullChart = onOpenSetup,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClosedTradeCard(
    trade: TradeEntity,
    isChartExpanded: Boolean,
    chartFeed: LiveCandleFeed,
    onToggleChart: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    val px: (Double) -> String = { OsflEngine.fmtPx(it, trade.dp) }
    val usesLiq = trade.notes?.contains("Liquidity", ignoreCase = true) == true
    val badgeColor = when (trade.status) {
        TradeEntity.STATUS_WIN_TP -> OsflTheme.colors.longAccent
        TradeEntity.STATUS_LOSS_SL -> OsflTheme.colors.shortAccent
        else -> OsflTheme.colors.muted
    }
    val statusLabel = when (trade.status) {
        TradeEntity.STATUS_WIN_TP -> if (usesLiq) "WIN LIQ" else "WIN 2R"
        TradeEntity.STATUS_LOSS_SL -> if (usesLiq) "LIQ SL" else "STOP SL"
        else -> "CLOSED"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .clickable(onClick = onOpenSetup)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = badgeColor,
            )
            Text(
                text = "${trade.symbol} · ${trade.tf} ${trade.side.uppercase()}",
                style = MaterialTheme.typography.titleSmall,
                color = OsflTheme.colors.fg,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = TradeManager.formatSignedUsdt(trade.realizedPnlUsdt),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = pnlColor(trade.realizedPnlUsdt),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TradeMetric("Entry", px(trade.entryPrice))
                TradeMetric("Exit", px(trade.exitPrice ?: trade.lastPrice))
                TradeMetric("Margin", "$${formatUsdt(trade.marginUsdt)} (${trade.leverage}x)")
                TradeMetric("Fee", "-$${TradeManager.formatFee(trade.feeUsdt)}", OsflTheme.colors.muted)
                trade.closedAtMs?.let { TradeMetric("Closed", formatTime(it)) }
            }
            OutlinedButton(
                onClick = onToggleChart,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("toggle_chart_${trade.id}"),
                shape = RoundedCornerShape(2.dp),
                border = BorderStroke(1.dp, if (isChartExpanded) OsflTheme.colors.longAccent else OsflTheme.colors.line),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (isChartExpanded) "Hide" else "Chart",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isChartExpanded) OsflTheme.colors.longAccent else OsflTheme.colors.fg,
                )
            }
        }
        AnimatedVisibility(visible = isChartExpanded) {
            TradeInlineChartDrawer(
                trade = trade,
                feed = chartFeed,
                onOpenFullChart = onOpenSetup,
            )
        }
    }
}

@Composable
private fun TradeMetric(
    label: String,
    value: String,
    valueColor: Color? = null,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
            color = valueColor ?: OsflTheme.colors.fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun EmptyTradesBox(
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .border(1.dp, OsflTheme.colors.line)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.AccountBalanceWallet,
            contentDescription = title,
            tint = OsflTheme.colors.faint,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = OsflTheme.colors.fg,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )
    }
}

@Composable
private fun BinanceApiKeyPromptDialog(
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var apiKey by remember { mutableStateOf("") }
    var apiSecret by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OsflTheme.colors.surface,
        titleContentColor = OsflTheme.colors.fg,
        title = { Text("Configure Binance Mainnet Keys") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Keys are encrypted in Android Keystore and connect strictly to Binance USD-M Futures Mainnet (fapi.binance.com).",
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.muted,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Binance API Key") },
                    singleLine = true,
                    colors = osflTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_api_key_input"),
                )
                OutlinedTextField(
                    value = apiSecret,
                    onValueChange = { apiSecret = it },
                    label = { Text("Binance API Secret") },
                    singleLine = true,
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                imageVector = if (showSecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showSecret) "Hide secret" else "Show secret",
                                tint = OsflTheme.colors.muted,
                            )
                        }
                    },
                    colors = osflTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_api_secret_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(apiKey, apiSecret) },
                enabled = apiKey.isNotBlank() && apiSecret.isNotBlank(),
                modifier = Modifier.testTag("dialog_save_keys_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OsflTheme.colors.longAccent,
                    contentColor = OsflTheme.colors.onLong,
                ),
            ) {
                Text("Save & Enable Live")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = OsflTheme.colors.muted)
            }
        },
    )
}

@Composable
fun osflTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = OsflTheme.colors.fg,
    unfocusedTextColor = OsflTheme.colors.fg,
    focusedBorderColor = OsflTheme.colors.fg,
    unfocusedBorderColor = OsflTheme.colors.line,
    focusedLabelColor = OsflTheme.colors.fg,
    unfocusedLabelColor = OsflTheme.colors.muted,
    cursorColor = OsflTheme.colors.fg,
)

@Composable
private fun pnlColor(pnl: Double): Color = when {
    pnl > 0.0 -> OsflTheme.colors.longAccent
    pnl < 0.0 -> OsflTheme.colors.shortAccent
    else -> OsflTheme.colors.fg
}

private fun formatUsdt(value: Double): String = String.format(Locale.US, "%.2f", value)

private fun formatTime(epochMs: Long): String = Instant.ofEpochMilli(epochMs)
    .atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
