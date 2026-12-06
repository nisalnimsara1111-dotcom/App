package com.example.domain.engine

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
}
