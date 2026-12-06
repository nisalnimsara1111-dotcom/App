package com.example.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.background.BackgroundScanCoordinator
import com.example.data.preferences.NotifyGradeFilter
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.UserSettings
import com.example.data.repository.ScanProgressState
import com.example.data.repository.ScannerRepository
import com.example.domain.engine.OsflEngine
import com.example.domain.model.Candle
import com.example.domain.model.MacroStatus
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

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
)

@HiltViewModel
class ScannerViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val scannerRepository: ScannerRepository,
    private val backgroundCoordinator: BackgroundScanCoordinator,
) : ViewModel() {

    private val searchQueryFlow = MutableStateFlow("")
    private val sampleSetupPair: Pair<TradeSetup, List<Candle>> by lazy { OsflEngine.buildSampleSetup() }

    private val nyTickerFlow: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000L)
        }
    }

    val uiState: StateFlow<ScannerUiState> = combine(
        nyTickerFlow,
        settingsStore.settingsFlow,
        scannerRepository.scanState,
        scannerRepository.storedSetupsFlow,
        searchQueryFlow,
    ) { nowMs, settings, scanProgress, storedRows, query ->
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
        val filteredLive = storedRows.filter { s ->
            if (settings.macroOnly && s.macro.off) return@filter false
            if (settings.sideFilter != "all" && s.side.wire != settings.sideFilter) return@filter false
            if (settings.gradeFilter != "all" && s.grade.wire != settings.gradeFilter) return@filter false
            if (settings.bookFilter == "actionable" && s.status != SetupStatus.ACTIVE) return@filter false
            if (q.isNotEmpty() && !s.symbol.contains(q)) return@filter false
            true
        }

        val sample = sampleSetupPair.first
        val sampleAllowed = !scanProgress.isScanning &&
            storedRows.isEmpty() &&
            (settings.sideFilter == "all" || sample.side.wire == settings.sideFilter) &&
            (settings.gradeFilter == "all" || sample.grade.wire == settings.gradeFilter) &&
            (settings.bookFilter != "actionable" || sample.status == SetupStatus.ACTIVE) &&
            (q.isEmpty() || "MODEL".contains(q) || q.contains("MODEL"))

        val visible = when {
            scanProgress.isScanning -> filteredLive
            filteredLive.isNotEmpty() -> filteredLive
            sampleAllowed -> listOf(sample)
            else -> emptyList()
        }

        ScannerUiState(
            nyClockText = "${ny.wd} ${ny.clock} NY",
            macroPillText = pillText,
            isMacroLive = liveFlag,
            settings = settings,
            scanProgress = scanProgress,
            visibleSetups = visible,
            totalFoundCount = storedRows.size,
            activeFoundCount = storedRows.count { it.status == SetupStatus.ACTIVE },
            showingSample = visible.size == 1 && visible[0].isSample && storedRows.isEmpty(),
            searchQuery = query,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ScannerUiState(
            visibleSetups = listOf(sampleSetupPair.first),
        ),
    )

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
    val volume: Boolean = true,
)

data class SetupDetailUiState(
    val setup: TradeSetup? = null,
    val candles: List<Candle> = emptyList(),
    val overlays: ChartOverlays = ChartOverlays(),
    val fitMode: ChartFitMode = ChartFitMode.MODEL,
    val isLoading: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SetupDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val scannerRepository: ScannerRepository,
) : ViewModel() {

    private val setupId: String = savedStateHandle["setupId"] ?: "sample"
    private val setupFlow = MutableStateFlow<TradeSetup?>(null)
    private val overlaysFlow = MutableStateFlow(ChartOverlays())
    private val fitModeFlow = MutableStateFlow(ChartFitMode.MODEL)
    private val loadedFlow = MutableStateFlow(false)

    private val candlesFlow: Flow<List<Candle>> = setupFlow.flatMapLatest { setup ->
        if (setup == null) {
            flowOf(emptyList())
        } else {
            scannerRepository.observeCandles(setup.symbol, setup.tf).flatMapLatest { list ->
                if (!list.isNullOrEmpty()) {
                    flowOf(list)
                } else if (setup.isSample) {
                    flowOf(OsflEngine.buildSampleSetup().second)
                } else {
                    flowOf(emptyList())
                }
            }
        }
    }

    val uiState: StateFlow<SetupDetailUiState> = combine(
        setupFlow,
        candlesFlow,
        overlaysFlow,
        fitModeFlow,
        loadedFlow,
    ) { setup, candles, overlays, fitMode, loaded ->
        SetupDetailUiState(
            setup = setup,
            candles = candles,
            overlays = overlays,
            fitMode = fitMode,
            isLoading = !loaded,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SetupDetailUiState(),
    )

    init {
        viewModelScope.launch {
            val loaded = scannerRepository.getSetupById(setupId) ?: OsflEngine.buildSampleSetup().first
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
                "volume" -> cur.copy(volume = !cur.volume)
                else -> cur
            }
        }
    }

    fun setFitMode(mode: ChartFitMode) {
        fitModeFlow.value = mode
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val backgroundCoordinator: BackgroundScanCoordinator,
    private val notificationManager: SetupNotificationManager,
) : ViewModel() {

    val settingsState: StateFlow<UserSettings> = settingsStore.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserSettings(),
        )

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

    fun canScheduleExactAlarms(): Boolean = backgroundCoordinator.canScheduleExactAlarms()
    fun hasNotificationPermission(): Boolean = notificationManager.hasNotificationPermission()
}
