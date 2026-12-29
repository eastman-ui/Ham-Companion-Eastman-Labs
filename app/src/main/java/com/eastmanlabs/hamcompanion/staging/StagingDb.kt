package com.eastmanlabs.hamcompanion.staging

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import com.eastmanlabs.hamcompanion.station.Station

/** A staged channel keeps its own copy of the station, so refreshing station data never changes a list you've built. */
@Entity(tableName = "staged")
data class StagedEntity(@PrimaryKey val position: Int, val name: String, @Embedded(prefix = "st_") val station: Station)

@Dao
abstract class StagingDao {
    @Query("SELECT * FROM staged ORDER BY position") abstract suspend fun all(): List<StagedEntity>
    @Query("DELETE FROM staged") internal abstract suspend fun clear()
    @Insert internal abstract suspend fun insert(rows: List<StagedEntity>)

    @Transaction
    open suspend fun replaceAll(rows: List<StagedEntity>) { clear(); insert(rows) }
}
