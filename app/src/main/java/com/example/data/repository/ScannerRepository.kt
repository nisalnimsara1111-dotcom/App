package com.example.data.repository

import com.example.data.local.OsflDao
import com.example.data.local.StoredCandleSeriesEntity
import com.example.data.local.StoredSetupEntity
import com.example.data.local.SymbolRuleEntity
import com.example.data.network.BinanceApiException
import com.example.data.network.BinanceFuturesClient
import com.example.data.network.Ticker24hrDto
import com.example.data.preferences.SettingsStore
import com.example.data.trading.TradeManager
import com.example.domain.engine.MarketActivityEngine
import com.example.domain.engine.OsflEngine
import com.example.domain.model.ActivityStatus
import com.example.domain.model.Candle
import com.example.domain.model.CoinMarketActivity
import com.example.domain.model.FindSetupsOptions
import com.example.domain.model.SetupGrade
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.TradeSetup
import com.example.notification.SetupNotificationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

enum class ScanErrorKind {
    RESTRICTED_REGION,
    NETWORK,
    HTTP,
    EMPTY_UNIVERSE,
    NO_SETUPS,
}

enum class PipelineStage(val label: String) {
    IDLE("Idle"),
    UNIVERSE("Universe"),
    WORKERS("5x Scan"),
    SIGNALS("Signals"),
    COMPLETE("Complete"),
    ERROR("Blocked"),
}

data class ScanProgressState(
    val isScanning: Boolean = false,
    val stage: PipelineStage = PipelineStage.IDLE,
    val completedJobs: Int = 0,
    val totalJobs: Int = 0,
    val eligibleMarketsCount: Int = 0,
    val scannedUniverseCount: Int = 0,
    val activeWorkerFeeds: List<String> = emptyList(),
    val liveMatchedCount: Int = 0,
    val openedTradesCount: Int = 0,
    val scanDurationMs: Long? = null,
    val statusText: String = "Model map is on the chart. Scan reads live USD-M futures.",
    val noteText: String = "Equities, indexes, stables, and pre-market contracts are excluded.",
    val errorKind: ScanErrorKind? = null,
    val lastScanEpochMs: Long? = null,
) {
    val progressFraction: Float
        get() = if (totalJobs > 0) (completedJobs.toFloat() / totalJobs.toFloat()).coerceIn(0f, 1f) else 0f
}

@Singleton
class ScannerRepository @Inject constructor(
    private val binanceClient: BinanceFuturesClient,
    private val osflDao: OsflDao,
    private val settingsStore: SettingsStore,
    private val notificationManager: SetupNotificationManager,
    private val tradeManager: TradeManager,
    private val json: Json,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanMutex = Mutex()
    private var activeScanJob: Job? = null

    private val _scanState = MutableStateFlow(ScanProgressState())
    val scanState: StateFlow<ScanProgressState> = _scanState.asStateFlow()

    private val _rankedCoins = MutableStateFlow<List<CoinMarketActivity>>(emptyList())
    val rankedCoinsFlow: StateFlow<List<CoinMarketActivity>> = _rankedCoins.asStateFlow()

    val storedSetupsFlow: Flow<List<TradeSetup>> = osflDao.observeStoredSetups().map { entities ->
        entities.mapNotNull { entity ->
            runCatching { json.decodeFromString<TradeSetup>(entity.setupJson) }.getOrNull()
        }
    }

    fun observeCandles(symbol: String, tf: String): Flow<List<Candle>?> {
        if (symbol == "MODEL") {
            val (_, sampleCandles) = OsflEngine.buildSampleSetup()
            return kotlinx.coroutines.flow.flowOf(sampleCandles)
        }
        val key = "$symbol|$tf"
        return osflDao.observeCandleSeries(key).map { entity ->
            entity?.let { runCatching { json.decodeFromString<List<Candle>>(it.candlesJson) }.getOrNull() }
        }
    }

    suspend fun getSetupById(setupId: String): TradeSetup? {
        if (setupId == "sample") {
            return OsflEngine.buildSampleSetup().first
        }
        osflDao.getStoredSetupById(setupId)?.let { entity ->
            runCatching { json.decodeFromString<TradeSetup>(entity.setupJson) }.getOrNull()?.let {
                return it
            }
        }
        val trade = osflDao.getTradeBySetupId(setupId)
        val parsed = parseSetupId(setupId)
        if (trade != null) {
            val side = if (trade.side == SetupSide.LONG.wire) SetupSide.LONG else SetupSide.SHORT
            val grade = if (trade.grade == SetupGrade.A_PLUS.wire) SetupGrade.A_PLUS else SetupGrade.A
            val tfMs = OsflEngine.TF_MS[trade.tf] ?: 900_000L
            val sweepTime = parsed?.sweepTime ?: trade.openedAtMs
            val usesLiq = trade.notes?.contains("Liquidity", ignoreCase = true) == true
            val macro = OsflEngine.candleMacroList(sweepTime, tfMs).firstOrNull() ?: OsflEngine.OFF_MACRO
            return TradeSetup(
                id = setupId,
                symbol = trade.symbol,
                tf = trade.tf,
                side = side,
                grade = grade,
                sweepIndex = -1,
                sweepTime = sweepTime,
                poolIndex = -1,
                keyLevel = trade.slPrice,
                eq = trade.entryPrice,
                rangeLow = kotlin.math.min(trade.slPrice, trade.tpPrice),
                rangeHigh = kotlin.math.max(trade.slPrice, trade.tpPrice),
                rangeFrom = -1,
                macro = macro,
                ifvg = null,
                breaker = null,
                smt = false,
                status = SetupStatus.ACTIVE,
                entry = trade.entryPrice,
                sl = trade.slPrice,
                tp = trade.tpPrice,
                entryIndex = -1,
                entryTime = trade.openedAtMs,
                vol = 0.0,
                dp = trade.dp,
                isSample = false,
                liqSl = if (usesLiq) trade.slPrice else null,
                liqTp = if (usesLiq) trade.tpPrice else null,
            )
        }
        if (parsed != null) {
            val tfMs = OsflEngine.TF_MS[parsed.tf] ?: 900_000L
            val macro = OsflEngine.candleMacroList(parsed.sweepTime, tfMs).firstOrNull() ?: OsflEngine.OFF_MACRO
            return TradeSetup(
                id = setupId,
                symbol = parsed.symbol,
                tf = parsed.tf,
                side = parsed.side,
                grade = SetupGrade.A,
                sweepIndex = -1,
                sweepTime = parsed.sweepTime,
                poolIndex = -1,
                keyLevel = 0.0,
                eq = 0.0,
                rangeLow = 0.0,
                rangeHigh = 0.0,
                rangeFrom = -1,
                macro = macro,
                ifvg = null,
                breaker = null,
                smt = false,
                status = SetupStatus.ACTIVE,
                entry = 0.0,
                sl = 0.0,
                tp = 0.0,
                entryIndex = -1,
                entryTime = parsed.sweepTime,
                vol = 0.0,
                dp = 4,
                isSample = false,
            )
        }
        return null
    }

    fun enrichSetupFromCandles(setup: TradeSetup, candles: List<Candle>): TradeSetup? {
        if (setup.isSample || candles.size < 35) return null
        val found = OsflEngine.findSetups(
            candles = candles,
            tf = setup.tf,
            refCandles = null,
            opt = FindSetupsOptions(
                weekdaysOnly = false,
                macroOnly = false,
                entryNowOnly = false,
            ),
            symbol = setup.symbol,
            vol = setup.vol,
            dp = setup.dp,
            isSample = false,
        )
        return found.firstOrNull { it.id == setup.id }
            ?: found.firstOrNull { it.side == setup.side && kotlin.math.abs(it.sweepTime - setup.sweepTime) <= (OsflEngine.TF_MS[setup.tf] ?: 900_000L) }
    }

    private data class ParsedSetupId(
        val symbol: String,
        val tf: String,
        val side: SetupSide,
        val sweepTime: Long,
    )

    private fun parseSetupId(setupId: String): ParsedSetupId? {
        val parts = setupId.split('|')
        if (parts.size != 4) return null
        val symbol = parts[0].takeIf { it.isNotBlank() } ?: return null
        val tf = parts[1].takeIf { OsflEngine.TF_MS.containsKey(it) } ?: return null
        val side = when (parts[2].lowercase()) {
            SetupSide.LONG.wire -> SetupSide.LONG
            SetupSide.SHORT.wire -> SetupSide.SHORT
            else -> return null
        }
        val sweepTime = parts[3].toLongOrNull() ?: return null
        return ParsedSetupId(symbol = symbol, tf = tf, side = side, sweepTime = sweepTime)
    }

    suspend fun getCachedCandles(symbol: String, tf: String): List<Candle> {
        if (symbol == "MODEL") {
            return OsflEngine.buildSampleSetup().second
        }
        val entity = osflDao.getCandleSeries("$symbol|$tf") ?: return emptyList()
        return runCatching { json.decodeFromString<List<Candle>>(entity.candlesJson) }.getOrDefault(emptyList())
    }

    fun startManualScan() {
        if (_scanState.value.isScanning) {
            abortScan()
            return
        }
        activeScanJob = scope.launch {
            runScan(notifyNewSetups = true)
        }
    }

    fun abortScan() {
        activeScanJob?.cancel()
        activeScanJob = null
        _scanState.update {
            it.copy(
                isScanning = false,
                stage = PipelineStage.IDLE,
                activeWorkerFeeds = emptyList(),
                statusText = "Scan stopped.",
                errorKind = null,
            )
        }
    }

    suspend fun runScan(notifyNewSetups: Boolean): Result<List<TradeSetup>> {
        if (!scanMutex.tryLock()) {
            return Result.success(emptyList())
        }
        val scanStartMs = System.currentTimeMillis()
        try {
            val settings = settingsStore.current()
            val tfs = settings.selectedTfs.filter { OsflEngine.TF_MS.containsKey(it) }.ifEmpty { listOf("15m") }
            val minVol = OsflEngine.parseVol(settings.minVolumeText)

            _scanState.update {
                it.copy(
                    isScanning = true,
                    stage = PipelineStage.UNIVERSE,
                    completedJobs = 0,
                    totalJobs = 0,
                    eligibleMarketsCount = 0,
                    scannedUniverseCount = 0,
                    activeWorkerFeeds = emptyList(),
                    liveMatchedCount = 0,
                    openedTradesCount = 0,
                    statusText = "Reading exchange info and 24h volume…",
                    errorKind = null,
                )
            }

            val resultSetups = coroutineScope {
                val infoDeferred = async { binanceClient.fetchExchangeInfo() }
                val tickersDeferred = async { binanceClient.fetch24hrTickers() }
                val info = infoDeferred.await()
                val tickers = tickersDeferred.await()

                val rulesNow = System.currentTimeMillis()
                val ruleEntities = info.symbols.map { dto ->
                    val r = dto.toSymbolPrecision()
                    SymbolRuleEntity(
                        symbol = r.symbol,
                        tickSize = r.tickSize,
                        stepSize = r.stepSize,
                        minQty = r.minQty,
                        minNotional = r.minNotional,
                        updatedAtMs = rulesNow,
                    )
                }
                if (ruleEntities.isNotEmpty()) {
                    osflDao.upsertSymbolRules(ruleEntities)
                }

                val tickerMap = HashMap<String, Ticker24hrDto>(tickers.size)
                for (t in tickers) {
                    tickerMap[t.symbol] = t
                }

                data class UniverseItem(
                    val symbol: String,
                    val vol: Double,
                    val dp: Int,
                    val preRankScore: Double,
                )
                val universe = ArrayList<UniverseItem>()
                var skippedPre = 0
                for (sym in info.symbols) {
                    val candidate = sym.toDomainCandidate()
                    val reason = OsflEngine.rejectReason(candidate)
                    if (reason == "stock-or-premarket" || reason == "excluded-base") skippedPre++
                    if (reason.isNotEmpty()) continue
                    val ticker = tickerMap[sym.symbol]
                    val vol = ticker?.quoteVolume?.toDoubleOrNull() ?: 0.0
                    if (vol < minVol) continue
                    val lastPx = ticker?.lastPrice?.toDoubleOrNull() ?: 0.0
                    val highPx = ticker?.highPrice?.toDoubleOrNull() ?: 0.0
                    val lowPx = ticker?.lowPrice?.toDoubleOrNull() ?: 0.0
                    val absChangePct = kotlin.math.abs(ticker?.priceChangePercent?.toDoubleOrNull() ?: 0.0)
                    val tradeCount = ticker?.count ?: 0L
                    val preScore = MarketActivityEngine.preRankTickerScore(
                        quoteVolume24h = vol,
                        highPrice = highPx,
                        lowPrice = lowPx,
                        lastPrice = lastPx,
                        absPriceChangePct = absChangePct,
                        tradeCount = tradeCount,
                    )
                    universe.add(
                        UniverseItem(
                            symbol = sym.symbol,
                            vol = vol,
                            dp = OsflEngine.dpOf(candidate.tickSize, if (lastPx > 0.0) lastPx else 1.0),
                            preRankScore = preScore,
                        ),
                    )
                }

                // Never select coins by volume alone: pre-rank by 24h range, price move, participation count, and log-volume
                universe.sortByDescending { it.preRankScore }
                val capped = universe.take(160)
                val note = "${capped.size} of ${universe.size} USDT-M perps (activity pre-ranked above ${OsflEngine.fmtVol(minVol)}). Skipped equity, index, stable, and non-trading names ($skippedPre tagged)."

                if (capped.isEmpty()) {
                    _scanState.update {
                        it.copy(
                            isScanning = false,
                            stage = PipelineStage.ERROR,
                            eligibleMarketsCount = 0,
                            scannedUniverseCount = 0,
                            activeWorkerFeeds = emptyList(),
                            noteText = note,
                            statusText = "No perpetuals cleared the volume floor.",
                            errorKind = ScanErrorKind.EMPTY_UNIVERSE,
                        )
                    }
                    return@coroutineScope emptyList()
                }

                data class ScanJob(val tf: String, val sym: UniverseItem)
                val jobs = ArrayList<ScanJob>(tfs.size * capped.size)
                for (tf in tfs) {
                    for (sym in capped) {
                        jobs.add(ScanJob(tf, sym))
                    }
                }
                val total = jobs.size
                _scanState.update {
                    it.copy(
                        stage = PipelineStage.WORKERS,
                        totalJobs = total,
                        eligibleMarketsCount = universe.size,
                        scannedUniverseCount = capped.size,
                        noteText = note,
                    )
                }

                val candleCache = ConcurrentHashMap<String, List<Candle>>()
                val refCache = ConcurrentHashMap<String, CompletableDeferred<List<Candle>?>>()
                val collected = ConcurrentHashMap.newKeySet<TradeSetup>()
                val activityBySeries = ConcurrentHashMap<String, CoinMarketActivity>()
                val cursor = AtomicInteger(0)
                val doneCounter = AtomicInteger(0)

                suspend fun refFor(tf: String, symbol: String): List<Candle>? {
                    val buddy = if (symbol == "BTCUSDT") "ETHUSDT" else "BTCUSDT"
                    val key = "$buddy|$tf"
                    val existing = refCache[key]
                    if (existing != null) return existing.await()

                    val created = CompletableDeferred<List<Candle>?>()
                    val prev = refCache.putIfAbsent(key, created)
                    if (prev != null) return prev.await()

                    try {
                        val candles = binanceClient.fetchKlines(buddy, tf)
                        candleCache[key] = candles
                        osflDao.upsertCandleSeries(
                            StoredCandleSeriesEntity(
                                seriesKey = key,
                                candlesJson = json.encodeToString(candles),
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                        )
                        created.complete(candles)
                    } catch (e: CancellationException) {
                        created.cancel(e)
                        throw e
                    } catch (e: BinanceApiException.RestrictedRegion) {
                        created.completeExceptionally(e)
                        throw e
                    } catch (e: BinanceApiException.NetworkError) {
                        created.completeExceptionally(e)
                        throw e
                    } catch (_: Throwable) {
                        created.complete(null)
                    }
                    return created.await()
                }

                val workerSlots = ConcurrentHashMap<Int, String>()
                val workers = List(5) { workerId ->
                    launch {
                        while (true) {
                            val idx = cursor.getAndIncrement()
                            if (idx >= jobs.size) {
                                workerSlots.remove(workerId)
                                break
                            }
                            val job = jobs[idx]
                            val sym = job.sym
                            val tf = job.tf
                            val seriesKey = "${sym.symbol}|$tf"
                            workerSlots[workerId] = "${sym.symbol} $tf"

                            val doneNow = doneCounter.get()
                            _scanState.update {
                                it.copy(
                                    completedJobs = doneNow,
                                    activeWorkerFeeds = workerSlots.entries.sortedBy { e -> e.key }.map { e -> e.value },
                                    liveMatchedCount = collected.size,
                                    statusText = "$doneNow/$total · ${sym.symbol} $tf · $note",
                                )
                            }

                            try {
                                val ref = refFor(tf, sym.symbol)
                                val candles = candleCache[seriesKey] ?: binanceClient.fetchKlines(sym.symbol, tf).also { fetched ->
                                    candleCache[seriesKey] = fetched
                                }
                                val activity = MarketActivityEngine.analyze(
                                    symbol = sym.symbol,
                                    tf = tf,
                                    candles = candles,
                                    quoteVolume24h = sym.vol,
                                    dp = sym.dp,
                                    nowMs = System.currentTimeMillis(),
                                )
                                if (activity != null) {
                                    activityBySeries[seriesKey] = activity
                                }

                                val found = OsflEngine.findSetups(
                                    candles = candles,
                                    tf = tf,
                                    refCandles = ref,
                                    opt = FindSetupsOptions(
                                        weekdaysOnly = settings.weekdaysOnly,
                                        macroOnly = settings.macroOnly,
                                        entryNowOnly = true,
                                    ),
                                    symbol = sym.symbol,
                                    vol = sym.vol,
                                    dp = sym.dp,
                                    isSample = false,
                                ).map { setup ->
                                    if (activity != null) setup.copy(activity = activity) else setup
                                }
                                if (found.isNotEmpty()) {
                                    collected.addAll(found)
                                    osflDao.upsertCandleSeries(
                                        StoredCandleSeriesEntity(
                                            seriesKey = seriesKey,
                                            candlesJson = json.encodeToString(candles),
                                            updatedAtMs = System.currentTimeMillis(),
                                        ),
                                    )
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: BinanceApiException.RestrictedRegion) {
                                throw e
                            } catch (e: BinanceApiException.NetworkError) {
                                throw e
                            } catch (_: Throwable) {
                                // Skip individual symbol failures just like osfl.html
                            }

                            val finished = doneCounter.incrementAndGet()
                            if (finished % 20 == 0 && activityBySeries.isNotEmpty()) {
                                val interim = activityBySeries.values
                                    .groupBy { it.symbol }
                                    .mapNotNull { (_, list) -> list.maxByOrNull { it.score } }
                                _rankedCoins.value = MarketActivityEngine.rankActivities(interim)
                            }
                            _scanState.update {
                                it.copy(
                                    completedJobs = finished,
                                    liveMatchedCount = collected.size,
                                )
                            }
                        }
                    }
                }
                workers.forEach { it.join() }

                _scanState.update {
                    it.copy(
                        stage = PipelineStage.SIGNALS,
                        activeWorkerFeeds = emptyList(),
                        completedJobs = total,
                        liveMatchedCount = collected.size,
                        statusText = "Sorting ${collected.size} setups & evaluating trades…",
                    )
                }

                // Rank all eligible scanned coins by Market Activity Score (keep highest activity TF per coin)
                val bestCoinActivities = activityBySeries.values
                    .groupBy { it.symbol }
                    .mapNotNull { (_, list) -> list.maxByOrNull { it.score } }
                val rankedCoins = MarketActivityEngine.rankActivities(bestCoinActivities)
                _rankedCoins.value = rankedCoins

                val validEntryNow = collected.filter { it.status == SetupStatus.ACTIVE && it.inValidZone }
                val sorted = sortSetupsWithActivity(validEntryNow)
                val nowMs = System.currentTimeMillis()
                osflDao.replaceStoredSetups(
                    sorted.map { setup ->
                        StoredSetupEntity(
                            id = setup.id,
                            setupJson = json.encodeToString(setup),
                            statusRank = when (setup.status) {
                                SetupStatus.ACTIVE -> 3
                                SetupStatus.TARGET -> 2
                                SetupStatus.STOPPED -> 1
                            },
                            sweepTime = setup.sweepTime,
                            updatedAtMs = nowMs,
                        )
                    },
                )

                if (notifyNewSetups) {
                    notificationManager.notifyNewActiveSetups(sorted, settings, nowMs)
                }

                val openedTrades = tradeManager.processDiscoveredSetups(sorted)

                val activeCount = sorted.size
                val slowCount = rankedCoins.count { it.status == ActivityStatus.SLOW_MARKET }
                val topCoinText = rankedCoins.firstOrNull()?.let { " · Top #1 ${it.symbol} (${it.score})" }.orEmpty()
                val elapsed = (System.currentTimeMillis() - scanStartMs).coerceAtLeast(1L)
                _scanState.update {
                    it.copy(
                        isScanning = false,
                        stage = PipelineStage.COMPLETE,
                        completedJobs = total,
                        totalJobs = total,
                        activeWorkerFeeds = emptyList(),
                        liveMatchedCount = sorted.size,
                        openedTradesCount = openedTrades,
                        scanDurationMs = elapsed,
                        noteText = "$note · Ranked ${rankedCoins.size} coins ($slowCount slow filtered)",
                        lastScanEpochMs = nowMs,
                        statusText = if (activeCount > 0) {
                            "$activeCount entry-now setups across ${capped.size} markets$topCoinText"
                        } else {
                            "No entry-now setups right now · Ranked ${rankedCoins.size} coins$topCoinText"
                        },
                        errorKind = if (sorted.isEmpty()) ScanErrorKind.NO_SETUPS else null,
                    )
                }
                sorted
            }
            return Result.success(resultSetups)
        } catch (ce: CancellationException) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    stage = PipelineStage.IDLE,
                    activeWorkerFeeds = emptyList(),
                    statusText = "Scan stopped.",
                )
            }
            throw ce
        } catch (_: BinanceApiException.RestrictedRegion) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    stage = PipelineStage.ERROR,
                    activeWorkerFeeds = emptyList(),
                    statusText = "Binance blocked this region.",
                    errorKind = ScanErrorKind.RESTRICTED_REGION,
                )
            }
            return Result.failure(BinanceApiException.RestrictedRegion)
        } catch (_: BinanceApiException.NetworkError) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    stage = PipelineStage.ERROR,
                    activeWorkerFeeds = emptyList(),
                    statusText = "Network error talking to Binance.",
                    errorKind = ScanErrorKind.NETWORK,
                )
            }
            return Result.failure(BinanceApiException.NetworkError)
        } catch (e: Throwable) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    stage = PipelineStage.ERROR,
                    activeWorkerFeeds = emptyList(),
                    statusText = "Scan failed.",
                    errorKind = ScanErrorKind.HTTP,
                )
            }
            return Result.failure(e)
        } finally {
            scanMutex.unlock()
        }
    }

    private fun sortSetupsWithActivity(rows: List<TradeSetup>): List<TradeSetup> {
        fun combinedScore(s: TradeSetup): Int {
            val base = (if (s.status == SetupStatus.ACTIVE) 40 else 0) +
                (if (s.inValidZone) 24 else 0) +
                (if (s.grade == SetupGrade.A_PLUS) 20 else 0) +
                (if (s.smt) 8 else 0) +
                (if (s.macro.primary) 4 else 0)
            val activityBonus = s.activity?.score ?: 50
            val slowPenalty = if (s.activity?.status == ActivityStatus.SLOW_MARKET) -30 else 0
            return base + activityBonus + slowPenalty
        }
        return rows.sortedWith(
            compareByDescending<TradeSetup> { combinedScore(it) }
                .thenByDescending { it.activity?.score ?: 0 }
                .thenBy { it.candlesSinceEntry ?: Int.MAX_VALUE }
                .thenByDescending { it.sweepTime },
        )
    }
}
