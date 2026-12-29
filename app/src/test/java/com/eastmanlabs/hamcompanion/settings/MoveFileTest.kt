package com.eastmanlabs.hamcompanion.settings

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.callsign.CallLog
import com.eastmanlabs.hamcompanion.callsign.CallLogEntry
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.staging.SavedPresets
import com.eastmanlabs.hamcompanion.staging.savedReceiveOnly
import com.eastmanlabs.hamcompanion.staging.savedStation
import com.eastmanlabs.hamcompanion.station.RepeaterDraft
import com.eastmanlabs.hamcompanion.station.StationDb
import com.eastmanlabs.hamcompanion.station.StationRepository
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.trip.LatLon
import com.eastmanlabs.hamcompanion.trip.Route
import com.eastmanlabs.hamcompanion.trip.Trip
import com.eastmanlabs.hamcompanion.trip.TripStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class MoveFileTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private fun prefs(name: String) = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)

    private inner class Phone(dir: File) {
        val log = CallLog(File(dir, "calllog.json")); val presets = SavedPresets(File(dir, "presets.json")); val trips = TripStore(File(dir, "trips"))
        val stations = StationRepository(Room.inMemoryDatabaseBuilder(ctx, StationDb::class.java).allowMainThreadQueries().build().stations())
        val move = MoveFile(ctx, log, presets, stations, trips)
    }
    private fun contact(call: String, at: Long) = CallLogEntry(0, call, null, at, "DM03", null, 146.52, "", "FM")
    private val repeater = RepeaterDraft(callsign = "W1AW", output = "146.94", offset = "-0.6", txTone = "100.0", lat = "41.7", lon = "-72.7").toStation().getOrThrow()
    private fun channel(notes: String? = null) = Channel("CALL", savedStation("saved:0", 146.52, 146.52, Tone.Ctcss(100.0), Tone.None, "FM", notes))
    private fun clearPrefs() = listOf("aprs", "aprs_is", "theme", "map", "packet", "winlink").forEach { prefs(it).edit().clear().commit() }

    @Test fun everythingArrivesOnTheNewPhone() = runBlocking {
        val old = Phone(tmp.newFolder())
        ListenPrefs(ctx).apply { setCallsign("W1AW"); aprsSsid = 9; radiusKm = 50 }
        prefs("theme").edit().putString("palette", "Night").putBoolean("contours", false).commit()
        prefs("map").edit().putInt("sightFeet:mine:W1AW", 40).commit()
        old.log.add(contact("N6ABC", 1_000)); old.presets.save("Local", listOf(channel("Receive only")))
        old.stations.saveMine(listOf(repeater)); old.trips.save(Trip("Home", LatLon(1.0, 2.0), "Work", LatLon(3.0, 4.0), Route(listOf(LatLon(1.0, 2.0), LatLon(3.0, 4.0)), 5.0, true)))
        val file = old.move.export()
        clearPrefs()

        val new = Phone(tmp.newFolder())
        new.move.restore(MoveFile.read(file))
        assertEquals("W1AW-9", ListenPrefs(ctx).aprsCall); assertEquals(50, ListenPrefs(ctx).radiusKm)
        assertEquals("Night", prefs("theme").getString("palette", null)); assertFalse(prefs("theme").getBoolean("contours", true))
        assertEquals(40, prefs("map").getInt("sightFeet:mine:W1AW", 0))
        assertEquals(listOf("N6ABC" to "FM"), new.log.entries.value.map { it.call to it.mode })
        assertTrue("receive only stays receive only", new.presets.load().single().channels.single().station.savedReceiveOnly)
        assertEquals(listOf(repeater), new.stations.mine()); assertEquals(old.trips.list(), new.trips.list())
    }

    @Test fun passwordsRadiosAndAutomaticSendingStayBehind() = runBlocking {
        prefs("winlink").edit().putString("password", "SEALED-PW").putString("connectVia", "radio").commit()
        prefs("aprs_is").edit().putString("passcode", "SEALED-CODE").commit()
        ListenPrefs(ctx).apply { radioOn = true; internetOn = true; sdrOn = true; beaconMinutes = 10; radioAddress = "AA:BB:CC:DD:EE:FF" }
        val file = Phone(tmp.newFolder()).move.export()
        for (secret in listOf("SEALED", "password", "passcode", "AA:BB", "radioOn", "internetOn", "sdrOn", "beaconMinutes")) assertFalse(secret, secret in file)
        assertTrue("connectVia" in file)
    }

    @Test fun aFileCannotSwitchOnSendingOrStoreBadSettings() = runBlocking {
        val p = Phone(tmp.newFolder())
        val file = JSONObject(p.move.export()).put("settings", JSONObject("""{"aprs":{"beaconMinutes":10,"radioOn":true,"callsign":"not a call","aprsSsid":99,"radiusKm":"far"},
            "theme":{"contours":"yes"},"winlink":{"password":"x"},"other":{"a":1}}""")).toString()
        p.move.restore(MoveFile.read(file))
        assertTrue(prefs("aprs").all.isEmpty()); assertTrue(prefs("theme").all.isEmpty())
        assertTrue(prefs("winlink").all.isEmpty()); assertTrue(prefs("other").all.isEmpty())
    }

    @Test fun restoringTwiceAddsNothingTwiceAndKeepsNewContacts() = runBlocking {
        val old = Phone(tmp.newFolder()); old.log.add(contact("N6ABC", 1_000)); old.presets.save("Local", listOf(channel()))
        val data = MoveFile.read(old.move.export())
        val new = Phone(tmp.newFolder()); new.log.add(contact("W6XYZ", 2_000))
        new.move.restore(data); new.move.restore(data)
        assertEquals(listOf("W6XYZ", "N6ABC"), new.log.entries.value.map { it.call })
        assertEquals(2, new.log.entries.value.map { it.id }.toSet().size); assertEquals(1, new.presets.load().size)
    }

    @Test fun refusesOtherDamagedAndNewerFiles() {
        val good = runBlocking { Phone(tmp.newFolder()).move.export() }
        for (bad in listOf("", "hello", "{}", """{"presets":[]}""", good.dropLast(5), JSONObject(good).put("version", 2).toString(),
            JSONObject(good).put("repeaters", org.json.JSONArray("""[{"id":"hearham:1"}]""")).toString()))
            assertThrows(bad.take(40), IOException::class.java) { MoveFile.read(bad) }
        assertTrue(assertThrows(IOException::class.java) { MoveFile.read(JSONObject(good).put("version", 2).toString()) }.message!!.contains("Update"))
    }
}
