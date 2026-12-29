package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class RadioFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_766_300_000_000L
    private fun files() = RadioFiles(tmp.root) { clock }

    @Test fun backupsInSameMillisecondBothKept() {
        val f = files()
        val a = f.saveBackup(snap); val b = f.saveBackup(snap)
        org.junit.Assert.assertNotEquals(a, b)
        org.junit.Assert.assertEquals(2, f.backups().size)
    }

    private val snap = RadioSnapshot(
        address = "AA:BB", firmware = "1.5",
        groups = listOf(
            RadioGroup(0, "Local", listOf(ch(0, "NI6BB2"), emptyCh(1))),
            RadioGroup(1, "Travel", listOf(decodeRfChannel(record(id = 0, dmr = byteArrayOf(0x53, 0x80.toByte())))!!)),
        ),
        startGroup = 1, txBands = listOf(TxBand(136, 174)), readAt = 42L, writable = true, notes = listOf("a note"),
    )

    @Test fun jsonRoundTrip() = assertEquals(snap, radioSnapshotFromJson(snap.toJson()))

    @Test fun latestSnapshotSaved() {
        val f = files()
        f.saveSnapshot(snap)
        assertEquals(snap, f.loadSnapshot())
    }

    @Test fun backupVerified() {
        val f = files()
        val b = f.saveBackup(snap)
        assertTrue(b.exists()); assertEquals(b, f.backups().first()); assertEquals(snap, f.loadBackup(b))
    }

    @Test fun backupsNewestFirst() {
        val f = files()
        val a = f.saveBackup(snap); clock += 500
        val b = f.saveBackup(snap)
        assertEquals(listOf(b, a), f.backups())
    }

    @Test(expected = IOException::class) fun corruptBackupThrows() {
        val f = files()
        val b = f.saveBackup(snap)
        b.writeText(b.readText().take(40))
        f.loadBackup(b)
    }
}

@RunWith(RobolectricTestRunner::class)
class RadioFilesRt950Test {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()
    private val fake = com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950()
    private val rt = com.eastmanlabs.hamcompanion.radio.rt950.rt950Snapshot("AA:BB",
        com.eastmanlabs.hamcompanion.radio.rt950.Rt950Image("RT-950", fake.mem, fake.aprs), readAt = 5L)

    @Test fun rt950RoundTrip() {
        val back = radioSnapshotFromJson(rt.toJson())
        org.junit.Assert.assertEquals(rt, back)
        org.junit.Assert.assertEquals(RadioModel.Rt950, back.model)
        org.junit.Assert.assertEquals(10, back.groups.size); org.junit.Assert.assertEquals(990, back.groups.sumOf { it.channels.size })
        org.junit.Assert.assertEquals("N2NSA", back.groups[0].channels[1].nameText)
    }

    @Test fun latestPerModel() {
        val f = RadioFiles(tmp.root)
        val uv = RadioSnapshot("CC:DD", "1.5", listOf(RadioGroup(0, "G1", listOf(ch(0)))), 0, emptyList(), 1L, true, emptyList())
        f.saveSnapshot(uv); f.saveSnapshot(rt)
        org.junit.Assert.assertEquals(uv, f.loadSnapshot(RadioModel.UvPro))
        org.junit.Assert.assertEquals(rt, f.loadSnapshot(RadioModel.Rt950))
        org.junit.Assert.assertEquals(RadioModel.UvPro, radioSnapshotFromJson(uv.toJson()).model) // files without "model" are UV-Pro
    }

    @Test fun backupAndBinCopy() {
        val f = RadioFiles(tmp.root)
        val b = f.saveBackup(rt)
        org.junit.Assert.assertArrayEquals(fake.mem + fake.aprs, f.binCopy(b))
    }
}

@RunWith(RobolectricTestRunner::class)
class RadioFilesMiniTest {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun miniRoundTripAndSeparateLatest() {
        val image = ByteArray(com.eastmanlabs.hamcompanion.radio.uv5rmini.MINI_IMAGE) { 0xFF.toByte() }
        com.eastmanlabs.hamcompanion.radio.uv5rmini.FakeMini.record(146.52, 146.52, 0, "CALLSIGNLONG").copyInto(image, 0)
        val mini = com.eastmanlabs.hamcompanion.radio.uv5rmini.miniSnapshot("11:22", "5RMINI", image, 9L)
        val back = radioSnapshotFromJson(mini.toJson())
        org.junit.Assert.assertEquals(mini, back)
        org.junit.Assert.assertEquals("CALLSIGNLONG", back.groups[0].channels[0].nameText)
        val f = RadioFiles(tmp.root)
        f.saveSnapshot(mini)
        org.junit.Assert.assertEquals(mini, f.loadSnapshot(RadioModel.Uv5rMini))
        org.junit.Assert.assertNull(f.loadSnapshot(RadioModel.UvPro))
    }
}
