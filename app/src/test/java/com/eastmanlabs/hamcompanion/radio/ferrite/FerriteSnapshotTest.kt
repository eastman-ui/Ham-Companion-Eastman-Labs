package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.radioSnapshotFromJson
import com.eastmanlabs.hamcompanion.radio.toJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class FerriteSnapshotTest {
    private fun ch(n: Int, zone: Int) = FE_CH990.copyOf().also { it.put16(0, n); it.put16(2, zone) }
    private val read = FerriteRead("v0.9.18", mapOf(0 to FE_ZONE0), (990..996).associateWith { ch(it, 0) })

    @Test fun groupsAreZones() {
        val s = ferriteSnapshot("50:F8", read, 7L)
        assertEquals(RadioModel.Ferrite, s.model)
        assertEquals(1, s.groups.size)
        val g = s.groups[0]
        assertEquals(0, g.index); assertEquals("Weather", g.name)
        assertEquals(FE_ZONE_MAX, g.channels.size) // Fill zone may use every free slot Ferrite allows
        assertEquals(990, (g.channels[0] as FerriteChannel).number)
        assertTrue(g.channels.drop(7).all { it.isEmpty && (it as FerriteChannel).number == null && it.zone == 0 })
    }

    @Test fun emptyZoneStillShown() {
        val s = ferriteSnapshot("a", FerriteRead("v", mapOf(0 to FE_ZONE0, 4 to newFerriteZone(4, "Trip").bytes), emptyMap()), 0)
        assertEquals(listOf(0, 4), s.groups.map { it.index }); assertEquals(FE_ZONE_MAX, s.groups[1].channels.size)
    }

    @Test fun noZoneGroupLast() {
        val s = ferriteSnapshot("a", FerriteRead("v", mapOf(0 to FE_ZONE0), mapOf(3 to ch(3, FE_NO_ZONE), 990 to ch(990, 0))), 0)
        assertEquals(listOf(0, FE_NO_ZONE), s.groups.map { it.index }); assertEquals("No zone", s.groups[1].name)
    }

    @Test fun jsonRoundTrip() {
        val s = ferriteSnapshot("50:F8", read, 7L)
        assertEquals(s, radioSnapshotFromJson(s.toJson()))
    }

    @Test fun sharesTheRt950LatestFileAndBacksUp() {
        val f = RadioFiles(Files.createTempDirectory("fe").toFile())
        val s = ferriteSnapshot("50:F8", read, 7L)
        f.saveSnapshot(s); f.saveBackup(s)
        assertEquals(s, f.loadSnapshot(RadioModel.Rt950))
    }

    @Test fun appliedUpdatesRecords() {
        val s = ferriteSnapshot("a", read, 0)
        val s2 = ferriteApplied(s, mapOf(990 to null, 997 to ch(997, 0)))
        val nums = s2.groups[0].channels.mapNotNull { (it as FerriteChannel).number }
        assertEquals((991..997).toList(), nums)
        assertEquals(read.zones.keys, ferriteRecords(s2).zones.keys)
    }

    @Test fun showsUsedSlotsPlusSixteenEmpty() {
        assertEquals(FE_FREE_SLOTS, ferriteSlotsShown(FE_ZONE_MAX, lastUsed = -1))
        assertEquals(35 + FE_FREE_SLOTS, ferriteSlotsShown(FE_ZONE_MAX, lastUsed = 34))
        assertEquals(FE_ZONE_MAX, ferriteSlotsShown(FE_ZONE_MAX, lastUsed = 250))
    }
}
