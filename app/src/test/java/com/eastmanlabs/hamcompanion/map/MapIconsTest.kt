package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Test

class MapIconsTest {
    private fun apt(id: String, type: String, mhz: Double) =
        rpt(id, mhz, mode = "AM", input = mhz, kind = StationKind.Airport, notes = "$type · Field")

    @Test fun oneMarkerPerAirportPreferringAtis() {
        val twr = apt("KTOA", "TWR", 124.0); val atis = apt("KTOA", "ATIS", 125.6); val gnd = apt("KTOA", "GND", 120.9)
        val rep = rpt("NI6BB", 146.94); val lax = apt("KLAX", "TWR", 119.8)
        val shown = onePerAirport(listOf(twr, rep, atis, lax, gnd)) { it }
        assertEquals(listOf(atis, rep, lax), shown) // kept where the airport first appears (nearest), ATIS stands in
    }

    @Test fun airportFrequenciesInListeningOrder() {
        val all = listOf(apt("KTOA", "GND", 120.9), apt("KTOA", "TWR", 124.0), apt("KLAX", "TWR", 119.8), apt("KTOA", "ATIS", 125.6))
        assertEquals(listOf("ATIS", "TWR", "GND"), airportFrequencies(all, "KTOA").map { it.notes!!.substringBefore(" ·") })
    }

    @Test fun onlyStationsAtMySpotMoveAside() {
        val here = rpt("HERE", 146.94, lat = 33.7400, lon = -118.2800); val block = rpt("BLOCK", 146.88, lat = 33.7440, lon = -118.2800)
        assertEquals(setOf(here.id), besideMe(listOf(here, block), 33.7401 to -118.2801))
        assertEquals(emptySet<String>(), besideMe(listOf(here, block), null))
    }
}
