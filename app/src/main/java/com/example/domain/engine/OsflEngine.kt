package com.example.domain.engine

import com.example.domain.model.BreakerLeg
import com.example.domain.model.Candle
import com.example.domain.model.FindSetupsOptions
import com.example.domain.model.IfvgLeg
import com.example.domain.model.MacroStatus
import com.example.domain.model.MacroWindow
import com.example.domain.model.NyFormattedTime
import com.example.domain.model.SetupGrade
import com.example.domain.model.SetupSide
import com.example.domain.model.SetupStatus
import com.example.domain.model.SymbolCandidate
import com.example.domain.model.TradeSetup
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Exact Kotlin port of the OSFL ("One Setup for Life") engine from osfl.html.
 * Preserves all constants, NY timezone calculations, ICT macro windows, pivot/FVG/breaker/SMT rules,
 * grading (A+ vs A), and synthetic model map tape.
 */
object OsflEngine {

    val TF_MS: Map<String, Long> = linkedMapOf(
        "5m" to 300_000L,
        "15m" to 900_000L,
        "30m" to 1_800_000L,
        "1h" to 3_600_000L,
        "2h" to 7_200_000L,
    )

    val TIMEFRAMES: List<String> = TF_MS.keys.toList()

    val MACROS: List<MacroWindow> = listOf(
        MacroWindow("0750", "7:50–8:10", 7 * 60 + 50, 8 * 60 + 10, "AM", primary = false),
        MacroWindow("0850", "8:50–9:10", 8 * 60 + 50, 9 * 60 + 10, "AM", primary = false),
        MacroWindow("0950", "9:50–10:10", 9 * 60 + 50, 10 * 60 + 10, "AM", primary = true),
        MacroWindow("1050", "10:50–11:10", 10 * 60 + 50, 11 * 60 + 10, "AM", primary = true),
        MacroWindow("1150", "11:50–12:10", 11 * 60 + 50, 12 * 60 + 10, "AM", primary = false),
        MacroWindow("1320", "1:20–1:40", 13 * 60 + 20, 13 * 60 + 40, "PM", primary = false),
        MacroWindow("1450", "2:50–3:10", 14 * 60 + 50, 15 * 60 + 10, "PM", primary = false),
        MacroWindow("1515", "3:15–3:45", 15 * 60 + 15, 15 * 60 + 45, "PM", primary = false),
        MacroWindow("1550", "3:50–4:10", 15 * 60 + 50, 16 * 60 + 10, "PM", primary = false),
    )

    val OFF_MACRO = MacroWindow(
        id = "off",
        label = "Off-macro",
        start = 0,
        end = 0,
        session = "Any",
        primary = false,
        off = true,
    )

    private val STOCKS = setOf(
        "AAPL", "TSLA", "NVDA", "AMZN", "META", "GOOGL", "GOOG", "MSFT", "NFLX", "COIN", "MSTR",
        "HOOD", "PLTR", "AMD", "INTC", "BABA", "NIO", "XPEV", "LI", "BIDU", "JD", "PDD", "TSM",
        "ASML", "QCOM", "CRM", "ORCL", "ADBE", "PYPL", "SQ", "SHOP", "UBER", "ABNB", "SNOW", "NET",
        "RBLX", "SNAP", "DIS", "BA", "JPM", "GS", "BAC", "V", "MA", "WMT", "COST", "NKE", "KO",
        "PEP", "MCD", "AVGO", "ARM", "SMCI", "GME", "AMC", "RIVN", "LCID", "BILI", "SBUX", "MU",
        "AMAT", "LRCX", "NOW", "INTU", "ISRG", "BKNG", "IBM", "CSCO", "TXN", "HON", "UNH", "JNJ",
        "PG", "MRK", "PFE", "ABBV", "LLY", "TMO", "ACN", "CAT", "DE", "GE", "RTX", "SPOT", "ROKU",
        "ZM", "DOCU", "CRWD", "PANW", "DASH", "SONY", "FUTU", "TIGR",
    )

    private val INDICES = setOf(
        "SPX", "NDX", "DJI", "SPY", "QQQ", "IWM", "DIA", "US30", "US500", "NAS100",
        "GER40", "UK100", "HK50", "JPN225", "VIX", "DAX",
    )

    private val STABLES = setOf(
        "USDC", "FDUSD", "TUSD", "DAI", "USDP", "USD1", "RLUSD", "USDE", "USDS", "EUR", "AEUR",
    )

    private val PRE_MARKET_REGEX = Regex("PRE[-_ ]?MARKET|PREMARKET|STOCK|EQUITY|TRADFI")
    private val LEVERED_REGEX = Regex("(UP|DOWN|BULL|BEAR)$")

    private val NY_ZONE: ZoneId = ZoneId.of("America/New_York")
    private val UTC_ZONE: ZoneId = ZoneId.of("UTC")
    private val offsetMemo = ConcurrentHashMap<Long, Long>()

    private val WEEKDAYS = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    data class Pivot(val i: Int, val price: Double)
    data class Pivots(val highs: List<Pivot>, val lows: List<Pivot>)
    data class Fvg(val mid: Int, val low: Double, val high: Double)
    data class FairValueGaps(val bull: List<Fvg>, val bear: List<Fvg>)

    fun nyOffset(utcMs: Long): Long {
        val key = Math.floorDiv(utcMs, 3_600_000L)
        return offsetMemo.getOrPut(key) {
            NY_ZONE.rules.getOffset(Instant.ofEpochMilli(utcMs)).totalSeconds * 1000L
        }
    }

    private fun nyUtcParts(utcMs: Long, off: Long): ZonedDateTime =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(utcMs + off), UTC_ZONE)

    private fun minuteOfDay(utcMs: Long, off: Long): Int {
        val dt = nyUtcParts(utcMs, off)
        return dt.hour * 60 + dt.minute
    }

    private fun jsDayOfWeek(dayOfWeek: DayOfWeek): Int =
        if (dayOfWeek == DayOfWeek.SUNDAY) 0 else dayOfWeek.value

    fun isWeekday(utcMs: Long): Boolean {
        val dt = nyUtcParts(utcMs, nyOffset(utcMs))
        val d = jsDayOfWeek(dt.dayOfWeek)
        return d in 1..5
    }

    fun fmtNY(utcMs: Long, withSec: Boolean = false): NyFormattedTime {
        val dt = nyUtcParts(utcMs, nyOffset(utcMs))
        val wd = WEEKDAYS[jsDayOfWeek(dt.dayOfWeek)]
        val mon = MONTHS[dt.monthValue - 1]
        val hh = dt.hour.toString().padStart(2, '0')
        val mm = dt.minute.toString().padStart(2, '0')
        val ss = dt.second.toString().padStart(2, '0')
        val clock = if (withSec) "$hh:$mm:$ss" else "$hh:$mm"
        val day = dt.dayOfMonth
        return NyFormattedTime(
            wd = wd,
            mon = mon,
            day = day,
            clock = clock,
            text = "$wd $mon $day $clock",
        )
    }

    fun candleMacroList(openMs: Long, durMs: Long): List<MacroWindow> {
        val off = nyOffset(openMs)
        val endMs = openMs + max(0L, durMs - 1L)
        val off2 = nyOffset(endMs)
        val offs = if (off == off2) listOf(off) else listOf(off, off2)
        val found = mutableListOf<MacroWindow>()
        val seen = HashSet<String>()
        for (o in offs) {
            val a = minuteOfDay(openMs, o)
            val b = minuteOfDay(endMs, o)
            val spans = if (b >= a) listOf(a to b) else listOf(a to 1439, 0 to b)
            for (m in MACROS) {
                if (m.id in seen) continue
                for ((s0, s1) in spans) {
                    if (s0 <= m.end - 1 && s1 >= m.start) {
                        seen.add(m.id)
                        found.add(m)
                        break
                    }
                }
            }
        }
        return found
    }

    fun nextMacro(now: Long): MacroStatus {
        val off = nyOffset(now)
        val dt = nyUtcParts(now, off)
        val mins = dt.hour * 60 + dt.minute
        val day = jsDayOfWeek(dt.dayOfWeek)
        if (day != 0 && day != 6) {
            for (m in MACROS) {
                if (mins >= m.start && mins < m.end) {
                    return MacroStatus.Live(m, minsLeft = m.end - mins)
                }
            }
            for (m in MACROS) {
                if (m.start > mins) {
                    return MacroStatus.Upcoming(m, waitMinutes = m.start - mins)
                }
            }
        }
        var add = 1
        var nd = (day + add) % 7
        while (nd == 0 || nd == 6) {
            add += 1
            nd = (day + add) % 7
        }
        val wait = (1440 - mins) + (add - 1) * 1440 + MACROS[0].start
        return MacroStatus.Upcoming(MACROS[0], waitMinutes = wait)
    }

    /**
     * Determines whether a macro window is currently live or within [leadMinutes] of starting
     * (respecting [weekdaysOnly]), and if not, returns the exact UTC epoch millis when the next
     * macro pre-wake window begins.
     */
    fun isMacroWindowActiveOrImminent(
        now: Long,
        weekdaysOnly: Boolean = true,
        leadMinutes: Int = 5,
    ): Boolean {
        val dt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), NY_ZONE)
        val day = jsDayOfWeek(dt.dayOfWeek)
        if (weekdaysOnly && (day == 0 || day == 6)) return false
        val mins = dt.hour * 60 + dt.minute
        return MACROS.any { m -> mins >= (m.start - leadMinutes) && mins < m.end }
    }

    fun nextMacroWakeEpochMs(
        now: Long,
        weekdaysOnly: Boolean = true,
        leadMinutes: Int = 5,
    ): Long? {
        if (isMacroWindowActiveOrImminent(now, weekdaysOnly, leadMinutes)) return null
        val nyNow = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), NY_ZONE)
        val today = nyNow.toLocalDate()
        for (dayOffset in 0..7) {
            val date = today.plusDays(dayOffset.toLong())
            val jsDay = jsDayOfWeek(date.dayOfWeek)
            if (weekdaysOnly && (jsDay == 0 || jsDay == 6)) continue
            for (m in MACROS) {
                val wakeMinute = m.start - leadMinutes
                val hour = wakeMinute / 60
                val minute = wakeMinute % 60
                val wakeTime = date.atTime(hour, minute).atZone(NY_ZONE)
                val wakeMs = wakeTime.toInstant().toEpochMilli()
                if (wakeMs > now) return wakeMs
            }
        }
        return now + 15 * 60_000L
    }

    fun rejectReason(s: SymbolCandidate?): String {
        if (s == null || s.status != "TRADING") return "not-trading"
        if (s.contractType != "PERPETUAL") return "not-perp"
        if (s.quoteAsset != "USDT") return "not-usdt"
        val base = s.baseAsset
        val subs = s.underlyingSubType.joinToString(" ")
        val blob = "${s.symbol} $base $subs".uppercase(Locale.US)
        if (PRE_MARKET_REGEX.containsMatchIn(blob)) return "stock-or-premarket"
        if (s.preMarket || s.isPreMarket) return "stock-or-premarket"
        if (base in STOCKS || base in INDICES || base in STABLES) return "excluded-base"
        if (LEVERED_REGEX.containsMatchIn(base)) return "levered"
        return ""
    }

    fun pivots(candles: List<Candle>, wing: Int): Pivots {
        val highs = mutableListOf<Pivot>()
        val lows = mutableListOf<Pivot>()
        for (i in wing until candles.size - wing) {
            var hi = true
            var lo = true
            for (k in 1..wing) {
                if (!(candles[i].h > candles[i - k].h && candles[i].h > candles[i + k].h)) hi = false
                if (!(candles[i].l < candles[i - k].l && candles[i].l < candles[i + k].l)) lo = false
            }
            if (hi) highs.add(Pivot(i, candles[i].h))
            if (lo) lows.add(Pivot(i, candles[i].l))
        }
        return Pivots(highs, lows)
    }

    fun fairValueGaps(candles: List<Candle>): FairValueGaps {
        val bull = mutableListOf<Fvg>()
        val bear = mutableListOf<Fvg>()
        for (i in 1 until candles.size - 1) {
            val up = candles[i + 1].l - candles[i - 1].h
            if (up > 0.0) bull.add(Fvg(mid = i, low = candles[i - 1].h, high = candles[i + 1].l))
            val dn = candles[i - 1].l - candles[i + 1].h
            if (dn > 0.0) bear.add(Fvg(mid = i, low = candles[i + 1].h, high = candles[i - 1].l))
        }
        return FairValueGaps(bull, bear)
    }

    fun atr(candles: List<Candle>, end: Int, len: Int): Double {
        var sum = 0.0
        var c = 0
        val start = max(1, end - len + 1)
        for (i in start..end) {
            val prev = candles[i - 1].c
            val tr = maxOf(
                candles[i].h - candles[i].l,
                abs(candles[i].h - prev),
                abs(candles[i].l - prev),
            )
            sum += tr
            c += 1
        }
        return if (c > 0) sum / c else 0.0
    }

    fun legStatus(candles: List<Candle>, side: SetupSide, entryIndex: Int, sl: Double, tp: Double): String {
        val short = side == SetupSide.SHORT
        for (i in entryIndex until candles.size) {
            val bar = candles[i]
            if (short) {
                val slHit = bar.h >= sl
                val tpHit = bar.l <= tp
                if (slHit) return "stopped"
                if (tpHit) return "target"
            } else {
                val slHit = bar.l <= sl
                val tpHit = bar.h >= tp
                if (slHit) return "stopped"
                if (tpHit) return "target"
            }
        }
        return "active"
    }

    fun smtAt(
        side: SetupSide,
        candles: List<Candle>,
        ref: List<Candle>?,
        refMap: Map<Long, Int>,
        s: Int,
    ): Boolean {
        if (ref.isNullOrEmpty()) return false
        val ri = refMap[candles[s].t] ?: return false
        if (ri < 8) return false
        val win = 24
        if (side == SetupSide.SHORT) {
            var prevS = Double.NEGATIVE_INFINITY
            var prevR = Double.NEGATIVE_INFINITY
            for (k in 2..win) {
                if (s - k >= 0) prevS = max(prevS, candles[s - k].h)
                if (ri - k >= 0) prevR = max(prevR, ref[ri - k].h)
            }
            return candles[s].h > prevS && ref[ri].h <= prevR
        }
        var prevS = Double.POSITIVE_INFINITY
        var prevR = Double.POSITIVE_INFINITY
        for (k in 2..win) {
            if (s - k >= 0) prevS = min(prevS, candles[s - k].l)
            if (ri - k >= 0) prevR = min(prevR, ref[ri - k].l)
        }
        return candles[s].l < prevS && ref[ri].l >= prevR
    }

    fun findSetups(
        candles: List<Candle>,
        tf: String,
        refCandles: List<Candle>? = null,
        opt: FindSetupsOptions = FindSetupsOptions(),
        symbol: String = "",
        vol: Double = 0.0,
        dp: Int = 2,
        isSample: Boolean = false,
    ): List<TradeSetup> {
        val weekdaysOnly = opt.weekdaysOnly
        val macroOnly = opt.macroOnly
        val n = candles.size
        val dur = TF_MS[tf] ?: return emptyList()
        if (n < 40) return emptyList()

        val wing = 2
        val piv = pivots(candles, wing)
        val fvgs = fairValueGaps(candles)
        val refMap = HashMap<Long, Int>(refCandles?.size ?: 0)
        refCandles?.forEachIndexed { index, bar -> refMap[bar.t] = index }

        val setups = mutableListOf<TradeSetup>()
        val from = max(30, n - 180)
        val to = n - 2

        fun trySetup(side: SetupSide, s: Int) {
            val short = side == SetupSide.SHORT
            val bar = candles[s]
            if (!bar.closed) return
            val range = bar.h - bar.l
            if (!(range > 0.0)) return
            val reject = if (short) (bar.h - bar.c) / range else (bar.c - bar.l) / range
            if (reject < 0.35) return
            val midPx = (bar.h + bar.l) / 2.0
            if (if (short) bar.c > midPx else bar.c < midPx) return

            val pools = if (short) piv.highs else piv.lows
            var pool: Pivot? = null
            for (p in pools) {
                if (p.i > s - wing || p.i < s - 80) continue
                val taken = if (short) bar.h > p.price && bar.c < p.price else bar.l < p.price && bar.c > p.price
                if (!taken) continue
                if (pool == null || (if (short) p.price > pool.price else p.price < pool.price)) {
                    pool = p
                }
            }
            if (pool == null) return

            val rangeFrom = max(0, s - 60)
            var rLo = Double.POSITIVE_INFINITY
            var rHi = Double.NEGATIVE_INFINITY
            for (i in rangeFrom until s) {
                rLo = min(rLo, candles[i].l)
                rHi = max(rHi, candles[i].h)
            }
            if (!(rHi > rLo)) return
            val eq = (rLo + rHi) / 2.0
            if (if (short) !(pool.price > eq) else !(pool.price < eq)) return

            var macros = candleMacroList(bar.t, dur)
            if (macros.isEmpty()) {
                if (macroOnly) return
                macros = listOf(OFF_MACRO)
            }
            if (weekdaysOnly && !isWeekday(bar.t)) return

            val atrVal = atr(candles, s, 14)
            val minGap = atrVal * 0.12
            val gaps = (if (short) fvgs.bull else fvgs.bear)
                .filter { f -> f.mid < s && f.mid >= s - 48 && f.high - f.low >= minGap }
                .sortedByDescending { it.mid }

            var ifvg: IfvgLeg? = null
            for (f in gaps) {
                val limit = min(n - 1, s + 18)
                for (j in s until limit) {
                    if (!candles[j].closed) break
                    val inverted = if (short) candles[j].c < f.low else candles[j].c > f.high
                    if (!inverted) continue
                    val e = j + 1
                    val entry = candles[e].o
                    val sl = if (short) max(bar.h, candles[j].h) else min(bar.l, candles[j].l)
                    val risk = if (short) sl - entry else entry - sl
                    if (!(risk > 0.0) || (atrVal > 0.0 && risk < atrVal * 0.05)) break
                    val tp = if (short) entry - 2.0 * risk else entry + 2.0 * risk
                    ifvg = IfvgLeg(
                        low = f.low,
                        high = f.high,
                        mid = f.mid,
                        confirm = j,
                        entryIndex = e,
                        entry = entry,
                        sl = sl,
                        tp = tp,
                        risk = risk,
                        status = legStatus(candles, side, e, sl, tp),
                    )
                    break
                }
                if (ifvg != null) break
            }

            val swings = if (short) piv.lows else piv.highs
            var swing: Pivot? = null
            for (p in swings) {
                if (p.i <= s - wing && p.i >= s - 48) {
                    if (swing == null || p.i > swing.i) swing = p
                }
            }
            var breaker: BreakerLeg? = null
            if (swing != null) {
                val limit = min(n - 1, s + 22)
                for (j in s until limit) {
                    if (!candles[j].closed) break
                    val broke = if (short) candles[j].c < swing.price else candles[j].c > swing.price
                    if (!broke) continue
                    val e = j + 1
                    val entry = candles[e].o
                    val sl = if (short) max(bar.h, candles[j].h) else min(bar.l, candles[j].l)
                    val risk = if (short) sl - entry else entry - sl
                    if (!(risk > 0.0) || (atrVal > 0.0 && risk < atrVal * 0.05)) break
                    val tp = if (short) entry - 2.0 * risk else entry + 2.0 * risk
                    breaker = BreakerLeg(
                        level = swing.price,
                        from = swing.i,
                        zoneLow = candles[swing.i].l,
                        zoneHigh = candles[swing.i].h,
                        confirm = j,
                        entryIndex = e,
                        entry = entry,
                        sl = sl,
                        tp = tp,
                        risk = risk,
                        status = legStatus(candles, side, e, sl, tp),
                    )
                    break
                }
            }

            if (ifvg == null && breaker == null) return

            val states = listOfNotNull(ifvg?.status, breaker?.status)
            val status = when {
                "active" in states -> SetupStatus.ACTIVE
                "target" in states -> SetupStatus.TARGET
                else -> SetupStatus.STOPPED
            }
            if (opt.entryNowOnly && status != SetupStatus.ACTIVE) return

            val macro = macros.firstOrNull { it.primary } ?: macros[0]
            val lastIdx = candles.lastIndex
            val livePrice = candles[lastIdx].c

            // Choose the freshest active leg when evaluating Entry Now, or fallback to primary leg
            val activeIfvg = ifvg?.takeIf { it.status == "active" }
            val activeBreaker = breaker?.takeIf { it.status == "active" }
            val useBreakerAsPrimary = when {
                opt.entryNowOnly && activeBreaker != null && activeIfvg == null -> true
                opt.entryNowOnly && activeBreaker != null && activeIfvg != null ->
                    activeBreaker.entryIndex > activeIfvg.entryIndex
                else -> ifvg == null
            }

            val primaryEntry = if (useBreakerAsPrimary) breaker!!.entry else ifvg!!.entry
            val primarySl = if (useBreakerAsPrimary) breaker!!.sl else ifvg!!.sl
            val primaryTp = if (useBreakerAsPrimary) breaker!!.tp else ifvg!!.tp
            val primaryEntryIdx = if (useBreakerAsPrimary) breaker!!.entryIndex else ifvg!!.entryIndex

            val candlesSinceEntry = (lastIdx - primaryEntryIdx).coerceAtLeast(0)
            val risk = abs(primarySl - primaryEntry)
            val progressR = if (risk > 0.0) {
                if (short) (primaryEntry - livePrice) / risk else (livePrice - primaryEntry) / risk
            } else {
                Double.POSITIVE_INFINITY
            }

            val liqSlPivot = resolvePreviousLiquiditySl(
                side = side,
                pivots = piv,
                pool = pool,
                sweepIndex = s,
                entry = primaryEntry,
                baseSl = primarySl,
                atrVal = atrVal,
            )
            val liqTpPivot = resolvePreviousLiquidityTp(
                side = side,
                candles = candles,
                pivots = piv,
                sweepIndex = s,
                entry = primaryEntry,
                liqSl = liqSlPivot.price,
                atrVal = atrVal,
                rangeFrom = rangeFrom,
            )

            val notStopped = if (short) {
                livePrice < primarySl && livePrice < liqSlPivot.price
            } else {
                livePrice > primarySl && livePrice > liqSlPivot.price
            }
            val notTargeted = if (short) {
                livePrice > primaryTp && livePrice > liqTpPivot.price
            } else {
                livePrice < primaryTp && livePrice < liqTpPivot.price
            }
            val inIfvgZone = ifvg != null && livePrice in min(ifvg.low, ifvg.high)..max(ifvg.low, ifvg.high)
            val inBreakerZone = breaker != null && livePrice in min(breaker.zoneLow, breaker.zoneHigh)..max(breaker.zoneLow, breaker.zoneHigh)
            val nearEntryRetest = notStopped && notTargeted && progressR < opt.maxProgressR
            val isEntryNowValid = status == SetupStatus.ACTIVE &&
                candlesSinceEntry in 0..opt.maxEntryAgeCandles &&
                (inIfvgZone || inBreakerZone || nearEntryRetest) &&
                notStopped &&
                notTargeted &&
                progressR < opt.maxProgressR

            if (opt.entryNowOnly && !isEntryNowValid) return

            val id = if (isSample) "sample" else setupId(symbol, tf, side, bar.t)
            setups.add(
                TradeSetup(
                    id = id,
                    symbol = symbol,
                    tf = tf,
                    side = side,
                    grade = if (ifvg != null && breaker != null) SetupGrade.A_PLUS else SetupGrade.A,
                    sweepIndex = s,
                    sweepTime = bar.t,
                    poolIndex = pool.i,
                    keyLevel = pool.price,
                    eq = eq,
                    rangeLow = rLo,
                    rangeHigh = rHi,
                    rangeFrom = rangeFrom,
                    macro = macro,
                    ifvg = ifvg,
                    breaker = breaker,
                    smt = smtAt(side, candles, refCandles, refMap, s),
                    status = status,
                    entry = primaryEntry,
                    sl = primarySl,
                    tp = primaryTp,
                    entryIndex = primaryEntryIdx,
                    entryTime = candles[primaryEntryIdx].t,
                    vol = vol,
                    dp = dp,
                    isSample = isSample,
                    liqSl = liqSlPivot.price,
                    liqSlIndex = liqSlPivot.i,
                    liqTp = liqTpPivot.price,
                    liqTpIndex = liqTpPivot.i,
                    candlesSinceEntry = candlesSinceEntry,
                    progressR = progressR,
                    inValidZone = isEntryNowValid,
                ),
            )
        }

        for (s in from..to) {
            trySetup(SetupSide.SHORT, s)
            trySetup(SetupSide.LONG, s)
        }

        setups.sortBy { it.sweepIndex }
        val dedup = mutableListOf<TradeSetup>()
        fun rank(x: TradeSetup): Double =
            (if (x.grade == SetupGrade.A_PLUS) 2.0 else 1.0) + (if (x.smt) 0.5 else 0.0)

        for (s in setups) {
            val prev = dedup.lastOrNull()
            if (prev != null && prev.side == s.side && s.sweepIndex - prev.sweepIndex < 8) {
                if (rank(s) >= rank(prev)) {
                    dedup[dedup.lastIndex] = s
                }
            } else {
                dedup.add(s)
            }
        }
        return dedup
    }

    fun buildModelMap(): List<Candle> {
        val tfMs = TF_MS.getValue("15m")
        val sweepI = 50
        val n = 62
        val sweepOpen = Instant.parse("2026-12-02T14:50:00.000Z").toEpochMilli()
        val t0 = sweepOpen - sweepI * tfMs
        val candles = MutableList(n) { i ->
            val mid = 104.0 + i * 0.22
            val o = mid
            val c = mid + 0.16
            Candle(
                t = t0 + i * tfMs,
                o = o,
                h = maxOf(mid + 0.42, o, c),
                l = minOf(mid - 0.32, o, c),
                c = c,
                v = 1_800_000.0 + i * 8_000.0,
                closed = true,
            )
        }

        fun set(i: Int, o: Double, h: Double, l: Double, c: Double, v: Double? = null) {
            val existing = candles[i]
            candles[i] = Candle(
                t = existing.t,
                o = o,
                h = maxOf(h, o, c),
                l = minOf(l, o, c),
                c = c,
                v = v ?: existing.v,
                closed = true,
            )
        }

        set(38, 116.2, 117.4, 115.6, 117.0)
        set(39, 117.0, 118.2, 116.4, 117.8)
        set(40, 117.8, 118.6, 116.2, 116.8)
        set(41, 116.8, 117.6, 115.5, 116.2)
        set(42, 116.2, 116.8, 114.0, 115.4, 4_200_000.0)
        set(43, 115.4, 118.2, 115.1, 117.9)
        set(44, 117.9, 120.4, 117.6, 120.0, 5_100_000.0)
        set(45, 120.0, 121.3, 119.6, 121.0)
        set(46, 121.0, 123.1, 120.6, 122.7)
        set(47, 122.7, 124.8, 122.2, 124.2, 6_400_000.0)
        set(48, 124.2, 124.4, 121.6, 122.2)
        set(49, 122.2, 123.0, 121.2, 122.6)
        set(50, 122.6, 127.0, 120.6, 121.1, 9_800_000.0)
        set(51, 121.1, 121.8, 118.9, 119.5)
        set(52, 119.5, 119.8, 117.1, 117.4, 7_200_000.0)
        set(53, 117.3, 117.9, 115.2, 115.7)
        set(54, 115.7, 116.1, 113.1, 113.5, 8_100_000.0)
        set(55, 113.4, 114.2, 112.6, 113.8)
        set(56, 113.8, 114.6, 112.8, 113.2)
        set(57, 113.2, 114.0, 112.4, 113.6)
        set(58, 113.6, 114.3, 112.9, 113.1)
        set(59, 113.1, 113.8, 112.2, 112.8)
        set(60, 112.8, 113.6, 112.0, 113.0)
        set(61, 113.0, 113.7, 112.3, 112.9)
        return candles
    }

    fun buildSampleSetup(): Pair<TradeSetup, List<Candle>> {
        val sampleCandles = buildModelMap()
        val found = findSetups(
            candles = sampleCandles,
            tf = "15m",
            refCandles = null,
            opt = FindSetupsOptions(weekdaysOnly = true, macroOnly = true),
            symbol = "MODEL",
            vol = 0.0,
            dp = 2,
            isSample = true,
        ).filter { it.side == SetupSide.SHORT }
        val sample = found.lastOrNull() ?: found.first()
        return sample to sampleCandles
    }

    fun setupId(symbol: String, tf: String, side: SetupSide, sweepTime: Long): String =
        "$symbol|$tf|${side.wire}|$sweepTime"

    fun sortSetups(rows: List<TradeSetup>): List<TradeSetup> {
        fun score(s: TradeSetup): Int =
            (if (s.status == SetupStatus.ACTIVE) 40 else 0) +
                (if (s.inValidZone) 24 else 0) +
                (if (s.grade == SetupGrade.A_PLUS) 20 else 0) +
                (if (s.smt) 8 else 0) +
                (if (s.macro.primary) 4 else 0)
        return rows.sortedWith(
            compareByDescending<TradeSetup> { score(it) }
                .thenBy { it.candlesSinceEntry ?: Int.MAX_VALUE }
                .thenByDescending { it.sweepTime },
        )
    }

    fun parseVol(raw: String?): Double {
        val s = (raw ?: "").trim().uppercase(Locale.US).replace(",", "")
        val m = Regex("^([0-9]*\\.?[0-9]+)\\s*([KMB])?$").matchEntire(s) ?: return 2_000_000.0
        var n = m.groupValues[1].toDoubleOrNull() ?: return 2_000_000.0
        when (m.groupValues[2]) {
            "K" -> n *= 1e3
            "M" -> n *= 1e6
            "B" -> n *= 1e9
        }
        return if (n > 0.0) n else 2_000_000.0
    }

    fun fmtVol(n: Double): String {
        if (n <= 0.0) return "—"
        if (n >= 1e9) return String.format(Locale.US, "%.2fB", n / 1e9)
        if (n >= 1e6) return String.format(Locale.US, "%.2fM", n / 1e6)
        if (n >= 1e3) return String.format(Locale.US, "%.1fK", n / 1e3)
        return Math.round(n).toString()
    }

    fun fmtPx(n: Double?, dp: Int): String {
        if (n == null || !n.isFinite()) return "—"
        val symbols = DecimalFormatSymbols(Locale.US)
        val pattern = if (dp > 0) "#,##0.${"0".repeat(dp)}" else "#,##0"
        val df = DecimalFormat(pattern, symbols).apply {
            minimumFractionDigits = dp
            maximumFractionDigits = dp
        }
        return df.format(n)
    }

    fun dpOf(tick: String?, price: Double = 1.0): Int {
        if (!tick.isNullOrBlank()) {
            val s = tick.replace(Regex("0+$"), "").replace(Regex("\\.$"), "")
            val i = s.indexOf('.')
            return if (i >= 0) s.length - i - 1 else 0
        }
        val a = abs(price)
        return when {
            a >= 100.0 -> 2
            a >= 1.0 -> 4
            a >= 0.01 -> 6
            else -> 8
        }
    }

    fun resolvePreviousLiquiditySl(
        side: SetupSide,
        pivots: Pivots,
        pool: Pivot,
        sweepIndex: Int,
        entry: Double,
        baseSl: Double,
        atrVal: Double,
    ): Pivot {
        val lookbackStart = max(0, sweepIndex - 120)
        return if (side == SetupSide.SHORT) {
            val baseRisk = max(baseSl - entry, atrVal * 0.25)
            val maxAllowedSl = baseSl + max(atrVal * 3.0, baseRisk * 1.5)
            val protectedPrev = pivots.highs
                .filter { p -> p.i in lookbackStart until sweepIndex && p.price > baseSl && p.price <= maxAllowedSl }
                .minByOrNull { it.price }
            protectedPrev ?: if (pool.price >= baseSl) pool else Pivot(pool.i, baseSl)
        } else {
            val baseRisk = max(entry - baseSl, atrVal * 0.25)
            val minAllowedSl = baseSl - max(atrVal * 3.0, baseRisk * 1.5)
            val protectedPrev = pivots.lows
                .filter { p -> p.i in lookbackStart until sweepIndex && p.price < baseSl && p.price >= minAllowedSl }
                .maxByOrNull { it.price }
            protectedPrev ?: if (pool.price <= baseSl) pool else Pivot(pool.i, baseSl)
        }
    }

    fun resolvePreviousLiquidityTp(
        side: SetupSide,
        candles: List<Candle>,
        pivots: Pivots,
        sweepIndex: Int,
        entry: Double,
        liqSl: Double,
        atrVal: Double,
        rangeFrom: Int,
    ): Pivot {
        val lookbackStart = max(0, sweepIndex - 120)
        val risk = max(abs(liqSl - entry), atrVal * 0.05)
        if (side == SetupSide.SHORT) {
            val lows = pivots.lows.filter { p -> p.i in lookbackStart until sweepIndex && p.price < entry }
            val fullR = lows.filter { entry - it.price >= risk }.maxByOrNull { it.price }
            if (fullR != null) return fullR
            val partialR = lows.filter { entry - it.price >= risk * 0.5 }.minByOrNull { it.price }
            if (partialR != null) return partialR

            var bestIdx = -1
            var bestLow = Double.POSITIVE_INFINITY
            for (i in max(0, rangeFrom) until sweepIndex) {
                if (candles[i].l < bestLow) {
                    bestLow = candles[i].l
                    bestIdx = i
                }
            }
            if (bestIdx >= 0 && bestLow < entry && (entry - bestLow) >= risk * 0.5) {
                return Pivot(bestIdx, bestLow)
            }
            return Pivot(sweepIndex, entry - 2.0 * risk)
        } else {
            val highs = pivots.highs.filter { p -> p.i in lookbackStart until sweepIndex && p.price > entry }
            val fullR = highs.filter { it.price - entry >= risk }.minByOrNull { it.price }
            if (fullR != null) return fullR
            val partialR = highs.filter { it.price - entry >= risk * 0.5 }.maxByOrNull { it.price }
            if (partialR != null) return partialR

            var bestIdx = -1
            var bestHigh = Double.NEGATIVE_INFINITY
            for (i in max(0, rangeFrom) until sweepIndex) {
                if (candles[i].h > bestHigh) {
                    bestHigh = candles[i].h
                    bestIdx = i
                }
            }
            if (bestIdx >= 0 && bestHigh > entry && (bestHigh - entry) >= risk * 0.5) {
                return Pivot(bestIdx, bestHigh)
            }
            return Pivot(sweepIndex, entry + 2.0 * risk)
        }
    }

    fun formatAlertBody(setup: TradeSetup): String {
        val macroPart = if (setup.macro.off) "off-macro" else "macro ${setup.macro.label}"
        return "${setup.grade.wire} ${setup.side.alertUpper} ${setup.symbol} ${setup.tf} · " +
            "entry ${fmtPx(setup.entry, setup.dp)} · " +
            "stop ${fmtPx(setup.sl, setup.dp)} · " +
            "2R ${fmtPx(setup.tp, setup.dp)} · $macroPart"
    }
}
