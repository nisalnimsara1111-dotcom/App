package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class Candle(
    val t: Long,
    val o: Double,
    val h: Double,
    val l: Double,
    val c: Double,
    val v: Double,
    val closed: Boolean,
)

@Serializable
data class MacroWindow(
    val id: String,
    val label: String,
    val start: Int,
    val end: Int,
    val session: String,
    val primary: Boolean,
    val off: Boolean = false,
)

enum class SetupSide(val wire: String, val display: String, val alertUpper: String) {
    LONG("long", "Long", "LONG"),
    SHORT("short", "Short", "SHORT");

    companion object {
        fun fromWire(value: String): SetupSide =
            if (value.equals("short", ignoreCase = true)) SHORT else LONG
    }
}

enum class SetupGrade(val wire: String) {
    A_PLUS("A+"),
    A("A");

    companion object {
        fun fromWire(value: String): SetupGrade =
            if (value == "A+") A_PLUS else A
    }
}

enum class SetupStatus(val wire: String, val display: String) {
    ACTIVE("active", "Active"),
    TARGET("target", "Target"),
    STOPPED("stopped", "Stopped");

    companion object {
        fun fromWire(value: String): SetupStatus = when (value.lowercase()) {
            "active" -> ACTIVE
            "target" -> TARGET
            else -> STOPPED
        }
    }
}

@Serializable
data class IfvgLeg(
    val low: Double,
    val high: Double,
    val mid: Int,
    val confirm: Int,
    val entryIndex: Int,
    val entry: Double,
    val sl: Double,
    val tp: Double,
    val risk: Double,
    val status: String = "active",
)

@Serializable
data class BreakerLeg(
    val level: Double,
    val from: Int,
    val zoneLow: Double,
    val zoneHigh: Double,
    val confirm: Int,
    val entryIndex: Int,
    val entry: Double,
    val sl: Double,
    val tp: Double,
    val risk: Double,
    val status: String = "active",
)

@Serializable
data class TradeSetup(
    val id: String,
    val symbol: String,
    val tf: String,
    val side: SetupSide,
    val grade: SetupGrade,
    val sweepIndex: Int,
    val sweepTime: Long,
    val poolIndex: Int,
    val keyLevel: Double,
    val eq: Double,
    val rangeLow: Double,
    val rangeHigh: Double,
    val rangeFrom: Int,
    val macro: MacroWindow,
    val ifvg: IfvgLeg?,
    val breaker: BreakerLeg?,
    val smt: Boolean,
    val status: SetupStatus,
    val entry: Double,
    val sl: Double,
    val tp: Double,
    val entryIndex: Int,
    val entryTime: Long,
    val vol: Double = 0.0,
    val dp: Int = 2,
    val isSample: Boolean = false,
    val liqSl: Double? = null,
    val liqSlIndex: Int? = null,
    val liqTp: Double? = null,
    val liqTpIndex: Int? = null,
    val candlesSinceEntry: Int? = null,
    val progressR: Double? = null,
    val inValidZone: Boolean = false,
    val activity: CoinMarketActivity? = null,
) {
    fun effectiveSl(usePrevLiquidity: Boolean): Double =
        if (usePrevLiquidity) (liqSl ?: sl) else sl

    fun effectiveTp(usePrevLiquidity: Boolean): Double =
        if (usePrevLiquidity) (liqTp ?: tp) else tp
}

data class SymbolCandidate(
    val symbol: String,
    val status: String,
    val contractType: String,
    val quoteAsset: String,
    val baseAsset: String,
    val underlyingSubType: List<String> = emptyList(),
    val preMarket: Boolean = false,
    val isPreMarket: Boolean = false,
    val tickSize: String? = null,
)

data class NyFormattedTime(
    val wd: String,
    val mon: String,
    val day: Int,
    val clock: String,
    val text: String,
)

sealed interface MacroStatus {
    data class Live(val macro: MacroWindow, val minsLeft: Int) : MacroStatus
    data class Upcoming(val next: MacroWindow, val waitMinutes: Int) : MacroStatus
}

data class FindSetupsOptions(
    val weekdaysOnly: Boolean = true,
    val macroOnly: Boolean = true,
    val entryNowOnly: Boolean = false,
    val maxEntryAgeCandles: Int = 2,
    val maxProgressR: Double = 0.5,
)
