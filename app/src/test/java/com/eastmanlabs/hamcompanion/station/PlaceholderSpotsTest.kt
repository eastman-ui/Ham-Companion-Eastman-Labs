package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderSpotsTest {
    private var n = 0
    private fun row(call: String, city: String?, lat: Double, lon: Double) =
        rpt(call, 146.0 + n * 0.01, lat = lat, lon = lon, city = city).copy(id = "hearham:${n++}", source = "hearham")

    private val far = listOf("Rochester, NY", "Clermont, FL", "Lubbock Texas", "Tomball, TX", "Dearborn, Mi", "West Grove, PA", "Folkston GA",
        "Laurel Ms", "Prescott, AZ", "Spencer, IN", "Canberra", "Salem, MO, US")
    private fun pile() = far.mapIndexed { i, c -> row("FAR$i", c, LAT, LON) }
    private fun List<Station>.get(call: String) = single { it.callsign == call }

    @Test fun manyTownsAtOneSpotLoseTheirLocationButStayListed() {
        val out = clearPlaceholderSpots(pile())
        assertEquals(far.size, out.size)
        out.forEach { assertFalse("${it.city}", it.hasLocation) }
    }

    @Test fun keepsRowsWhoseTownReallyIsThere() {
        val elsewhere = row("K6SYU", "Long Beach, California", 33.7784, -118.11877) // the directory places this town 3 miles away
        val out = clearPlaceholderSpots(pile() + row("KS6R", "Long Beach, CA", LAT, LON) + row("K2LB", "Long Beach, NY", LAT, LON) + elsewhere)
        assertTrue(out.get("KS6R").hasLocation)
        assertFalse("same name, other state", out.get("K2LB").hasLocation)
        assertEquals(elsewhere, out.get("K6SYU"))
    }

    @Test fun oneMountainWithManyRepeatersIsKept() {
        val site = List(40) { row("W6P$it", listOf("Mt Wilson", "Mt. Wilson, CA", "Pasadena, CA")[it % 3], 34.2269, -118.0661) }
        assertEquals(site, clearPlaceholderSpots(site))
    }

    @Test fun mountainListedUnderTheTownsItServesIsKept() {
        val towns = List(12) { "Valley Town ${'A' + it}, CA" }
        val rows = towns.mapIndexed { i, t -> row("SITE$i", t, 34.2269, -118.0661) } + towns.mapIndexed { i, t -> row("TOWN$i", t, 34.0 + i * 0.03, -118.2) }
        assertEquals(rows, clearPlaceholderSpots(rows))
    }

    @Test fun spellingsOfOneTownCountOnce() {
        val rows = List(12) { row("S$it", listOf("San Jose, CA", "SAN JOSE, California", "San Jose (CA)", "san  jose")[it % 4] + if (it > 8) "" else ", USA", 37.39, -121.885) }
        assertEquals(rows, clearPlaceholderSpots(rows))
    }

    @Test fun secondPassChangesNothing() {
        val once = clearPlaceholderSpots(pile() + row("KS6R", "Long Beach, CA", LAT, LON) + row("K6SYU", "Long Beach, CA", 33.7784, -118.11877))
        assertEquals(once, clearPlaceholderSpots(once))
    }

    private companion object { const val LAT = 33.735443; const val LON = -118.109104 }
}
