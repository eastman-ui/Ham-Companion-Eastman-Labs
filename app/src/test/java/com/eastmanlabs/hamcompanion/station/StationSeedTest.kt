package com.eastmanlabs.hamcompanion.station

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class StationSeedTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java)
        .allowMainThreadQueries().build()
    private val repo = StationRepository(db.stations())
    @After fun close() = db.close()

    private fun res(resource: String): ByteArray = javaClass.classLoader!!.getResourceAsStream(resource)!!.readBytes()
    private val files = mapOf(
        "seed/hearham.json" to res("hearham-sample.json"),
        "seed/winlink.json" to res("winlink-sample.json"),
        "seed/seed.properties" to "hearham_as_of=2026-12-20\n".toByteArray(),
        "seed/aprs-infra.json" to APRS_INFRA,
    )
    private val open: (String) -> InputStream = { ByteArrayInputStream(files.getValue(it)) }

    @Test fun seedsEmptyDatabase() = runTest {
        repo.seedIfEmpty(open)
        assertEquals(mapOf("hearham" to LocalDate.of(2026, 12, 20), "winlink" to LocalDate.of(2026, 12, 6),
            "aprs-is" to LocalDate.of(2026, 12, 21)), db.stations().asOfBySource())
        assertEquals(12 + 2 + 2, db.stations().search("").size)
        val digi = db.stations().search("N6PV").single()
        assertEquals(StationKind.AprsDigi, digi.kind); assertEquals(144.39, digi.outputMhz, 1e-9); assertEquals("PHG5360 digi", digi.notes)
        assertEquals(StationKind.AprsIgate, db.stations().search("K6IGA").single().kind)
    }
    @Test fun neverOverwritesRefreshedData() = runTest {
        val fresh = rpt("FRESH", 146.52).copy(source = "hearham", asOf = LocalDate.of(2027, 1, 1))
        db.stations().replaceSource("hearham", listOf(fresh))
        repo.seedIfEmpty(open)
        val hearham = db.stations().search("").filter { it.source == "hearham" }
        assertEquals(listOf("FRESH"), hearham.map { it.callsign })
        assertTrue(db.stations().search("").any { it.source == "winlink" })
    }

    @Test fun reseedsWinlinkSavedBefore1200Filter() = runTest {
        val old = rpt("W8VARA-10", 145.07, kind = StationKind.WinlinkGateway).copy(source = "winlink", notes = "Grid EN81", asOf = LocalDate.of(2027, 1, 1))
        db.stations().replaceSource("winlink", listOf(old))
        repo.seedIfEmpty(open)
        assertEquals(listOf("AA3E-10", "W8HHF-10"), db.stations().search("").filter { it.source == "winlink" }.mapNotNull { it.callsign }.sorted())
    }

    @Test fun winlinkListReplacedOnlyByNewerBundle() = runTest {
        fun gw(call: String, asOf: LocalDate) = rpt(call, 145.05, kind = StationKind.WinlinkGateway)
            .copy(source = "winlink", notes = PACKET_1200_NOTE, asOf = asOf)
        db.stations().replaceSource("winlink", listOf(gw("W8OLD-10", LocalDate.of(2026, 1, 1))))
        repo.seedIfEmpty(open) // bundle (Dec 2026) is newer → replaces
        assertEquals(listOf("AA3E-10", "W8HHF-10"), db.stations().search("").filter { it.source == "winlink" }.mapNotNull { it.callsign }.sorted())
        db.stations().replaceSource("winlink", listOf(gw("W8NEWER-10", LocalDate.of(2027, 6, 1))))
        repo.seedIfEmpty(open) // stored (e.g. online refresh) is newer → kept
        assertEquals(listOf("W8NEWER-10"), db.stations().search("").filter { it.source == "winlink" }.map { it.callsign })
    }

    @Test fun onlineWinlinkRefreshNeverDowngrades() = runTest {
        fun gw(call: String, asOf: LocalDate) = rpt(call, 145.05, kind = StationKind.WinlinkGateway)
            .copy(source = "winlink", notes = PACKET_1200_NOTE, asOf = asOf)
        db.stations().replaceSource("winlink", listOf(gw("W8FRESH-10", LocalDate.of(2026, 12, 18))))
        assertEquals(null, repo.storeWinlinkIfNewer(listOf(gw("W8STALE-10", LocalDate.of(2026, 12, 6)))))
        assertEquals(listOf("W8FRESH-10"), db.stations().search("").filter { it.source == "winlink" }.map { it.callsign })
        assertEquals(1, repo.storeWinlinkIfNewer(listOf(gw("W8NEXT-10", LocalDate.of(2027, 1, 2)))))
        assertEquals(listOf("W8NEXT-10"), db.stations().search("").filter { it.source == "winlink" }.map { it.callsign })
    }

    @Test fun aprsListReplacedOnlyByNewerBundle() = runTest {
        val old = rpt("OLDDIGI", 144.39, kind = StationKind.AprsDigi).copy(source = "aprs-is", asOf = LocalDate.of(2026, 1, 1))
        db.stations().replaceSource("aprs-is", listOf(old))
        repo.seedIfEmpty(open)
        assertEquals(listOf("K6IGA", "N6PV-10"), db.stations().search("").filter { it.source == "aprs-is" }.mapNotNull { it.callsign }.sorted())
        val newer = rpt("NEWER", 144.39, kind = StationKind.AprsDigi).copy(source = "aprs-is", asOf = LocalDate.of(2027, 6, 1))
        db.stations().replaceSource("aprs-is", listOf(newer))
        repo.seedIfEmpty(open)
        assertEquals(listOf("NEWER"), db.stations().search("").filter { it.source == "aprs-is" }.map { it.callsign })
    }

    private companion object {
        val APRS_INFRA = """{"as_of":"2026-12-21","stations":[
            {"call":"N6PV-10","kind":"digi","lat":33.74,"lon":-118.29,"symbol":"/#","comment":"PHG5360 digi","heard":1},
            {"call":"K6IGA","kind":"igate","lat":33.8,"lon":-118.3,"symbol":"/-","comment":"","heard":1}]}""".toByteArray()
    }

    @Test fun faaAirportsReplaceOurAirportsRows() = runTest {
        val old = rpt("KI69", 122.975, mode = "AM", input = 122.975, kind = StationKind.Airport)
            .copy(source = "ourairports", notes = "CTAF · Clermont County", asOf = LocalDate.of(2026, 12, 24))
        db.stations().replaceSource("ourairports", listOf(old))
        val faa = """{"asOf":"2026-12-24","source":"FAA NASR","airports":[{"id":"KI69","name":"Clermont County","city":"Batavia",
            "lat":39.0784,"lon":-84.21021,"freqs":[["CTAF",122.975,""],["AWOS",127.275,"AWOS-3"]]}]}""".toByteArray()
        val withFaa = files + ("seed/airports.json" to faa)
        repo.seedIfEmpty { ByteArrayInputStream(withFaa.getValue(it)) }
        val ki69 = db.stations().search("KI69")
        assertEquals(setOf("FAA NASR"), ki69.map { it.source }.toSet())
        assertEquals(listOf(122.975, 127.275), ki69.map { it.outputMhz }.sorted())
    }

    @Test fun airportUpdateSkipsDownloadWhenCycleIsCurrent() = runTest {
        val have = rpt("KI69", 127.275, mode = "AM", input = 127.275, kind = StationKind.Airport)
            .copy(source = FAA_SOURCE, notes = "AWOS · Clermont County", asOf = LocalDate.of(2026, 12, 24))
        db.stations().replaceSource(FAA_SOURCE, listOf(have))
        assertEquals(null, repo.refreshAirports(today = LocalDate.of(2027, 1, 20))) // returns before any network call
    }

    private val dmrIndex = """{"asOf":"2026-12-25","repeaters":{"313374":{"cc":3,"net":"BM","tgs":[[31093,2,"Ohio"]]}}}""".toByteArray()

    @Test fun loadsBundledTalkgroupsAndReloadsPreDmrRows() = runTest {
        // a DMR repeater stored by an older version: kind Repeater, no RadioID note
        db.stations().replaceSource("hearham", listOf(rpt("WN2XFO", 442.725, mode = "DMR").copy(source = "hearham", asOf = LocalDate.of(2027, 1, 1))))
        val withDmr = files + ("seed/dmr-talkgroups.json" to dmrIndex)
        StationRepository(db.stations(), java.nio.file.Files.createTempDirectory("st").toFile()).seedIfEmpty { ByteArrayInputStream(withDmr.getValue(it)) }
        assertEquals(listOf(Talkgroup(31093, 2, "Ohio")), DmrIndex.repeaters["313374"]!!.talkgroups)
        assertEquals(0, db.stations().search("WN2XFO").count { it.kind == StationKind.Repeater && it.mode == "DMR" })
        assertEquals(LocalDate.of(2026, 12, 20), db.stations().asOfBySource()["hearham"]) // bundle reloaded
    }

    @Test fun refreshedTalkgroupFileWinsOverBundle() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("st").toFile()
        java.io.File(dir, "dmr-talkgroups.json").writeText("""{"asOf":"2027-01-02","repeaters":{"313374":{"cc":3,"net":"BM","tgs":[[1,1,"New"]]}}}""")
        StationRepository(db.stations(), dir).seedIfEmpty { ByteArrayInputStream((files + ("seed/dmr-talkgroups.json" to dmrIndex)).getValue(it)) }
        assertEquals(LocalDate.of(2027, 1, 2), DmrIndex.asOf)
        assertEquals("New", DmrIndex.repeaters["313374"]!!.talkgroups.single().name)
    }
}
