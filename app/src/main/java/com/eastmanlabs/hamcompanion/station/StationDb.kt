package com.eastmanlabs.hamcompanion.station

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.eastmanlabs.hamcompanion.staging.StagedEntity
import com.eastmanlabs.hamcompanion.staging.StagingDao
import java.time.LocalDate

class Converters {
    @TypeConverter fun toneToString(t: Tone): String = when (t) {
        is Tone.Ctcss -> "C${t.hz}"
        is Tone.Dcs -> "D${t.code}"
        Tone.None -> ""
    }
    @TypeConverter fun stringToTone(s: String): Tone = when {
        s.startsWith("C") -> Tone.Ctcss(s.drop(1).toDouble())
        s.startsWith("D") -> Tone.Dcs(s.drop(1).toInt())
        else -> Tone.None
    }
    @TypeConverter fun dateToString(d: LocalDate): String = d.toString()
    @TypeConverter fun stringToDate(s: String): LocalDate = LocalDate.parse(s)
}

/** Read side used by screens; StationDao implements it, tests use a fake. */
interface StationQueries {
    /** Stations in the box (never ones without a location), nearest to (centerLat, centerLon) first, at most [limit]. */
    suspend fun inBox(south: Double, west: Double, north: Double, east: Double, kinds: Set<StationKind>,
                      centerLat: Double, centerLon: Double, limit: Int = 2000): List<Station>
    /** Stations of [kinds] matching [q], nearest to (centerLat, centerLon) first and those without a location last, at most [limit]. */
    suspend fun search(q: String, kinds: Set<StationKind>, centerLat: Double, centerLon: Double, limit: Int = 2000): SearchHits
    suspend fun asOfBySource(): Map<String, LocalDate>
    /** The stations with these [favoriteKey]s, anywhere. */
    suspend fun favorites(keys: Set<String>): List<Station>
}

/** [more]: the search matched more stations than it returned. */
data class SearchHits(val stations: List<Station>, val more: Boolean)

data class SourceAsOf(val source: String, val asOf: LocalDate)

@Dao
abstract class StationDao : StationQueries {
    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun insertAll(stations: List<Station>)
    @Query("DELETE FROM station WHERE source = :source") protected abstract suspend fun deleteSource(source: String)

    @Transaction
    open suspend fun replaceSource(source: String, stations: List<Station>) {
        deleteSource(source)
        stations.chunked(500).forEach { insertAll(it) }
    }

    @Query("""SELECT * FROM station WHERE lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east
              AND (lat != 0 OR lon != 0) AND kind IN (:kinds)
              ORDER BY (lat - :cLat) * (lat - :cLat) + (lon - :cLon) * (lon - :cLon) LIMIT :limit""")
    protected abstract suspend fun inBoxRaw(
        south: Double, west: Double, north: Double, east: Double, kinds: List<String>, cLat: Double, cLon: Double, limit: Int,
    ): List<Station>

    override suspend fun inBox(
        south: Double, west: Double, north: Double, east: Double, kinds: Set<StationKind>, centerLat: Double, centerLon: Double, limit: Int,
    ): List<Station> = if (kinds.isEmpty()) emptyList() else preferMine(inBoxRaw(south, west, north, east, kinds.map { it.name }, centerLat, centerLon, limit))

    /** Callsign prefix, frequency prefix ("146.88") or city substring; LIKE is case-insensitive for ASCII. */
    @Query("""SELECT * FROM station WHERE kind IN (:kinds) AND (callsign LIKE :q || '%' OR city LIKE '%' || :q || '%'
              OR printf('%.4f', outputMhz) LIKE :q || '%')
              ORDER BY (lat = 0 AND lon = 0), (lat - :cLat) * (lat - :cLat) + (lon - :cLon) * (lon - :cLon) LIMIT :limit""")
    protected abstract suspend fun searchRaw(q: String, kinds: List<String>, cLat: Double, cLon: Double, limit: Int): List<Station>
    override suspend fun search(q: String, kinds: Set<StationKind>, centerLat: Double, centerLon: Double, limit: Int): SearchHits {
        val rows = searchRaw(q, kinds.map { it.name }, centerLat, centerLon, limit + 1)
        return SearchHits(preferMine(rows.take(limit)), rows.size > limit)
    }

    @Query("SELECT * FROM station WHERE id IN (:ids) OR (kind = 'Airport' AND callsign IN (:airports)) OR (kind IN ('AprsDigi', 'AprsIgate') AND callsign IN (:aprs))")
    protected abstract suspend fun favoritesRaw(ids: Set<String>, airports: List<String>, aprs: List<String>): List<Station>
    override suspend fun favorites(keys: Set<String>): List<Station> = favoritesRaw(keys,
        keys.filter { it.startsWith("airport:") }.map { it.removePrefix("airport:") }, keys.filter { it.startsWith("aprs:") }.map { it.removePrefix("aprs:") })

    @Query("SELECT * FROM station WHERE source = 'mine' ORDER BY callsign, outputMhz") abstract suspend fun mine(): List<Station>
    @Query("DELETE FROM station WHERE id = :id AND source = 'mine'") abstract suspend fun deleteMine(id: String)

    /** Adds or updates the user's repeaters. [replaces] is the id of the one being edited. */
    @Transaction
    open suspend fun saveMine(stations: List<Station>, replaces: String? = null) {
        replaces?.let { deleteMine(it) }
        stations.chunked(500).forEach { insertAll(it) }
    }

    @Query("SELECT * FROM station WHERE city LIKE :town || '%' AND (lat != 0 OR lon != 0) AND source != 'mine'")
    protected abstract suspend fun inTown(town: String): List<Station>

    /** Roughly where a US town like "Long Beach, CA" is: the middle of the stations listed there, or null if there are none. Works offline. */
    open suspend fun townSpot(town: String): Pair<Double, Double>? {
        // "Newton, CO" must not also take "Newton, Connecticut".
        val there = inTown(town).filter { s -> s.city!!.length == town.length || !s.city[town.length].isLetter() }
        if (there.isEmpty()) return null
        return there.map { it.lat }.sorted()[there.size / 2] to there.map { it.lon }.sorted()[there.size / 2]
    }

    /** Winlink rows saved before the 1200-baud-only filter (no marker note). */
    @Query("SELECT COUNT(*) FROM station WHERE source = 'winlink' AND (notes IS NULL OR notes NOT LIKE 'Packet 1200 baud%')")
    abstract suspend fun oldWinlinkRows(): Int

    /** HearHam DMR rows saved before DMR got its own kind (no RadioID, so no talkgroups). */
    @Query("SELECT COUNT(*) FROM station WHERE source = 'hearham' AND kind = 'Repeater' AND mode = 'DMR'")
    abstract suspend fun oldDmrRows(): Int

    /** 0 for HearHam rows saved before the app kept a repeater's digital modes. */
    @Query("SELECT COUNT(*) FROM (SELECT 1 FROM station WHERE source = 'hearham' AND notes LIKE 'Digital modes: %' LIMIT 1)")
    abstract suspend fun digitalRows(): Int

    @Query("SELECT * FROM station WHERE source = 'hearham'") abstract suspend fun hearHam(): List<Station>

    /** Quick check for [clearPlaceholderSpots]: coordinates shared by [towns] or more HearHam city names. */
    @Query("""SELECT COUNT(*) FROM (SELECT 1 FROM station WHERE source = 'hearham' AND (lat != 0 OR lon != 0)
              GROUP BY lat, lon HAVING COUNT(DISTINCT city) >= :towns)""")
    protected abstract suspend fun crowdedSpots(towns: Int): Int

    /** Clears made-up locations in HearHam rows saved by an older version. Returns how many rows changed. */
    @Transaction
    open suspend fun repairPlaceholderSpots(): Int {
        if (crowdedSpots(PLACEHOLDER_TOWNS) == 0) return 0
        val rows = hearHam()
        val changed = clearPlaceholderSpots(rows).filterIndexed { i, s -> s.hasLocation != rows[i].hasLocation }
        changed.chunked(500).forEach { insertAll(it) }
        return changed.size
    }

    /** Corrects 2 m offsets on HearHam's 70 cm repeaters from RadioID's [lists], the first that can. Returns how many changed. */
    @Transaction
    open suspend fun correctOffsets(vararg lists: Map<String, DmrRepeater>): Int {
        val fixed = hearHam().filter { it.hasOddOffset }.mapNotNull { s -> s.radioId?.let { id -> lists.firstNotNullOfOrNull { withRadioIdOffset(s, it[id]) } } }
        insertAll(fixed)
        return fixed.size
    }

    @Query("SELECT source, MAX(asOf) AS asOf FROM station GROUP BY source")
    protected abstract suspend fun asOfRows(): List<SourceAsOf>

    override suspend fun asOfBySource(): Map<String, LocalDate> = asOfRows().associate { it.source to it.asOf }
}

@Database(entities = [Station::class, StagedEntity::class], version = 1, exportSchema = true)
@TypeConverters(Converters::class)
abstract class StationDb : RoomDatabase() {
    abstract fun stations(): StationDao
    abstract fun staging(): StagingDao

    companion object {
        @Volatile private var instance: StationDb? = null
        fun get(context: Context): StationDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, StationDb::class.java, "stations.db").build().also { instance = it }
        }
    }
}
