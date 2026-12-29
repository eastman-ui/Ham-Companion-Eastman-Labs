package com.eastmanlabs.hamcompanion.station

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Uses the real files in assets/seed, so a renamed or repacked asset fails here, not silently on the phone. */
@RunWith(RobolectricTestRunner::class)
class ShippedSeedTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(ctx, StationDb::class.java).allowMainThreadQueries().build()
    @After fun close() = db.close()

    @Test fun shippedAssetsSeed() = runTest {
        StationRepository(db.stations()).seedIfEmpty { ctx.assets.open(it) }
        val asOf = db.stations().asOfBySource()
        assertTrue(asOf.keys.containsAll(setOf("hearham", "winlink")))
        assertTrue(db.stations().inBox(-90.0, -180.0, 90.0, 180.0, StationKind.entries.toSet(), 0.0, 0.0, 100_000).size > 10_000)
    }

    private val box = 0.12 // degrees: about 8 miles around the placeholder spot
    private suspend fun nearSealBeach() =
        db.stations().inBox(33.735443 - box, -118.109104 - box, 33.735443 + box, -118.109104 + box, StationKind.entries.toSet(), 33.735443, -118.109104)
            .filter { it.source == "hearham" }

    private suspend fun assertPileGone() {
        val near = nearSealBeach()
        assertEquals(listOf("KS6R"), near.filter { it.lat == 33.735443 && it.lon == -118.109104 }.map { it.callsign })
        assertTrue(near.map { it.callsign }.containsAll(listOf("N6BMA", "WA6FZH", "K6SYU", "WD6AWP", "K6CHE", "W6HBR")))
        val all = db.stations().search("K2GXT", StationKind.entries.toSet(), 33.7, -118.1).stations
        assertEquals(2, all.size) // still found by callsign
        all.forEach { assertFalse(it.hasLocation) }
        val world = db.stations().inBox(-90.0, -180.0, 90.0, 180.0, StationKind.entries.toSet(), 0.0, 0.0, 100_000)
        assertTrue(world.none { !it.hasLocation })
        // real shared sites stay whole
        assertEquals(29, world.count { it.source == "hearham" && it.lat == 37.3904943 && it.lon == -121.8854337 })
    }

    @Test fun placeholderPileIsGoneFromRealData() = runTest {
        StationRepository(db.stations()).seedIfEmpty { ctx.assets.open(it) }
        assertPileGone()
    }

    /** A phone that already holds the rows as an older version stored them, from a download newer than the bundle. */
    @Test fun storedPileIsRepairedOnUpdate() = runTest {
        val asOf = java.time.LocalDate.of(2027, 1, 1)
        val old = ctx.assets.open("seed/hearham.json").use { readHearHam(it, asOf) }
        db.stations().replaceSource("hearham", old)
        assertEquals(118, nearSealBeach().count { it.lat == 33.735443 && it.lon == -118.109104 })
        StationRepository(db.stations()).seedIfEmpty { ctx.assets.open(it) }
        assertPileGone()
        assertEquals(asOf, db.stations().asOfBySource()["hearham"]) // repaired in place, not replaced by the bundle
        assertEquals(old.size, db.stations().hearHam().size)
    }
}
