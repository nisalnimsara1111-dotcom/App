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
import com.example.domain.engine.OsflEngine
import com.example.domain.model.SetupSide
import com.example.domain.model.TradeSetup
import com.example.ui.components.CandlestickChart
import com.example.ui.components.OsflSegChip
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
            )
        },
    ) { innerPadding ->
        if (state.isLoading || setup == null) {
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
                        SetupChecklistRail(setup = setup)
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
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    HorizontalDivider(color = OsflTheme.colors.line)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OsflTheme.colors.surface),
                    ) {
                        SetupChecklistRail(setup = setup)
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
        OsflSegChip("Volume", overlays.volume, { onToggleOverlay("volume") }, compact = true, modifier = Modifier.testTag("ov_volume"))
        OsflSegChip("Fit model", fitMode == ChartFitMode.MODEL, { onSetFitMode(ChartFitMode.MODEL) }, compact = true, modifier = Modifier.testTag("fit_model"))
        OsflSegChip("Fit price", fitMode == ChartFitMode.PRICE, { onSetFitMode(ChartFitMode.PRICE) }, compact = true, modifier = Modifier.testTag("fit_price"))
    }
}

@Composable
private fun SetupChecklistRail(setup: TradeSetup) {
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
            ok = setup.smt,
            name = "SMT",
            detail = if (setup.smt) {
                "Correlated market failed to confirm the extreme"
            } else {
                "No BTC/ETH divergence on this print"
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
