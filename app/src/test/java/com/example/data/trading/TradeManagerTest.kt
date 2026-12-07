package com.example.data.trading

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OsflDatabase
import com.example.data.local.TradeEntity
import com.example.data.network.BinanceFuturesClient
import com.example.data.network.BinanceSignedClient
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.TradeMode
import com.example.data.preferences.TradeRiskMode
import com.example.data.security.KeystoreCrypto
import com.example.domain.engine.OsflEngine
import com.example.domain.model.ActivityStatus
import com.example.domain.model.CoinMarketActivity
import com.example.domain.model.MacroWindow
import com.example.domain.model.MarketRegime
import com.example.domain.model.SetupGrade
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.TradeSetup
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TradeManagerTest {

    private lateinit var context: Context
    private lateinit var db: OsflDatabase
    private lateinit var settingsStore: SettingsStore
    private lateinit var tradeManager: TradeManager

    @Volatile
    private var mockPricesJson: String = """
        [
          {"symbol":"SOLUSDT","price":"142.00"},
          {"symbol":"ETHUSDT","price":"2500.00"},
          {"symbol":"XRPUSDT","price":"0.6000"},
          {"symbol":"DOGEUSDT","price":"0.1500"}
        ]
    """.trimIndent()

    @Volatile
    private var mockBalanceSuccess: Boolean = false

    @Before
    fun setup() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OsflDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testCrypto = object : KeystoreCrypto() {
            override fun encrypt(plainText: String): String = "enc:$plainText"
            override fun decrypt(cipherText: String): String = cipherText.removePrefix("enc:")
        }
        settingsStore = SettingsStore(context, testCrypto)
        settingsStore.setTradeMode(TradeMode.PAPER)
        settingsStore.setMarginPerTradeUsdt(0.50)
        settingsStore.setTradeLeverage(20)
        settingsStore.setMaxConcurrentTrades(2)
        settingsStore.setSellOnlyTrades(true)
        settingsStore.resetPaperBalance(100.0)

        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val urlStr = req.url.toString()
                    when {
                        urlStr.contains("api.ipify.org") -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("203.0.113.42".toResponseBody("text/plain".toMediaType()))
                            .build()
                        req.url.encodedPath.contains("/fapi/v2/balance") -> if (mockBalanceSuccess) {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("""[{"asset":"USDT","balance":"42.50","availableBalance":"42.50"}]""".toResponseBody("application/json".toMediaType()))
                                .build()
                        } else {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(400)
                                .message("Bad Request")
                                .body("""{"code":-2015,"msg":"Invalid API-key, IP, or permissions for action."}""".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        req.url.encodedPath.contains("ticker/price") -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(mockPricesJson.toResponseBody("application/json".toMediaType()))
                            .build()
                        else -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                },
            )
            .build()

        tradeManager = TradeManager(
            osflDao = db.osflDao(),
            settingsStore = settingsStore,
            binanceFuturesClient = BinanceFuturesClient(okHttp, moshi),
            binanceSignedClient = BinanceSignedClient(okHttp, moshi),
        )
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `paper mode opens max 2 sell-only trades using live prices with 0_50 margin`() = runTest {
        val longIgnored = sampleSetup("DOGEUSDT", SetupSide.LONG, entry = 0.15, sl = 0.14, tp = 0.17)
        val solShort = sampleSetup("SOLUSDT", SetupSide.SHORT, entry = 142.30, sl = 144.00, tp = 138.90)
        val ethShort = sampleSetup("ETHUSDT", SetupSide.SHORT, entry = 2505.0, sl = 2520.0, tp = 2475.0)
        val xrpShort = sampleSetup("XRPUSDT", SetupSide.SHORT, entry = 0.602, sl = 0.610, tp = 0.586)

        tradeManager.processDiscoveredSetups(listOf(longIgnored, solShort, ethShort, xrpShort))

        val openTrades = db.osflDao().getOpenTradesByMode(TradeMode.PAPER.wire)
        assertEquals(2, openTrades.size)
        assertTrue(openTrades.all { it.side == SetupSide.SHORT.wire })
        assertTrue(openTrades.none { it.symbol == "DOGEUSDT" })
        assertTrue(openTrades.none { it.symbol == "XRPUSDT" })

        val solTrade = openTrades.first { it.symbol == "SOLUSDT" }
        assertEquals(0.50, solTrade.marginUsdt, 1e-6)
        assertEquals(20, solTrade.leverage)
        assertEquals(10.0, solTrade.notionalUsdt, 1e-6)
        assertEquals(142.00, solTrade.entryPrice, 1e-6)
    }

    @Test
    fun `paper trade closes at 2R TP and SL based on live prices and updates paper wallet`() = runTest {
        val solShort = sampleSetup("SOLUSDT", SetupSide.SHORT, entry = 142.00, sl = 144.00, tp = 138.00)
        val ethShort = sampleSetup("ETHUSDT", SetupSide.SHORT, entry = 2500.00, sl = 2520.00, tp = 2460.00)
        tradeManager.processDiscoveredSetups(listOf(solShort, ethShort))

        // Move SOL down past 2R TP (138.00 -> 137.50) and ETH up past SL (2520.00 -> 2525.00)
        mockPricesJson = """
            [
              {"symbol":"SOLUSDT","price":"137.50"},
              {"symbol":"ETHUSDT","price":"2525.00"}
            ]
        """.trimIndent()

        tradeManager.refreshOpenTradesWithLivePrices()

        val openAfter = db.osflDao().getOpenTradesByMode(TradeMode.PAPER.wire)
        assertEquals(0, openAfter.size)

        val all = db.osflDao().observeAllTrades().first()
        val solClosed = all.first { it.symbol == "SOLUSDT" }
        val ethClosed = all.first { it.symbol == "ETHUSDT" }

        assertEquals(TradeEntity.STATUS_WIN_TP, solClosed.status)
        assertTrue(solClosed.realizedPnlUsdt > 0.0)
        assertEquals(TradeEntity.STATUS_LOSS_SL, ethClosed.status)
        assertTrue(ethClosed.realizedPnlUsdt < 0.0)

        val expectedSolQty = 10.0 / 142.00
        val expectedSolEntryFee = 142.00 * expectedSolQty * TradeManager.FUTURES_TAKER_FEE_RATE
        val expectedSolExitFee = 137.50 * expectedSolQty * TradeManager.FUTURES_TAKER_FEE_RATE
        val expectedSolTotalFee = expectedSolEntryFee + expectedSolExitFee
        val expectedSolPnl = (142.00 - 137.50) * expectedSolQty - expectedSolTotalFee

        val expectedEthQty = 10.0 / 2500.00
        val expectedEthEntryFee = 2500.00 * expectedEthQty * TradeManager.FUTURES_TAKER_FEE_RATE
        val expectedEthExitFee = 2525.00 * expectedEthQty * TradeManager.FUTURES_TAKER_FEE_RATE
        val expectedEthTotalFee = expectedEthEntryFee + expectedEthExitFee
        val expectedEthPnl = (2500.00 - 2525.00) * expectedEthQty - expectedEthTotalFee

        assertEquals(expectedSolTotalFee, solClosed.feeUsdt, 1e-6)
        assertEquals(expectedSolPnl, solClosed.realizedPnlUsdt, 1e-6)
        assertEquals(expectedEthTotalFee, ethClosed.feeUsdt, 1e-6)
        assertEquals(expectedEthPnl, ethClosed.realizedPnlUsdt, 1e-6)

        val expectedBalance = 100.0 + expectedSolPnl + expectedEthPnl
        assertEquals(expectedBalance, settingsStore.current().paperBalanceUsdt, 1e-4)
    }

    @Test
    fun `binance -2015 error classifies as IP_OR_PERMISSION_BLOCKED and resolves public IP`() = runTest {
        val classified = TradeManager.classifyApiError(
            com.example.data.network.BinanceApiException.ApiKeyIpOrPermissionError(
                -2015,
                "Binance -2015: Invalid API-key, IP, or permissions for action.",
            ),
        )
        assertEquals(TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED, classified.kind)
        assertEquals(-2015, classified.binanceCode)

        val signedClient = BinanceSignedClient(
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val body = if (req.url.toString().contains("api.ipify.org")) {
                        "203.0.113.42"
                    } else {
                        """{"code":-2015,"msg":"Invalid API-key, IP, or permissions for action."}"""
                    }
                    val code = if (req.url.toString().contains("api.ipify.org")) 200 else 400
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build(),
        )

        val fetchedIp = signedClient.fetchCurrentPublicIp()
        assertEquals("203.0.113.42", fetchedIp)

        val failure = runCatching {
            signedClient.fetchUsdtBalance("testKey", "testSecret", useTestnet = false)
        }.exceptionOrNull()
        assertTrue(failure is com.example.data.network.BinanceApiException.ApiKeyIpOrPermissionError)
    }

    @Test
    fun `computeShortPnlUsdt calculates profit when price falls and loss when price rises`() {
        val profit = TradeManager.computeShortPnlUsdt(entryPrice = 100.0, currentOrExitPrice = 96.0, quantity = 0.1)
        val loss = TradeManager.computeShortPnlUsdt(entryPrice = 100.0, currentOrExitPrice = 102.0, quantity = 0.1)
        assertEquals(0.40, profit, 1e-6)
        assertEquals(-0.20, loss, 1e-6)
    }

    @Test
    fun `diagnoseMinus2015Cause distinguishes missing Enable Futures permission from IP block`() = runTest {
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val spotAllowedClient = BinanceSignedClient(
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"balances":[]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            moshi,
        )
        val futuresMissingHint = spotAllowedClient.diagnoseMinus2015Cause("k", "s", useTestnet = false)
        assertNotNull(futuresMissingHint)
        assertTrue(futuresMissingHint!!.contains("Enable Futures"))

        val ipStillRejectedClient = BinanceSignedClient(
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(400)
                        .message("Bad Request")
                        .body("""{"code":-2015,"msg":"Invalid API-key, IP, or permissions for action."}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            moshi,
        )
        val ipHint = ipStillRejectedClient.diagnoseMinus2015Cause("k", "s", useTestnet = false)
        assertNotNull(ipHint)
        assertTrue(ipHint!!.contains("30s") || ipHint.contains("-2015"))
    }

    @Test
    fun `verifyLiveCredentials clears previous -2015 apiError once Binance returns 200`() = runTest {
        settingsStore.saveCredentials("myKey", "mySecret")
        mockBalanceSuccess = false

        val firstAttempt = tradeManager.verifyLiveCredentials()
        assertTrue(firstAttempt.isFailure)
        val blockedError = tradeManager.runtimeStatus.value.apiError
        assertNotNull(blockedError)
        assertEquals(TradingApiErrorKind.IP_OR_PERMISSION_BLOCKED, blockedError?.kind)

        mockBalanceSuccess = true
        val retryAttempt = tradeManager.verifyLiveCredentials()
        assertTrue(retryAttempt.isSuccess)
        assertEquals(42.50, retryAttempt.getOrNull() ?: 0.0, 1e-6)
        assertNull(tradeManager.runtimeStatus.value.apiError)
        assertNull(tradeManager.runtimeStatus.value.lastErrorMessage)
        assertEquals(42.50, tradeManager.runtimeStatus.value.liveBalanceUsdt ?: 0.0, 1e-6)
    }

    @Test
    fun `both paper and live strictly target Binance USD-M Futures Mainnet`() = runTest {
        settingsStore.setUseBinanceTestnet(true)
        assertEquals(false, settingsStore.current().useBinanceTestnet)

        val seenUrls = mutableListOf<String>()
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val captureClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenUrls.add(req.url.toString())
                val body = when {
                    req.url.encodedPath.contains("ticker/price") -> """[{"symbol":"BTCUSDT","price":"95000.0"}]"""
                    else -> """[{"asset":"USDT","balance":"100.0","availableBalance":"100.0"}]"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val futuresClient = BinanceFuturesClient(captureClient, moshi)
        val signedClient = BinanceSignedClient(captureClient, moshi)

        val prices = futuresClient.fetchAllPrices(useTestnet = true)
        assertEquals(95000.0, prices["BTCUSDT"] ?: 0.0, 1e-6)
        val bal = signedClient.fetchUsdtBalance("k", "s", useTestnet = true)
        assertEquals(100.0, bal, 1e-6)

        assertEquals(2, seenUrls.size)
        assertTrue(seenUrls.all { it.startsWith("https://fapi.binance.com/fapi/") })
        assertTrue(seenUrls.none { it.contains("testnet") || it.contains("://api.binance.com") })
    }

    @Test
    fun `default PREV_LIQUIDITY risk mode uses previous liquidity SL and TP while FIXED_2R uses 2R levels`() = runTest {
        assertEquals(TradeRiskMode.PREV_LIQUIDITY, settingsStore.current().tradeRiskMode)
        val solSetup = sampleSetup(
            symbol = "SOLUSDT",
            side = SetupSide.SHORT,
            entry = 142.30,
            sl = 144.00,
            tp = 138.90,
            liqSl = 145.25,
            liqTp = 136.40,
        )
        val liqResult = tradeManager.openManualTrade(solSetup)
        assertTrue(liqResult.isSuccess)
        val liqTrade = liqResult.getOrThrow()
        assertEquals(145.25, liqTrade.slPrice, 1e-6)
        assertEquals(136.40, liqTrade.tpPrice, 1e-6)
        assertTrue(liqTrade.notes?.contains("Prev Liquidity") == true)

        settingsStore.setTradeRiskMode(TradeRiskMode.FIXED_2R)
        val ethSetup = sampleSetup(
            symbol = "ETHUSDT",
            side = SetupSide.SHORT,
            entry = 2505.0,
            sl = 2520.0,
            tp = 2475.0,
            liqSl = 2535.0,
            liqTp = 2440.0,
        )
        val rrResult = tradeManager.openManualTrade(ethSetup)
        assertTrue(rrResult.isSuccess)
        val rrTrade = rrResult.getOrThrow()
        assertEquals(2520.0, rrTrade.slPrice, 1e-6)
        assertEquals(2475.0, rrTrade.tpPrice, 1e-6)
        assertTrue(rrTrade.notes?.contains("1:2 R:R") == true)
    }

    @Test
    fun `session toggles remain always off even when setter is called with true`() = runTest {
        settingsStore.setWeekdaysOnly(true)
        settingsStore.setMacroOnly(true)
        val current = settingsStore.current()
        assertEquals(false, current.weekdaysOnly)
        assertEquals(false, current.macroOnly)
    }

    @Test
    fun `open position setupId resolves to live non-sample setup after stored_setups is cleared`() = runTest {
        val setup = sampleSetup(
            symbol = "BOMEUSDT",
            side = SetupSide.SHORT,
            entry = 0.0004182,
            sl = 0.0004290,
            tp = 0.0003968,
            liqSl = 0.0004290,
            liqTp = 0.0003968,
        ).copy(dp = 7)

        db.osflDao().upsertTrade(
            TradeEntity(
                id = "paper_${setup.id}",
                setupId = setup.id,
                mode = TradeMode.PAPER.wire,
                symbol = setup.symbol,
                tf = setup.tf,
                grade = setup.grade.wire,
                side = setup.side.wire,
                status = TradeEntity.STATUS_OPEN,
                marginUsdt = 0.50,
                leverage = 20,
                notionalUsdt = 10.0,
                quantity = 23912.0,
                entryPrice = setup.entry,
                slPrice = setup.sl,
                tpPrice = setup.tp,
                lastPrice = setup.entry,
                exitPrice = null,
                realizedPnlUsdt = 0.0,
                unrealizedPnlUsdt = 0.0,
                dp = setup.dp,
                openedAtMs = 1_700_000_900_000L,
                closedAtMs = null,
                notes = "Prev Liquidity SL/TP",
            ),
        )
        // Simulate a newer scan clearing stored_setups
        db.osflDao().replaceStoredSetups(emptyList())

        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val okHttp = OkHttpClient()
        val binanceClient = BinanceFuturesClient(okHttp, moshi)
        val notifManager = com.example.notification.SetupNotificationManager(context, db.osflDao())
        val repo = com.example.data.repository.ScannerRepository(
            binanceClient = binanceClient,
            osflDao = db.osflDao(),
            settingsStore = settingsStore,
            notificationManager = notifManager,
            tradeManager = tradeManager,
            json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true },
        )

        val resolved = repo.getSetupById(setup.id)
        assertNotNull(resolved)
        assertEquals(false, resolved!!.isSample)
        assertEquals("BOMEUSDT", resolved.symbol)
        assertEquals("15m", resolved.tf)
        assertEquals(0.0004182, resolved.entry, 1e-8)
        assertEquals(0.0004290, resolved.liqSl ?: 0.0, 1e-8)
        assertEquals(0.0003968, resolved.liqTp ?: 0.0, 1e-8)
    }

    @Test
    fun `live bracket places SL and TP via Binance algoOrder endpoint and computes entry fee`() = runTest {
        val capturedCalls = mutableListOf<Pair<String, String>>()
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val query = req.url.encodedQuery.orEmpty()
                capturedCalls.add(path to query)
                val body = when {
                    path.contains("/fapi/v1/positionSide/dual") -> """{"dualSidePosition":false}"""
                    path.contains("/fapi/v1/marginType") -> """{"code":200,"msg":"success"}"""
                    path.contains("/fapi/v1/leverage") -> """{"leverage":20,"symbol":"SOLUSDT"}"""
                    path.contains("/fapi/v1/order") -> """{"orderId":9001,"symbol":"SOLUSDT","status":"FILLED","side":"SELL","type":"MARKET","avgPrice":"142.00","executedQty":"0.070"}"""
                    path.contains("/fapi/v1/userTrades") -> """[{"symbol":"SOLUSDT","id":1,"orderId":9001,"side":"SELL","price":"142.00","qty":"0.070","realizedPnl":"0","commission":"0.00497","commissionAsset":"USDT","time":1700000900000}]"""
                    path.contains("/fapi/v1/algoOrder") -> {
                        val algoId = if (query.contains("STOP_MARKET")) 7001L else 7002L
                        """{"algoId":$algoId,"clientAlgoId":"c1","algoType":"CONDITIONAL","symbol":"SOLUSDT","algoStatus":"NEW"}"""
                    }
                    else -> "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val signedClient = BinanceSignedClient(okHttp, moshi)
        val rules = com.example.data.network.SymbolTradingRules(
            symbol = "SOLUSDT",
            tickSize = "0.01",
            stepSize = "0.001",
            minQty = 0.001,
            minNotional = 5.0,
        )
        val res = signedClient.placeSellShortBracketOrder(
            apiKey = "k",
            apiSecret = "s",
            symbol = "SOLUSDT",
            rules = rules,
            marginUsdt = 0.50,
            leverage = 20,
            referencePrice = 142.00,
            slPrice = 144.00,
            tpPrice = 138.00,
            useTestnet = false,
        )

        assertEquals(9001L, res.orderId)
        assertEquals(7001L, res.slOrderId)
        assertEquals(7002L, res.tpOrderId)
        assertNull(res.protectionWarning)
        assertEquals(0.00497, res.entryFeeUsdt, 1e-6)

        val algoCalls = capturedCalls.filter { it.first == "/fapi/v1/algoOrder" }
        assertEquals(2, algoCalls.size)
        assertTrue(algoCalls.any { it.second.contains("algoType=CONDITIONAL") && it.second.contains("type=STOP_MARKET") && it.second.contains("triggerPrice=144") })
        assertTrue(algoCalls.any { it.second.contains("algoType=CONDITIONAL") && it.second.contains("type=TAKE_PROFIT_MARKET") && it.second.contains("triggerPrice=138") })
    }

    @Test
    fun `evaluateOpenTradesOnLiveTick closes paper trade immediately on post-entry candle TP or SL wick`() = runTest {
        val solShort = sampleSetup("SOLUSDT", SetupSide.SHORT, entry = 142.00, sl = 144.00, tp = 138.00)
        tradeManager.processDiscoveredSetups(listOf(solShort))

        val opened = db.osflDao().getOpenTradesByMode(TradeMode.PAPER.wire).first()
        // Pre-open candle wick below TP must NOT falsely close the trade
        tradeManager.evaluateOpenTradesOnLiveTick(
            symbol = "SOLUSDT",
            livePrice = 141.50,
            candleHigh = 145.00,
            candleLow = 136.00,
            candleStartMs = opened.openedAtMs - 60_000L,
        )
        assertEquals(1, db.osflDao().getOpenTradesByMode(TradeMode.PAPER.wire).size)

        // Post-open candle wick reaching TP closes trade immediately at TP with round-trip fees
        tradeManager.evaluateOpenTradesOnLiveTick(
            symbol = "SOLUSDT",
            livePrice = 140.00,
            candleHigh = 142.50,
            candleLow = 137.90,
            candleStartMs = opened.openedAtMs + 1_000L,
        )
        assertEquals(0, db.osflDao().getOpenTradesByMode(TradeMode.PAPER.wire).size)
        val closed = db.osflDao().getTradeById(opened.id)!!
        assertEquals(TradeEntity.STATUS_WIN_TP, closed.status)
        assertEquals(138.00, closed.exitPrice ?: 0.0, 1e-6)
        assertTrue(closed.feeUsdt > 0.0)
    }

    @Test
    fun `processDiscoveredSetups skips SLOW_MARKET coins and prioritizes higher Market Activity Score`() = runTest {
        settingsStore.setMaxConcurrentTrades(1)
        val slowSetup = sampleSetup("SOLUSDT", SetupSide.SHORT, entry = 142.30, sl = 144.00, tp = 138.90).copy(
            activity = sampleActivity("SOLUSDT", score = 25, status = ActivityStatus.SLOW_MARKET, regime = MarketRegime.LOW_VOLATILITY),
        )
        val moderateSetup = sampleSetup("XRPUSDT", SetupSide.SHORT, entry = 0.602, sl = 0.610, tp = 0.586).copy(
            activity = sampleActivity("XRPUSDT", score = 50, status = ActivityStatus.MODERATE, regime = MarketRegime.RANGING),
        )
        val highlyActiveSetup = sampleSetup("ETHUSDT", SetupSide.SHORT, entry = 2505.0, sl = 2520.0, tp = 2475.0).copy(
            activity = sampleActivity("ETHUSDT", score = 88, status = ActivityStatus.HIGHLY_ACTIVE, regime = MarketRegime.VOLATILITY_EXPANSION),
        )

        val opened = tradeManager.processDiscoveredSetups(listOf(slowSetup, moderateSetup, highlyActiveSetup))
        assertEquals(1, opened)
        val openTrades = db.osflDao().getOpenTradesByMode(TradeMode.PAPER.wire)
        assertEquals(1, openTrades.size)
        assertEquals("ETHUSDT", openTrades.single().symbol)
    }

    private fun sampleActivity(
        symbol: String,
        score: Int,
        status: ActivityStatus,
        regime: MarketRegime,
    ): CoinMarketActivity = CoinMarketActivity(
        symbol = symbol,
        tf = "15m",
        lastPrice = 100.0,
        quoteVolume24h = 25_000_000.0,
        dp = 2,
        score = score,
        atrPct = if (status == ActivityStatus.SLOW_MARKET) 0.10 else 0.95,
        atrBaselinePct = 0.65,
        atrExpansionRatio = if (status == ActivityStatus.SLOW_MARKET) 0.70 else 1.46,
        rvol = if (status == ActivityStatus.SLOW_MARKET) 0.45 else 2.15,
        momentumPct = if (status == ActivityStatus.SLOW_MARKET) 0.08 else -2.80,
        momentumAccelPct = if (status == ActivityStatus.SLOW_MARKET) -0.05 else 0.75,
        adx = if (regime == MarketRegime.RANGING) 14.0 else 30.0,
        plusDi = 14.0,
        minusDi = 28.0,
        volumeAccelRatio = if (status == ActivityStatus.SLOW_MARKET) 0.65 else 1.55,
        regime = regime,
        status = status,
        reason = "Test activity profile",
        atrComponentScore = score.toDouble(),
        rvolComponentScore = score.toDouble(),
        momentumComponentScore = score.toDouble(),
        adxComponentScore = score.toDouble(),
        volAccelComponentScore = score.toDouble(),
        updatedAtMs = 1_700_000_900_000L,
    )

    private fun sampleSetup(
        symbol: String,
        side: SetupSide,
        entry: Double,
        sl: Double,
        tp: Double,
        liqSl: Double? = null,
        liqTp: Double? = null,
    ): TradeSetup = TradeSetup(
        id = OsflEngine.setupId(symbol, "15m", side, 1_700_000_000_000L),
        symbol = symbol,
        tf = "15m",
        side = side,
        grade = SetupGrade.A_PLUS,
        sweepIndex = 10,
        sweepTime = 1_700_000_000_000L,
        poolIndex = 5,
        keyLevel = sl,
        eq = entry,
        rangeLow = kotlin.math.min(sl, tp),
        rangeHigh = kotlin.math.max(sl, tp),
        rangeFrom = 4,
        macro = MacroWindow("nyam2", "9:50–10:10", 590, 610, "NY AM", primary = true),
        ifvg = null,
        breaker = null,
        smt = true,
        status = SetupStatus.ACTIVE,
        entry = entry,
        sl = sl,
        tp = tp,
        entryIndex = 12,
        entryTime = 1_700_000_900_000L,
        vol = 20_000_000.0,
        dp = 2,
        isSample = false,
        liqSl = liqSl,
        liqTp = liqTp,
    )
}
