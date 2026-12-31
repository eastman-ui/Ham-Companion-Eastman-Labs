package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RfChannel
import com.eastmanlabs.hamcompanion.radio.TxBand
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelPlanTest {
    private val old = ch(0, "OLDCH", rxHz = 145_230_000)
    private val snap = RadioSnapshot(
        "AA:BB", "1.5", listOf(RadioGroup(0, "G1", listOf(old, emptyCh(1), emptyCh(2), ch(3, "KEEP")))),
        startGroup = 0, txBands = listOf(TxBand(136, 174), TxBand(400, 520)), readAt = 0, writable = true, notes = emptyList(),
    )
    private val ni6bb = Channel("NI6BB2", rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(103.5)))

    @Test fun fillsEmptySlot() {
        val p = ChannelPlan(snap)
        assertTrue(p.place(0, ni6bb, 0, 1, null).isSuccess)
        val c = p.changes.single()
        assertEquals(0 to 1, c.group to c.slot); assertTrue(c.before.isEmpty)
        assertEquals(146_880_000L, c.after.rxHz); assertEquals(1, (c.after as RfChannel).id); assertEquals("NI6BB2", c.after.nameText)
        assertEquals(0, c.stagedIndex); assertNull(c.note)
    }

    @Test fun a70cmRepeaterWithA2mOffsetIsReceiveOnly() {
        fun note(output: Double, input: Double, source: String = "hearham") = ChannelPlan(snap).run {
            place(0, Channel("X", rpt("X", output, input = input).copy(source = source)), 0, 1, null).getOrThrow(); changes.single().run { assertEquals(note != null, after.txDisabled); note } }
        assertEquals(NOTE_ODD_OFFSET, note(446.8, 447.4)); assertEquals(NOTE_ODD_OFFSET, note(438.225, 437.625))
        assertNull(note(446.8, 441.8)); assertNull(note(146.88, 146.28)); assertNull(note(446.8, 447.4, "mine"))
        // Editing it to the right offset lets it transmit again.
        val p = ChannelPlan(snap); p.place(0, Channel("X", rpt("X", 446.8, input = 447.4).copy(source = "hearham")), 0, 1, null)
        p.edit(0, 1, "X", 446.8, -5.0, "").getOrThrow(); assertNull(p.changes.single().note); assertFalse(p.changes.single().after.txDisabled)
    }

    @Test fun editingKeepsAChannelReceiveOnlyWhenAsked() {
        fun edited(rxOnly: Boolean, mhz: Double = 146.52) = ChannelPlan(snap).run { edit(0, 1, "X", mhz, 0.0, "", rxOnly = rxOnly).getOrThrow(); changes.single() }
        assertTrue(edited(true).after.txDisabled); assertEquals(NOTE_RX_ONLY, edited(true).note)
        assertFalse(edited(false).after.txDisabled); assertNull(edited(false).note)
        assertTrue(edited(false, 162.55).after.txDisabled) // outside the ham bands it can't be turned off
    }

    @Test fun replaceDeletes() {
        val p = ChannelPlan(snap)
        assertTrue(p.place(0, ni6bb, 0, 0, OldChannel.Delete).isSuccess)
        val c = p.changes.single()
        assertEquals(old, c.before); assertEquals("NI6BB2", c.after.nameText)
    }

    @Test fun replaceMoves() {
        val p = ChannelPlan(snap)
        assertTrue(p.place(0, ni6bb, 0, 0, OldChannel.MoveTo(1)).isSuccess)
        assertEquals(2, p.changes.size)
        val (a, b) = p.changes
        assertEquals(0, a.slot); assertEquals("NI6BB2", a.after.nameText)
        assertEquals(1, b.slot); assertEquals(old.copy(id = 1), b.after); assertNull(b.stagedIndex)
    }

    @Test fun moveNeedsFreeSlot() {
        val p = ChannelPlan(snap)
        assertTrue(p.place(0, ni6bb, 0, 0, OldChannel.MoveTo(3)).isFailure)
        assertTrue(p.changes.isEmpty())
        assertEquals(1, p.firstFree(0))
        p.place(0, ni6bb, 0, 1, null); p.place(0, ni6bb, 0, 2, null)
        assertNull(p.firstFree(0))
        assertTrue(p.place(0, ni6bb, 0, 0, OldChannel.MoveTo(1)).isFailure)
    }

    @Test fun occupiedNeedsDecision() {
        val r = ChannelPlan(snap).place(0, ni6bb, 0, 0, null)
        assertEquals("Choose what happens to OLDCH", r.exceptionOrNull()?.message)
    }

    @Test fun gmrsReceiveOnly() {
        val p = ChannelPlan(snap)
        p.place(0, Channel("WRAA1G", rpt("WRAA123", 462.675, input = 467.675, kind = StationKind.Gmrs)), 0, 1, null)
        val c = p.changes.single()
        assertTrue(c.after.txDisabled); assertEquals(NOTE_GMRS, c.note)
    }

    @Test fun outOfBandReceiveOnly() {
        val p = ChannelPlan(snap)
        p.place(0, Channel("W6X", rpt("W6X", 146.94, input = 222.0)), 0, 1, null)
        val c = p.changes.single()
        assertTrue(c.after.txDisabled); assertEquals("receive only — outside this radio's transmit bands", c.note)
    }

    @Test fun nonHamReceiveOnly() {
        val p = ChannelPlan(snap)
        p.place(0, Channel("MURS1", rpt(null, 151.82, input = 151.82)), 0, 1, null)
        val c = p.changes.single()
        assertTrue(c.after.txDisabled); assertEquals("receive only — not a ham frequency", c.note)
    }

    @Test fun normalStationTransmits() {
        val p = ChannelPlan(snap.copy(groups = listOf(snap.groups[0].copy(channels = snap.groups[0].channels.toMutableList().also {
            it[1] = com.eastmanlabs.hamcompanion.radio.decodeRfChannel(com.eastmanlabs.hamcompanion.radio.record(id = 1, rxHz = 0, txHz = 0, flags = 1 shl 4))!!
        }))))
        p.place(0, ni6bb, 0, 1, null)
        assertFalse(p.changes.single().after.txDisabled)
    }

    @Test fun dmrBlocked() {
        val dmr = Channel("K6DMR70", rpt("K6DMR", 445.0, mode = "DMR"))
        val p = ChannelPlan(snap)
        assertEquals("DMR — not for this radio", p.blocker(dmr))
        assertTrue(p.place(0, dmr, 0, 1, null).isFailure)
        assertNull(p.blocker(ni6bb))
    }

    @Test fun undoRestores() {
        val p = ChannelPlan(snap)
        p.place(0, ni6bb, 0, 1, null); p.undo(0, 1)
        assertTrue(p.changes.isEmpty())
        p.place(0, ni6bb, 0, 0, OldChannel.MoveTo(2)); p.undo(0, 0)
        assertTrue(p.changes.isEmpty())
        p.place(0, ni6bb, 0, 0, OldChannel.MoveTo(2)); p.undo(0, 2)
        assertTrue(p.changes.isEmpty())
    }

    @Test fun clearEmptiesSlotAndUndoRestores() {
        val p = ChannelPlan(snap)
        p.clear(0, 3)
        val c = p.changes.single()
        assertEquals(0 to 3, c.group to c.slot); assertTrue(c.after.isEmpty); assertEquals("", c.after.nameText)
        assertEquals(3, (c.after as RfChannel).id); assertEquals(0L, c.after.txHz)
        p.clear(0, 1) // already empty: nothing to do
        assertEquals(1, p.changes.size)
        p.undo(0, 3)
        assertTrue(p.changes.isEmpty())
    }

    // Reported: Fill zone put only 16 of 35 channels into an empty RT-950 zone.
    @Test fun emptyFerriteZoneTakesThirtyFive() {
        val read = com.eastmanlabs.hamcompanion.radio.ferrite.FerriteRead("v0.9.18",
            mapOf(4 to com.eastmanlabs.hamcompanion.radio.ferrite.newFerriteZone(4, "Trip").bytes), emptyMap())
        val p = ChannelPlan(com.eastmanlabs.hamcompanion.radio.ferrite.ferriteSnapshot("50:F8", read, 0))
        repeat(35) { i ->
            val slot = p.firstFree(4) ?: error("no free slot for channel ${i + 1}")
            assertTrue(p.place(i, Channel("R$i", rpt("R$i", 146.52 + i * 0.015)), 4, slot, null).isSuccess)
        }
    }

    @Test fun airbandOnlyOnFerrite() {
        val atis = Channel("KTOA-ATIS", rpt("KTOA", 125.6, mode = "AM", input = 125.6, kind = StationKind.Airport))
        val fe = ChannelPlan(com.eastmanlabs.hamcompanion.radio.ferrite.ferriteSnapshot("50:F8",
            com.eastmanlabs.hamcompanion.radio.ferrite.FerriteRead("v0.9.18", mapOf(0 to com.eastmanlabs.hamcompanion.radio.ferrite.newFerriteZone(0, "Air").bytes), emptyMap()), 0))
        assertNull(fe.blocker(atis))
        assertEquals("AM — not for this radio", ChannelPlan(snap).blocker(atis)) // UV-Pro
    }

    @Test fun miniAirbandNoaaAndGmrsAreReceiveOnly() {
        val image = ByteArray(com.eastmanlabs.hamcompanion.radio.uv5rmini.MINI_IMAGE) { 0xFF.toByte() }
        val mini = ChannelPlan(com.eastmanlabs.hamcompanion.radio.uv5rmini.miniSnapshot("AA", "5RMINI", image, 0))
        val atis = Channel("KTOA", rpt("KTOA", 125.6, mode = "AM", input = 125.6, kind = StationKind.Airport))
        assertNull(mini.blocker(atis))
        assertTrue(mini.place(0, atis, 0, 0, null).isSuccess)
        assertTrue(mini.changes.single().after.txDisabled)
        mini.undo(0, 0)
        val noaa = Channel("NOAA1", rpt(null, 162.4, input = 162.4))
        assertTrue(mini.place(0, noaa, 0, 0, null).isSuccess)
        assertTrue(mini.changes.single().after.txDisabled)
        mini.undo(0, 0)
        val gmrs = Channel("GMRS", rpt("WRAA", 462.675, input = 467.675, kind = StationKind.Gmrs))
        assertTrue(mini.place(0, gmrs, 0, 0, null).isSuccess)
        assertTrue(mini.changes.single().after.txDisabled)
        assertEquals(NOTE_GMRS, mini.changes.single().note)
        assertEquals("Out of UV-5R Mini range", mini.blocker(Channel("UHF", rpt("X", 223.5, input = 223.5))))
    }
}
