package com.eastmanlabs.hamcompanion.station

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate

/** Airport = an airband frequency (AM, receive only); Dmr = a DMR repeater. New kinds go last so stored names stay valid. */
enum class StationKind { Repeater, WinlinkGateway, AprsDigi, AprsIgate, Gmrs, AprsHeard, Airport, Dmr, PacketBbs }

val APRS_KINDS = setOf(StationKind.AprsDigi, StationKind.AprsIgate, StationKind.AprsHeard)

sealed interface Tone {
    data class Ctcss(val hz: Double) : Tone
    data class Dcs(val code: Int) : Tone
    data object None : Tone
}

@Entity(tableName = "station", indices = [Index("lat", "lon"), Index("callsign"), Index("source")])
data class Station(
    @PrimaryKey val id: String,
    val kind: StationKind,
    val callsign: String?,
    val outputMhz: Double,
    val inputMhz: Double,
    val txTone: Tone,
    val rxTone: Tone,
    val mode: String,
    val lat: Double,
    val lon: Double,
    val city: String?,
    val notes: String?,
    val source: String,
    val asOf: LocalDate,
)

/** False when nobody knows where the station is (stored as 0, 0): findable by search, but in no list or map area. */
val Station.hasLocation: Boolean get() = lat != 0.0 || lon != 0.0
