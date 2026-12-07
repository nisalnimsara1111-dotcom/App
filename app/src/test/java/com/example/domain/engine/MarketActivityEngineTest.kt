package com.example.domain.engine

import com.example.domain.model.ActivityStatus
import com.example.domain.model.Candle
import com.example.domain.model.MarketRegime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class MarketActivityEngineTest {

    @Test
    fun `analyze ignores unclosed live candle and requires minimum closed history`() {
        val shortSeries = List(35) { i ->
            Candle(t = i * 900_000L, o = 100.0, h = 101.0, l = 99.0, c = 100.5, v = 10_000.0, closed = true)
        }
        assertNull(MarketActivityEngine.analyze("BTCUSDT", "15m", shortSeries))

        val base = buildCalmCandles(50, basePrice = 100.0, barStep = 0.02, wickPct = 0.0005, baseVol = 1_000_000.0)
        val withoutOpen = MarketActivityEngine.analyze("BTCUSDT", "15m", base)!!
        val withMassiveUnclosedCandle = base + Candle(
            t = 50 * 900_000L,
            o = 100.0,
            h = 125.0,
            l = 95.0,
            c = 122.0,
            v = 90_000_000.0,
            closed = false,
        )
        val analyzedWithOpen = MarketActivityEngine.analyze("BTCUSDT", "15m", withMassiveUnclosedCandle)!!

        assertEquals(withoutOpen.score, analyzedWithOpen.score)
        assertEquals(withoutOpen.atrPct, analyzedWithOpen.atrPct, 1e-9)
        assertEquals(withoutOpen.rvol, analyzedWithOpen.rvol, 1e-9)
        assertEquals(withoutOpen.momentumPct, analyzedWithOpen.momentumPct, 1e-9)
        assertEquals(withoutOpen.adx, analyzedWithOpen.adx, 1e-9)
    }

    @Test
    fun `extremely low volatility slow coin is classified LOW_VOLATILITY and SLOW_MARKET`() {
        val deadCandles = buildCalmCandles(
            count = 60,
            basePrice = 100.0,
            barStep = 0.002,
            wickPct = 0.0004,
            baseVol = 1_000_000.0,
            tailVolFactor = 0.45,
        )

        val result = MarketActivityEngine.analyze("DEADUSDT", "15m", deadCandles)
        assertNotNull(result)
        result!!

        assertEquals(MarketRegime.LOW_VOLATILITY, result.regime)
        assertEquals(ActivityStatus.SLOW_MARKET, result.status)
        assertTrue(result.atrPct < 0.16)
        assertTrue(result.score < 40)
        assertTrue(result.reason.contains("ATR", ignoreCase = true))
        assertTrue(result.reason.contains("inactive penalty", ignoreCase = true))
    }

    @Test
    fun `volatility expansion with RVOL spike and accelerating momentum scores Highly Active or Momentum Increasing`() {
        val candles = buildCalmCandles(
            count = 50,
            basePrice = 100.0,
            barStep = 0.05,
            wickPct = 0.0035,
            baseVol = 1_000_000.0,
        ).toMutableList()

        // Add accelerating breakout expansion over the final 8 closed bars
        var px = candles.last().c
        val moves = listOf(0.4, 0.7, 1.1, 1.5, 2.0, 2.6, 3.2, 4.1)
        val vols = listOf(1.2, 1.35, 1.6, 1.9, 2.2, 2.7, 3.1, 3.8)
        for (k in moves.indices) {
            val open = px
            val close = open + moves[k]
            val high = close + 0.55
            val low = open - 0.25
            candles.add(
                Candle(
                    t = (50 + k) * 900_000L,
                    o = open,
                    h = high,
                    l = low,
                    c = close,
                    v = 1_000_000.0 * vols[k],
                    closed = true,
                ),
            )
            px = close
        }

        val active = MarketActivityEngine.analyze("SOLUSDT", "15m", candles)!!
        assertTrue(active.rvol >= 2.0)
        assertTrue(active.atrExpansionRatio > 1.2)
        assertTrue(active.momentumPct > 8.0)
        assertTrue(active.momentumAccelPct > 0.0)
        assertTrue(active.volumeAccelRatio > 1.3)
        assertTrue(active.score >= 76)
        assertTrue(
            active.status == ActivityStatus.HIGHLY_ACTIVE ||
                active.status == ActivityStatus.MOMENTUM_INCREASING,
        )
        assertTrue(
            active.regime == MarketRegime.VOLATILITY_EXPANSION ||
                active.regime == MarketRegime.HIGH_VOLATILITY,
        )
    }

    @Test
    fun `ADX identifies strong trending vs ranging without rejecting active ranging markets`() {
        // Clean steady uptrend -> high ADX(14) >= 25
        val trending = List(60) { i ->
            val o = 100.0 + i * 0.65
            val c = o + 0.55
            Candle(
                t = i * 900_000L,
                o = o,
                h = c + 0.20,
                l = o - 0.10,
                c = c,
                v = 1_200_000.0,
                closed = true,
            )
        }
        val trendRes = MarketActivityEngine.analyze("TRENDUSDT", "15m", trending)!!
        assertTrue("Expected ADX >= 25 but was ${trendRes.adx}", trendRes.adx >= 25.0)
        assertEquals(MarketRegime.STRONG_TRENDING, trendRes.regime)

        // Active oscillating range with healthy volume & ATR% -> low ADX (< 18) but NOT rejected to slow
        val ranging = List(60) { i ->
            val wave = sin(i * 0.9) * 1.15
            val prevWave = sin((i - 1) * 0.9) * 1.15
            val o = 100.0 + prevWave
            val c = 100.0 + wave
            val hi = maxOf(o, c) + 0.35
            val lo = minOf(o, c) - 0.35
            Candle(
                t = i * 900_000L,
                o = o,
                h = hi,
                l = lo,
                c = c,
                v = if (i >= 57) 1_900_000.0 else 1_200_000.0,
                closed = true,
            )
        }
        val rangeRes = MarketActivityEngine.analyze("RANGEUSDT", "15m", ranging)!!
        assertTrue("Expected ADX < 18 but was ${rangeRes.adx}", rangeRes.adx < 18.0)
        assertTrue(rangeRes.adxComponentScore >= 25.0)
        assertTrue(rangeRes.score >= 45)
        assertTrue(rangeRes.status != ActivityStatus.SLOW_MARKET)
    }

    @Test
    fun `ranking prioritizes active coins over slow coins and never selects by volume alone`() {
        val activeTickerScore = MarketActivityEngine.preRankTickerScore(
            quoteVolume24h = 25_000_000.0,
            highPrice = 112.0,
            lowPrice = 100.0,
            lastPrice = 110.0,
            absPriceChangePct = 7.5,
            tradeCount = 240_000L,
        )
        val sleepyHighVolTickerScore = MarketActivityEngine.preRankTickerScore(
            quoteVolume24h = 120_000_000.0,
            highPrice = 100.4,
            lowPrice = 99.8,
            lastPrice = 100.1,
            absPriceChangePct = 0.2,
            tradeCount = 18_000L,
        )
        assertTrue(activeTickerScore > sleepyHighVolTickerScore)

        val slow = MarketActivityEngine.analyze(
            symbol = "SLOWUSDT",
            tf = "15m",
            candles = buildCalmCandles(60, 100.0, 0.001, 0.0004, 5_000_000.0, tailVolFactor = 0.5),
            quoteVolume24h = 90_000_000.0,
        )!!
        val active = MarketActivityEngine.analyze(
            symbol = "ACTVUSDT",
            tf = "15m",
            candles = buildCalmCandles(52, 100.0, 0.05, 0.004, 1_000_000.0) + List(8) { idx ->
                val base = 103.0 + idx * 1.4
                Candle(
                    t = (52 + idx) * 900_000L,
                    o = base,
                    h = base + 1.8,
                    l = base - 0.3,
                    c = base + 1.4,
                    v = 2_400_000.0 + idx * 250_000.0,
                    closed = true,
                )
            },
            quoteVolume24h = 15_000_000.0,
        )!!

        val ranked = MarketActivityEngine.rankActivities(listOf(slow, active))
        assertEquals(listOf("ACTVUSDT", "SLOWUSDT"), ranked.map { it.symbol })
    }

    private fun buildCalmCandles(
        count: Int,
        basePrice: Double,
        barStep: Double,
        wickPct: Double,
        baseVol: Double,
        tailVolFactor: Double = 1.0,
    ): List<Candle> = List(count) { i ->
        val o = basePrice + i * barStep
        val c = o + barStep * 0.5
        val wick = basePrice * wickPct
        val v = if (i >= count - 4) baseVol * tailVolFactor else baseVol
        Candle(
            t = i * 900_000L,
            o = o,
            h = maxOf(o, c) + wick,
            l = minOf(o, c) - wick,
            c = c,
            v = v,
            closed = true,
        )
    }
}
