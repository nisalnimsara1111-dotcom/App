package com.example.domain.engine

import com.example.domain.model.Candle
import com.example.domain.model.FindSetupsOptions
import com.example.domain.model.MacroStatus
import com.example.domain.model.SetupGrade
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.SymbolCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OsflEngineTest {

    @Test
    fun `buildModelMap produces one short A+ setup matching osfl html`() {
        val candles = OsflEngine.buildModelMap()
        assertEquals(62, candles.size)

        val setups = OsflEngine.findSetups(
            candles = candles,
            tf = "15m",
            refCandles = null,
            opt = FindSetupsOptions(weekdaysOnly = true, macroOnly = true),
            symbol = "MODEL",
            vol = 0.0,
            dp = 2,
            isSample = true,
        )

        val shortSetups = setups.filter { it.side == SetupSide.SHORT }
        assertEquals(1, shortSetups.size)
        assertEquals(1, setups.size)

        val setup = shortSetups.single()
        assertEquals(SetupSide.SHORT, setup.side)
        assertEquals(SetupGrade.A_PLUS, setup.grade)
        assertEquals("0950", setup.macro.id)
        assertEquals("9:50–10:10", setup.macro.label)
        assertEquals(50, setup.sweepIndex)
        assertNotNull(setup.ifvg)
        assertNotNull(setup.breaker)
        assertEquals(SetupStatus.ACTIVE, setup.status)
        assertEquals(127.0, setup.sl, 0.0001)
        assertEquals(127.0, setup.liqSl ?: -1.0, 0.0001)
        assertEquals(114.0, setup.liqTp ?: -1.0, 0.0001)
        assertEquals(42, setup.liqTpIndex)
    }

    @Test
    fun `nyOffset handles EST and EDT transitions accurately`() {
        val winterMs = Instant.parse("2026-12-02T14:50:00Z").toEpochMilli()
        assertEquals(-5L * 3600_000L, OsflEngine.nyOffset(winterMs))

        val summerMs = Instant.parse("2026-07-15T14:50:00Z").toEpochMilli()
        assertEquals(-4L * 3600_000L, OsflEngine.nyOffset(summerMs))
    }

    @Test
    fun `candleMacroList and nextMacro identify primary NY macro windows`() {
        // 2026-12-02 14:50 UTC = 09:50 EST (Wednesday, primary AM macro 9:50-10:10)
        val macroOpen = Instant.parse("2026-12-02T14:50:00Z").toEpochMilli()
        val macros = OsflEngine.candleMacroList(macroOpen, OsflEngine.TF_MS.getValue("15m"))
        assertEquals(listOf("0950"), macros.map { it.id })

        val status = OsflEngine.nextMacro(macroOpen + 5 * 60_000L)
        assertTrue(status is MacroStatus.Live)
        val live = status as MacroStatus.Live
        assertEquals("0950", live.macro.id)
        assertEquals(15, live.minsLeft)
    }

    @Test
    fun `nextMacroWakeEpochMs wakes 5 minutes before macro start`() {
        // 09:30 EST -> should wake at 09:45 EST (5 min before 09:50)
        val at0930Est = Instant.parse("2026-12-02T14:30:00Z").toEpochMilli()
        assertFalse(OsflEngine.isMacroWindowActiveOrImminent(at0930Est, weekdaysOnly = true, leadMinutes = 5))
        val wakeMs = OsflEngine.nextMacroWakeEpochMs(at0930Est, weekdaysOnly = true, leadMinutes = 5)
        assertEquals(Instant.parse("2026-12-02T14:45:00Z").toEpochMilli(), wakeMs)

        // 09:46 EST -> already inside 5-min pre-macro lead-in
        val at0946Est = Instant.parse("2026-12-02T14:46:00Z").toEpochMilli()
        assertTrue(OsflEngine.isMacroWindowActiveOrImminent(at0946Est, weekdaysOnly = true, leadMinutes = 5))
        assertNull(OsflEngine.nextMacroWakeEpochMs(at0946Est, weekdaysOnly = true, leadMinutes = 5))
    }

    @Test
    fun `rejectReason filters stocks indices stables premarket and levered tokens`() {
        assertEquals("", OsflEngine.rejectReason(SymbolCandidate("SOLUSDT", "TRADING", "PERPETUAL", "USDT", "SOL")))
        assertEquals("not-trading", OsflEngine.rejectReason(SymbolCandidate("SOLUSDT", "SETTLING", "PERPETUAL", "USDT", "SOL")))
        assertEquals("not-perp", OsflEngine.rejectReason(SymbolCandidate("SOLUSDT", "TRADING", "CURRENT_QUARTER", "USDT", "SOL")))
        assertEquals("not-usdt", OsflEngine.rejectReason(SymbolCandidate("SOLUSDC", "TRADING", "PERPETUAL", "USDC", "SOL")))
        assertEquals("excluded-base", OsflEngine.rejectReason(SymbolCandidate("NVDAUSDT", "TRADING", "PERPETUAL", "USDT", "NVDA")))
        assertEquals("excluded-base", OsflEngine.rejectReason(SymbolCandidate("SPXUSDT", "TRADING", "PERPETUAL", "USDT", "SPX")))
        assertEquals("excluded-base", OsflEngine.rejectReason(SymbolCandidate("USDCUSDT", "TRADING", "PERPETUAL", "USDT", "USDC")))
        assertEquals("stock-or-premarket", OsflEngine.rejectReason(SymbolCandidate("TESTUSDT", "TRADING", "PERPETUAL", "USDT", "TEST", preMarket = true)))
        assertEquals("levered", OsflEngine.rejectReason(SymbolCandidate("BTCUPUSDT", "TRADING", "PERPETUAL", "USDT", "BTCUP")))
    }

    @Test
    fun `parseVol and formatAlertBody match specification`() {
        assertEquals(2_000_000.0, OsflEngine.parseVol("2M"), 0.01)
        assertEquals(500_000.0, OsflEngine.parseVol("500K"), 0.01)
        assertEquals(1_500_000_000.0, OsflEngine.parseVol("1.5B"), 0.01)
        assertEquals(2_000_000.0, OsflEngine.parseVol("invalid"), 0.01)

        val (sample, _) = OsflEngine.buildSampleSetup()
        val formatted = OsflEngine.formatAlertBody(sample)
        assertTrue(formatted.startsWith("A+ SHORT MODEL 15m · entry "))
        assertTrue(formatted.contains("· stop 127.00 · 2R "))
        assertTrue(formatted.endsWith("· macro 9:50–10:10"))
    }

    @Test
    fun `resolvePreviousLiquiditySl and resolvePreviousLiquidityTp anchor to prior protected swings`() {
        val pivots = OsflEngine.Pivots(
            highs = listOf(
                OsflEngine.Pivot(i = 15, price = 112.0), // prior protected BSL high for SHORT
                OsflEngine.Pivot(i = 30, price = 109.5), // swept BSL pool
            ),
            lows = listOf(
                OsflEngine.Pivot(i = 12, price = 94.0),  // deeper protected SSL low for LONG
                OsflEngine.Pivot(i = 22, price = 101.0), // opposing SSL pool >= 1R for SHORT
            ),
        )
        val dummyCandles = List(45) { idx ->
            Candle(t = idx * 900_000L, o = 105.0, h = 107.0, l = 103.0, c = 105.0, v = 1000.0, closed = true)
        }

        val shortSl = OsflEngine.resolvePreviousLiquiditySl(
            side = SetupSide.SHORT,
            pivots = pivots,
            pool = pivots.highs[1],
            sweepIndex = 40,
            entry = 106.0,
            baseSl = 110.0,
            atrVal = 2.0,
        )
        assertEquals(15, shortSl.i)
        assertEquals(112.0, shortSl.price, 1e-6)

        val shortTp = OsflEngine.resolvePreviousLiquidityTp(
            side = SetupSide.SHORT,
            candles = dummyCandles,
            pivots = pivots,
            sweepIndex = 40,
            entry = 107.5,
            liqSl = shortSl.price, // risk = 4.5
            atrVal = 2.0,
            rangeFrom = 10,
        )
        assertEquals(22, shortTp.i)
        assertEquals(101.0, shortTp.price, 1e-6)

        val longSl = OsflEngine.resolvePreviousLiquiditySl(
            side = SetupSide.LONG,
            pivots = pivots,
            pool = pivots.lows[1],
            sweepIndex = 40,
            entry = 100.0,
            baseSl = 96.0,
            atrVal = 2.0,
        )
        assertEquals(12, longSl.i)
        assertEquals(94.0, longSl.price, 1e-6)

        val longTp = OsflEngine.resolvePreviousLiquidityTp(
            side = SetupSide.LONG,
            candles = dummyCandles,
            pivots = pivots,
            sweepIndex = 40,
            entry = 100.0,
            liqSl = longSl.price, // risk = 6.0
            atrVal = 2.0,
            rangeFrom = 10,
        )
        assertEquals(30, longTp.i)
        assertEquals(109.5, longTp.price, 1e-6)
    }

    @Test
    fun `entryNowOnly excludes aged, expired, and over-0_5R setups while keeping fresh valid-zone setups`() {
        val fullCandles = OsflEngine.buildModelMap()
        // At full 62 bars, entry was ~7 candles ago and price already ran near 2R -> must be excluded
        val expiredOrAged = OsflEngine.findSetups(
            candles = fullCandles,
            tf = "15m",
            refCandles = null,
            opt = FindSetupsOptions(weekdaysOnly = true, macroOnly = true, entryNowOnly = true),
            symbol = "TESTUSDT",
            vol = 10_000_000.0,
            dp = 2,
            isSample = false,
        )
        assertTrue(expiredOrAged.isEmpty())

        // Slice at bar 52 (53 candles): sweep at 50 confirms IFVG immediately, entry at bar 51 (candlesSinceEntry == 1)
        // Entry = 121.1, SL = 127.0 (risk = 5.9), liqTp = 114.0, 0.5R level = 118.15
        val freshWindow = fullCandles.take(53).toMutableList()
        val lastBar = freshWindow.last()
        freshWindow[freshWindow.lastIndex] = lastBar.copy(c = 119.8, l = 119.4, h = 120.5, closed = false)

        val validNow = OsflEngine.findSetups(
            candles = freshWindow,
            tf = "15m",
            refCandles = null,
            opt = FindSetupsOptions(weekdaysOnly = true, macroOnly = true, entryNowOnly = true),
            symbol = "TESTUSDT",
            vol = 10_000_000.0,
            dp = 2,
            isSample = false,
        )
        assertEquals(1, validNow.size)
        val s = validNow.single()
        assertTrue(s.inValidZone)
        assertEquals(1, s.candlesSinceEntry)
        assertTrue((s.progressR ?: 1.0) < 0.5)

        // Move live price beyond 0.5R progress (e.g. 117.5 < 118.15) -> must be excluded
        val extendedWindow = freshWindow.toMutableList()
        extendedWindow[extendedWindow.lastIndex] = lastBar.copy(c = 117.5, l = 117.2, h = 120.5, closed = false)
        val extendedRejected = OsflEngine.findSetups(
            candles = extendedWindow,
            tf = "15m",
            refCandles = null,
            opt = FindSetupsOptions(weekdaysOnly = true, macroOnly = true, entryNowOnly = true),
            symbol = "TESTUSDT",
            vol = 10_000_000.0,
            dp = 2,
            isSample = false,
        )
        assertTrue(extendedRejected.isEmpty())
    }
}
