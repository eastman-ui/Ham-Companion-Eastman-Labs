package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FerriteSessionTest {
    private val radio = FakeFerrite()
    private fun session(pin: String? = null, r: FakeFerrite = radio) = FerriteSession(r, { pin }, quietMs = 300)
    private fun renamed(b: ByteArray, name: String) = (FerriteChannel(990, b, 0).withName(name) as FerriteChannel).bytes!!

    @Test fun readsZonesAndChannels() = runBlocking {
        radio.channels[5] = FE_CH990.copyOf().also { it.put16(0, 5) }
        val r = session().readAll()
        assertEquals("v0.9.18", r.version)
        assertEquals(setOf(0), r.zones.keys); assertEquals(setOf(5, 990), r.channels.keys)
        assertArrayEquals(FE_CH990, r.channels[990])
    }

    @Test fun refusesOtherRequests() = runBlocking {
        for (t in listOf(0x30, 0x31, 0x54, 0x20, 0x21, 0x11, 0x13, 0x18)) {
            try { session().guard(t, byteArrayOf(2)); fail("sent $t") } catch (e: RadioError) { }
        }
        assertTrue(radio.types.isEmpty())
    }

    @Test fun pinAskedWhenNeeded() = runBlocking {
        val r = FakeFerrite(pin = "2468")
        assertEquals(1, session("2468", r).readAll().channels.size)
        assertEquals(1, r.auths)
    }

    @Test fun wrongPinSentOnce() = runBlocking {
        val r = FakeFerrite(pin = "2468")
        try { session("1111", r).readAll(); fail() } catch (e: RadioError) { assertTrue(e.message!!, e.message!!.contains("PIN")) }
        assertEquals(1, r.auths)
    }

    @Test fun noPinGivenStops() = runBlocking {
        val r = FakeFerrite(pin = "2468")
        try { session(null, r).readAll(); fail() } catch (e: RadioError) { assertTrue(e.message!!.contains("PIN")) }
        assertEquals(0, r.auths)
    }

    @Test fun writeOnlyChanged() = runBlocking {
        radio.channels[5] = FE_CH990.copyOf().also { it.put16(0, 5) }
        val s = session(); val r = s.readAll()
        val want = mapOf(990 to renamed(FE_CH990, "NOAA1"), 5 to r.channels[5])
        val bad = s.writeChannels(r.channels, want, mapOf(0 to "Weather"))
        assertTrue(bad.isEmpty())
        assertEquals("NOAA1", FerriteChannel(990, radio.channels[990], 0).nameText)
        assertEquals(1, radio.types.count { it == 0x18 })
    }

    @Test fun deletesBeforeAdds() = runBlocking {
        val s = session(); val r = s.readAll()
        val add = FE_CH990.copyOf().also { it.put16(0, 991) }
        s.writeChannels(r.channels, mapOf(990 to null, 991 to add), mapOf(0 to "Weather"))
        assertEquals(setOf(991), radio.channels.keys)
    }

    @Test fun staleChannelRefused() = runBlocking {
        val s = session(); val r = s.readAll()
        radio.channels[990] = renamed(FE_CH990, "KEYPAD")
        try { s.writeChannels(r.channels, mapOf(990 to renamed(FE_CH990, "APP")), mapOf(0 to "Weather")); fail() }
        catch (e: RadioError) { assertTrue(e.message!!, e.message!!.contains("changed on the radio")) }
        assertFalse(radio.types.contains(0x13))
        assertEquals("KEYPAD", FerriteChannel(990, radio.channels[990], 0).nameText)
    }

    @Test fun zoneChangedRefused() = runBlocking {
        val s = session(); val r = s.readAll()
        radio.zones[0] = FerriteZone(0, FE_ZONE0).renamed("Other").bytes
        try { s.writeChannels(r.channels, mapOf(990 to renamed(FE_CH990, "APP")), mapOf(0 to "Weather")); fail() }
        catch (e: RadioError) { assertTrue(e.message!!.contains("zones")) }
        assertFalse(radio.types.contains(0x13))
    }

    @Test fun brokenAnswerRetried() = runBlocking {
        radio.cutNextAnswer = true
        assertEquals(1, session().readAll().channels.size)
        assertTrue(radio.types.count { it == 0x01 } >= 2)
    }

    @Test fun requestDamagedOnTheWaySentAgain() = runBlocking {
        radio.garbled = 2
        assertEquals(1, session().readAll().channels.size)
        radio.garbled = 1000
        try { session().readAll(); fail() } catch (e: RadioError) { assertTrue(e.message!!, e.message!!.contains("bad frame")) }
    }

    @Test fun silentRadioGivesUp() = runBlocking {
        radio.dropAnswers = 1000
        try { session().readAll(); fail() } catch (e: RadioError) { assertTrue(e.message!!, e.message!!.contains("didn't answer")) }
    }

    @Test fun zoneRenameReadBack() = runBlocking {
        val s = session(); s.readAll()
        s.writeZone(FerriteZone(0, FE_ZONE0).renamed("Trip"), base = FE_ZONE0)
        assertEquals("Trip", FerriteZone(0, radio.zones[0]!!).name)
        s.writeZone(newFerriteZone(1, "Drive"), base = null)
        assertEquals("Drive", FerriteZone(1, radio.zones[1]!!).name)
        assertEquals(setOf(0, 1), radio.zones.keys)
    }

    @Test fun newZoneReadDoesNotAskPastTheZoneList() = runBlocking {
        val s = session(); s.readAll()
        // A READ_MANY of zone 1 while the radio only has zone 0 is what used to stop the write.
        s.writeZone(newFerriteZone(1, "Drive"), base = null)
        assertEquals("Drive", FerriteZone(1, radio.zones[1]!!).name)
        assertTrue(radio.types.contains(0x13))
        assertTrue(radio.types.contains(0x18))
    }

    @Test fun zoneChangedOnRadioNotOverwritten() = runBlocking {
        val s = session(); s.readAll()
        radio.zones[0] = FerriteZone(0, FE_ZONE0).renamed("Keypad").bytes
        try { s.writeZone(FerriteZone(0, FE_ZONE0).renamed("App"), base = FE_ZONE0); fail() } catch (e: RadioError) { assertTrue(e.message!!.contains("Nothing was written")) }
        radio.zones[1] = newFerriteZone(1, "New").bytes
        try { s.writeZone(newFerriteZone(1, "Mine"), base = null); fail() } catch (e: RadioError) { }
        assertFalse(radio.types.contains(0x13))
        assertEquals("Keypad", FerriteZone(0, radio.zones[0]!!).name)
    }

    @Test fun endmarkerSentWhenWriteCancelled() = runBlocking {
        val s = session(); val r = s.readAll()
        radio.ignoreWriteMany = true
        val job = launch { runCatching { s.writeChannels(r.channels, mapOf(990 to renamed(FE_CH990, "X")), mapOf(0 to "Weather")) } }
        while (!radio.types.contains(0x18)) delay(10)
        job.cancelAndJoin()
        assertTrue(radio.types.contains(0x14))
    }

    @Test fun endlessNoiseDoesNotHang() = runBlocking {
        val noisy = object : com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port {
            override val incoming = kotlinx.coroutines.channels.Channel<ByteArray>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            override val log: (String) -> Unit = {}
            override suspend fun reopen() {}
            override suspend fun write(bytes: ByteArray) {}
        }
        val feed = launch { while (true) { noisy.incoming.send(byteArrayOf(0x55, 0x55)); delay(20) } }
        val got = withTimeout(10_000) { probeFerrite(noisy, quietMs = 100) }
        feed.cancel()
        assertFalse(got)
    }

    @Test fun lostStatusUpdateIsAskedForAgain() = runBlocking {
        radio.breakEvents = 1
        assertEquals(64, session().liveStatus(waitMs = 3_000, restartMs = 500)!!.batteryPercent)
        assertEquals(2, radio.types.count { it == 0x50 } - 1) // two subscribes, then one unsubscribe
    }

    @Test fun liveStatusBattery() = runBlocking {
        radio.battery = 64
        val st = session().liveStatus()!!
        assertEquals(64, st.batteryPercent); assertFalse(st.receiving)
        assertEquals(listOf(0x01, 0x50, 0x50), radio.types)
    }

    @Test fun slotsReadAllThree() = runBlocking {
        val s = session().also { it.hello() }.slots()
        assertEquals(listOf(146_520_000L, 162_400_000L, 144_390_000L), s.map { it.hz })
        assertEquals(990, s[1].channel)
        assertEquals(null, s[0].channel)
        assertTrue(s[0].active)
    }

    @Test fun tuneSendsFreqVfoActiveOnly() = runBlocking {
        val t = session().also { it.hello() }.tune(0, 147_000_000)
        assertArrayEquals(byteArrayOf(0, 0x61, 0xE0.toByte(), 0x4D, 0xE0.toByte(), 0), radio.slotWrites.last())
        assertEquals(147_000_000L, t.hz); assertEquals(null, t.channel); assertTrue(t.active)
    }

    @Test fun guardRefusesOtherSlotMasks() = runBlocking {
        for (p in listOf(byteArrayOf(0, 0x04, 5), byteArrayOf(0, 0x80.toByte(), 0, 0, 0, 0, 0), byteArrayOf(0, 0x61, 1, 2, 3))) {
            try { session().guard(0x16, p); fail("sent ${p.toList()}") } catch (e: RadioError) { }
        }
        session().guard(0x16, byteArrayOf(1))
        session().guard(0x16, byteArrayOf(2, 0x61, 1, 2, 3, 4))
        assertTrue(radio.types.isEmpty())
    }

    @Test fun js8RequestsStayRefusedUntilTheJs8Screen() = runBlocking {
        val s = session()
        for (t in listOf(0x30, 0x32, 0x33, 0x67)) {
            try { s.guard(t, byteArrayOf(0)); fail("sent $t") } catch (e: RadioError) { }
        }
        s.beginJs8()
        s.guard(0x33, byteArrayOf(0))
        s.guard(0x32, byteArrayOf())
        s.guard(0x30, byteArrayOf(KEY_4.toByte(), 2))
        s.guard(0x67, byteArrayOf(14, 3) + "HELLO".toByteArray())
        s.guard(0x67, byteArrayOf(14, 4, 0))
        s.guard(0x67, byteArrayOf(18, 4))
        try { s.guard(0x30, byteArrayOf(0, 1)); fail("long press") } catch (e: RadioError) { }
        try { s.guard(0x67, byteArrayOf(9, 0)); fail("other control") } catch (e: RadioError) { }
        s.endJs8()
        try { s.guard(0x33, byteArrayOf(0)); fail("after close") } catch (e: RadioError) { }
        assertTrue(radio.types.isEmpty())
    }

    @Test fun js8ScreenReadsRowsAndSendsFreeText() = runBlocking {
        radio.uiText = JS8_UI + "x".repeat(200)
        val s = session().also { it.hello(); it.beginJs8() }
        val snap = parseJs8Ui(s.uiText())
        assertTrue(snap.onJs8)
        assertEquals("N0CALL HELLO", snap.heard.single().text)
        assertEquals(-8, snap.heard.single().snrDb)
        s.js8Send("hello!")
        assertEquals("HELLO", radio.js8Sent)
        s.js8Answer(0)
        assertEquals(0, radio.js8Answered)
        assertEquals(28_078_000L, s.js8Band(0))
        assertEquals(0, radio.js8Band)
        s.endJs8()
    }

    @Test fun tuneRefusalShowsRadioReason() = runBlocking {
        radio.refuseSlot = "out of band"
        try { session().also { it.hello() }.tune(0, 300_000_000); fail("no error") }
        catch (e: RadioError) { assertTrue(e.message, e.message!!.contains("out of band")) }
    }
}
