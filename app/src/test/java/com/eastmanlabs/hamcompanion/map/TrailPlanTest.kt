package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.trip.Hike
import com.eastmanlabs.hamcompanion.trip.LatLon
import com.eastmanlabs.hamcompanion.trip.TrailTile
import com.eastmanlabs.hamcompanion.trip.TrailWay
import com.eastmanlabs.hamcompanion.trip.tripFromJson
import com.eastmanlabs.hamcompanion.trip.tripJson
import com.eastmanlabs.hamcompanion.trip.tripMiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class TrailPlanTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    @After fun stop() = scope.cancel()
    private val a = LatLon(39.774, -105.254); private val b = LatLon(39.766, -105.243)

    private class Fake : TrailSource {
        val have = mutableMapOf<TrailTile, Long>(); var online = true; var fails: String? = null; var asked = 0
        override fun has(t: TrailTile) = t in have
        override fun saved() = have.toList()
        override fun delete(t: TrailTile) { have -= t }
        override fun size(t: TrailTile) = if (online) 37_000_000L else throw IOException("offline")
        override fun download(t: TrailTile, onBytes: (Long) -> Unit) { if (!online) throw IOException("offline"); onBytes(37_000_000); have[t] = 37_000_000 }
        override fun route(points: List<LatLon>): TrailWay { asked++; fails?.let { throw IOException(it) }; return TrailWay(points, 2.34, Hike(1234, 90), points.map { 0.02 }) }
        override fun stop() {}
    }
    private fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!what()) { check(System.currentTimeMillis() < end) { "waited too long" }; Thread.sleep(5) } }

    @Test fun plansAHike() {
        val f = Fake(); val p = TrailPlan(f, scope); assertFalse(p.on); p.start(); assertEquals("Tap the map where you'll start" to false, planStatus(p))
        p.add(a); wait { p.megabytes != null }; assertEquals("The trails for this area have to be downloaded once, 37 MB. Then it works without a signal.", planStatus(p).first)
        p.download(); wait { p.progress == null && p.missing.isEmpty() && !p.busy }; assertEquals("Now tap where you're going" to false, planStatus(p)); assertEquals(0, f.asked)
        f.online = false
        p.add(b); wait { p.way != null }; assertEquals("2.3 mi · 1,234 ft up · 90 ft down" to false, planStatus(p)); assertNull(offNote(p.way!!))
        val t = p.trip("Galbraith")!!; assertEquals(t, tripFromJson(JSONObject(tripJson(t).toString()))); assertEquals(a, t.from); assertEquals(b, t.to); assertEquals("2.3 mi · 1,234 ft up · 90 ft down", tripMiles(t))
        p.close(); assertFalse(p.on); assertTrue(p.points.isEmpty())
        p.start(t); assertEquals(listOf(a, b), p.points); wait { p.way != null }
    }

    @Test fun saysWhatIsWrong() {
        val f = Fake().apply { online = false }; val p = TrailPlan(f, scope); p.start(); p.add(a); wait { p.missing.isNotEmpty() }
        p.download(); wait { p.problem != null }; assertEquals("The download didn't finish (offline). It needs internet.", p.problem); assertNull(p.progress)
        p.missing.forEach { f.have[it] = 1 }; f.fails = "Those points aren't joined by trails."; p.add(b); wait { p.problem != null && !p.busy }; assertEquals("Those points aren't joined by trails." to true, planStatus(p)); assertNull(p.trip("x"))
        f.fails = null; p.undo(); wait { !p.busy }; assertEquals(listOf(a), p.points); assertNull(p.problem)
        p.add(LatLon(41.5, -105.0)); assertEquals("too far is turned down", listOf(a), p.points); assertTrue(planStatus(p).second)
        assertEquals("Point 2 is 0.4 mi from the nearest trail or road.", offNote(TrailWay(listOf(a), 1.0, Hike(0, 0), listOf(0.0, 0.4))))
    }
}
