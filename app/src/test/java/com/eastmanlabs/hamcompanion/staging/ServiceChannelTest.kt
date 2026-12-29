package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Image
import com.eastmanlabs.hamcompanion.radio.rt950.rt950Snapshot
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceChannelTest {
    private val snap = rt950Snapshot("AA:BB", Rt950Image("RT-950", FakeRt950().mem, FakeRt950().aprs), 0L)
    private fun service(name: String, mhz: Double, notes: String?) = Channel(name, Station(
        "preset:$name", StationKind.Repeater, null, mhz, mhz, Tone.None, Tone.None, "FM", 0.0, 0.0, null, notes, "preset", LocalDate.of(2026, 12, 21)))

    @Test fun serviceChannelsPlanWithoutCrash() {
        val p = ChannelPlan(snap)
        // Pick free slots and place; if a slot is used the plan refuses with a message instead of crashing.
        val free = listOf(Pair(0, 1), Pair(0, 2))
        val stations = listOf(service("NOAA1", 162.4, null), service("MURS1", 151.82, "narrow"))
        stations.forEachIndexed { i, c ->
            val r = p.place(i, c, free[i].first, free[i].second, null)
            assertTrue(c.name, r.isSuccess || r.exceptionOrNull()?.message?.contains("Choose what happens") == true)
        }
    }
}
