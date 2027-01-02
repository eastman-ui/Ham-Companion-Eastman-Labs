package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.eastmanlabs.hamcompanion.winlink.core.WlMessage
import kotlinx.coroutines.flow.Flow

/** One Winlink message. [raw] is the full B2F message (headers + body) so the MID and content never drift. */
/** Keyed by (mid, folder): mail you send to yourself is both in Sent and, once it comes back, in the Inbox. */
@Entity(tableName = "wl_message", primaryKeys = ["mid", "folder"])
data class WlMail(
    val mid: String,
    val folder: String, // "inbox" | "outbox" | "sent"
    val from: String, val to: String, val subject: String, val body: String,
    val date: Long, val raw: ByteArray?, val read: Boolean = false,
)

@Dao
interface WinlinkDao {
    @Query("SELECT * FROM wl_message WHERE folder = :f ORDER BY date DESC") fun folder(f: String): Flow<List<WlMail>>
    @Query("SELECT * FROM wl_message WHERE folder = 'outbox' ORDER BY date") suspend fun outbox(): List<WlMail>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(m: WlMail)
    @Query("UPDATE wl_message SET folder = 'sent' WHERE mid = :mid AND folder = 'outbox'") suspend fun markSent(mid: String)
    @Query("SELECT EXISTS(SELECT 1 FROM wl_message WHERE mid = :mid AND folder = 'inbox')") suspend fun inInbox(mid: String): Boolean
    @Query("DELETE FROM wl_message WHERE mid = :mid AND folder = :folder") suspend fun delete(mid: String, folder: String)
    @Query("DELETE FROM wl_message WHERE mid IN (:mids) AND folder = :folder") suspend fun deleteAll(mids: List<String>, folder: String)
    @Query("UPDATE wl_message SET read = 1 WHERE mid = :mid AND folder = 'inbox'") suspend fun markRead(mid: String)
}

@Database(entities = [WlMail::class], version = 1, exportSchema = true)
abstract class WinlinkDb : RoomDatabase() {
    abstract fun mail(): WinlinkDao

    companion object {
        @Volatile private var instance: WinlinkDb? = null
        fun get(context: Context): WinlinkDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, WinlinkDb::class.java, "winlink.db").build().also { instance = it }
        }
    }
}

/** A new outbox message from [from]; the B2F message (and so its MID) is fixed now. */
fun composeOutbox(from: String, to: String, subject: String, body: String, at: Long = System.currentTimeMillis()): WlMail {
    // B2F rejects a blank subject or one over 128 characters; such mail would sit in the outbox forever.
    val subj = subject.trim().ifEmpty { "(no subject)" }.take(128)
    val addr = to.trim().let { if ('@' in it) it else it.uppercase() } // callsigns/services (INQUIRY) are uppercase on Winlink
    val m = WlMessage.create(from.uppercase(), listOf(addr), emptyList(), subj, body, at)
    return WlMail(m.mid(), "outbox", from.uppercase(), addr, subj, body, at, m.toBytes(), read = true)
}
