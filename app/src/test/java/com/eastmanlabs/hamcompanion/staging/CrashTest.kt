package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.TxBand
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Channel
import com.eastmanlabs.hamcompanion.radio.rt950.RT_MEMORY
import com.eastmanlabs.hamcompanion.radio.rt950.rt950Snapshot
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashTest {
    @Test fun noaaDoesNotCrash() {
        val fake = com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950()
        val snap = rt950Snapshot("AA:BB", Rt950Image("RT-950", fake.mem, fake.aprs), 0L)
        val p = ChannelPlan(snap)
        val noaa = Channel("NOAA1", com.eastmanlabs.hamcompanion.station.Station(
            "preset:NOAA1", com.eastmanlabs.hamcompanion.station.StationKind.Repeater, null, 162.4, 162.4,
            com.eastmanlabs.hamcompanion.station.Tone.None, com.eastmanlabs.hamcompanion.station.Tone.None, "FM", 0.0, 0.0, null, null, "preset", java.time.LocalDate.of(2026,12,21)))
        val first = p.firstFree(0)!!
        assertTrue(p.place(0, noaa, 0, first, null).isSuccess)
        val murs = Channel("MURS1", com.eastmanlabs.hamcompanion.station.Station(
            "preset:MURS1", StationKind.Repeater, null, 151.82, 151.82,
            com.eastmanlabs.hamcompanion.station.Tone.None, com.eastmanlabs.hamcompanion.station.Tone.None, "FM", 0.0, 0.0, null, "narrow", "preset", java.time.LocalDate.of(2026,12,21)))
        val second = p.firstFree(0)!!
        assertTrue(p.place(1, murs, 0, second, null).isSuccess)
        assertEquals(listOf("NOAA1", "MURS1"), p.changes.map { it.after.nameText })
        assertTrue(p.changes.all { it.after.txDisabled })
    }
}
