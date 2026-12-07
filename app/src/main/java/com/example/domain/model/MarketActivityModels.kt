package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class MarketRegime(val label: String) {
    STRONG_TRENDING("Strong Trending"),
    WEAK_TRENDING("Weak Trending"),
    RANGING("Ranging"),
    LOW_VOLATILITY("Low Volatility"),
    HIGH_VOLATILITY("High Volatility"),
    VOLATILITY_EXPANSION("Volatility Expansion"),
}

@Serializable
enum class ActivityStatus(val label: String) {
    HIGHLY_ACTIVE("🔥 Highly Active"),
    MOMENTUM_INCREASING("⚡ Momentum Increasing"),
    ACTIVE("🟢 Active"),
    MODERATE("🟡 Moderate"),
    SLOW_MARKET("🔴 Slow Market");

    val isEligibleForAutoTrade: Boolean
        get() = this != SLOW_MARKET
}

@Serializable
data class CoinMarketActivity(
    val symbol: String,
    val tf: String,
    val lastPrice: Double,
    val quoteVolume24h: Double,
    val dp: Int,
    val score: Int,
    val atrPct: Double,
    val atrBaselinePct: Double,
    val atrExpansionRatio: Double,
    val rvol: Double,
    val momentumPct: Double,
    val momentumAccelPct: Double,
    val adx: Double,
    val plusDi: Double,
    val minusDi: Double,
    val volumeAccelRatio: Double,
    val regime: MarketRegime,
    val status: ActivityStatus,
    val reason: String,
    val atrComponentScore: Double,
    val rvolComponentScore: Double,
    val momentumComponentScore: Double,
    val adxComponentScore: Double,
    val volAccelComponentScore: Double,
    val updatedAtMs: Long,
)
