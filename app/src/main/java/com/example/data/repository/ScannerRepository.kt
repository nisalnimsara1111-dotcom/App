package com.example.data.repository

import com.example.data.local.OsflDao
import com.example.data.local.StoredCandleSeriesEntity
import com.example.data.local.StoredSetupEntity
import com.example.data.network.BinanceApiException
import com.example.data.network.BinanceFuturesClient
import com.example.data.preferences.SettingsStore
import com.example.domain.engine.OsflEngine
import com.example.domain.model.Candle
import com.example.domain.model.FindSetupsOptions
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

data class ScanProgressState(
    val isScanning: Boolean = false,
    val completedJobs: Int = 0,
    val totalJobs: Int = 0,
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
    private val json: Json,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanMutex = Mutex()
    private var activeScanJob: Job? = null

    private val _scanState = MutableStateFlow(ScanProgressState())
    val scanState: StateFlow<ScanProgressState> = _scanState.asStateFlow()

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
        val entity = osflDao.getStoredSetupById(setupId) ?: return null
        return runCatching { json.decodeFromString<TradeSetup>(entity.setupJson) }.getOrNull()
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
                statusText = "Scan stopped.",
                errorKind = null,
            )
        }
    }

    suspend fun runScan(notifyNewSetups: Boolean): Result<List<TradeSetup>> {
        if (!scanMutex.tryLock()) {
            return Result.success(emptyList())
        }
        try {
            val settings = settingsStore.current()
            val tfs = settings.selectedTfs.filter { OsflEngine.TF_MS.containsKey(it) }.ifEmpty { listOf("15m") }
            val minVol = OsflEngine.parseVol(settings.minVolumeText)

            _scanState.update {
                it.copy(
                    isScanning = true,
                    completedJobs = 0,
                    totalJobs = 0,
                    statusText = "Reading exchange info and 24h volume…",
                    errorKind = null,
                )
            }

            val resultSetups = coroutineScope {
                val infoDeferred = async { binanceClient.fetchExchangeInfo() }
                val tickersDeferred = async { binanceClient.fetch24hrTickers() }
                val info = infoDeferred.await()
                val tickers = tickersDeferred.await()

                val volMap = HashMap<String, Double>(tickers.size)
                for (t in tickers) {
                    volMap[t.symbol] = t.quoteVolume?.toDoubleOrNull() ?: 0.0
                }

                data class UniverseItem(val symbol: String, val vol: Double, val dp: Int)
                val universe = ArrayList<UniverseItem>()
                var skippedPre = 0
                for (sym in info.symbols) {
                    val candidate = sym.toDomainCandidate()
                    val reason = OsflEngine.rejectReason(candidate)
                    if (reason == "stock-or-premarket" || reason == "excluded-base") skippedPre++
                    if (reason.isNotEmpty()) continue
                    val vol = volMap[sym.symbol] ?: 0.0
                    if (vol < minVol) continue
                    universe.add(
                        UniverseItem(
                            symbol = sym.symbol,
                            vol = vol,
                            dp = OsflEngine.dpOf(candidate.tickSize, 1.0),
                        ),
                    )
                }

                universe.sortByDescending { it.vol }
                val capped = universe.take(160)
                val note = "${capped.size} of ${universe.size} USDT-M perps above ${OsflEngine.fmtVol(minVol)}. Skipped equity, index, stable, and non-trading names ($skippedPre tagged)."

                if (capped.isEmpty()) {
                    _scanState.update {
                        it.copy(
                            isScanning = false,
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
                        totalJobs = total,
                        noteText = note,
                    )
                }

                val candleCache = ConcurrentHashMap<String, List<Candle>>()
                val refCache = ConcurrentHashMap<String, CompletableDeferred<List<Candle>?>>()
                val collected = ConcurrentHashMap.newKeySet<TradeSetup>()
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

                val workers = List(5) {
                    launch {
                        while (true) {
                            val idx = cursor.getAndIncrement()
                            if (idx >= jobs.size) break
                            val job = jobs[idx]
                            val sym = job.sym
                            val tf = job.tf
                            val seriesKey = "${sym.symbol}|$tf"

                            val doneNow = doneCounter.get()
                            _scanState.update {
                                it.copy(
                                    completedJobs = doneNow,
                                    statusText = "$doneNow/$total · ${sym.symbol} $tf · $note",
                                )
                            }

                            try {
                                val ref = refFor(tf, sym.symbol)
                                val candles = candleCache[seriesKey] ?: binanceClient.fetchKlines(sym.symbol, tf).also { fetched ->
                                    candleCache[seriesKey] = fetched
                                }
                                val found = OsflEngine.findSetups(
                                    candles = candles,
                                    tf = tf,
                                    refCandles = ref,
                                    opt = FindSetupsOptions(
                                        weekdaysOnly = settings.weekdaysOnly,
                                        macroOnly = settings.macroOnly,
                                    ),
                                    symbol = sym.symbol,
                                    vol = sym.vol,
                                    dp = sym.dp,
                                    isSample = false,
                                )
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
                            _scanState.update { it.copy(completedJobs = finished) }
                        }
                    }
                }
                workers.forEach { it.join() }

                val sorted = OsflEngine.sortSetups(collected.toList())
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

                val activeCount = sorted.count { it.status == SetupStatus.ACTIVE }
                _scanState.update {
                    it.copy(
                        isScanning = false,
                        completedJobs = total,
                        totalJobs = total,
                        noteText = note,
                        lastScanEpochMs = nowMs,
                        statusText = if (activeCount > 0) {
                            "$activeCount active setups across ${capped.size} markets. $note"
                        } else {
                            "No active prints. ${sorted.size} recent resolved. $note"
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
                    statusText = "Scan stopped.",
                )
            }
            throw ce
        } catch (_: BinanceApiException.RestrictedRegion) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    statusText = "Binance blocked this region.",
                    errorKind = ScanErrorKind.RESTRICTED_REGION,
                )
            }
            return Result.failure(BinanceApiException.RestrictedRegion)
        } catch (_: BinanceApiException.NetworkError) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    statusText = "Network error talking to Binance.",
                    errorKind = ScanErrorKind.NETWORK,
                )
            }
            return Result.failure(BinanceApiException.NetworkError)
        } catch (e: Throwable) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    statusText = "Scan failed.",
                    errorKind = ScanErrorKind.HTTP,
                )
            }
            return Result.failure(e)
        } finally {
            scanMutex.unlock()
        }
    }
}
