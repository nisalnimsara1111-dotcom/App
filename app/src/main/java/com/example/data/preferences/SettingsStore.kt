package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.security.KeystoreCrypto
import com.example.domain.engine.OsflEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.osflDataStore: DataStore<Preferences> by preferencesDataStore(name = "osfl_settings")

enum class NotifyGradeFilter(val wire: String, val label: String) {
    ALL_GRADES("all", "A and A+"),
    A_PLUS_ONLY("A+", "A+ only");

    companion object {
        fun fromWire(value: String?): NotifyGradeFilter =
            if (value == "A+") A_PLUS_ONLY else ALL_GRADES
    }
}

enum class TradeMode(val wire: String, val label: String) {
    OFF("off", "Off"),
    PAPER("paper", "Paper"),
    LIVE("live", "Live");

    companion object {
        fun fromWire(value: String?): TradeMode = when (value?.lowercase()) {
            "off" -> OFF
            "live" -> LIVE
            else -> PAPER
        }
    }
}

enum class TradeRiskMode(val wire: String, val label: String) {
    PREV_LIQUIDITY("prev_liq", "Prev Liquidity"),
    FIXED_2R("fixed_2r", "1:2 R:R");

    companion object {
        fun fromWire(value: String?): TradeRiskMode = when (value?.lowercase()) {
            "fixed_2r" -> FIXED_2R
            else -> PREV_LIQUIDITY
        }
    }
}

data class UserSettings(
    val selectedTfs: Set<String> = setOf("15m"),
    val sideFilter: String = "all",
    val gradeFilter: String = "all",
    val bookFilter: String = "actionable",
    val minVolumeText: String = "2M",
    val weekdaysOnly: Boolean = false,
    val macroOnly: Boolean = false,
    val backgroundScanEnabled: Boolean = false,
    val scanIntervalMinutes: Int = 1,
    val notifyGradeFilter: NotifyGradeFilter = NotifyGradeFilter.ALL_GRADES,
    val notifySmtOnly: Boolean = false,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val mutedUntilEpochMs: Long = 0L,
    val onboardingCompleted: Boolean = false,
    val tradeMode: TradeMode = TradeMode.PAPER,
    val marginPerTradeUsdt: Double = 0.50,
    val tradeLeverage: Int = 20,
    val maxConcurrentTrades: Int = 2,
    val sellOnlyTrades: Boolean = true,
    val paperBalanceUsdt: Double = 100.0,
    val useBinanceTestnet: Boolean = false,
    val hasApiKeys: Boolean = false,
    val tradeRiskMode: TradeRiskMode = TradeRiskMode.PREV_LIQUIDITY,
)

data class BinanceCredentials(
    val apiKey: String,
    val apiSecret: String,
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank() && apiSecret.isNotBlank()
}

@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keystoreCrypto: KeystoreCrypto,
) {
    private object Keys {
        val SELECTED_TFS = stringSetPreferencesKey("selected_tfs")
        val SIDE_FILTER = stringPreferencesKey("side_filter")
        val GRADE_FILTER = stringPreferencesKey("grade_filter")
        val BOOK_FILTER = stringPreferencesKey("book_filter")
        val MIN_VOLUME_TEXT = stringPreferencesKey("min_volume_text")
        val WEEKDAYS_ONLY = booleanPreferencesKey("weekdays_only")
        val MACRO_ONLY = booleanPreferencesKey("macro_only")
        val BACKGROUND_SCAN_ENABLED = booleanPreferencesKey("background_scan_enabled")
        val SCAN_INTERVAL_MINUTES = intPreferencesKey("scan_interval_minutes")
        val NOTIFY_GRADE_FILTER = stringPreferencesKey("notify_grade_filter")
        val NOTIFY_SMT_ONLY = booleanPreferencesKey("notify_smt_only")
        val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val VIBRATION_ENABLED = booleanPreferencesKey("vibration_enabled")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START_MINUTES = intPreferencesKey("quiet_start_minutes")
        val QUIET_END_MINUTES = intPreferencesKey("quiet_end_minutes")
        val MUTED_UNTIL_EPOCH_MS = longPreferencesKey("muted_until_epoch_ms")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")

        val TRADE_MODE = stringPreferencesKey("trade_mode")
        val MARGIN_PER_TRADE_USDT = doublePreferencesKey("margin_per_trade_usdt")
        val TRADE_LEVERAGE = intPreferencesKey("trade_leverage")
        val MAX_CONCURRENT_TRADES = intPreferencesKey("max_concurrent_trades")
        val SELL_ONLY_TRADES = booleanPreferencesKey("sell_only_trades")
        val PAPER_BALANCE_USDT = doublePreferencesKey("paper_balance_usdt")
        val USE_BINANCE_TESTNET = booleanPreferencesKey("use_binance_testnet")
        val ENC_API_KEY = stringPreferencesKey("enc_binance_api_key")
        val ENC_API_SECRET = stringPreferencesKey("enc_binance_api_secret")
        val TRADE_RISK_MODE = stringPreferencesKey("trade_risk_mode")
    }

    val settingsFlow: Flow<UserSettings> = context.osflDataStore.data.map { prefs ->
        val rawTfs = prefs[Keys.SELECTED_TFS]?.filter { OsflEngine.TF_MS.containsKey(it) }?.toSet()
        val encKey = prefs[Keys.ENC_API_KEY].orEmpty()
        val encSecret = prefs[Keys.ENC_API_SECRET].orEmpty()
        UserSettings(
            selectedTfs = if (rawTfs.isNullOrEmpty()) setOf("15m") else rawTfs,
            sideFilter = prefs[Keys.SIDE_FILTER] ?: "all",
            gradeFilter = prefs[Keys.GRADE_FILTER] ?: "all",
            bookFilter = prefs[Keys.BOOK_FILTER]?.takeIf { it == "actionable" || it == "recent" } ?: "actionable",
            minVolumeText = prefs[Keys.MIN_VOLUME_TEXT]?.takeIf { it.isNotBlank() } ?: "2M",
            weekdaysOnly = false,
            macroOnly = false,
            backgroundScanEnabled = prefs[Keys.BACKGROUND_SCAN_ENABLED] ?: false,
            scanIntervalMinutes = prefs[Keys.SCAN_INTERVAL_MINUTES]?.takeIf { it in VALID_INTERVALS } ?: 1,
            notifyGradeFilter = NotifyGradeFilter.fromWire(prefs[Keys.NOTIFY_GRADE_FILTER]),
            notifySmtOnly = prefs[Keys.NOTIFY_SMT_ONLY] ?: false,
            soundEnabled = prefs[Keys.SOUND_ENABLED] ?: true,
            vibrationEnabled = prefs[Keys.VIBRATION_ENABLED] ?: true,
            quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: false,
            quietStartMinutes = prefs[Keys.QUIET_START_MINUTES] ?: (22 * 60),
            quietEndMinutes = prefs[Keys.QUIET_END_MINUTES] ?: (7 * 60),
            mutedUntilEpochMs = prefs[Keys.MUTED_UNTIL_EPOCH_MS] ?: 0L,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            tradeMode = TradeMode.fromWire(prefs[Keys.TRADE_MODE]),
            marginPerTradeUsdt = (prefs[Keys.MARGIN_PER_TRADE_USDT] ?: 0.50).coerceAtLeast(0.50),
            tradeLeverage = (prefs[Keys.TRADE_LEVERAGE] ?: 20).coerceIn(1, 50),
            maxConcurrentTrades = (prefs[Keys.MAX_CONCURRENT_TRADES] ?: 2).coerceIn(1, 5),
            sellOnlyTrades = prefs[Keys.SELL_ONLY_TRADES] ?: true,
            paperBalanceUsdt = prefs[Keys.PAPER_BALANCE_USDT] ?: 100.0,
            useBinanceTestnet = false,
            hasApiKeys = encKey.isNotBlank() && encSecret.isNotBlank(),
            tradeRiskMode = TradeRiskMode.fromWire(prefs[Keys.TRADE_RISK_MODE]),
        )
    }

    suspend fun current(): UserSettings = settingsFlow.first()

    suspend fun getCredentials(): BinanceCredentials {
        val prefs = context.osflDataStore.data.first()
        val key = keystoreCrypto.decrypt(prefs[Keys.ENC_API_KEY].orEmpty())
        val secret = keystoreCrypto.decrypt(prefs[Keys.ENC_API_SECRET].orEmpty())
        return BinanceCredentials(apiKey = key, apiSecret = secret)
    }

    suspend fun saveCredentials(apiKey: String, apiSecret: String) {
        val cleanKey = apiKey.trim()
        val cleanSecret = apiSecret.trim()
        context.osflDataStore.edit { prefs ->
            if (cleanKey.isEmpty() || cleanSecret.isEmpty()) {
                prefs.remove(Keys.ENC_API_KEY)
                prefs.remove(Keys.ENC_API_SECRET)
            } else {
                prefs[Keys.ENC_API_KEY] = keystoreCrypto.encrypt(cleanKey)
                prefs[Keys.ENC_API_SECRET] = keystoreCrypto.encrypt(cleanSecret)
            }
        }
    }

    suspend fun clearCredentials() {
        context.osflDataStore.edit { prefs ->
            prefs.remove(Keys.ENC_API_KEY)
            prefs.remove(Keys.ENC_API_SECRET)
            if (TradeMode.fromWire(prefs[Keys.TRADE_MODE]) == TradeMode.LIVE) {
                prefs[Keys.TRADE_MODE] = TradeMode.PAPER.wire
            }
        }
    }

    suspend fun toggleTimeframe(tf: String) {
        if (!OsflEngine.TF_MS.containsKey(tf)) return
        context.osflDataStore.edit { prefs ->
            val current = prefs[Keys.SELECTED_TFS]?.filter { OsflEngine.TF_MS.containsKey(it) }?.toMutableSet()
                ?: mutableSetOf("15m")
            if (tf in current) {
                if (current.size > 1) current.remove(tf)
            } else {
                current.add(tf)
            }
            prefs[Keys.SELECTED_TFS] = current
        }
    }

    suspend fun setSideFilter(side: String) = updateString(Keys.SIDE_FILTER, side)
    suspend fun setGradeFilter(grade: String) = updateString(Keys.GRADE_FILTER, grade)
    suspend fun setBookFilter(book: String) = updateString(Keys.BOOK_FILTER, book)
    suspend fun setMinVolumeText(vol: String) = updateString(Keys.MIN_VOLUME_TEXT, vol.ifBlank { "2M" })
    suspend fun setWeekdaysOnly(@Suppress("UNUSED_PARAMETER") enabled: Boolean) = updateBool(Keys.WEEKDAYS_ONLY, false)
    suspend fun setMacroOnly(@Suppress("UNUSED_PARAMETER") enabled: Boolean) = updateBool(Keys.MACRO_ONLY, false)
    suspend fun setBackgroundScanEnabled(enabled: Boolean) = updateBool(Keys.BACKGROUND_SCAN_ENABLED, enabled)
    suspend fun setScanIntervalMinutes(minutes: Int) {
        val valid = if (minutes in VALID_INTERVALS) minutes else 1
        context.osflDataStore.edit { it[Keys.SCAN_INTERVAL_MINUTES] = valid }
    }
    suspend fun setNotifyGradeFilter(filter: NotifyGradeFilter) = updateString(Keys.NOTIFY_GRADE_FILTER, filter.wire)
    suspend fun setNotifySmtOnly(enabled: Boolean) = updateBool(Keys.NOTIFY_SMT_ONLY, enabled)
    suspend fun setSoundEnabled(enabled: Boolean) = updateBool(Keys.SOUND_ENABLED, enabled)
    suspend fun setVibrationEnabled(enabled: Boolean) = updateBool(Keys.VIBRATION_ENABLED, enabled)
    suspend fun setQuietHoursEnabled(enabled: Boolean) = updateBool(Keys.QUIET_HOURS_ENABLED, enabled)
    suspend fun setQuietStartMinutes(minutes: Int) {
        context.osflDataStore.edit { it[Keys.QUIET_START_MINUTES] = minutes.coerceIn(0, 1439) }
    }
    suspend fun setQuietEndMinutes(minutes: Int) {
        context.osflDataStore.edit { it[Keys.QUIET_END_MINUTES] = minutes.coerceIn(0, 1439) }
    }
    suspend fun setMutedUntil(epochMs: Long) {
        context.osflDataStore.edit { it[Keys.MUTED_UNTIL_EPOCH_MS] = epochMs }
    }
    suspend fun setOnboardingCompleted(completed: Boolean) = updateBool(Keys.ONBOARDING_COMPLETED, completed)

    suspend fun setTradeMode(mode: TradeMode) = updateString(Keys.TRADE_MODE, mode.wire)
    suspend fun setMarginPerTradeUsdt(margin: Double) {
        context.osflDataStore.edit { it[Keys.MARGIN_PER_TRADE_USDT] = margin.coerceAtLeast(0.50) }
    }
    suspend fun setTradeLeverage(leverage: Int) {
        context.osflDataStore.edit { it[Keys.TRADE_LEVERAGE] = leverage.coerceIn(1, 50) }
    }
    suspend fun setMaxConcurrentTrades(max: Int) {
        context.osflDataStore.edit { it[Keys.MAX_CONCURRENT_TRADES] = max.coerceIn(1, 5) }
    }
    suspend fun setSellOnlyTrades(sellOnly: Boolean) = updateBool(Keys.SELL_ONLY_TRADES, sellOnly)
    suspend fun setTradeRiskMode(mode: TradeRiskMode) = updateString(Keys.TRADE_RISK_MODE, mode.wire)
    suspend fun setUseBinanceTestnet(@Suppress("UNUSED_PARAMETER") testnet: Boolean) = updateBool(Keys.USE_BINANCE_TESTNET, false)
    suspend fun adjustPaperBalance(deltaUsdt: Double) {
        context.osflDataStore.edit { prefs ->
            val current = prefs[Keys.PAPER_BALANCE_USDT] ?: 100.0
            prefs[Keys.PAPER_BALANCE_USDT] = (current + deltaUsdt).coerceAtLeast(0.0)
        }
    }
    suspend fun resetPaperBalance(amount: Double = 100.0) {
        context.osflDataStore.edit { it[Keys.PAPER_BALANCE_USDT] = amount }
    }

    private suspend fun updateString(key: Preferences.Key<String>, value: String) {
        context.osflDataStore.edit { it[key] = value }
    }

    private suspend fun updateBool(key: Preferences.Key<Boolean>, value: Boolean) {
        context.osflDataStore.edit { it[key] = value }
    }

    companion object {
        val VALID_INTERVALS = listOf(1, 2, 5, 15)
        val VALID_LEVERAGES = listOf(5, 10, 20, 50)
    }
}
