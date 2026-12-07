package com.example.domain.engine

import com.example.domain.model.ActivityStatus
import com.example.domain.model.Candle
import com.example.domain.model.CoinMarketActivity
import com.example.domain.model.MarketRegime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Advanced Market Activity Detection & Regime Filter.
 * Evaluates closed candles exclusively so signals and rankings never flicker on unfinished bars.
 * Purely additive selection/ranking layer: does not alter OSFL entry/exit/SL/TP/confirmation rules.
 */
object MarketActivityEngine {

    const val MIN_CLOSED_CANDLES = 36
    private const val ATR_PERIOD = 14
    private const val ADX_PERIOD = 14
    private const val RVOL_LOOKBACK = 20

    private const val WEIGHT_ATR_EXPANSION = 0.25
    private const val WEIGHT_RVOL = 0.25
    private const val WEIGHT_MOMENTUM = 0.25
    private const val WEIGHT_ADX = 0.15
    private const val WEIGHT_VOL_ACCEL = 0.10

    fun tfVolatilityScale(tf: String): Double = when (tf) {
        "5m" -> 0.58
        "15m" -> 1.00
        "30m" -> 1.32
        "1h" -> 1.75
        "2h" -> 2.30
        else -> 1.00
    }

    /**
     * Composite 24h ticker activity score used before kline fetches so coin pre-selection
     * never ranks by volume alone.
     */
    fun preRankTickerScore(
        quoteVolume24h: Double,
        highPrice: Double,
        lowPrice: Double,
        lastPrice: Double,
        absPriceChangePct: Double,
        tradeCount: Long,
    ): Double {
        val rangePct = if (lastPrice > 0.0 && highPrice >= lowPrice) {
            ((highPrice - lowPrice) / lastPrice) * 100.0
        } else {
            0.0
        }
        val rangeComponent = ((rangePct / 12.0) * 100.0).coerceIn(0.0, 100.0)
        val moveComponent = ((absPriceChangePct / 8.0) * 100.0).coerceIn(0.0, 100.0)
        val countComponent = if (tradeCount > 0L) {
            ((ln(tradeCount.toDouble() + 1.0) / ln(600_000.0)) * 100.0).coerceIn(0.0, 100.0)
        } else {
            35.0
        }
        val logVolComponent = if (quoteVolume24h > 0.0) {
            ((ln(quoteVolume24h + 1.0) / ln(2_000_000_000.0)) * 100.0).coerceIn(0.0, 100.0)
        } else {
            0.0
        }
        // Volatility + price movement + participation count carry 80%; volume itself only 20%
        return rangeComponent * 0.35 + moveComponent * 0.25 + countComponent * 0.20 + logVolComponent * 0.20
    }

    fun analyze(
        symbol: String,
        tf: String,
        candles: List<Candle>,
        quoteVolume24h: Double = 0.0,
        dp: Int = 2,
        nowMs: Long = System.currentTimeMillis(),
    ): CoinMarketActivity? {
        val closed = candles.filter { it.closed }
        if (closed.size < MIN_CLOSED_CANDLES) return null

        val n = closed.size
        val lastIdx = n - 1
        val lastBar = closed[lastIdx]
        val lastClose = lastBar.c
        if (!lastClose.isFinite() || lastClose <= 0.0) return null

        val tfScale = tfVolatilityScale(tf)

        // 1. ATR(14) & ADX(14) on closed candles using Wilder smoothing
        val tr = DoubleArray(n)
        val plusDm = DoubleArray(n)
        val minusDm = DoubleArray(n)
        for (i in 1 until n) {
            val cur = closed[i]
            val prev = closed[i - 1]
            tr[i] = max(cur.h - cur.l, max(abs(cur.h - prev.c), abs(cur.l - prev.c)))
            val upMove = cur.h - prev.h
            val downMove = prev.l - cur.l
            plusDm[i] = if (upMove > downMove && upMove > 0.0) upMove else 0.0
            minusDm[i] = if (downMove > upMove && downMove > 0.0) downMove else 0.0
        }

        var smTr = 0.0
        var smPlus = 0.0
        var smMinus = 0.0
        for (i in 1..ATR_PERIOD) {
            smTr += tr[i]
            smPlus += plusDm[i]
            smMinus += minusDm[i]
        }

        val atrSeries = DoubleArray(n)
        val dxSeries = DoubleArray(n)
        var latestPlusDi = 0.0
        var latestMinusDi = 0.0

        atrSeries[ATR_PERIOD] = smTr / ATR_PERIOD.toDouble()
        run {
            val pdi = if (smTr > 1e-12) (100.0 * smPlus / smTr) else 0.0
            val mdi = if (smTr > 1e-12) (100.0 * smMinus / smTr) else 0.0
            dxSeries[ATR_PERIOD] = if (pdi + mdi > 1e-12) (100.0 * abs(pdi - mdi) / (pdi + mdi)) else 0.0
            latestPlusDi = pdi
            latestMinusDi = mdi
        }

        for (i in (ATR_PERIOD + 1) until n) {
            smTr = smTr - (smTr / ATR_PERIOD.toDouble()) + tr[i]
            smPlus = smPlus - (smPlus / ATR_PERIOD.toDouble()) + plusDm[i]
            smMinus = smMinus - (smMinus / ATR_PERIOD.toDouble()) + minusDm[i]
            atrSeries[i] = smTr / ATR_PERIOD.toDouble()
            val pdi = if (smTr > 1e-12) (100.0 * smPlus / smTr) else 0.0
            val mdi = if (smTr > 1e-12) (100.0 * smMinus / smTr) else 0.0
            dxSeries[i] = if (pdi + mdi > 1e-12) (100.0 * abs(pdi - mdi) / (pdi + mdi)) else 0.0
            latestPlusDi = pdi
            latestMinusDi = mdi
        }

        val adxInitEnd = (ATR_PERIOD + ADX_PERIOD - 1).coerceAtMost(lastIdx)
        var adx = 0.0
        if (adxInitEnd > ATR_PERIOD) {
            var sumDx = 0.0
            var countDx = 0
            for (i in ATR_PERIOD..adxInitEnd) {
                sumDx += dxSeries[i]
                countDx++
            }
            adx = if (countDx > 0) sumDx / countDx else 0.0
            for (i in (adxInitEnd + 1) until n) {
                adx = ((adx * (ADX_PERIOD - 1)) + dxSeries[i]) / ADX_PERIOD.toDouble()
            }
        }

        val currentAtr = atrSeries[lastIdx]
        val atrPct = ((currentAtr / lastClose) * 100.0).coerceAtLeast(0.0)
        val normAtrPct = atrPct / tfScale

        val baselineStart = (lastIdx - RVOL_LOOKBACK).coerceAtLeast(ATR_PERIOD)
        var baselineSum = 0.0
        var baselineCount = 0
        for (i in baselineStart until lastIdx) {
            val c = closed[i].c
            if (c > 0.0 && atrSeries[i] > 0.0) {
                baselineSum += (atrSeries[i] / c) * 100.0
                baselineCount++
            }
        }
        val atrBaselinePct = if (baselineCount > 0) baselineSum / baselineCount else atrPct
        val atrExpansionRatio = if (atrBaselinePct > 1e-9) atrPct / atrBaselinePct else 1.0

        // 2. Relative Volume (RVOL vs prior 20 closed candles) + Volume Acceleration
        var prev20VolSum = 0.0
        for (i in (lastIdx - RVOL_LOOKBACK) until lastIdx) {
            prev20VolSum += closed[i].v.coerceAtLeast(0.0)
        }
        val avgVol20 = prev20VolSum / RVOL_LOOKBACK.toDouble()
        val rvol = if (avgVol20 > 1e-9) (lastBar.v.coerceAtLeast(0.0) / avgVol20) else 1.0

        val recent3Vol = (closed[lastIdx].v + closed[lastIdx - 1].v + closed[lastIdx - 2].v).coerceAtLeast(0.0) / 3.0
        var prior7VolSum = 0.0
        for (i in (lastIdx - 9)..(lastIdx - 3)) {
            prior7VolSum += closed[i].v.coerceAtLeast(0.0)
        }
        val prior7VolAvg = prior7VolSum / 7.0
        val volumeAccelRatio = if (prior7VolAvg > 1e-9) recent3Vol / prior7VolAvg else 1.0
        val volSteppingUp = lastBar.v > closed[lastIdx - 1].v && closed[lastIdx - 1].v > closed[lastIdx - 2].v

        // 3. Momentum Detection (5-bar ROC, 10-bar ROC & 3-bar acceleration)
        val c5Ago = closed[lastIdx - 5].c
        val c3Ago = closed[lastIdx - 3].c
        val c6Ago = closed[lastIdx - 6].c
        val c10Ago = closed[lastIdx - 10].c

        val roc5 = if (c5Ago > 0.0) ((lastClose - c5Ago) / c5Ago) * 100.0 else 0.0
        val roc10 = if (c10Ago > 0.0) ((lastClose - c10Ago) / c10Ago) * 100.0 else 0.0
        val roc3Recent = if (c3Ago > 0.0) ((lastClose - c3Ago) / c3Ago) * 100.0 else 0.0
        val roc3Prior = if (c6Ago > 0.0) ((c3Ago - c6Ago) / c6Ago) * 100.0 else 0.0

        val momentumPct = roc5
        val alignedImpulse = roc3Recent * roc3Prior > 0.0
        val rawAccel = abs(roc3Recent) - abs(roc3Prior)
        val momentumAccelPct = if (alignedImpulse && rawAccel > 0.0) rawAccel * 1.15 else rawAccel

        // 4. Component Sub-Scores (0..100 each)
        val extremelyLowVol = normAtrPct < 0.16 || (normAtrPct < 0.25 && atrExpansionRatio < 0.84)
        val atrExpSub = linearScale(atrExpansionRatio, minVal = 0.65, maxVal = 1.70)
        val atrLevelSub = linearScale(normAtrPct, minVal = 0.12, maxVal = 1.05)
        var atrComponentScore = atrExpSub * 0.68 + atrLevelSub * 0.32
        if (extremelyLowVol) {
            atrComponentScore = min(atrComponentScore, 24.0)
        }

        val rvolComponentScore = when {
            rvol <= 0.4 -> rvol / 0.4 * 10.0
            rvol <= 1.0 -> 10.0 + ((rvol - 0.4) / 0.6) * 32.0
            rvol <= 2.5 -> 42.0 + ((rvol - 1.0) / 1.5) * 52.0
            else -> 94.0 + (((rvol - 2.5) / 1.5) * 6.0).coerceIn(0.0, 6.0)
        }.coerceIn(0.0, 100.0)

        val normMom = abs(roc5) / tfScale
        val normMom10 = abs(roc10) / tfScale
        val momMagScore = linearScale(max(normMom, normMom10 * 0.65), minVal = 0.15, maxVal = 2.60)
        val momAccelBonus = (linearScale(momentumAccelPct / tfScale, minVal = -0.35, maxVal = 0.90) - 35.0) * 0.35
        val weakMomentum = normMom < 0.28 && (abs(roc3Recent) / tfScale) < 0.20
        var momentumComponentScore = (momMagScore + momAccelBonus).coerceIn(0.0, 100.0)
        if (weakMomentum) {
            momentumComponentScore = min(momentumComponentScore, 22.0)
        }

        // ADX(14): reward trending strength without auto-rejecting ranging markets
        val adxComponentScore = when {
            adx >= 40.0 -> 96.0 + ((adx - 40.0) / 20.0 * 4.0).coerceIn(0.0, 4.0)
            adx >= 25.0 -> 72.0 + ((adx - 25.0) / 15.0) * 24.0
            adx >= 18.0 -> 50.0 + ((adx - 18.0) / 7.0) * 22.0
            else -> 26.0 + (adx / 18.0) * 24.0
        }.coerceIn(0.0, 100.0)

        val volAccelBase = when {
            volumeAccelRatio <= 0.6 -> (volumeAccelRatio / 0.6) * 15.0
            volumeAccelRatio <= 1.0 -> 15.0 + ((volumeAccelRatio - 0.6) / 0.4) * 30.0
            volumeAccelRatio <= 2.2 -> 45.0 + ((volumeAccelRatio - 1.0) / 1.2) * 50.0
            else -> 95.0
        }
        val volAccelComponentScore = (volAccelBase + if (volSteppingUp) 8.0 else 0.0).coerceIn(0.0, 100.0)

        // 5. Market Regime Classification (all 6 required regimes)
        val regime = when {
            extremelyLowVol -> MarketRegime.LOW_VOLATILITY
            atrExpansionRatio >= 1.22 && (rvol >= 1.18 || volumeAccelRatio >= 1.18) -> MarketRegime.VOLATILITY_EXPANSION
            normAtrPct >= 1.15 || (atrExpansionRatio >= 1.15 && normAtrPct >= 0.72) -> MarketRegime.HIGH_VOLATILITY
            adx >= 25.0 -> MarketRegime.STRONG_TRENDING
            adx >= 18.0 -> MarketRegime.WEAK_TRENDING
            else -> MarketRegime.RANGING
        }

        // 6. Weighted Score (25% / 25% / 25% / 15% / 10%) + Inactive Penalties
        val rawWeighted = atrComponentScore * WEIGHT_ATR_EXPANSION +
            rvolComponentScore * WEIGHT_RVOL +
            momentumComponentScore * WEIGHT_MOMENTUM +
            adxComponentScore * WEIGHT_ADX +
            volAccelComponentScore * WEIGHT_VOL_ACCEL

        var penalty = 0.0
        if (extremelyLowVol) penalty += 14.0
        if (weakMomentum) penalty += 10.0
        if (rvol < 0.60 && volumeAccelRatio < 0.85) penalty += 6.0

        val finalScore = (rawWeighted - penalty).roundToInt().coerceIn(0, 100)

        // 7. Activity Status Label
        val isMomentumSurge = (momentumAccelPct / tfScale >= 0.12 && abs(roc3Recent) / tfScale >= 0.45) ||
            (regime == MarketRegime.VOLATILITY_EXPANSION && rvol >= 1.25 && momentumAccelPct > 0.0) ||
            (volumeAccelRatio >= 1.35 && momentumAccelPct > 0.0 && normMom >= 0.55)

        val status = when {
            extremelyLowVol && finalScore < 48 -> ActivityStatus.SLOW_MARKET
            finalScore >= 76 -> ActivityStatus.HIGHLY_ACTIVE
            finalScore >= 60 && isMomentumSurge -> ActivityStatus.MOMENTUM_INCREASING
            finalScore >= 56 -> ActivityStatus.ACTIVE
            finalScore >= 40 -> ActivityStatus.MODERATE
            else -> ActivityStatus.SLOW_MARKET
        }

        // 8. Clear Human-Readable Reason Behind Score
        val reason = buildReason(
            regime = regime,
            atrPct = atrPct,
            atrExpansionRatio = atrExpansionRatio,
            rvol = rvol,
            momentumPct = momentumPct,
            momentumAccelPct = momentumAccelPct,
            adx = adx,
            volumeAccelRatio = volumeAccelRatio,
            extremelyLowVol = extremelyLowVol,
            weakMomentum = weakMomentum,
            tfScale = tfScale,
        )

        return CoinMarketActivity(
            symbol = symbol,
            tf = tf,
            lastPrice = lastClose,
            quoteVolume24h = quoteVolume24h,
            dp = dp,
            score = finalScore,
            atrPct = atrPct,
            atrBaselinePct = atrBaselinePct,
            atrExpansionRatio = atrExpansionRatio,
            rvol = rvol,
            momentumPct = momentumPct,
            momentumAccelPct = momentumAccelPct,
            adx = adx,
            plusDi = latestPlusDi,
            minusDi = latestMinusDi,
            volumeAccelRatio = volumeAccelRatio,
            regime = regime,
            status = status,
            reason = reason,
            atrComponentScore = atrComponentScore,
            rvolComponentScore = rvolComponentScore,
            momentumComponentScore = momentumComponentScore,
            adxComponentScore = adxComponentScore,
            volAccelComponentScore = volAccelComponentScore,
            updatedAtMs = nowMs,
        )
    }

    fun rankActivities(activities: List<CoinMarketActivity>): List<CoinMarketActivity> =
        activities.sortedWith(
            compareByDescending<CoinMarketActivity> { it.score }
                .thenByDescending { it.rvol }
                .thenByDescending { abs(it.momentumPct) },
        )

    private fun linearScale(value: Double, minVal: Double, maxVal: Double): Double {
        if (maxVal <= minVal) return 0.0
        return (((value - minVal) / (maxVal - minVal)) * 100.0).coerceIn(0.0, 100.0)
    }

    private fun buildReason(
        regime: MarketRegime,
        atrPct: Double,
        atrExpansionRatio: Double,
        rvol: Double,
        momentumPct: Double,
        momentumAccelPct: Double,
        adx: Double,
        volumeAccelRatio: Double,
        extremelyLowVol: Boolean,
        weakMomentum: Boolean,
        tfScale: Double,
    ): String {
        val parts = ArrayList<String>(4)
        when {
            extremelyLowVol ->
                parts.add("Compressed ATR ${fmt1(atrPct)}% (inactive penalty)")
            atrExpansionRatio >= 1.22 ->
                parts.add("ATR expanding ${fmt2(atrExpansionRatio)}x (${fmt1(atrPct)}%)")
            else ->
                parts.add("ATR ${fmt1(atrPct)}% (${fmt2(atrExpansionRatio)}x base)")
        }

        when {
            rvol >= 1.5 -> parts.add("RVOL spike ${fmt2(rvol)}x")
            rvol < 0.7 -> parts.add("Thin RVOL ${fmt2(rvol)}x")
            else -> parts.add("RVOL ${fmt2(rvol)}x")
        }

        val signedMom = String.format(Locale.US, "%+.2f%%", momentumPct)
        when {
            weakMomentum -> parts.add("Weak momentum $signedMom")
            momentumAccelPct / tfScale >= 0.12 -> parts.add("Accelerating $signedMom")
            else -> parts.add("Mom $signedMom")
        }

        when {
            adx >= 25.0 -> parts.add("ADX ${adx.roundToInt()} trend")
            adx >= 18.0 -> parts.add("ADX ${adx.roundToInt()} building")
            else -> parts.add("ADX ${adx.roundToInt()} range")
        }

        if (volumeAccelRatio >= 1.35) {
            parts.add("Vol accel ${fmt2(volumeAccelRatio)}x")
        } else if (regime == MarketRegime.HIGH_VOLATILITY) {
            parts.add("High vol")
        }

        return parts.joinToString(" · ")
    }

    private fun fmt1(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
