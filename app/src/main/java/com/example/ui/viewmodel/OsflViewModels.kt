package com.example.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.background.BackgroundScanCoordinator
import com.example.data.local.TradeEntity
import com.example.data.preferences.NotifyGradeFilter
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.TradeMode
import com.example.data.preferences.TradeRiskMode
import com.example.data.preferences.UserSettings
import com.example.data.repository.LiveCandleFeed
import com.example.data.repository.LiveCandleRepository
import com.example.data.repository.LiveFeedSource
import com.example.data.repository.ScanProgressState
import com.example.data.repository.ScannerRepository
import com.example.data.trading.TradeManager
import com.example.data.trading.TradingRuntimeStatus
import com.example.domain.engine.OsflEngine
import com.example.domain.model.ActivityStatus
import com.example.domain.model.Candle
import com.example.domain.model.CoinMarketActivity
import com.example.domain.model.MacroStatus
import com.example.domain.model.MarketRegime
import com.example.domain.model.SetupGrade
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.TradeSetup
import com.example.notification.SetupNotificationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ScannerDashboardTab { SETUPS, RANKED_COINS }

enum class ActivityFilterMode(val label: String) {
    ALL("All"),
    ACTIVE_ONLY("Active Only"),
    MOMENTUM("Momentum / Exp"),
    TRENDING("Trending"),
    RANGING("Ranging"),
}

data class ScannerUiState(
    val nyClockText: String = "—",
    val macroPillText: String = "NY session",
    val isMacroLive: Boolean = false,
    val settings: UserSettings = UserSettings(),
    val scanProgress: ScanProgressState = ScanProgressState(),
    val visibleSetups: List<TradeSetup> = emptyList(),
    val totalFoundCount: Int = 0,
    val activeFoundCount: Int = 0,
    val showingSample: Boolean = true,
    val searchQuery: String = "",
    val rankedCoins: List<CoinMarketActivity> = emptyList(),
    val totalRankedCount: Int = 0,
    val activeRankedCount: Int = 0,
    val slowMarketCount: Int = 0,
    val avgActivityScore: Int = 0,
    val topRankedCoin: CoinMarketActivity? = null,
    val dominantRegime: MarketRegime? = null,
    val selectedTab: ScannerDashboardTab = ScannerDashboardTab.SETUPS,
    val activityFilter: ActivityFilterMode = ActivityFilterMode.ALL,
)

@HiltViewModel
class ScannerViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val scannerRepository: ScannerRepository,
    private val backgroundCoordinator: BackgroundScanCoordinator,
) : ViewModel() {

    private val searchQueryFlow = MutableStateFlow("")
    private val selectedTabFlow = MutableStateFlow(ScannerDashboardTab.SETUPS)
    private val activityFilterFlow = MutableStateFlow(ActivityFilterMode.ALL)
    private val sampleSetupPair: Pair<TradeSetup, List<Candle>> by lazy { OsflEngine.buildSampleSetup() }

    private val nyTickerFlow: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000L)
        }
    }

    private data class BaseScanSnapshot(
        val nowMs: Long,
        val settings: UserSettings,
        val scanProgress: ScanProgressState,
        val storedRows: List<TradeSetup>,
        val query: String,
    )

    val uiState: StateFlow<ScannerUiState> = combine(
        combine(
            nyTickerFlow,
            settingsStore.settingsFlow,
            scannerRepository.scanState,
            scannerRepository.storedSetupsFlow,
            searchQueryFlow,
        ) { nowMs, settings, scanProgress, storedRows, query ->
            BaseScanSnapshot(nowMs, settings, scanProgress, storedRows, query)
        },
        scannerRepository.rankedCoinsFlow,
        selectedTabFlow,
        activityFilterFlow,
    ) { base, allRanked, selectedTab, activityFilter ->
        val nowMs = base.nowMs
        val settings = base.settings
        val scanProgress = base.scanProgress
        val storedRows = base.storedRows
        val query = base.query

        val ny = OsflEngine.fmtNY(nowMs, withSec = true)
        val macroStatus = OsflEngine.nextMacro(nowMs)
        val (liveFlag, pillText) = when (macroStatus) {
            is MacroStatus.Live -> true to "In macro ${macroStatus.macro.label} · ${macroStatus.minsLeft}m left"
            is MacroStatus.Upcoming -> {
                val h = macroStatus.waitMinutes / 60
                val m = macroStatus.waitMinutes % 60
                val waitText = if (h > 0) "${h}h ${m}m" else "${m}m"
                false to "Next ${macroStatus.next.label} · $waitText"
            }
        }

        val q = query.trim().uppercase()
        val entryNowStored = storedRows.filter { it.status == SetupStatus.ACTIVE && it.inValidZone }
        val filteredLive = entryNowStored.filter { s ->
            if (settings.macroOnly && s.macro.off) return@filter false
            if (settings.sideFilter != "all" && s.side.wire != settings.sideFilter) return@filter false
            if (settings.gradeFilter != "all" && s.grade.wire != settings.gradeFilter) return@filter false
            if (q.isNotEmpty() && !s.symbol.contains(q)) return@filter false
            true
        }

        val sample = sampleSetupPair.first
        val sampleAllowed = !scanProgress.isScanning &&
            entryNowStored.isEmpty() &&
            (settings.sideFilter == "all" || sample.side.wire == settings.sideFilter) &&
            (settings.gradeFilter == "all" || sample.grade.wire == settings.gradeFilter) &&
            (q.isEmpty() || "MODEL".contains(q) || q.contains("MODEL"))

        val visible = when {
            scanProgress.isScanning -> filteredLive
            filteredLive.isNotEmpty() -> filteredLive
            sampleAllowed -> listOf(sample)
            else -> emptyList()
        }

        val filteredRanked = allRanked.filter { coin ->
            val matchesQuery = q.isEmpty() || coin.symbol.contains(q)
            val matchesMode = when (activityFilter) {
                ActivityFilterMode.ALL -> true
                ActivityFilterMode.ACTIVE_ONLY -> coin.status != ActivityStatus.SLOW_MARKET
                ActivityFilterMode.MOMENTUM ->
                    coin.status == ActivityStatus.HIGHLY_ACTIVE ||
                        coin.status == ActivityStatus.MOMENTUM_INCREASING ||
                        coin.regime == MarketRegime.VOLATILITY_EXPANSION
                ActivityFilterMode.TRENDING ->
                    coin.regime == MarketRegime.STRONG_TRENDING ||
                        coin.regime == MarketRegime.WEAK_TRENDING
                ActivityFilterMode.RANGING -> coin.regime == MarketRegime.RANGING
            }
            matchesQuery && matchesMode
        }

        val activeCount = allRanked.count {
            it.status == ActivityStatus.HIGHLY_ACTIVE ||
                it.status == ActivityStatus.MOMENTUM_INCREASING ||
                it.status == ActivityStatus.ACTIVE
        }
        val slowCount = allRanked.count { it.status == ActivityStatus.SLOW_MARKET }
        val avgScore = if (allRanked.isNotEmpty()) (allRanked.sumOf { it.score } / allRanked.size) else 0
        val domRegime = allRanked.groupingBy { it.regime }.eachCount().maxByOrNull { it.value }?.key

        ScannerUiState(
            nyClockText = "${ny.wd} ${ny.clock} NY",
            macroPillText = pillText,
            isMacroLive = liveFlag,
            settings = settings,
            scanProgress = scanProgress,
            visibleSetups = visible,
            totalFoundCount = entryNowStored.size,
            activeFoundCount = entryNowStored.size,
            showingSample = visible.size == 1 && visible[0].isSample && entryNowStored.isEmpty(),
            searchQuery = query,
            rankedCoins = filteredRanked,
            totalRankedCount = allRanked.size,
            activeRankedCount = activeCount,
            slowMarketCount = slowCount,
            avgActivityScore = avgScore,
            topRankedCoin = allRanked.firstOrNull(),
            dominantRegime = domRegime,
            selectedTab = selectedTab,
            activityFilter = activityFilter,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ScannerUiState(
            visibleSetups = listOf(sampleSetupPair.first),
        ),
    )

    fun setSelectedTab(tab: ScannerDashboardTab) {
        selectedTabFlow.value = tab
    }

    fun setActivityFilter(mode: ActivityFilterMode) {
        activityFilterFlow.value = mode
    }

    fun toggleTimeframe(tf: String) {
        viewModelScope.launch { settingsStore.toggleTimeframe(tf) }
    }

    fun setSideFilter(side: String) {
        viewModelScope.launch { settingsStore.setSideFilter(side) }
    }

    fun setGradeFilter(grade: String) {
        viewModelScope.launch { settingsStore.setGradeFilter(grade) }
    }

    fun setBookFilter(book: String) {
        viewModelScope.launch { settingsStore.setBookFilter(book) }
    }

    fun setMinVolumeText(vol: String) {
        viewModelScope.launch { settingsStore.setMinVolumeText(vol) }
    }

    fun toggleWeekdaysOnly() {
        viewModelScope.launch {
            val next = !uiState.value.settings.weekdaysOnly
            settingsStore.setWeekdaysOnly(next)
            backgroundCoordinator.syncScheduleAndService()
        }
    }

    fun toggleMacroOnly() {
        viewModelScope.launch {
            val next = !uiState.value.settings.macroOnly
            settingsStore.setMacroOnly(next)
            backgroundCoordinator.syncScheduleAndService()
        }
    }

    fun toggleBackgroundMonitor() {
        viewModelScope.launch {
            val next = !uiState.value.settings.backgroundScanEnabled
            settingsStore.setBackgroundScanEnabled(next)
            backgroundCoordinator.syncScheduleAndService()
        }
    }

    fun onScanOrStopClick() {
        scannerRepository.startManualScan()
    }

    fun onSearchQueryChanged(query: String) {
        searchQueryFlow.value = query
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            settingsStore.setOnboardingCompleted(true)
        }
    }

    fun enableBackgroundAfterOnboarding() {
        viewModelScope.launch {
            settingsStore.setOnboardingCompleted(true)
            settingsStore.setBackgroundScanEnabled(true)
            backgroundCoordinator.syncScheduleAndService()
        }
    }
}

enum class ChartFitMode { MODEL, PRICE }

data class ChartOverlays(
    val pd: Boolean = true,
    val ifvg: Boolean = true,
    val breaker: Boolean = true,
    val hunt: Boolean = true,
    val rr: Boolean = true,
    val liq: Boolean = true,
    val volume: Boolean = true,
)

data class SetupDetailUiState(
    val setup: TradeSetup? = null,
    val candles: List<Candle> = emptyList(),
    val feedSource: LiveFeedSource = LiveFeedSource.CONNECTING,
    val activeTrade: TradeEntity? = null,
    val overlays: ChartOverlays = ChartOverlays(),
    val fitMode: ChartFitMode = ChartFitMode.MODEL,
    val isLoading: Boolean = true,
    val settings: UserSettings = UserSettings(),
    val tradeFeedback: String? = null,
    val isSubmittingTrade: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SetupDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val scannerRepository: ScannerRepository,
    private val liveCandleRepository: LiveCandleRepository,
    private val settingsStore: SettingsStore,
    private val tradeManager: TradeManager,
) : ViewModel() {

    private val setupId: String = savedStateHandle.get<String>("setupId")
        ?.let { raw -> if (raw.contains("%")) android.net.Uri.decode(raw) else raw }
        ?.takeIf { it.isNotBlank() }
        ?: "sample"
    private val setupFlow = MutableStateFlow<TradeSetup?>(null)
    private val overlaysFlow = MutableStateFlow(ChartOverlays())
    private val fitModeFlow = MutableStateFlow(ChartFitMode.MODEL)
    private val loadedFlow = MutableStateFlow(false)
    private val feedbackFlow = MutableStateFlow<String?>(null)
    private val submittingFlow = MutableStateFlow(false)
    private var triedCandleEnrichment = false

    private val liveFeedFlow: Flow<LiveCandleFeed> = combine(
        setupFlow.map { it?.let { s -> Triple(s.id, s.symbol, s.tf) to s.isSample } }.distinctUntilChanged(),
        settingsStore.settingsFlow,
    ) { setupKey, _ ->
        setupKey
    }.flatMapLatest { setupKey ->
        val setup = setupFlow.value
        if (setup == null || setupKey == null) {
            flowOf(LiveCandleFeed())
        } else if (setup.isSample) {
            flowOf(
                LiveCandleFeed(
                    candles = OsflEngine.buildSampleSetup().second,
                    feedSource = LiveFeedSource.OFFLINE,
                ),
            )
        } else {
            val cached = scannerRepository.getCachedCandles(setup.symbol, setup.tf)
            liveCandleRepository.streamCandles(
                symbol = setup.symbol,
                tf = setup.tf,
                useTestnet = false,
                initialCandles = cached,
                limit = 500,
            ).onEach { feed ->
                val curSetup = setupFlow.value
                if (curSetup != null && !curSetup.isSample && curSetup.sweepIndex < 0 && !triedCandleEnrichment && feed.candles.size >= 35) {
                    triedCandleEnrichment = true
                    scannerRepository.enrichSetupFromCandles(curSetup, feed.candles)?.let { enriched ->
                        setupFlow.value = enriched.copy(
                            liqSl = curSetup.liqSl ?: enriched.liqSl,
                            liqTp = curSetup.liqTp ?: enriched.liqTp,
                        )
                    }
                }
                val lastBar = feed.candles.lastOrNull()
                if (curSetup != null && !curSetup.isSample && lastBar != null) {
                    tradeManager.evaluateOpenTradesOnLiveTick(
                        symbol = curSetup.symbol,
                        livePrice = lastBar.c,
                        candleHigh = lastBar.h,
                        candleLow = lastBar.l,
                        candleStartMs = lastBar.t,
                    )
                }
            }
        }
    }

    private val matchingTradeFlow: Flow<TradeEntity?> = combine(
        setupFlow,
        tradeManager.allTradesFlow,
        settingsStore.settingsFlow,
    ) { setup, trades, settings ->
        if (setup == null) return@combine null
        val preferredMode = if (settings.tradeMode == TradeMode.LIVE) TradeMode.LIVE.wire else TradeMode.PAPER.wire
        trades.firstOrNull { it.setupId == setup.id && it.mode == preferredMode }
            ?: trades.firstOrNull { it.setupId == setup.id }
    }

    val uiState: StateFlow<SetupDetailUiState> = combine(
        combine(setupFlow, liveFeedFlow, overlaysFlow, fitModeFlow, loadedFlow) { s, feed, o, f, l ->
            DetailCore(s, feed, o, f, l)
        },
        settingsStore.settingsFlow,
        matchingTradeFlow,
        feedbackFlow,
        submittingFlow,
    ) { core, settings, activeTrade, feedback, submitting ->
        SetupDetailUiState(
            setup = core.setup,
            candles = core.feed.candles,
            feedSource = core.feed.feedSource,
            activeTrade = activeTrade,
            overlays = core.overlays,
            fitMode = core.fitMode,
            isLoading = !core.loaded,
            settings = settings,
            tradeFeedback = feedback,
            isSubmittingTrade = submitting,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SetupDetailUiState(),
    )

    private data class DetailCore(
        val setup: TradeSetup?,
        val feed: LiveCandleFeed,
        val overlays: ChartOverlays,
        val fitMode: ChartFitMode,
        val loaded: Boolean,
    )

    init {
        viewModelScope.launch {
            val loaded = scannerRepository.getSetupById(setupId)
                ?: if (setupId == "sample") OsflEngine.buildSampleSetup().first else null
            setupFlow.value = loaded
            loadedFlow.value = true
        }
    }

    fun toggleOverlay(which: String) {
        overlaysFlow.update { cur ->
            when (which) {
                "pd" -> cur.copy(pd = !cur.pd)
                "ifvg" -> cur.copy(ifvg = !cur.ifvg)
                "breaker" -> cur.copy(breaker = !cur.breaker)
                "hunt" -> cur.copy(hunt = !cur.hunt)
                "rr" -> cur.copy(rr = !cur.rr)
                "liq" -> cur.copy(liq = !cur.liq)
                "volume" -> cur.copy(volume = !cur.volume)
                else -> cur
            }
        }
    }

    fun setFitMode(mode: ChartFitMode) {
        fitModeFlow.value = mode
    }

    fun executeTradeForCurrentSetup() {
        val setup = setupFlow.value ?: return
        if (submittingFlow.value) return
        viewModelScope.launch {
            submittingFlow.value = true
            feedbackFlow.value = null
            val res = tradeManager.openManualTrade(setup)
            feedbackFlow.value = res.fold(
                onSuccess = { trade ->
                    "Opened ${trade.mode.uppercase()} SHORT ${trade.symbol} @ ${OsflEngine.fmtPx(trade.entryPrice, trade.dp)}"
                },
                onFailure = { err ->
                    err.message ?: "Trade failed"
                },
            )
            submittingFlow.value = false
        }
    }
}

data class TradesUiState(
    val settings: UserSettings = UserSettings(),
    val runtimeStatus: TradingRuntimeStatus = TradingRuntimeStatus(),
    val openTrades: List<TradeEntity> = emptyList(),
    val closedTrades: List<TradeEntity> = emptyList(),
    val totalUnrealizedPnlUsdt: Double = 0.0,
    val totalRealizedPnlUsdt: Double = 0.0,
    val totalFeesUsdt: Double = 0.0,
    val winCount: Int = 0,
    val lossCount: Int = 0,
    val expandedTradeId: String? = null,
    val expandedChartFeed: LiveCandleFeed = LiveCandleFeed(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TradesViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val tradeManager: TradeManager,
    private val liveCandleRepository: LiveCandleRepository,
) : ViewModel() {

    private val expandedTradeIdFlow = MutableStateFlow<String?>(null)

    private val expandedChartFeedFlow: Flow<LiveCandleFeed> = combine(
        expandedTradeIdFlow,
        tradeManager.allTradesFlow.map { list -> list.associate { it.id to (it.symbol to it.tf) } }.distinctUntilChanged(),
        settingsStore.settingsFlow,
    ) { expandedId, tradeLookup, settings ->
        val info = expandedId?.let { tradeLookup[it] }
        Triple(expandedId, info, settings)
    }.flatMapLatest { (expandedId, info, _) ->
        if (expandedId == null || info == null) {
            flowOf(LiveCandleFeed())
        } else {
            val (symbol, tf) = info
            liveCandleRepository.streamCandles(
                symbol = symbol,
                tf = tf,
                useTestnet = false,
                limit = 140,
            ).onEach { feed ->
                val lastBar = feed.candles.lastOrNull()
                if (lastBar != null) {
                    tradeManager.evaluateOpenTradesOnLiveTick(
                        symbol = symbol,
                        livePrice = lastBar.c,
                        candleHigh = lastBar.h,
                        candleLow = lastBar.l,
                        candleStartMs = lastBar.t,
                    )
                }
            }
        }
    }

    val uiState: StateFlow<TradesUiState> = combine(
        settingsStore.settingsFlow,
        tradeManager.allTradesFlow,
        tradeManager.runtimeStatus,
        expandedTradeIdFlow,
        expandedChartFeedFlow,
    ) { settings, allTrades, runtime, expandedId, chartFeed ->
        val modeWire = when (settings.tradeMode) {
            TradeMode.LIVE -> TradeMode.LIVE.wire
            else -> TradeMode.PAPER.wire
        }
        val modeTrades = allTrades.filter { it.mode == modeWire }
        val open = modeTrades.filter { it.isOpen }
        val closed = modeTrades.filter { !it.isOpen }
        TradesUiState(
            settings = settings,
            runtimeStatus = runtime,
            openTrades = open,
            closedTrades = closed,
            totalUnrealizedPnlUsdt = open.sumOf { it.unrealizedPnlUsdt },
            totalRealizedPnlUsdt = closed.sumOf { it.realizedPnlUsdt },
            totalFeesUsdt = modeTrades.sumOf { it.feeUsdt },
            winCount = closed.count { it.realizedPnlUsdt > 0.0 },
            lossCount = closed.count { it.realizedPnlUsdt < 0.0 },
            expandedTradeId = expandedId,
            expandedChartFeed = chartFeed,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TradesUiState(),
    )

    fun toggleExpandChart(tradeId: String) {
        expandedTradeIdFlow.update { current -> if (current == tradeId) null else tradeId }
    }

    fun setTradeMode(mode: TradeMode) {
        viewModelScope.launch {
            settingsStore.setTradeMode(mode)
            if (mode != TradeMode.LIVE) {
                tradeManager.clearApiError()
            } else {
                tradeManager.clearApiError()
                tradeManager.verifyLiveCredentials()
            }
            tradeManager.refreshOpenTradesWithLivePrices()
        }
    }

    fun setTradeRiskMode(mode: TradeRiskMode) {
        viewModelScope.launch { settingsStore.setTradeRiskMode(mode) }
    }

    fun refreshLivePrices() {
        viewModelScope.launch {
            tradeManager.refreshOpenTradesWithLivePrices()
        }
    }

    fun closeTrade(tradeId: String) {
        viewModelScope.launch {
            tradeManager.closeTradeManually(tradeId)
        }
    }

    fun resetPaperWallet() {
        viewModelScope.launch {
            tradeManager.resetPaperWallet()
        }
    }

    fun saveAndVerifyApiKeys(apiKey: String, apiSecret: String) {
        viewModelScope.launch {
            settingsStore.setUseBinanceTestnet(false)
            settingsStore.saveCredentials(apiKey, apiSecret)
            tradeManager.verifyLiveCredentials()
        }
    }

    fun refreshPublicIp() {
        viewModelScope.launch {
            tradeManager.refreshPublicIpNow()
        }
    }

    fun retryLiveConnection() {
        viewModelScope.launch {
            tradeManager.verifyLiveCredentials()
            tradeManager.refreshOpenTradesWithLivePrices()
        }
    }

    fun onScreenResumed() {
        val current = uiState.value
        if (current.settings.tradeMode == TradeMode.LIVE &&
            current.settings.hasApiKeys &&
            current.runtimeStatus.apiError != null
        ) {
            retryLiveConnection()
        }
    }

    fun dismissApiError() {
        tradeManager.clearApiError()
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val backgroundCoordinator: BackgroundScanCoordinator,
    private val notificationManager: SetupNotificationManager,
    private val tradeManager: TradeManager,
) : ViewModel() {

    val settingsState: StateFlow<UserSettings> = settingsStore.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserSettings(),
        )

    val tradingRuntimeStatus: StateFlow<TradingRuntimeStatus> = tradeManager.runtimeStatus

    private val _loadedCredentials = MutableStateFlow(Pair("", ""))
    val loadedCredentials: StateFlow<Pair<String, String>> = _loadedCredentials

    init {
        viewModelScope.launch {
            val creds = settingsStore.getCredentials()
            _loadedCredentials.value = creds.apiKey to creds.apiSecret
        }
    }

    fun setBackgroundScanEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setBackgroundScanEnabled(enabled)
            backgroundCoordinator.syncScheduleAndService()
        }
    }

    fun setScanIntervalMinutes(minutes: Int) {
        viewModelScope.launch {
            settingsStore.setScanIntervalMinutes(minutes)
            backgroundCoordinator.syncScheduleAndService()
        }
    }

    fun setNotifyGradeFilter(filter: NotifyGradeFilter) {
        viewModelScope.launch { settingsStore.setNotifyGradeFilter(filter) }
    }

    fun setNotifySmtOnly(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setNotifySmtOnly(enabled) }
    }

    fun setSoundEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setSoundEnabled(enabled) }
    }

    fun setVibrationEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setVibrationEnabled(enabled) }
    }

    fun setQuietHoursEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setQuietHoursEnabled(enabled) }
    }

    fun setQuietStartMinutes(minutes: Int) {
        viewModelScope.launch { settingsStore.setQuietStartMinutes(minutes) }
    }

    fun setQuietEndMinutes(minutes: Int) {
        viewModelScope.launch { settingsStore.setQuietEndMinutes(minutes) }
    }

    fun clearMute() {
        viewModelScope.launch { settingsStore.setMutedUntil(0L) }
    }

    fun sendTestAlert() {
        notificationManager.sendTestAlert(settingsState.value)
    }

    fun reopenOnboarding() {
        viewModelScope.launch { settingsStore.setOnboardingCompleted(false) }
    }

    fun setTradeMode(mode: TradeMode) {
        viewModelScope.launch {
            settingsStore.setTradeMode(mode)
            if (mode != TradeMode.LIVE) {
                tradeManager.clearApiError()
            } else if (settingsState.value.hasApiKeys) {
                tradeManager.clearApiError()
                tradeManager.verifyLiveCredentials()
            }
        }
    }

    fun setMarginPerTradeUsdt(margin: Double) {
        viewModelScope.launch { settingsStore.setMarginPerTradeUsdt(margin) }
    }

    fun setTradeLeverage(leverage: Int) {
        viewModelScope.launch { settingsStore.setTradeLeverage(leverage) }
    }

    fun setMaxConcurrentTrades(max: Int) {
        viewModelScope.launch { settingsStore.setMaxConcurrentTrades(max) }
    }

    fun setSellOnlyTrades(sellOnly: Boolean) {
        viewModelScope.launch { settingsStore.setSellOnlyTrades(sellOnly) }
    }

    fun setTradeRiskMode(mode: TradeRiskMode) {
        viewModelScope.launch { settingsStore.setTradeRiskMode(mode) }
    }

    fun setUseBinanceTestnet(testnet: Boolean) {
        viewModelScope.launch {
            settingsStore.setUseBinanceTestnet(testnet)
            if (settingsState.value.hasApiKeys) {
                tradeManager.clearApiError()
                tradeManager.verifyLiveCredentials()
            }
        }
    }

    fun saveAndVerifyApiKeys(apiKey: String, apiSecret: String) {
        viewModelScope.launch {
            settingsStore.setUseBinanceTestnet(false)
            settingsStore.saveCredentials(apiKey, apiSecret)
            _loadedCredentials.value = apiKey.trim() to apiSecret.trim()
            tradeManager.verifyLiveCredentials()
        }
    }

    fun clearApiKeys() {
        viewModelScope.launch {
            settingsStore.clearCredentials()
            _loadedCredentials.value = "" to ""
            tradeManager.clearApiError()
        }
    }

    fun resetPaperWallet() {
        viewModelScope.launch { tradeManager.resetPaperWallet() }
    }

    fun refreshPublicIp() {
        viewModelScope.launch { tradeManager.refreshPublicIpNow() }
    }

    fun retryVerifyKeys() {
        viewModelScope.launch { tradeManager.verifyLiveCredentials() }
    }

    fun onScreenResumed() {
        if (settingsState.value.hasApiKeys && tradingRuntimeStatus.value.apiError != null) {
            retryVerifyKeys()
        }
    }

    fun dismissApiError() {
        tradeManager.clearApiError()
    }

    fun canScheduleExactAlarms(): Boolean = backgroundCoordinator.canScheduleExactAlarms()
    fun hasNotificationPermission(): Boolean = notificationManager.hasNotificationPermission()
}
