package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.TradeEntity
import com.example.data.preferences.TradeMode
import com.example.data.preferences.TradeRiskMode
import com.example.data.preferences.UserSettings
import com.example.data.trading.TradeManager
import com.example.domain.engine.OsflEngine
import com.example.domain.model.SetupSide
import com.example.domain.model.TradeSetup
import java.util.Locale
import com.example.ui.components.CandlestickChart
import com.example.ui.components.LiveFeedStatusPill
import com.example.ui.components.OsflSegChip
import com.example.ui.components.SetupActivityInlineStrip
import com.example.ui.components.TradeChartOverlay
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.ChartFitMode
import com.example.ui.viewmodel.ChartOverlays
import com.example.ui.viewmodel.SetupDetailViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupDetailScreen(
    viewModel: SetupDetailViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val setup = state.setup

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(OsflTheme.colors.bg),
        containerColor = OsflTheme.colors.bg,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = OsflTheme.colors.surface,
                    titleContentColor = OsflTheme.colors.fg,
                    navigationIconContentColor = OsflTheme.colors.fg,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("detail_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to scanner",
                        )
                    }
                },
                title = {
                    if (setup != null) {
                        Column {
                            Text(
                                text = if (setup.isSample) {
                                    "Model map · 15m short"
                                } else {
                                    "${setup.symbol} · ${setup.tf} ${setup.side.display}"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = OsflTheme.colors.fg,
                            )
                            val dp = setup.dp
                            val subtitle = if (setup.isSample) {
                                "Illustrative tape · same rules as live scan"
                            } else {
                                "${setup.grade.wire} · ${if (setup.macro.off) "off-macro" else setup.macro.label + " NY"} · stop ${OsflEngine.fmtPx(setup.sl, dp)} · 2R ${OsflEngine.fmtPx(setup.tp, dp)}"
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = OsflTheme.colors.muted,
                            )
                        }
                    } else {
                        Text("Setup Detail")
                    }
                },
                actions = {
                    if (setup != null && !setup.isSample) {
                        LiveFeedStatusPill(
                            feedSource = state.feedSource,
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .testTag("detail_live_feed_pill"),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = OsflTheme.colors.fg)
            }
            return@Scaffold
        }
        if (setup == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Setup unavailable. Return to open positions or scan again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = OsflTheme.colors.muted,
                )
            }
            return@Scaffold
        }

        val liveSpot = state.candles.lastOrNull()?.c ?: state.activeTrade?.lastPrice ?: setup.entry
        val tradeOverlay = state.activeTrade?.let { trade ->
            val usesLiq = trade.notes?.contains("Liquidity", ignoreCase = true) == true
            TradeChartOverlay(
                entryPrice = trade.entryPrice,
                slPrice = trade.slPrice,
                tpPrice = trade.tpPrice,
                livePrice = liveSpot,
                isShort = trade.side == "short",
                isOpen = trade.isOpen,
                slLabel = if (usesLiq) "LIQ SL" else "STOP",
                tpLabel = if (usesLiq) "LIQ TP" else "2R TP",
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isExpanded = maxWidth >= 840.dp
            if (isExpanded) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .width(340.dp)
                            .fillMaxHeight()
                            .background(OsflTheme.colors.surface)
                            .border(1.dp, OsflTheme.colors.line)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SetupChecklistRail(
                            setup = setup,
                            settings = state.settings,
                            activeTrade = state.activeTrade,
                            liveSpotPrice = liveSpot,
                            tradeFeedback = state.tradeFeedback,
                            isSubmittingTrade = state.isSubmittingTrade,
                            onExecuteTrade = viewModel::executeTradeForCurrentSetup,
                        )
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        OverlayToolbar(
                            overlays = state.overlays,
                            fitMode = state.fitMode,
                            onToggleOverlay = viewModel::toggleOverlay,
                            onSetFitMode = viewModel::setFitMode,
                        )
                        CandlestickChart(
                            setup = setup,
                            candles = state.candles,
                            overlays = state.overlays,
                            fitMode = state.fitMode,
                            tradeOverlay = tradeOverlay,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    OverlayToolbar(
                        overlays = state.overlays,
                        fitMode = state.fitMode,
                        onToggleOverlay = viewModel::toggleOverlay,
                        onSetFitMode = viewModel::setFitMode,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp),
                    ) {
                        CandlestickChart(
                            setup = setup,
                            candles = state.candles,
                            overlays = state.overlays,
                            fitMode = state.fitMode,
                            tradeOverlay = tradeOverlay,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    HorizontalDivider(color = OsflTheme.colors.line)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OsflTheme.colors.surface),
                    ) {
                        SetupChecklistRail(
                            setup = setup,
                            settings = state.settings,
                            activeTrade = state.activeTrade,
                            liveSpotPrice = liveSpot,
                            tradeFeedback = state.tradeFeedback,
                            isSubmittingTrade = state.isSubmittingTrade,
                            onExecuteTrade = viewModel::executeTradeForCurrentSetup,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayToolbar(
    overlays: ChartOverlays,
    fitMode: ChartFitMode,
    onToggleOverlay: (String) -> Unit,
    onSetFitMode: (ChartFitMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.bg)
            .border(1.dp, OsflTheme.colors.line)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OsflSegChip("PD", overlays.pd, { onToggleOverlay("pd") }, compact = true, modifier = Modifier.testTag("ov_pd"))
        OsflSegChip("IFVG", overlays.ifvg, { onToggleOverlay("ifvg") }, compact = true, modifier = Modifier.testTag("ov_ifvg"))
        OsflSegChip("Breaker", overlays.breaker, { onToggleOverlay("breaker") }, compact = true, modifier = Modifier.testTag("ov_breaker"))
        OsflSegChip("Hunt", overlays.hunt, { onToggleOverlay("hunt") }, compact = true, modifier = Modifier.testTag("ov_hunt"))
        OsflSegChip("1:2", overlays.rr, { onToggleOverlay("rr") }, compact = true, modifier = Modifier.testTag("ov_rr"))
        OsflSegChip("Liq SL/TP", overlays.liq, { onToggleOverlay("liq") }, compact = true, modifier = Modifier.testTag("ov_liq"))
        OsflSegChip("Volume", overlays.volume, { onToggleOverlay("volume") }, compact = true, modifier = Modifier.testTag("ov_volume"))
        OsflSegChip("Fit model", fitMode == ChartFitMode.MODEL, { onSetFitMode(ChartFitMode.MODEL) }, compact = true, modifier = Modifier.testTag("fit_model"))
        OsflSegChip("Fit price", fitMode == ChartFitMode.PRICE, { onSetFitMode(ChartFitMode.PRICE) }, compact = true, modifier = Modifier.testTag("fit_price"))
    }
}

@Composable
private fun SetupChecklistRail(
    setup: TradeSetup,
    settings: UserSettings,
    activeTrade: TradeEntity?,
    liveSpotPrice: Double,
    tradeFeedback: String?,
    isSubmittingTrade: Boolean,
    onExecuteTrade: () -> Unit,
) {
    val dp = setup.dp
    val px: (Double) -> String = { OsflEngine.fmtPx(it, dp) }
    val whenText = OsflEngine.fmtNY(setup.sweepTime).text
    val huntText = if (setup.side == SetupSide.SHORT) "BSL swept, close back below" else "SSL swept, close back above"
    val pdText = if (setup.side == SetupSide.SHORT) "Premium PD array" else "Discount PD array"

    data class CheckRow(val ok: Boolean, val name: String, val detail: String)

    val items = listOf(
        CheckRow(
            ok = true,
            name = if (setup.macro.off) "Timing" else "Macro time",
            detail = if (setup.macro.off) {
                "Outside macro · $whenText"
            } else {
                "${setup.macro.session} ${setup.macro.label}${if (setup.macro.primary) " · primary" else ""} · $whenText"
            },
        ),
        CheckRow(true, pdText, "Key ${px(setup.keyLevel)} · EQ ${px(setup.eq)}"),
        CheckRow(true, "Stop hunt", huntText),
        CheckRow(
            ok = setup.ifvg != null,
            name = "1st entry · IFVG",
            detail = setup.ifvg?.let {
                "Close through ${px(if (setup.side == SetupSide.SHORT) it.low else it.high)}, fill ${px(it.entry)}"
            } ?: "No inversion in the window",
        ),
        CheckRow(
            ok = setup.breaker != null,
            name = "2nd entry · Breaker",
            detail = setup.breaker?.let {
                "Close through ${px(it.level)}, fill ${px(it.entry)}"
            } ?: "Structure did not break",
        ),
        CheckRow(true, "Stop", "At the hunt extreme ${px(setup.sl)}"),
        CheckRow(
            ok = true,
            name = "1:2",
            detail = if (setup.ifvg != null && setup.breaker != null) {
                "IFVG ${px(setup.ifvg.tp)} · Breaker ${px(setup.breaker.tp)}"
            } else {
                "Target ${px(setup.tp)}"
            },
        ),
        CheckRow(
            ok = setup.liqSl != null,
            name = "SL · Prev Liquidity",
            detail = run {
                val slVal = setup.liqSl ?: setup.sl
                val poolLabel = if (setup.side == SetupSide.SHORT) "protected BSL high" else "protected SSL low"
                if (setup.liqSl != null && kotlin.math.abs(slVal - setup.sl) > 1e-12) {
                    "Above $poolLabel ${px(slVal)}"
                } else {
                    "Anchored at swept liquidity ${px(slVal)}"
                }
            },
        ),
        CheckRow(
            ok = setup.liqTp != null,
            name = "TP · Prev Liquidity",
            detail = run {
                val slVal = setup.liqSl ?: setup.sl
                val tpVal = setup.liqTp ?: setup.tp
                val risk = kotlin.math.abs(slVal - setup.entry)
                val reward = kotlin.math.abs(setup.entry - tpVal)
                val rrStr = if (risk > 0.0) String.format(Locale.US, " (%.2fR)", reward / risk) else ""
                val poolLabel = if (setup.side == SetupSide.SHORT) "opposing SSL pool" else "opposing BSL pool"
                "Prior $poolLabel ${px(tpVal)}$rrStr"
            },
        ),
        CheckRow(
            ok = setup.smt,
            name = "SMT",
            detail = if (setup.smt) {
                "Correlated market failed to confirm the extreme"
            } else {
                "No BTC/ETH divergence on this print"
            },
        ),
        CheckRow(
            ok = setup.isSample || setup.inValidZone,
            name = "Entry Now · Valid Zone",
            detail = if (setup.isSample) {
                "Illustrative model tape (live scan enforces 0–2c & <0.5R)"
            } else {
                val ageStr = setup.candlesSinceEntry?.let { "${it} candle(s) since entry" } ?: "Fresh entry"
                val progStr = setup.progressR?.let {
                    String.format(Locale.US, "%.2fR move (<0.50R)", kotlin.math.max(0.0, it))
                } ?: "Valid zone"
                "$ageStr · $progStr"
            },
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "CHECKLIST",
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )
        if (setup.isSample) {
            Text(
                text = "Model map from the notes. Not a live fill.",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.shortAccent,
            )
        }

        setup.activity?.let { act ->
            SetupActivityInlineStrip(activity = act)
        }

        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (item.ok) "✓" else "–",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.ok) OsflTheme.colors.longAccent else OsflTheme.colors.faint,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = OsflTheme.colors.fg,
                    )
                    Text(
                        text = item.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.muted,
                    )
                }
            }
            HorizontalDivider(color = OsflTheme.colors.line)
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LevelBox("ENTRY", px(setup.entry), Modifier.weight(1f))
            LevelBox("STOP", px(setup.sl), Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LevelBox("2R", px(setup.tp), Modifier.weight(1f))
            LevelBox("GRADE", "${setup.grade.wire} ${setup.side.wire}", Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LevelBox("LIQ SL", px(setup.liqSl ?: setup.sl), Modifier.weight(1f))
            LevelBox("LIQ TP", px(setup.liqTp ?: setup.tp), Modifier.weight(1f))
        }

        if (activeTrade != null) {
            val entryFee = if (activeTrade.feeUsdt > 0.0) activeTrade.feeUsdt else TradeManager.estimateLegFeeUsdt(activeTrade.entryPrice, activeTrade.quantity)
            val livePnl = if (activeTrade.isOpen) {
                TradeManager.computeNetUnrealizedPnlUsdt(activeTrade.side, activeTrade.entryPrice, liveSpotPrice, activeTrade.quantity, entryFee)
            } else {
                activeTrade.realizedPnlUsdt
            }
            val displayFee = if (activeTrade.isOpen) {
                entryFee + TradeManager.estimateLegFeeUsdt(liveSpotPrice, activeTrade.quantity)
            } else {
                activeTrade.feeUsdt
            }
            val pnlCol = when {
                livePnl > 0.0 -> OsflTheme.colors.longAccent
                livePnl < 0.0 -> OsflTheme.colors.shortAccent
                else -> OsflTheme.colors.fg
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OsflTheme.colors.bg)
                    .border(1.dp, OsflTheme.colors.line)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "${activeTrade.mode.uppercase()} ${activeTrade.status} · Fee -$${TradeManager.formatFee(displayFee)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = OsflTheme.colors.faint,
                    )
                    Text(
                        text = "Fill ${px(activeTrade.entryPrice)} · Futures ${px(liveSpotPrice)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.fg,
                    )
                }
                Text(
                    text = TradeManager.formatSignedUsdt(livePnl),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = pnlCol,
                )
            }
        }

        if (!setup.isSample) {
            val sellBlocked = settings.sellOnlyTrades && setup.side != SetupSide.SHORT
            val modeOff = settings.tradeMode == TradeMode.OFF
            val canTrade = !modeOff && !sellBlocked && !isSubmittingTrade
            val riskTag = if (settings.tradeRiskMode == TradeRiskMode.PREV_LIQUIDITY) "Liq SL/TP" else "1:2"
            val actionLabel = when {
                modeOff -> "Trading Off (Enable Paper/Live)"
                sellBlocked -> "Sell-Only Rule (Long Disabled)"
                isSubmittingTrade -> "Submitting ${settings.tradeMode.label}..."
                else -> "${settings.tradeMode.label} ${setup.side.display} ($${String.format(Locale.US, "%.2f", settings.marginPerTradeUsdt)} · ${settings.tradeLeverage}x · $riskTag)"
            }
            Button(
                onClick = onExecuteTrade,
                enabled = canTrade,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("detail_execute_trade_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (setup.side == SetupSide.SHORT) OsflTheme.colors.shortAccent else OsflTheme.colors.longAccent,
                    contentColor = if (setup.side == SetupSide.SHORT) OsflTheme.colors.onShort else OsflTheme.colors.onLong,
                    disabledContainerColor = OsflTheme.colors.surfaceElevated,
                    disabledContentColor = OsflTheme.colors.muted,
                ),
            ) {
                Text(text = actionLabel, fontWeight = FontWeight.SemiBold)
            }
            if (!tradeFeedback.isNullOrBlank()) {
                val ok = tradeFeedback.startsWith("Opened")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (ok) OsflTheme.colors.longDim else OsflTheme.colors.shortDim)
                        .border(1.dp, if (ok) OsflTheme.colors.longAccent else OsflTheme.colors.shortAccent)
                        .padding(10.dp),
                ) {
                    Text(
                        text = tradeFeedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.fg,
                        modifier = Modifier.testTag("detail_trade_feedback"),
                    )
                }
            }
        }

        Text(
            text = "Close beyond the zone, enter on the next candle's open. One or two of these a day is the whole model. Pinch to zoom, drag to pan, double-tap to reset.",
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "ICT MACROS · NEW YORK",
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )
        OsflEngine.MACROS.forEach { m ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = m.session,
                    style = MaterialTheme.typography.bodySmall,
                    color = OsflTheme.colors.faint,
                )
                Text(
                    text = m.label + if (m.primary) " · checklist" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (m.primary) OsflTheme.colors.fg else OsflTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun LevelBox(
    label: String,
    value: String,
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
            fontWeight = FontWeight.Medium,
            color = OsflTheme.colors.fg,
        )
    }
}
