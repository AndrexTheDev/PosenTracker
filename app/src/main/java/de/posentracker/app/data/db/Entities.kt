package de.posentracker.app.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** One tracking session (one "am Wasser" run). */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    val spotName: String,
    val presetName: String,
)

/** Where the float was calibrated (sensor space + lens/zoom snapshot). */
@Entity(tableName = "float_calibrations")
data class FloatCalibrationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val lensLabel: String,
    val zoomRatio: Float,
    val exposureLocked: Boolean,
)

/**
 * One classified bite event.
 * [outcome]: BISS | FEHLBISS | FISCH | null (user-marked in the UI).
 */
@Entity(tableName = "bite_events")
data class BiteEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    /** Wall-clock timestamp (for the catch log / CSV export). */
    val timestampMs: Long,
    val type: String,
    val confidence: Float,
    val magnitudePx: Float,
    /** Compact height trace as JSON [[t, y], ...]. */
    val traceJson: String,
    val clipRef: String? = null,
    val outcome: String? = null,
    /** Monotonic clock at event time (for replay alignment). */
    val elapsedMs: Long = 0,
)

/** Offline-first catch log entry (no account, no cloud). */
@Entity(tableName = "catch_log")
data class CatchLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dateMs: Long,
    val species: String,
    val lengthCm: Float? = null,
    val weightG: Float? = null,
    val bait: String = "",
    val rig: String = "",
    /** Weather snapshot JSON at catch time (offline cache). */
    val weatherJson: String? = null,
    /** Private GPS pin (stays on device). */
    val lat: Double? = null,
    val lon: Double? = null,
    val notes: String = "",
)

/** Cached weather responses (offline availability at the water). */
@Entity(tableName = "weather_cache")
data class WeatherCacheEntity(
    @PrimaryKey val cacheKey: String,
    val fetchedAtMs: Long,
    val expiresAtMs: Long,
    val payloadJson: String,
)

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Update
    suspend fun update(session: SessionEntity)

    @Query("UPDATE sessions SET endedAt = :endedAt WHERE id = :id")
    suspend fun closeSession(id: Long, endedAt: Long)

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>
}

@Dao
interface BiteEventDao {
    @Insert
    suspend fun insert(event: BiteEventEntity): Long

    @Update
    suspend fun update(event: BiteEventEntity)

    @Query("SELECT * FROM bite_events WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    fun observeForSession(sessionId: Long): Flow<List<BiteEventEntity>>

    @Query("SELECT * FROM bite_events ORDER BY timestampMs DESC LIMIT 200")
    fun observeRecent(): Flow<List<BiteEventEntity>>
}

@Dao
interface CatchLogDao {
    @Insert
    suspend fun insert(entry: CatchLogEntity): Long

    @Update
    suspend fun update(entry: CatchLogEntity)

    @Query("DELETE FROM catch_log WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM catch_log ORDER BY dateMs DESC")
    fun observeAll(): Flow<List<CatchLogEntity>>
}

@Dao
interface WeatherCacheDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: WeatherCacheEntity)

    @Query("SELECT * FROM weather_cache WHERE cacheKey = :key LIMIT 1")
    suspend fun get(key: String): WeatherCacheEntity?
}

@Database(
    entities = [
        SessionEntity::class,
        FloatCalibrationEntity::class,
        BiteEventEntity::class,
        CatchLogEntity::class,
        WeatherCacheEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun biteEventDao(): BiteEventDao
    abstract fun catchLogDao(): CatchLogDao
    abstract fun weatherCacheDao(): WeatherCacheDao
}
