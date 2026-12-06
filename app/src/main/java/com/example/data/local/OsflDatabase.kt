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
}

@Database(
    entities = [
        NotifiedSetupEntity::class,
        StoredSetupEntity::class,
        StoredCandleSeriesEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class OsflDatabase : RoomDatabase() {
    abstract fun osflDao(): OsflDao
}
