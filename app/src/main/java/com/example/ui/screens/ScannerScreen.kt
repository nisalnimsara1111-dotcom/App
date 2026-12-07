package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.repository.ScanErrorKind
import com.example.domain.engine.OsflEngine
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.TradeSetup
import com.example.ui.components.ActivityFilterBar
import com.example.ui.components.BackgroundOnboardingDialog
import com.example.ui.components.MacroLivePill
import com.example.ui.components.MarketActivitySummaryCard
import com.example.ui.components.MarketScanPipelinePanel
import com.example.ui.components.OsflErrorBanner
import com.example.ui.components.OsflSegChip
import com.example.ui.components.RankedCoinRow
import com.example.ui.components.ScannerViewTabBar
import com.example.ui.components.SetupActivityInlineStrip
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.ScannerDashboardTab
import com.example.ui.viewmodel.ScannerUiState
import com.example.ui.viewmodel.ScannerViewModel

@Composable
fun ScannerScreen(
    viewModel: ScannerViewModel,
    onOpenSetupDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    if (!state.settings.onboardingCompleted) {
        BackgroundOnboardingDialog(
            onEnableBackground = viewModel::enableBackgroundAfterOnboarding,
            onDismiss = viewModel::completeOnboarding,
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(OsflTheme.colors.bg),
        contentAlignment = Alignment.TopCenter,
    ) {
        val wide = maxWidth >= 840.dp
        val contentModifier = if (wide) {
            Modifier.widthIn(max = 920.dp).fillMaxSize()
        } else {
            Modifier.fillMaxSize()
        }

        LazyColumn(
            modifier = contentModifier,
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "masthead") {
                MastheadSection(state = state)
            }

            item(key = "bg_strip") {
                BackgroundMonitorStrip(
                    enabled = state.settings.backgroundScanEnabled,
                    intervalMinutes = state.settings.scanIntervalMinutes,
                    macroOnly = state.settings.macroOnly,
                    mutedUntilMs = state.settings.mutedUntilEpochMs,
                    onToggle = viewModel::toggleBackgroundMonitor,
                )
            }

            item(key = "controls") {
                ControlsSection(
                    state = state,
                    onToggleTf = viewModel::toggleTimeframe,
                    onSelectSide = viewModel::setSideFilter,
                    onSelectGrade = viewModel::setGradeFilter,
                    onSelectBook = viewModel::setBookFilter,
                    onVolumeCommit = viewModel::setMinVolumeText,
                    onToggleWeekdays = viewModel::toggleWeekdaysOnly,
                    onToggleMacroOnly = viewModel::toggleMacroOnly,
                    onScanClick = viewModel::onScanOrStopClick,
                )
            }

            item(key = "scan_pipeline") {
                MarketScanPipelinePanel(
                    scanProgress = state.scanProgress,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
                HorizontalDivider(color = OsflTheme.colors.line)
            }

            item(key = "activity_dashboard") {
                MarketActivitySummaryCard(
                    state = state,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
                HorizontalDivider(color = OsflTheme.colors.line)
            }

            item(key = "view_tabs") {
                ScannerViewTabBar(
                    selectedTab = state.selectedTab,
                    setupsCount = if (state.showingSample) 0 else state.activeFoundCount,
                    rankedCount = state.totalRankedCount,
                    onSelectTab = viewModel::setSelectedTab,
                )
                HorizontalDivider(color = OsflTheme.colors.line)
            }

            if (state.selectedTab == ScannerDashboardTab.RANKED_COINS) {
                item(key = "activity_filter_bar") {
                    ActivityFilterBar(
                        selectedFilter = state.activityFilter,
                        onSelectFilter = viewModel::setActivityFilter,
                    )
                    HorizontalDivider(color = OsflTheme.colors.line)
                }
            }

            val bannerMsgRes = when (state.scanProgress.errorKind) {
                ScanErrorKind.RESTRICTED_REGION -> R.string.error_restricted_region
                ScanErrorKind.NETWORK -> R.string.error_network
                ScanErrorKind.HTTP -> R.string.error_http
                else -> null
            }
            if (bannerMsgRes != null) {
                item(key = "error_banner") {
                    OsflErrorBanner(
                        message = stringResource(bannerMsgRes),
                        onRetry = viewModel::onScanOrStopClick,
                    )
                }
            } else if (state.scanProgress.errorKind == ScanErrorKind.EMPTY_UNIVERSE) {
                item(key = "empty_universe_banner") {
                    OsflErrorBanner(
                        message = "Nothing cleared the minimum 24h quote volume. Lower the floor and scan again.",
                        onRetry = viewModel::onScanOrStopClick,
                    )
                }
            } else if (state.scanProgress.errorKind == ScanErrorKind.NO_SETUPS && state.selectedTab == ScannerDashboardTab.SETUPS) {
                item(key = "no_setups_banner") {
                    OsflErrorBanner(
                        message = if (state.settings.macroOnly) {
                            "No entry-now valid-zone signals inside a New York macro (expired & >0.5R setups excluded). Switch to Any time or inspect Ranked Coins."
                        } else {
                            "No entry-now valid-zone signals right now (expired & >0.5R setups excluded). Inspect Ranked Coins or retry later."
                        },
                        onRetry = viewModel::onScanOrStopClick,
                    )
                }
            }

            item(key = "book_bar") {
                BookHeaderBar(
                    selectedTab = state.selectedTab,
                    showingSample = state.showingSample,
                    shownCount = if (state.selectedTab == ScannerDashboardTab.SETUPS) {
                        state.visibleSetups.size
                    } else {
                        state.rankedCoins.size
                    },
                    totalCount = if (state.selectedTab == ScannerDashboardTab.SETUPS) {
                        state.totalFoundCount
                    } else {
                        state.totalRankedCount
                    },
                    activeCount = if (state.selectedTab == ScannerDashboardTab.SETUPS) {
                        state.activeFoundCount
                    } else {
                        state.activeRankedCount
                    },
                    query = state.searchQuery,
                    onQueryChange = viewModel::onSearchQueryChanged,
                )
            }

            if (state.selectedTab == ScannerDashboardTab.SETUPS) {
                if (state.visibleSetups.isEmpty()) {
                    item(key = "empty_rows") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (state.scanProgress.isScanning) {
                                    "Scanning USD-M perpetuals for entry-now valid zones…"
                                } else {
                                    "No entry-now valid-zone setups match the current filter."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = OsflTheme.colors.muted,
                            )
                        }
                    }
                } else {
                    items(
                        items = state.visibleSetups,
                        key = { it.id },
                    ) { setup ->
                        SetupBookRow(
                            setup = setup,
                            onClick = { onOpenSetupDetail(setup.id) },
                        )
                    }
                }
            } else {
                if (state.rankedCoins.isEmpty()) {
                    item(key = "empty_ranked_rows") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (state.scanProgress.isScanning) {
                                    "Computing closed-candle ATR%, RVOL, Momentum%, ADX & Regime…"
                                } else if (state.totalRankedCount == 0) {
                                    "Run Scan Binance to rank eligible USDT-M futures coins by Market Activity."
                                } else {
                                    "No ranked coins match the current activity filter or symbol search."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = OsflTheme.colors.muted,
                            )
                        }
                    }
                } else {
                    val setupBySymbol = state.visibleSetups
                        .filter { !it.isSample }
                        .associateBy { it.symbol }
                    items(
                        items = state.rankedCoins.mapIndexed { idx, coin -> (idx + 1) to coin },
                        key = { (_, coin) -> "${coin.symbol}_${coin.tf}" },
                    ) { (rank, coin) ->
                        RankedCoinRow(
                            rank = rank,
                            activity = coin,
                            matchingSetupId = setupBySymbol[coin.symbol]?.id,
                            onOpenSetup = onOpenSetupDetail,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MastheadSection(state: ScannerUiState) {
    val shortAccent = OsflTheme.colors.shortAccent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = stringResource(R.string.kicker_text),
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.muted,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.hero_title),
            style = MaterialTheme.typography.displaySmall,
            color = OsflTheme.colors.fg,
            modifier = Modifier
                .drawBehind {
                    val y = size.height + 2.dp.toPx()
                    drawLine(
                        color = shortAccent,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 2.dp.toPx(),
                    )
                },
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.hero_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OsflTheme.colors.surface)
                .border(1.dp, OsflTheme.colors.line)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.nyClockText,
                style = MaterialTheme.typography.titleMedium,
                color = OsflTheme.colors.fg,
                modifier = Modifier.testTag("ny_clock_text"),
            )
            MacroLivePill(
                isLive = state.isMacroLive,
                text = state.macroPillText,
                modifier = Modifier.testTag("next_macro_pill"),
            )
        }
    }
    HorizontalDivider(color = OsflTheme.colors.line)
}

@Composable
private fun BackgroundMonitorStrip(
    enabled: Boolean,
    intervalMinutes: Int,
    macroOnly: Boolean,
    mutedUntilMs: Long,
    onToggle: () -> Unit,
) {
    val isMuted = mutedUntilMs > System.currentTimeMillis()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.surface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (enabled && !isMuted) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff,
                contentDescription = "Background monitor status",
                tint = if (enabled) OsflTheme.colors.longAccent else OsflTheme.colors.muted,
                modifier = Modifier.size(18.dp),
            )
            Column {
                Text(
                    text = if (enabled) {
                        "Background monitor ON · ${intervalMinutes}m · ${if (macroOnly) "Macro windows" else "Any time"}"
                    } else {
                        "Background monitor OFF"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = OsflTheme.colors.fg,
                )
                if (isMuted) {
                    Text(
                        text = "Alerts muted temporarily (Mute 1h active)",
                        style = MaterialTheme.typography.labelMedium,
                        color = OsflTheme.colors.shortAccent,
                    )
                }
            }
        }
        Switch(
            checked = enabled,
            onCheckedChange = { onToggle() },
            modifier = Modifier.testTag("scanner_bg_switch"),
            colors = SwitchDefaults.colors(
                checkedThumbColor = OsflTheme.colors.onLong,
                checkedTrackColor = OsflTheme.colors.longAccent,
                uncheckedThumbColor = OsflTheme.colors.muted,
                uncheckedTrackColor = OsflTheme.colors.surfaceElevated,
            ),
        )
    }
    HorizontalDivider(color = OsflTheme.colors.line)
}

@Composable
private fun ControlsSection(
    state: ScannerUiState,
    onToggleTf: (String) -> Unit,
    onSelectSide: (String) -> Unit,
    onSelectGrade: (String) -> Unit,
    onSelectBook: (String) -> Unit,
    onVolumeCommit: (String) -> Unit,
    onToggleWeekdays: () -> Unit,
    onToggleMacroOnly: () -> Unit,
    onScanClick: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var volText by remember { mutableStateOf(state.settings.minVolumeText) }
    LaunchedEffect(state.settings.minVolumeText) {
        if (volText != state.settings.minVolumeText) {
            volText = state.settings.minVolumeText
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Timeframes
        ControlGroup(label = "TIMEFRAME") {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OsflEngine.TIMEFRAMES.forEach { tf ->
                    OsflSegChip(
                        label = tf,
                        selected = tf in state.settings.selectedTfs,
                        onClick = { onToggleTf(tf) },
                        modifier = Modifier.testTag("tf_chip_$tf"),
                    )
                }
            }
        }

        // Side & Grade
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ControlGroup(label = "SIDE", modifier = Modifier.weight(1.1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OsflSegChip(
                        label = "All",
                        selected = state.settings.sideFilter == "all",
                        onClick = { onSelectSide("all") },
                        modifier = Modifier.testTag("side_all"),
                    )
                    OsflSegChip(
                        label = "Long",
                        selected = state.settings.sideFilter == "long",
                        onClick = { onSelectSide("long") },
                        selectedBg = OsflTheme.colors.longAccent,
                        selectedFg = OsflTheme.colors.onLong,
                        modifier = Modifier.testTag("side_long"),
                    )
                    OsflSegChip(
                        label = "Short",
                        selected = state.settings.sideFilter == "short",
                        onClick = { onSelectSide("short") },
                        selectedBg = OsflTheme.colors.shortAccent,
                        selectedFg = OsflTheme.colors.onShort,
                        modifier = Modifier.testTag("side_short"),
                    )
                }
            }

            ControlGroup(label = "GRADE", modifier = Modifier.weight(0.9f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OsflSegChip(
                        label = "All",
                        selected = state.settings.gradeFilter == "all",
                        onClick = { onSelectGrade("all") },
                        modifier = Modifier.testTag("grade_all"),
                    )
                    OsflSegChip(
                        label = "A+",
                        selected = state.settings.gradeFilter == "A+",
                        onClick = { onSelectGrade("A+") },
                        modifier = Modifier.testTag("grade_aplus"),
                    )
                    OsflSegChip(
                        label = "A",
                        selected = state.settings.gradeFilter == "A",
                        onClick = { onSelectGrade("A") },
                        modifier = Modifier.testTag("grade_a"),
                    )
                }
            }
        }

        // Book & Min 24h quote volume
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            ControlGroup(label = "SIGNAL SCOPE", modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(OsflTheme.colors.longDim, RoundedCornerShape(2.dp))
                        .border(1.dp, OsflTheme.colors.longAccent, RoundedCornerShape(2.dp))
                        .padding(horizontal = 10.dp)
                        .testTag("entry_now_scope_badge"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = "Entry Now · 0–2c · <0.5R",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = OsflTheme.colors.longAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            ControlGroup(label = "MIN 24H QUOTE", modifier = Modifier.width(116.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(OsflTheme.colors.surface)
                        .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = volText,
                        onValueChange = {
                            volText = it
                            onVolumeCommit(it)
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = OsflTheme.colors.fg),
                        cursorBrush = SolidColor(OsflTheme.colors.fg),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                onVolumeCommit(volText)
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("min_volume_input"),
                    )
                }
            }
        }

        // Session toggles + Scan CTA
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            ControlGroup(label = "SESSION", modifier = Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OsflSegChip(
                        label = "NY weekdays",
                        selected = false,
                        onClick = onToggleWeekdays,
                        modifier = Modifier.testTag("weekdays_toggle"),
                    )
                    OsflSegChip(
                        label = "Any time",
                        selected = false,
                        onClick = onToggleMacroOnly,
                        modifier = Modifier.testTag("macro_only_toggle"),
                    )
                }
            }

            Button(
                onClick = {
                    focusManager.clearFocus()
                    onScanClick()
                },
                modifier = Modifier
                    .height(44.dp)
                    .testTag("scan_button"),
                shape = RoundedCornerShape(2.dp),
                border = BorderStroke(1.dp, OsflTheme.colors.fg),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.scanProgress.isScanning) OsflTheme.colors.bg else OsflTheme.colors.fg,
                    contentColor = if (state.scanProgress.isScanning) OsflTheme.colors.fg else OsflTheme.colors.bg,
                ),
            ) {
                Text(
                    text = stringResource(if (state.scanProgress.isScanning) R.string.action_stop else R.string.action_scan),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
    HorizontalDivider(color = OsflTheme.colors.line)
}

@Composable
private fun ControlGroup(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = OsflTheme.colors.faint,
        )
        content()
    }
}

@Composable
private fun BookHeaderBar(
    selectedTab: ScannerDashboardTab,
    showingSample: Boolean,
    shownCount: Int,
    totalCount: Int,
    activeCount: Int,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsflTheme.colors.bg)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (selectedTab == ScannerDashboardTab.RANKED_COINS) {
                "$shownCount of $totalCount ranked · $activeCount active/momentum"
            } else if (showingSample) {
                "Showing the model map until a live scan returns"
            } else {
                "$shownCount shown · $activeCount entry now (expired excluded)"
            },
            style = MaterialTheme.typography.bodySmall,
            color = OsflTheme.colors.muted,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .width(126.dp)
                .height(38.dp)
                .background(OsflTheme.colors.surface)
                .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = "Filter symbol",
                tint = OsflTheme.colors.faint,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = "Symbol",
                        style = MaterialTheme.typography.bodySmall,
                        color = OsflTheme.colors.faint,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = OsflTheme.colors.fg),
                    cursorBrush = SolidColor(OsflTheme.colors.fg),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("symbol_search_input"),
                )
            }
        }
    }
    HorizontalDivider(color = OsflTheme.colors.line)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupBookRow(
    setup: TradeSetup,
    onClick: () -> Unit,
) {
    val sideColor = if (setup.side == SetupSide.SHORT) OsflTheme.colors.shortAccent else OsflTheme.colors.longAccent
    val statusColor = when (setup.status) {
        SetupStatus.ACTIVE -> OsflTheme.colors.fg
        SetupStatus.TARGET -> OsflTheme.colors.longAccent
        SetupStatus.STOPPED -> OsflTheme.colors.shortAccent
    }
    val dp = setup.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("setup_row_${setup.id}")
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .background(OsflTheme.colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, OsflTheme.colors.line, RoundedCornerShape(2.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = setup.grade.wire,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = OsflTheme.colors.fg,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                Text(
                    text = setup.symbol,
                    style = MaterialTheme.typography.titleMedium,
                    color = OsflTheme.colors.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )

                Text(
                    text = "${setup.tf} ${setup.side.display}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = sideColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Text(
                text = if (!setup.isSample && setup.inValidZone) "Valid Zone" else setup.status.display,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (!setup.isSample && setup.inValidZone) OsflTheme.colors.longAccent else statusColor,
                maxLines = 1,
                softWrap = false,
            )
        }

        if ((!setup.isSample && setup.inValidZone) || setup.smt) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!setup.isSample && setup.inValidZone) {
                    val ageText = setup.candlesSinceEntry?.let { "${it}c" } ?: "0c"
                    val progText = setup.progressR?.let {
                        String.format(java.util.Locale.US, "%.2fR", kotlin.math.max(0.0, it))
                    } ?: "Valid"
                    Text(
                        text = "ENTRY NOW · $ageText · $progText",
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
                if (setup.smt) {
                    Text(
                        text = "SMT",
                        style = MaterialTheme.typography.labelSmall,
                        color = OsflTheme.colors.longAccent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .background(OsflTheme.colors.longDim, RoundedCornerShape(2.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${setup.macro.label} · ${OsflEngine.fmtNY(setup.sweepTime).text}",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.muted,
            )
            Text(
                text = if (setup.isSample) "model map" else "Vol ${OsflEngine.fmtVol(setup.vol)}",
                style = MaterialTheme.typography.bodySmall,
                color = OsflTheme.colors.faint,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MetricInline("Entry", OsflEngine.fmtPx(setup.entry, dp))
            MetricInline("Stop", OsflEngine.fmtPx(setup.sl, dp))
            MetricInline("2R", OsflEngine.fmtPx(setup.tp, dp), OsflTheme.colors.longAccent)
            setup.liqSl?.let { lSl ->
                MetricInline("Liq SL", OsflEngine.fmtPx(lSl, dp), OsflTheme.colors.shortAccent)
            }
            setup.liqTp?.let { lTp ->
                MetricInline("Liq TP", OsflEngine.fmtPx(lTp, dp), OsflTheme.colors.longAccent)
            }
            if (setup.ifvg != null) {
                MetricInline("1st IFVG", OsflEngine.fmtPx(setup.ifvg.entry, dp))
            }
            if (setup.breaker != null) {
                MetricInline("2nd BRK", OsflEngine.fmtPx(setup.breaker.entry, dp))
            }
        }

        setup.activity?.let { act ->
            SetupActivityInlineStrip(activity = act)
        }
    }
    HorizontalDivider(color = OsflTheme.colors.line)
}

@Composable
private fun MetricInline(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color? = null,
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
            color = valueColor ?: OsflTheme.colors.fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}
