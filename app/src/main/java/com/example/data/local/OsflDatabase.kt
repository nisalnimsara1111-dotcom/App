package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "notified_setups")
data class NotifiedSetupEntity(
    @PrimaryKey val dedupeKey: String,
    val symbol: String,
    val tf: String,
    val side: String,
    val sweepTime: Long,
    val notifiedAtMs: Long,
)

@Entity(tableName = "stored_setups")
data class StoredSetupEntity(
    @PrimaryKey val id: String,
    val setupJson: String,
    val statusRank: Int,
    val sweepTime: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "stored_candles")
data class StoredCandleSeriesEntity(
    @PrimaryKey val seriesKey: String,
    val candlesJson: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "trades")
data class TradeEntity(
    @PrimaryKey val id: String,
    val setupId: String,
    val mode: String, // "paper" or "live"
    val symbol: String,
    val tf: String,
    val grade: String,
    val side: String, // "short"
    val status: String, // "OPEN", "WIN_TP", "LOSS_SL", "CLOSED_MANUAL"
    val marginUsdt: Double,
    val leverage: Int,
    val notionalUsdt: Double,
    val quantity: Double,
    val entryPrice: Double,
    val slPrice: Double,
    val tpPrice: Double,
    val lastPrice: Double,
    val exitPrice: Double?,
    val realizedPnlUsdt: Double,
    val unrealizedPnlUsdt: Double,
    val dp: Int,
    val openedAtMs: Long,
    val closedAtMs: Long?,
    val entryOrderId: Long? = null,
    val slOrderId: Long? = null,
    val tpOrderId: Long? = null,
    val notes: String? = null,
    val feeUsdt: Double = 0.0,
) {
    val isOpen: Boolean get() = status == STATUS_OPEN

    companion object {
        const val STATUS_OPEN = "OPEN"
        const val STATUS_WIN_TP = "WIN_TP"
        const val STATUS_LOSS_SL = "LOSS_SL"
        const val STATUS_CLOSED_MANUAL = "CLOSED_MANUAL"
    }
}

@Entity(tableName = "symbol_rules")
data class SymbolRuleEntity(
    @PrimaryKey val symbol: String,
    val tickSize: String,
    val stepSize: String,
    val minQty: Double,
    val minNotional: Double,
    val updatedAtMs: Long,
)

@Dao
interface OsflDao {

    @Query("SELECT EXISTS(SELECT 1 FROM notified_setups WHERE dedupeKey = :dedupeKey)")
    suspend fun isNotified(dedupeKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNotified(entity: NotifiedSetupEntity): Long

    @Query("SELECT COUNT(*) FROM notified_setups")
    suspend fun notifiedCount(): Int

    @Query("SELECT * FROM stored_setups ORDER BY statusRank DESC, sweepTime DESC")
    fun observeStoredSetups(): Flow<List<StoredSetupEntity>>

    @Query("SELECT * FROM stored_setups WHERE id = :id LIMIT 1")
    suspend fun getStoredSetupById(id: String): StoredSetupEntity?

    @Query("DELETE FROM stored_setups")
    suspend fun clearStoredSetups()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStoredSetups(items: List<StoredSetupEntity>)

    @Transaction
    suspend fun replaceStoredSetups(items: List<StoredSetupEntity>) {
        clearStoredSetups()
        if (items.isNotEmpty()) {
            insertStoredSetups(items)
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCandleSeries(series: StoredCandleSeriesEntity)

    @Query("SELECT * FROM stored_candles WHERE seriesKey = :seriesKey LIMIT 1")
    fun observeCandleSeries(seriesKey: String): Flow<StoredCandleSeriesEntity?>

    @Query("SELECT * FROM stored_candles WHERE seriesKey = :seriesKey LIMIT 1")
    suspend fun getCandleSeries(seriesKey: String): StoredCandleSeriesEntity?

    // Trades
    @Query("SELECT * FROM trades ORDER BY openedAtMs DESC")
    fun observeAllTrades(): Flow<List<TradeEntity>>

    @Query("SELECT * FROM trades WHERE mode = :mode AND status = 'OPEN'")
    suspend fun getOpenTradesByMode(mode: String): List<TradeEntity>

    @Query("SELECT * FROM trades WHERE id = :id LIMIT 1")
    suspend fun getTradeById(id: String): TradeEntity?

    @Query("SELECT * FROM trades WHERE setupId = :setupId ORDER BY openedAtMs DESC LIMIT 1")
    suspend fun getTradeBySetupId(setupId: String): TradeEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM trades WHERE id = :id)")
    suspend fun tradeExists(id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrade(trade: TradeEntity)

    @Query("DELETE FROM trades WHERE mode = 'paper'")
    suspend fun clearPaperTrades()

    // Symbol trading rules
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSymbolRules(rules: List<SymbolRuleEntity>)

    @Query("SELECT * FROM symbol_rules WHERE symbol = :symbol LIMIT 1")
    suspend fun getSymbolRule(symbol: String): SymbolRuleEntity?
}

@Database(
    entities = [
        NotifiedSetupEntity::class,
        StoredSetupEntity::class,
        StoredCandleSeriesEntity::class,
        TradeEntity::class,
        SymbolRuleEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class OsflDatabase : RoomDatabase() {
    abstract fun osflDao(): OsflDao
}
