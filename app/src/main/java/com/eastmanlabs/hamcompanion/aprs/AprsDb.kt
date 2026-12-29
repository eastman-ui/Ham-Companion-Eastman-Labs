package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** symbol = table + code, e.g. "/>" (car). weather = plain-text summary from [weatherText]. */
@Entity(tableName = "heard", indices = [Index("lastHeard"), Index("lat", "lon")])
data class HeardStation(
    @PrimaryKey val call: String,
    val symbol: String?,
    val lat: Double?,
    val lon: Double?,
    val comment: String?,
    val weather: String?,
    val rfEver: Boolean,
    val isDigi: Boolean,
    val isIgate: Boolean,
    val lastHeard: Long,
    /** Heard over APRS-IS at least once (rfEver: heard by the radio at least once). */
    val isEver: Boolean = false,
    /** Latest message this station sent ("→ WXBOT: …"); cleared by a position/status/weather packet so the comment shows again. */
    val lastPacket: String? = null,
)

@Entity(tableName = "fix", indices = [Index("call", "at")])
data class PositionFix(@PrimaryKey(autoGenerate = true) val id: Long = 0, val call: String, val lat: Double, val lon: Double, val at: Long)

@Entity(tableName = "inbox", indices = [Index("at")])
data class InboxMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val from: String, val to: String, val text: String, val msgId: String?, val at: Long, val read: Boolean = false,
)

/** An ack (or reject) another station sent for one of our messages; kept out of the inbox. */
@Entity(tableName = "ack", primaryKeys = ["station", "id"])
data class AprsAck(val station: String, val id: String, val at: Long, val rejected: Boolean = false)

@Entity(tableName = "raw", indices = [Index("call", "at")])
data class RawLog(@PrimaryKey(autoGenerate = true) val id: Long = 0, val call: String, val tnc2: String, val via: Via, val at: Long)

@Dao
interface AprsDao {
    @Query("SELECT * FROM heard ORDER BY lastHeard DESC") fun stationsFlow(): Flow<List<HeardStation>>
    @Query("SELECT * FROM heard WHERE lat BETWEEN :s AND :n AND lon BETWEEN :w AND :e ORDER BY lastHeard DESC LIMIT 2000")
    suspend fun inBox(s: Double, w: Double, n: Double, e: Double): List<HeardStation>
    @Query("SELECT * FROM heard WHERE call = :call") suspend fun station(call: String): HeardStation?
    @Upsert suspend fun upsert(s: HeardStation)
    @Query("UPDATE heard SET rfEver = 1 WHERE call = :call") suspend fun markRf(call: String)

    @Insert suspend fun insertFix(f: PositionFix)
    @Query("SELECT * FROM fix WHERE call = :call ORDER BY at DESC LIMIT 1") suspend fun lastFix(call: String): PositionFix?
    @Query("SELECT * FROM fix WHERE call = :call ORDER BY at") suspend fun track(call: String): List<PositionFix>

    @Insert suspend fun insertInbox(m: InboxMessage)
    @Query("SELECT * FROM inbox ORDER BY read, at DESC") fun inboxFlow(): Flow<List<InboxMessage>>
    @Query("SELECT * FROM inbox ORDER BY read, at DESC") suspend fun inbox(): List<InboxMessage>
    @Query("SELECT COUNT(*) FROM inbox") suspend fun inboxCount(): Int
    @Query("SELECT COUNT(*) FROM inbox WHERE `from` = :from AND text = :text AND IFNULL(msgId, '') = IFNULL(:msgId, '') AND at >= :since")
    suspend fun sameMessageCount(from: String, text: String, msgId: String?, since: Long): Int
    @Query("UPDATE inbox SET read = 1") suspend fun markAllRead()
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun insertAck(a: AprsAck)
    @Query("SELECT * FROM ack") fun acksFlow(): Flow<List<AprsAck>>
    @Query("SELECT * FROM ack") suspend fun acks(): List<AprsAck>
    @Query("DELETE FROM ack WHERE at < :before") suspend fun pruneAcks(before: Long)

    @Insert suspend fun insertRaw(r: RawLog)
    @Query("SELECT * FROM raw WHERE call = :call ORDER BY at DESC LIMIT 50") suspend fun rawFor(call: String): List<RawLog>

    @Query("DELETE FROM heard WHERE lastHeard < :before") suspend fun pruneHeard(before: Long)
    @Query("DELETE FROM fix WHERE at < :before") suspend fun pruneFixes(before: Long)
    @Query("DELETE FROM inbox WHERE at < :before") suspend fun pruneInbox(before: Long)
    @Query("DELETE FROM raw WHERE at < :before") suspend fun pruneRaw(before: Long)
    @Transaction suspend fun prune(before: Long) { pruneHeard(before); pruneFixes(before); pruneInbox(before); pruneRaw(before); pruneAcks(before) }
}

/** Live APRS data, kept apart from StationDb so station refreshes never touch it. */
@Database(entities = [HeardStation::class, PositionFix::class, InboxMessage::class, RawLog::class, AprsAck::class], version = 4)
abstract class AprsDb : RoomDatabase() {
    abstract fun aprs(): AprsDao

    companion object {
        @Volatile private var instance: AprsDb? = null
        fun get(context: Context): AprsDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AprsDb::class.java, "aprs.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().also { instance = it }
        }

        /** v2 adds isEver. Version-1 rows never heard by radio could only have come from the internet. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE heard ADD COLUMN isEver INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE heard SET isEver = 1 WHERE rfEver = 0")
            }
        }

        /** v3 adds lastPacket. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE heard ADD COLUMN lastPacket TEXT")
            }
        }

        /** v4 adds the ack table. */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `ack` (`station` TEXT NOT NULL, `id` TEXT NOT NULL, `at` INTEGER NOT NULL, `rejected` INTEGER NOT NULL, PRIMARY KEY(`station`, `id`))")
            }
        }
    }
}
