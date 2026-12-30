package com.eastmanlabs.hamcompanion.drone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The messages were made with the Open Drone ID project's own encoder. The drone and places are made up. */
class RemoteIdTest {
    private val basic = "021254455354304558414d504c453030303030303031000000"
    private val location = "12222331fddb5eb117e79b6bc1b414e1144a080000150e0000"
    private val fast = "12355a16fddb5eb117e79b6bc1b414e1144a080000150e0000"
    private val unknown = "1203b5ff7e0000000000000000000000000000000000000000"
    private val self = "3200526f6f6620737572766579000000000000000000000000"
    private val system = "42011018b117187a6bc1010000000000000064140000000000"
    private val pack = "f21904$basic$location$self$system"
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun one(s: String) = droneMessages(hex(s)).single()

    @Test fun eachKind() {
        assertEquals(DroneId("TEST0EXAMPLE00000001", true, 2), one(basic)); assertEquals(DroneText("Roof survey"), one(self))
        assertEquals(DronePilot(39.7482, -104.9921, true), one(system))
        assertEquals(DroneSpot(39.7500123, -104.9912345, 2, 1672.5, 61.0, false, 12.25, -1.5, 215), one(location))
        assertEquals(DroneSpot(39.7500123, -104.9912345, 3, 1672.5, 61.0, true, 80.25, -1.5, 90), one(fast))
        assertTrue("no position yet", droneMessages(hex(unknown)).isEmpty())
    }

    @Test fun unknownPartsStayUnknown() {
        val known = hex(location); val b = hex(unknown); known.copyInto(b, 5, 5, 13); val s = droneMessages(b).single() as DroneSpot
        assertNull(s.altitude); assertNull(s.height); assertNull(s.speed); assertNull(s.climb); assertNull(s.course)
    }

    @Test fun packsAndEachWayOfSending() {
        assertEquals(4, droneMessages(hex(pack)).size)
        assertEquals(1, fromBluetooth(hex("0d07$location")).size); assertEquals(4, fromBluetooth(hex("0d07$pack")).size); assertTrue(fromBluetooth(hex("0c07$location")).isEmpty()); assertTrue(fromBluetooth(null).isEmpty())
        assertEquals(4, fromBeacon(hex("fa0bbc0d07$pack")).size); assertTrue(fromBeacon(hex("fa0bbd0d07$pack")).isEmpty())
        assertEquals(4, fromAware(hex("07$pack")).size)
    }

    @Test fun damagedMessagesNeverCrash() {
        val b = hex(pack); for (n in 0..b.size) droneMessages(b.copyOf(n)); val r = java.util.Random(1)
        repeat(20_000) { droneMessages(ByteArray(r.nextInt(240)).also(r::nextBytes), r.nextInt(4)) }
        assertTrue(droneMessages(hex("f219ff$basic")).isEmpty()); assertEquals("only what is whole", 1, droneMessages(hex("f21902$basic")).size)
        assertEquals(DroneText("ab"), one("3200" + "61016200" + "00".repeat(19)))
    }

    @Test fun putsTogetherWhatOneDroneSends() {
        var now = 1_000_000L; val t = DroneTracker { now }
        t.heard("bt A", droneMessages(hex(basic))); assertTrue("no position", t.list().isEmpty())
        t.heard("bt A", droneMessages(hex(location))); t.heard("bt A", droneMessages(hex(system)))
        now += 1000; t.heard("wifi B", droneMessages(hex(pack)))
        val d = t.list().single(); assertEquals("TEST0EXAMPLE00000001", d.title); assertEquals("Roof survey", d.text); assertEquals(now, d.heardAt); assertTrue(d.pilot!!.live); assertFalse(d.emergency)
        t.heard("wifi B", droneMessages(hex(fast)), now - 500); assertFalse("older than what it has", t.list().single().emergency)
        t.heard("bt C", droneMessages(hex(fast))); assertEquals(listOf("Drone", "TEST0EXAMPLE00000001"), t.list().map { it.title }.sorted())
        now += 200_000; assertTrue(t.list().isEmpty())
    }

    @Test fun floodsDontFillMemory() {
        val t = DroneTracker { 5 }; repeat(5_000) { t.heard("bt $it", droneMessages(hex(location))) }; assertEquals(200, t.list().size)
    }
}
