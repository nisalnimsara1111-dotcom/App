package com.example.data.trading

import com.example.data.local.OsflDao
import com.example.data.local.SymbolRuleEntity
import com.example.data.local.TradeEntity
import com.example.data.network.BinanceApiException
import com.example.data.network.BinanceFuturesClient
import com.example.data.network.BinanceSignedClient
import com.example.data.network.SymbolTradingRules
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.TradeMode
import com.example.data.preferences.TradeRiskMode
import com.example.data.preferences.UserSettings
import com.example.domain.model.ActivityStatus
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.TradeSetup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

enum class TradingApiErrorKind {
    IP_OR_PERMISSION_BLOCKED,
    RESTRICTED_REGION,
    INVALID_CREDENTIALS,
    NETWORK,
    OTHER,
}

data class TradingApiError(
    val kind: TradingApiErrorKind,
    val binanceCode: Int? = null,
    val rawMessage: String,
    val detectedPublicIp: String? = null,
    val isFetchingIp: Boolean = false,
    val diagnosticHint: String? = null,
)

data class TradingRuntimeStatus(
    val liveBalanceUsdt: Double? = null,
    val lastStatusMessage: String = "Paper mode uses live Binance USD-M Futures prices.",
    val lastErrorMessage: String? = null,
    val apiError: TradingApiError? = null,
    val isRefreshingPrices: Boolean = false,
    val isVerifyingCredentials: Boolean = false,
)

@Singleton
class TradeManager @Inject constructor(
    private val osflDao: OsflDao,
    private val settingsStore: SettingsStore,
    private val binanceFuturesClient: BinanceFuturesClient,
    private val binanceSignedClient: BinanceSignedClient,
) {
    private val tradeMutex = Mutex()
    private val ipLookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedPublicIp: String? = null

    private val _runtimeStatus = MutableStateFlow(TradingRuntimeStatus())
    val runtimeStatus: StateFlow<TradingRuntimeStatus> = _runtimeStatus.asStateFlow()

    val allTradesFlow: Flow<List<TradeEntity>> = osflDao.observeAllTrades()

    suspend fun refreshOpenTradesWithLivePrices() = tradeMutex.withLock {
        val settings = settingsStore.current()
        val openPaper = osflDao.getOpenTradesByMode(TradeMode.PAPER.wire)
        val openLive = osflDao.getOpenTradesByMode(TradeMode.LIVE.wire)
        if (openPaper.isEmpty() && openLive.isEmpty() && settings.tradeMode != TradeMode.LIVE) {
            return@withLock
        }

        _runtimeStatus.update { it.copy(isRefreshingPrices = true) }
        try {
            if (openPaper.isNotEmpty()) {
                val prices = binanceFuturesClient.fetchAllPrices(useTestnet = false)
                evaluatePaperTradesAgainstPrices(openPaper, prices, System.currentTimeMillis())
            }
            if (settings.tradeMode == TradeMode.LIVE || openLive.isNotEmpty()) {
                syncLiveAccountAndPositions(settings)
            }
            _runtimeStatus.update { it.copy(isRefreshingPrices = false) }
        } catch (e: Exception) {
            _runtimeStatus.update { it.copy(isRefreshingPrices = false) }
            recordApiError(e, "Live price update failed")
        }
    }

    suspend fun processDiscoveredSetups(setups: List<TradeSetup>): Int = tradeMutex.withLock {
        val settings = settingsStore.current()
        val nowMs = System.currentTimeMillis()

        val openPaper = osflDao.getOpenTradesByMode(TradeMode.PAPER.wire)
        val needPrices = openPaper.isNotEmpty() || (settings.tradeMode != TradeMode.OFF && setups.isNotEmpty())
        val prices = if (needPrices) {
            runCatching {
                binanceFuturesClient.fetchAllPrices(useTestnet = false)
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        if (openPaper.isNotEmpty() && prices.isNotEmpty()) {
            evaluatePaperTradesAgainstPrices(openPaper, prices, nowMs)
        }

        if (settings.tradeMode == TradeMode.LIVE) {
            runCatching { syncLiveAccountAndPositions(settings) }
        }

        if (settings.tradeMode == TradeMode.OFF) return@withLock 0

        val candidates = setups
            .filter { setup ->
                !setup.isSample &&
                    setup.status == SetupStatus.ACTIVE &&
                    (setup.activity == null || setup.activity.status != ActivityStatus.SLOW_MARKET) &&
                    (!settings.sellOnlyTrades || setup.side == SetupSide.SHORT)
            }
            .sortedByDescending { it.activity?.score ?: 50 }

        var opened = 0
        for (setup in candidates) {
            val res = openTradeForSetupInternal(
                setup = setup,
                settings = settings,
                cachedPrices = prices,
                nowMs = nowMs,
            )
            if (res.isSuccess) opened++
        }
        return@withLock opened
    }

    suspend fun openManualTrade(setup: TradeSetup): Result<TradeEntity> = tradeMutex.withLock {
        val settings = settingsStore.current()
        if (settings.tradeMode == TradeMode.OFF) {
            return@withLock Result.failure(IllegalStateException("Switch Trading Mode to Paper or Live first."))
        }
        if (settings.sellOnlyTrades && setup.side != SetupSide.SHORT) {
            return@withLock Result.failure(IllegalStateException("Only SELL (Short) trades are enabled."))
        }
        val prices = runCatching {
            binanceFuturesClient.fetchAllPrices(useTestnet = false)
        }.getOrElse {
            return@withLock Result.failure(it)
        }
        val result = openTradeForSetupInternal(
            setup = setup,
            settings = settings,
            cachedPrices = prices,
            nowMs = System.currentTimeMillis(),
            allowReopenSameSetup = false,
        )
        return@withLock result
    }

    suspend fun closeTradeManually(tradeId: String): Result<Unit> = tradeMutex.withLock {
        val trade = osflDao.getTradeById(tradeId)
            ?: return@withLock Result.failure(IllegalStateException("Trade not found"))
        if (!trade.isOpen) return@withLock Result.success(Unit)

        val nowMs = System.currentTimeMillis()
        if (trade.mode == TradeMode.PAPER.wire) {
            val prices = binanceFuturesClient.fetchAllPrices(useTestnet = false)
            val exitPrice = prices[trade.symbol] ?: trade.lastPrice
            val entryFeeAlreadyCharged = trade.feeUsdt > 0.0
            val entryFee = if (entryFeeAlreadyCharged) trade.feeUsdt else estimateLegFeeUsdt(trade.entryPrice, trade.quantity)
            val exitFee = estimateLegFeeUsdt(exitPrice, trade.quantity)
            val totalFee = entryFee + exitFee
            val grossPnl = computeTradePnlUsdt(trade.side, trade.entryPrice, exitPrice, trade.quantity)
            val netPnl = grossPnl - totalFee
            val walletDelta = if (entryFeeAlreadyCharged) grossPnl - exitFee else netPnl
            osflDao.upsertTrade(
                trade.copy(
                    status = TradeEntity.STATUS_CLOSED_MANUAL,
                    lastPrice = exitPrice,
                    exitPrice = exitPrice,
                    realizedPnlUsdt = netPnl,
                    unrealizedPnlUsdt = 0.0,
                    feeUsdt = totalFee,
                    closedAtMs = nowMs,
                ),
            )
            settingsStore.adjustPaperBalance(walletDelta)
            _runtimeStatus.update {
                it.copy(
                    lastStatusMessage = "Closed Paper ${trade.symbol} at $exitPrice (Net ${formatSignedUsdt(netPnl)} · Fee $${formatFee(totalFee)})",
                    lastErrorMessage = null,
                )
            }
            return@withLock Result.success(Unit)
        } else {
            val settings = settingsStore.current()
            val creds = settingsStore.getCredentials()
            if (!creds.isConfigured) {
                return@withLock Result.failure(IllegalStateException("Binance API keys missing"))
            }
            val rule = osflDao.getSymbolRule(trade.symbol)
            val stepSize = rule?.stepSize ?: "0.001"
            val closeRes = binanceSignedClient.closeShortPosition(
                apiKey = creds.apiKey,
                apiSecret = creds.apiSecret,
                symbol = trade.symbol,
                quantity = trade.quantity,
                stepSize = stepSize,
                useTestnet = false,
            )
            val exitPrice = closeRes.exitPrice ?: trade.lastPrice
            val entryFee = if (trade.feeUsdt > 0.0) trade.feeUsdt else estimateLegFeeUsdt(trade.entryPrice, trade.quantity)
            val exitFee = closeRes.exitFeeUsdt ?: estimateLegFeeUsdt(exitPrice, trade.quantity)
            val totalFee = entryFee + exitFee
            val netPnl = computeTradePnlUsdt(trade.side, trade.entryPrice, exitPrice, trade.quantity) - totalFee
            osflDao.upsertTrade(
                trade.copy(
                    status = TradeEntity.STATUS_CLOSED_MANUAL,
                    lastPrice = exitPrice,
                    exitPrice = exitPrice,
                    realizedPnlUsdt = netPnl,
                    unrealizedPnlUsdt = 0.0,
                    feeUsdt = totalFee,
                    closedAtMs = nowMs,
                ),
            )
            runCatching { syncLiveAccountAndPositions(settings) }
            _runtimeStatus.update {
                it.copy(
                    lastStatusMessage = "Closed Live ${trade.symbol} SHORT (Net ${formatSignedUsdt(netPnl)} · Fee $${formatFee(totalFee)})",
                    lastErrorMessage = null,
                    apiError = null,
                )
            }
            return@withLock Result.success(Unit)
        }
    }

    suspend fun resetPaperWallet() = tradeMutex.withLock {
        osflDao.clearPaperTrades()
        settingsStore.resetPaperBalance(100.0)
        _runtimeStatus.update {
            it.copy(
                lastStatusMessage = "Paper wallet reset to $100.00 USDT.",
                lastErrorMessage = null,
                apiError = null,
            )
        }
    }

    suspend fun refreshPublicIpNow() {
        _runtimeStatus.update { status ->
            status.copy(
                apiError = status.apiError?.copy(isFetchingIp = true),
            )
        }
        val ip = binanceSignedClient.fetchCurrentPublicIp()
        if (!ip.isNullOrBlank()) {
            cachedPublicIp = ip
        }
        _runtimeStatus.update { status ->
            status.copy(
                apiError = status.apiError?.copy(
                    detectedPublicIp = ip ?: status.apiError.detectedPublicIp,
                    isFetchingIp = false,
                ),
            )
        }
    }

    fun clearApiError() {
        _runtimeStatus.update { it.copy(apiError = null, lastErrorMessage = null) }
    }

    suspend fun verifyLiveCredentials(): Result<Double> = tradeMutex.withLock {
        val settings = settingsStore.current()
        val creds = settingsStore.getCredentials()
        if (!creds.isConfigured) {
            return@withLock Result.failure(IllegalStateException("Enter Binance API key and secret first."))
        }
        _runtimeStatus.update { it.copy(isVerifyingCredentials = true) }
        return@withLock runCatching {
            val bal = binanceSignedClient.fetchUsdtBalance(
                apiKey = creds.apiKey,
                apiSecret = creds.apiSecret,
                useTestnet = false,
            )
            _runtimeStatus.update {
                it.copy(
                    liveBalanceUsdt = bal,
                    lastStatusMessage = "API keys verified · Available ${String.format(java.util.Locale.US, "$%.2f", bal)} USDT",
                    lastErrorMessage = null,
                    apiError = null,
                    isVerifyingCredentials = false,
                )
            }
            bal
        }.onFailure { err ->
            _runtimeStatus.update { it.copy(isVerifyingCredentials = false) }
            recordApiError(err, "Failed to verify Binance API keys")
        }
    }

    private suspend fun openTradeForSetupInternal(
        setup: TradeSetup,
        settings: UserSettings,
        cachedPrices: Map<String, Double>,
        nowMs: Long,
        allowReopenSameSetup: Boolean = false,
    ): Result<TradeEntity> {
        if (settings.sellOnlyTrades && setup.side != SetupSide.SHORT) {
            return Result.failure(IllegalStateException("Only SELL (Short) trades allowed."))
        }

        val modeWire = settings.tradeMode.wire
        val tradeId = "$modeWire|${setup.id}"
        if (!allowReopenSameSetup && osflDao.tradeExists(tradeId)) {
            return Result.failure(IllegalStateException("Setup already traded in $modeWire mode."))
        }

        val openTrades = osflDao.getOpenTradesByMode(modeWire)
        if (openTrades.size >= settings.maxConcurrentTrades) {
            return Result.failure(
                IllegalStateException("Max ${settings.maxConcurrentTrades} concurrent open trades reached."),
            )
        }
        if (openTrades.any { it.symbol == setup.symbol }) {
            return Result.failure(IllegalStateException("${setup.symbol} already has an open trade."))
        }

        val livePrice = cachedPrices[setup.symbol]
            ?: return Result.failure(IllegalStateException("Live price unavailable for ${setup.symbol}."))

        val usePrevLiq = settings.tradeRiskMode == TradeRiskMode.PREV_LIQUIDITY
        val targetSl = setup.effectiveSl(usePrevLiq)
        val targetTp = setup.effectiveTp(usePrevLiq)
        val riskLabel = if (usePrevLiq) "Prev Liquidity" else "1:2 R:R"

        val invalidGeometry = if (setup.side == SetupSide.SHORT) {
            livePrice >= targetSl || livePrice <= targetTp
        } else {
            livePrice <= targetSl || livePrice >= targetTp
        }
        if (invalidGeometry) {
            return Result.failure(
                IllegalStateException("Live price $livePrice is already outside $riskLabel SL ($targetSl) / TP ($targetTp)."),
            )
        }

        val margin = settings.marginPerTradeUsdt.coerceAtLeast(0.50)
        val leverage = settings.tradeLeverage
        val notional = margin * leverage

        if (settings.tradeMode == TradeMode.PAPER) {
            val qty = notional / livePrice
            val entryFee = estimateLegFeeUsdt(livePrice, qty)
            if (settings.paperBalanceUsdt < margin + entryFee) {
                return Result.failure(IllegalStateException("Insufficient Paper balance."))
            }
            val initialUnrealized = -entryFee - estimateLegFeeUsdt(livePrice, qty)
            val trade = TradeEntity(
                id = tradeId,
                setupId = setup.id,
                mode = modeWire,
                symbol = setup.symbol,
                tf = setup.tf,
                grade = setup.grade.wire,
                side = setup.side.wire,
                status = TradeEntity.STATUS_OPEN,
                marginUsdt = margin,
                leverage = leverage,
                notionalUsdt = notional,
                quantity = qty,
                entryPrice = livePrice,
                slPrice = targetSl,
                tpPrice = targetTp,
                lastPrice = livePrice,
                exitPrice = null,
                realizedPnlUsdt = 0.0,
                unrealizedPnlUsdt = initialUnrealized,
                dp = setup.dp,
                openedAtMs = nowMs,
                closedAtMs = null,
                notes = "Paper · $riskLabel SL/TP",
                feeUsdt = entryFee,
            )
            osflDao.upsertTrade(trade)
            settingsStore.adjustPaperBalance(-entryFee)
            _runtimeStatus.update {
                it.copy(
                    lastStatusMessage = "Opened Paper ${setup.side.alertUpper} ${setup.symbol} ($riskLabel) @ $livePrice · Entry fee $${formatFee(entryFee)}",
                    lastErrorMessage = null,
                )
            }
            return Result.success(trade)
        } else {
            val creds = settingsStore.getCredentials()
            if (!creds.isConfigured) {
                val err = IllegalStateException("Live mode requires Binance API keys.")
                _runtimeStatus.update { it.copy(lastErrorMessage = err.message) }
                return Result.failure(err)
            }

            // Double-check live Binance positions so max concurrent trades is strictly enforced
            val livePositions = runCatching {
                binanceSignedClient.fetchOpenPositions(creds.apiKey, creds.apiSecret, useTestnet = false)
            }.getOrElse { err ->
                recordApiError(err, "Failed to inspect live positions")
                return Result.failure(err)
            }
            if (livePositions.size >= settings.maxConcurrentTrades ||
                livePositions.any { it.symbol == setup.symbol }
            ) {
                return Result.failure(
                    IllegalStateException("Binance account already has ${livePositions.size} open position(s) (max ${settings.maxConcurrentTrades})."),
                )
            }

            val rules = getOrFetchSymbolRules(setup.symbol, useTestnet = false)
                ?: return Result.failure(IllegalStateException("Missing Binance precision filters for ${setup.symbol}."))

            return runCatching {
                if (setup.side != SetupSide.SHORT) {
                    throw IllegalStateException("Live mode currently executes SELL (Short) orders only.")
                }
                val exec = binanceSignedClient.placeSellShortBracketOrder(
                    apiKey = creds.apiKey,
                    apiSecret = creds.apiSecret,
                    symbol = setup.symbol,
                    rules = rules,
                    marginUsdt = margin,
                    leverage = leverage,
                    referencePrice = livePrice,
                    slPrice = targetSl,
                    tpPrice = targetTp,
                    useTestnet = false,
                )
                val initialUnrealized = -exec.entryFeeUsdt - estimateLegFeeUsdt(exec.avgPrice, exec.executedQty)
                val trade = TradeEntity(
                    id = tradeId,
                    setupId = setup.id,
                    mode = modeWire,
                    symbol = setup.symbol,
                    tf = setup.tf,
                    grade = setup.grade.wire,
                    side = setup.side.wire,
                    status = TradeEntity.STATUS_OPEN,
                    marginUsdt = margin,
                    leverage = leverage,
                    notionalUsdt = exec.executedQty * exec.avgPrice,
                    quantity = exec.executedQty,
                    entryPrice = exec.avgPrice,
                    slPrice = targetSl,
                    tpPrice = targetTp,
                    lastPrice = exec.avgPrice,
                    exitPrice = null,
                    realizedPnlUsdt = 0.0,
                    unrealizedPnlUsdt = initialUnrealized,
                    dp = setup.dp,
                    openedAtMs = nowMs,
                    closedAtMs = null,
                    entryOrderId = exec.orderId,
                    slOrderId = exec.slOrderId,
                    tpOrderId = exec.tpOrderId,
                    notes = exec.protectionWarning ?: "Live · $riskLabel SL/TP",
                    feeUsdt = exec.entryFeeUsdt,
                )
                osflDao.upsertTrade(trade)
                runCatching { syncLiveAccountAndPositions(settings) }
                val slTpTag = "SL#${exec.slOrderId ?: "failsafe"} TP#${exec.tpOrderId ?: "failsafe"}"
                _runtimeStatus.update {
                    it.copy(
                        lastStatusMessage = "Live SHORT ${setup.symbol} filled @ ${exec.avgPrice} ($slTpTag · Fee $${formatFee(exec.entryFeeUsdt)})",
                        lastErrorMessage = exec.protectionWarning,
                        apiError = null,
                    )
                }
                trade
            }.onFailure { err ->
                recordApiError(err, "Live order rejected")
            }
        }
    }

    private suspend fun getOrFetchSymbolRules(symbol: String, useTestnet: Boolean): SymbolTradingRules? {
        val cached = osflDao.getSymbolRule(symbol)
        if (cached != null) {
            return SymbolTradingRules(
                symbol = cached.symbol,
                tickSize = cached.tickSize,
                stepSize = cached.stepSize,
                minQty = cached.minQty,
                minNotional = cached.minNotional,
            )
        }
        val info = runCatching { binanceFuturesClient.fetchExchangeInfo(useTestnet) }.getOrNull() ?: return null
        val now = System.currentTimeMillis()
        val entities = info.symbols.map { dto ->
            val r = dto.toSymbolPrecision()
            SymbolRuleEntity(
                symbol = r.symbol,
                tickSize = r.tickSize,
                stepSize = r.stepSize,
                minQty = r.minQty,
                minNotional = r.minNotional,
                updatedAtMs = now,
            )
        }
        if (entities.isNotEmpty()) {
            osflDao.upsertSymbolRules(entities)
        }
        return info.symbols.firstOrNull { it.symbol == symbol }?.toSymbolPrecision()
    }

    suspend fun evaluateOpenTradesOnLiveTick(
        symbol: String,
        livePrice: Double,
        candleHigh: Double? = null,
        candleLow: Double? = null,
        candleStartMs: Long? = null,
    ) {
        if (!livePrice.isFinite() || livePrice <= 0.0) return
        var needsLiveSync = false
        tradeMutex.withLock {
            val nowMs = System.currentTimeMillis()
            val openPaper = osflDao.getOpenTradesByMode(TradeMode.PAPER.wire).filter { it.symbol == symbol }
            if (openPaper.isNotEmpty()) {
                val postOpenBar = candleStartMs != null && candleStartMs >= (openPaper.minOf { it.openedAtMs })
                val effHigh = if (postOpenBar && candleHigh != null) maxOf(livePrice, candleHigh) else livePrice
                val effLow = if (postOpenBar && candleLow != null) minOf(livePrice, candleLow) else livePrice
                for (trade in openPaper) {
                    val useBarExtremes = candleStartMs != null && candleStartMs >= trade.openedAtMs
                    val checkHigh = if (useBarExtremes) effHigh else livePrice
                    val checkLow = if (useBarExtremes) effLow else livePrice
                    evaluateSinglePaperTrade(
                        trade = trade,
                        livePrice = livePrice,
                        checkHigh = checkHigh,
                        checkLow = checkLow,
                        nowMs = nowMs,
                    )
                }
            }
            val openLive = osflDao.getOpenTradesByMode(TradeMode.LIVE.wire).filter { it.symbol == symbol }
            for (trade in openLive) {
                val isShort = trade.side == SetupSide.SHORT.wire
                val hitSl = if (isShort) livePrice >= trade.slPrice else livePrice <= trade.slPrice
                val hitTp = if (isShort) livePrice <= trade.tpPrice else livePrice >= trade.tpPrice
                if (hitSl || hitTp) {
                    needsLiveSync = true
                } else {
                    val entryFee = if (trade.feeUsdt > 0.0) trade.feeUsdt else estimateLegFeeUsdt(trade.entryPrice, trade.quantity)
                    val uPnl = computeNetUnrealizedPnlUsdt(trade.side, trade.entryPrice, livePrice, trade.quantity, entryFee)
                    osflDao.upsertTrade(
                        trade.copy(
                            lastPrice = livePrice,
                            unrealizedPnlUsdt = uPnl,
                            feeUsdt = entryFee,
                        ),
                    )
                }
            }
        }
        if (needsLiveSync) {
            refreshOpenTradesWithLivePrices()
        }
    }

    private suspend fun evaluatePaperTradesAgainstPrices(
        openPaper: List<TradeEntity>,
        prices: Map<String, Double>,
        nowMs: Long,
    ) {
        for (trade in openPaper) {
            val livePrice = prices[trade.symbol] ?: continue
            evaluateSinglePaperTrade(
                trade = trade,
                livePrice = livePrice,
                checkHigh = livePrice,
                checkLow = livePrice,
                nowMs = nowMs,
            )
        }
    }

    private suspend fun evaluateSinglePaperTrade(
        trade: TradeEntity,
        livePrice: Double,
        checkHigh: Double,
        checkLow: Double,
        nowMs: Long,
    ) {
        val isShort = trade.side == SetupSide.SHORT.wire
        val hitSl = if (isShort) checkHigh >= trade.slPrice else checkLow <= trade.slPrice
        val hitTp = if (isShort) checkLow <= trade.tpPrice else checkHigh >= trade.tpPrice
        val entryFeeAlreadyCharged = trade.feeUsdt > 0.0
        val entryFee = if (entryFeeAlreadyCharged) trade.feeUsdt else estimateLegFeeUsdt(trade.entryPrice, trade.quantity)

        if (hitSl || hitTp) {
            val exitPrice = when {
                hitSl && isShort -> maxOf(trade.slPrice, livePrice).takeIf { livePrice >= trade.slPrice } ?: trade.slPrice
                hitSl && !isShort -> minOf(trade.slPrice, livePrice).takeIf { livePrice <= trade.slPrice } ?: trade.slPrice
                hitTp && isShort -> minOf(trade.tpPrice, livePrice).takeIf { livePrice <= trade.tpPrice } ?: trade.tpPrice
                else -> maxOf(trade.tpPrice, livePrice).takeIf { livePrice >= trade.tpPrice } ?: trade.tpPrice
            }
            val exitFee = estimateLegFeeUsdt(exitPrice, trade.quantity)
            val totalFee = entryFee + exitFee
            val grossPnl = computeTradePnlUsdt(trade.side, trade.entryPrice, exitPrice, trade.quantity)
            val netRealizedPnl = grossPnl - totalFee
            val walletDelta = if (entryFeeAlreadyCharged) grossPnl - exitFee else netRealizedPnl
            val newStatus = if (hitSl) TradeEntity.STATUS_LOSS_SL else TradeEntity.STATUS_WIN_TP
            osflDao.upsertTrade(
                trade.copy(
                    status = newStatus,
                    lastPrice = livePrice,
                    exitPrice = exitPrice,
                    realizedPnlUsdt = netRealizedPnl,
                    unrealizedPnlUsdt = 0.0,
                    feeUsdt = totalFee,
                    closedAtMs = nowMs,
                ),
            )
            settingsStore.adjustPaperBalance(walletDelta)
            _runtimeStatus.update {
                it.copy(
                    lastStatusMessage = "Paper ${trade.symbol} hit ${if (hitSl) "SL" else "TP"} @ $exitPrice (Net ${formatSignedUsdt(netRealizedPnl)} · Fee $${formatFee(totalFee)})",
                )
            }
        } else {
            val uPnl = computeNetUnrealizedPnlUsdt(trade.side, trade.entryPrice, livePrice, trade.quantity, entryFee)
            osflDao.upsertTrade(
                trade.copy(
                    lastPrice = livePrice,
                    unrealizedPnlUsdt = uPnl,
                    feeUsdt = entryFee,
                ),
            )
        }
    }

    private suspend fun syncLiveAccountAndPositions(settings: UserSettings) {
        val creds = settingsStore.getCredentials()
        if (!creds.isConfigured) return
        val bal = binanceSignedClient.fetchUsdtBalance(creds.apiKey, creds.apiSecret, useTestnet = false)
        val positions = binanceSignedClient.fetchOpenPositions(creds.apiKey, creds.apiSecret, useTestnet = false)
        val posBySymbol = positions.associateBy { it.symbol }

        val openLive = osflDao.getOpenTradesByMode(TradeMode.LIVE.wire)
        val nowMs = System.currentTimeMillis()
        for (trade in openLive) {
            val pos = posBySymbol[trade.symbol]
            val isShort = trade.side == SetupSide.SHORT.wire
            val entryFee = if (trade.feeUsdt > 0.0) trade.feeUsdt else estimateLegFeeUsdt(trade.entryPrice, trade.quantity)

            if (pos == null) {
                // Position closed on Binance (by Algo SL/TP or manual on exchange): clean up sibling algo orders
                binanceSignedClient.cancelAllOrdersForSymbol(creds.apiKey, creds.apiSecret, trade.symbol, useTestnet = false)

                val closingSide = if (isShort) "BUY" else "SELL"
                val fills = binanceSignedClient.fetchUserTrades(
                    apiKey = creds.apiKey,
                    apiSecret = creds.apiSecret,
                    symbol = trade.symbol,
                    startTime = (trade.openedAtMs - 5_000L).coerceAtLeast(0L),
                    useTestnet = false,
                )
                val closingFills = fills.filter {
                    it.side.equals(closingSide, ignoreCase = true) && it.time >= trade.openedAtMs - 5_000L
                }
                val totalClosedQty = closingFills.sumOf { it.qty.toDoubleOrNull() ?: 0.0 }
                val fillExitPrice = if (totalClosedQty > 0.0) {
                    closingFills.sumOf { (it.price.toDoubleOrNull() ?: 0.0) * (it.qty.toDoubleOrNull() ?: 0.0) } / totalClosedQty
                } else {
                    null
                }
                val mark = fillExitPrice
                    ?: runCatching { binanceFuturesClient.fetchAllPrices(useTestnet = false)[trade.symbol] }.getOrNull()
                    ?: trade.lastPrice

                val fillExitFee = closingFills
                    .filter { it.commissionAsset.equals("USDT", ignoreCase = true) }
                    .sumOf { it.commission.toDoubleOrNull() ?: 0.0 }
                    .takeIf { it > 0.0 }
                    ?: estimateLegFeeUsdt(mark, trade.quantity)

                val entryFillFee = fills
                    .filter { it.orderId == trade.entryOrderId && it.commissionAsset.equals("USDT", ignoreCase = true) }
                    .sumOf { it.commission.toDoubleOrNull() ?: 0.0 }
                    .takeIf { it > 0.0 }
                    ?: entryFee

                val totalFee = entryFillFee + fillExitFee
                val hitTp = if (isShort) {
                    mark <= trade.tpPrice || kotlin.math.abs(mark - trade.tpPrice) < kotlin.math.abs(mark - trade.slPrice)
                } else {
                    mark >= trade.tpPrice || kotlin.math.abs(mark - trade.tpPrice) < kotlin.math.abs(mark - trade.slPrice)
                }
                val finalStatus = if (hitTp) TradeEntity.STATUS_WIN_TP else TradeEntity.STATUS_LOSS_SL
                val netPnl = computeTradePnlUsdt(trade.side, trade.entryPrice, mark, trade.quantity) - totalFee
                osflDao.upsertTrade(
                    trade.copy(
                        status = finalStatus,
                        lastPrice = mark,
                        exitPrice = mark,
                        realizedPnlUsdt = netPnl,
                        unrealizedPnlUsdt = 0.0,
                        feeUsdt = totalFee,
                        closedAtMs = nowMs,
                    ),
                )
            } else {
                val mark = pos.markPrice.toDoubleOrNull() ?: trade.lastPrice
                val hitSl = if (isShort) mark >= trade.slPrice else mark <= trade.slPrice
                val hitTp = if (isShort) mark <= trade.tpPrice else mark >= trade.tpPrice

                // Active failsafe: if mark price already crossed SL or TP while position is still open on Binance, close it now
                if (hitSl || hitTp) {
                    val rule = getOrFetchSymbolRules(trade.symbol, useTestnet = false)
                    val stepSize = rule?.stepSize ?: "0.001"
                    val closeRes = runCatching {
                        binanceSignedClient.closeShortPosition(
                            apiKey = creds.apiKey,
                            apiSecret = creds.apiSecret,
                            symbol = trade.symbol,
                            quantity = kotlin.math.abs(pos.positionAmt.toDoubleOrNull() ?: trade.quantity),
                            stepSize = stepSize,
                            useTestnet = false,
                        )
                    }.getOrNull()
                    val exitPrice = closeRes?.exitPrice ?: mark
                    val exitFee = closeRes?.exitFeeUsdt ?: estimateLegFeeUsdt(exitPrice, trade.quantity)
                    val totalFee = entryFee + exitFee
                    val netPnl = computeTradePnlUsdt(trade.side, trade.entryPrice, exitPrice, trade.quantity) - totalFee
                    val finalStatus = if (hitSl) TradeEntity.STATUS_LOSS_SL else TradeEntity.STATUS_WIN_TP
                    osflDao.upsertTrade(
                        trade.copy(
                            status = finalStatus,
                            lastPrice = exitPrice,
                            exitPrice = exitPrice,
                            realizedPnlUsdt = netPnl,
                            unrealizedPnlUsdt = 0.0,
                            feeUsdt = totalFee,
                            closedAtMs = nowMs,
                            notes = "Closed via ${if (hitSl) "SL" else "TP"} failsafe",
                        ),
                    )
                    continue
                }

                // If SL or TP Algo order is missing, try attaching it automatically via /fapi/v1/algoOrder
                var updatedSlId = trade.slOrderId
                var updatedTpId = trade.tpOrderId
                var updatedNote = trade.notes
                if ((updatedSlId == null || updatedTpId == null) && isShort) {
                    val rule = getOrFetchSymbolRules(trade.symbol, useTestnet = false)
                    if (rule != null) {
                        val hedgeMode = binanceSignedClient.isHedgeMode(creds.apiKey, creds.apiSecret, useTestnet = false)
                        val qty = kotlin.math.abs(pos.positionAmt.toDoubleOrNull() ?: trade.quantity)
                        if (updatedSlId == null) {
                            updatedSlId = runCatching {
                                binanceSignedClient.placeProtectiveAlgoOrder(
                                    apiKey = creds.apiKey,
                                    apiSecret = creds.apiSecret,
                                    symbol = trade.symbol,
                                    closingSide = "BUY",
                                    type = "STOP_MARKET",
                                    triggerPrice = trade.slPrice,
                                    quantity = qty,
                                    rules = rule,
                                    hedgeMode = hedgeMode,
                                    positionSide = "SHORT",
                                    useTestnet = false,
                                )
                            }.getOrNull()
                        }
                        if (updatedTpId == null) {
                            updatedTpId = runCatching {
                                binanceSignedClient.placeProtectiveAlgoOrder(
                                    apiKey = creds.apiKey,
                                    apiSecret = creds.apiSecret,
                                    symbol = trade.symbol,
                                    closingSide = "BUY",
                                    type = "TAKE_PROFIT_MARKET",
                                    triggerPrice = trade.tpPrice,
                                    quantity = qty,
                                    rules = rule,
                                    hedgeMode = hedgeMode,
                                    positionSide = "SHORT",
                                    useTestnet = false,
                                )
                            }.getOrNull()
                        }
                        if (updatedSlId != null && updatedTpId != null) {
                            updatedNote = updatedNote?.replace(Regex("SL order failed:.*|TP order failed:.*"), "")?.trim()?.ifBlank { "Live · SL & TP active" }
                        }
                    }
                }

                val grossUnrealized = pos.unRealizedProfit.toDoubleOrNull()
                    ?: computeTradePnlUsdt(trade.side, trade.entryPrice, mark, trade.quantity)
                val estExitFee = estimateLegFeeUsdt(mark, trade.quantity)
                val netUnrealized = grossUnrealized - entryFee - estExitFee
                osflDao.upsertTrade(
                    trade.copy(
                        lastPrice = mark,
                        unrealizedPnlUsdt = netUnrealized,
                        feeUsdt = entryFee,
                        slOrderId = updatedSlId,
                        tpOrderId = updatedTpId,
                        notes = updatedNote,
                    ),
                )
            }
        }
        _runtimeStatus.update {
            it.copy(
                liveBalanceUsdt = bal,
                lastStatusMessage = "Live connected · Available ${String.format(java.util.Locale.US, "$%.2f", bal)} USDT",
                apiError = null,
                lastErrorMessage = null,
            )
        }
    }

    private fun recordApiError(err: Throwable, fallbackMsg: String) {
        val classified = classifyApiError(err, cachedPublicIp, fallbackMsg)
        val isIpOrPerm = classified.kind == TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED
        val shouldLookupIp = (isIpOrPerm || classified.kind == TradingApiErrorKind.RESTRICTED_REGION) &&
            classified.detectedPublicIp.isNullOrBlank()
        _runtimeStatus.update {
            it.copy(
                lastErrorMessage = classified.rawMessage,
                apiError = classified.copy(isFetchingIp = shouldLookupIp),
            )
        }
        if (shouldLookupIp || isIpOrPerm) {
            ipLookupScope.launch {
                if (shouldLookupIp) {
                    refreshPublicIpNow()
                }
                if (isIpOrPerm) {
                    val settings = settingsStore.current()
                    val creds = settingsStore.getCredentials()
                    val hint = binanceSignedClient.diagnoseMinus2015Cause(
                        apiKey = creds.apiKey,
                        apiSecret = creds.apiSecret,
                        useTestnet = false,
                    )
                    if (!hint.isNullOrBlank()) {
                        _runtimeStatus.update { status ->
                            status.copy(
                                apiError = status.apiError?.copy(diagnosticHint = hint),
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        fun classifyApiError(
            err: Throwable,
            knownIp: String? = null,
            fallbackMsg: String = "Binance API request failed",
        ): TradingApiError {
            val raw = err.message?.takeIf { it.isNotBlank() } ?: fallbackMsg
            return when (err) {
                is BinanceApiException.ApiKeyIpOrPermissionError -> TradingApiError(
                    kind = TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED,
                    binanceCode = err.binanceCode,
                    rawMessage = raw,
                    detectedPublicIp = knownIp,
                )
                is BinanceApiException.RestrictedRegion -> TradingApiError(
                    kind = TradingApiErrorKind.RESTRICTED_REGION,
                    binanceCode = 451,
                    rawMessage = raw,
                    detectedPublicIp = knownIp,
                )
                is BinanceApiException.InvalidCredentialsError -> TradingApiError(
                    kind = TradingApiErrorKind.INVALID_CREDENTIALS,
                    binanceCode = err.binanceCode,
                    rawMessage = raw,
                )
                is BinanceApiException.NetworkError -> TradingApiError(
                    kind = TradingApiErrorKind.NETWORK,
                    rawMessage = raw,
                )
                else -> {
                    val lower = raw.lowercase()
                    when {
                        "-2015" in raw || "ip, or permissions" in lower -> TradingApiError(
                            kind = TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED,
                            binanceCode = -2015,
                            rawMessage = raw,
                            detectedPublicIp = knownIp,
                        )
                        "451" in raw || "restricted location" in lower -> TradingApiError(
                            kind = TradingApiErrorKind.RESTRICTED_REGION,
                            binanceCode = 451,
                            rawMessage = raw,
                            detectedPublicIp = knownIp,
                        )
                        else -> TradingApiError(
                            kind = TradingApiErrorKind.OTHER,
                            rawMessage = raw,
                        )
                    }
                }
            }
        }

        const val FUTURES_TAKER_FEE_RATE = BinanceSignedClient.DEFAULT_TAKER_FEE_RATE

        fun estimateLegFeeUsdt(price: Double, quantity: Double): Double {
            if (!price.isFinite() || !quantity.isFinite() || price <= 0.0 || quantity <= 0.0) return 0.0
            return price * quantity * FUTURES_TAKER_FEE_RATE
        }

        fun computeShortPnlUsdt(entryPrice: Double, currentOrExitPrice: Double, quantity: Double): Double =
            (entryPrice - currentOrExitPrice) * quantity

        fun computeTradePnlUsdt(side: String, entryPrice: Double, currentOrExitPrice: Double, quantity: Double): Double =
            if (side == SetupSide.SHORT.wire) {
                (entryPrice - currentOrExitPrice) * quantity
            } else {
                (currentOrExitPrice - entryPrice) * quantity
            }

        fun computeNetUnrealizedPnlUsdt(
            side: String,
            entryPrice: Double,
            livePrice: Double,
            quantity: Double,
            entryFeeUsdt: Double,
        ): Double = computeTradePnlUsdt(side, entryPrice, livePrice, quantity) -
            entryFeeUsdt -
            estimateLegFeeUsdt(livePrice, quantity)

        fun formatSignedUsdt(pnl: Double): String {
            val sign = if (pnl >= 0.0) "+" else "-"
            return "$sign$${String.format(java.util.Locale.US, "%.2f", kotlin.math.abs(pnl))}"
        }

        fun formatFee(fee: Double): String =
            String.format(java.util.Locale.US, "%.3f", kotlin.math.abs(fee))
    }
}
