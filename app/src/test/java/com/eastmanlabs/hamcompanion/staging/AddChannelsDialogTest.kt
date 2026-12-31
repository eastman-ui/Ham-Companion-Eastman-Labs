package com.eastmanlabs.hamcompanion.staging

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AddChannelsDialogTest {
    @Test fun aPresetOfTwoGroupsGoesInWholeOrOneGroupAtATime() {
        val list = listOf("A", "B", "C").map { com.eastmanlabs.hamcompanion.export.Channel(it, com.eastmanlabs.hamcompanion.station.rpt(null, 146.52, input = 146.52)) }
        val mine = PresetSet("Truck", "2 groups", list, listOf(PresetGroup("1–100", 2), PresetGroup("101–200", 1)))
        var whole = ""; var part = listOf<String>()
        compose.setContent { AddChannelsDialog(queries, { null }, myPresets = listOf(mine), onAddGroups = { whole = it.name }, onAdd = { c -> part = c.map { it.name } }, onDismiss = {}) }
        compose.onNodeWithText("My presets").performClick()
        compose.onNodeWithText("Add 3").performClick(); compose.waitForIdle()
        assertEquals("Truck", whole); assertEquals(emptyList<String>(), part)
        compose.onNode(androidx.compose.ui.test.hasContentDescription("More for Truck")).performClick()
        compose.onNodeWithText("Add only 101–200 (1)").performClick(); compose.waitForIdle()
        assertEquals(listOf("C"), part)
    }

    @get:Rule val compose = createComposeRule()

    // Every query answers "nothing found"; the dialog only needs to open.
    private val queries = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { _, m, _ ->
        if (m.returnType == Boolean::class.java) false else if (m.returnType == List::class.java) emptyList<Any>() else null
    } as StationQueries

    @Test fun opens() {
        compose.setContent { AddChannelsDialog(queries, { 33.7 to -118.3 }, onAdd = {}, onDismiss = {}) }
        compose.onNodeWithText("Add nearby").assertExists()
    }

    @Test fun everyButtonWorks() {
        var added = 0
        compose.setContent { AddChannelsDialog(queries, { 33.7 to -118.3 }, onAdd = { added += it.size }, onDismiss = {}) }
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Channel sets").performClick()
        val adds = androidx.compose.ui.test.hasText("Add ", substring = true).and(androidx.compose.ui.test.hasClickAction())
        val count = compose.onAllNodes(adds).fetchSemanticsNodes().size
        repeat(count) { compose.onAllNodes(adds)[it].performScrollTo().performClick() }
        compose.waitForIdle()
        org.junit.Assert.assertEquals(PRESETS.size + AM_PRESETS.size + 1, count)
        org.junit.Assert.assertEquals(2 * PRESETS.sumOf { it.channels.size } + AM_PRESETS.sumOf { it.channels.size }, added)
    }

    @Test fun bandsAreAskedOnlyWhenTheyMatter() {
        compose.setContent { AddChannelsDialog(queries, { 33.7 to -118.3 }, onAdd = {}, onDismiss = {}) }
        compose.onNodeWithText("70 cm").assertExists()
        compose.onNodeWithText("Repeaters").performClick(); compose.onNodeWithText("Airports").performClick()
        compose.onNodeWithText("70 cm").assertDoesNotExist()
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
    }

    @Test fun choicesAreKeptWhileLookingAtOtherPages() {
        compose.setContent { AddChannelsDialog(queries, { 33.7 to -118.3 }, room = ZoneRoom("Zone 1", 256, 240), onAdd = {}, onDismiss = {}) }
        compose.onNodeWithText("Use 240").performScrollTo().performClick()
        compose.onNodeWithText("My presets").performClick(); compose.onNodeWithText("Nearby").performClick()
        compose.onNodeWithText("Up to 240, nearest first").assertExists()
    }

    @Test fun gmrsTransmitIsOffUntilSwitchedOn() {
        var added = emptyList<com.eastmanlabs.hamcompanion.export.Channel>()
        fun sending() = added.count { it.station.gmrsTransmit }
        compose.setContent { AddChannelsDialog(queries, { 33.7 to -118.3 }, onAdd = { added = it }, onDismiss = {}) }
        compose.onNodeWithText("Channel sets").performClick()
        compose.onNodeWithText("Add 30").performScrollTo().performClick()
        org.junit.Assert.assertEquals(30 to 0, added.size to sending())
        compose.onNodeWithText("Transmit on GMRS").performScrollTo().performClick()
        compose.onNodeWithText("GMRS license", substring = true).assertExists()
        compose.onNodeWithText("Add 30").performScrollTo().performClick()
        org.junit.Assert.assertEquals(30 to 23, added.size to sending())
    }

    @Test fun searchesAroundTheMapCenterWhenPicked() {
        val centers = mutableListOf<Pair<Any, Any>>()
        val q = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { _, m, a ->
            if (m.name == "inBox") centers += a[5] to a[6]
            if (m.name == "equals") false else emptyList<Any>()
        } as StationQueries
        compose.setContent { AddChannelsDialog(q, { 33.7 to -118.3 }, mapCenter = { 39.5 to -119.8 }, onAdd = {}, onDismiss = {}) }
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Center of map").performClick()
        compose.onNodeWithText("Map center is", substring = true).assertExists()
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
        org.junit.Assert.assertEquals(listOf<Pair<Any, Any>>(33.7 to -118.3, 39.5 to -119.8), centers)
    }

    @Test fun searchesAroundThePin() {
        val centers = mutableListOf<Pair<Any, Any>>()
        val q = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { _, m, a ->
            if (m.name == "inBox") centers += a[5] to a[6]
            if (m.name == "equals") false else emptyList<Any>()
        } as StationQueries
        compose.setContent { AddChannelsDialog(q, { 33.7 to -118.3 }, onAdd = {}, onDismiss = {},
            pinMap = { _, _, tap -> androidx.compose.material3.TextButton(onClick = { tap(39.5 to -119.8) }) { androidx.compose.material3.Text("fake map") } }) }
        compose.onNodeWithText("Pin on map").performClick()
        compose.onNodeWithText("fake map").performClick(); compose.onNodeWithText("Use this spot").performClick()
        compose.onNodeWithText("The pin is", substring = true).assertExists()
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
        compose.onNodeWithText("My location").performClick()
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
        org.junit.Assert.assertEquals(listOf<Pair<Any, Any>>(39.5 to -119.8, 33.7 to -118.3), centers)
    }

    @Test fun importIsOfferedBeforeThereAreAnyPresets() {
        var asked = 0
        compose.setContent { AddChannelsDialog(queries, { null }, onImport = { asked++ }, onAdd = {}, onDismiss = {}) }
        compose.onNodeWithText("My presets").performClick()
        compose.onNodeWithText("Import a CSV").performScrollTo().performClick()
        org.junit.Assert.assertEquals(1, asked)
    }

    @Test fun ownPresetsCanBeAddedAndDeleted() {
        val mine = PresetSet("Trip", "A, B", PRESETS[0].channels.take(2))
        var added = 0; var deleted: String? = null
        compose.setContent { AddChannelsDialog(queries, { null }, myPresets = listOf(mine), onDeletePreset = { deleted = it }, onAdd = { added = it.size }, onDismiss = {}) }
        compose.onNodeWithText("My presets").performClick()
        compose.onNodeWithText("Add 2").performScrollTo().performClick()
        org.junit.Assert.assertEquals(2, added)
        compose.onNodeWithContentDescription("More for Trip").performClick(); compose.onNodeWithText("Delete").performClick()
        org.junit.Assert.assertNull(deleted) // asks first
        compose.onNodeWithText("Delete preset Trip?").assertExists()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Delete").and(androidx.compose.ui.test.hasClickAction()))[0].performClick()
        org.junit.Assert.assertEquals("Trip", deleted)
    }

    @Test fun addsAsManyAsTheZoneHasRoomFor() {
        var added = 0
        val many = com.eastmanlabs.hamcompanion.map.FakeStations((0 until 300).map { com.eastmanlabs.hamcompanion.station.rpt("R$it", 145.0, lat = 33.7 + it * 0.0005) })
        compose.setContent { AddChannelsDialog(many, { 33.7 to -118.3 }, room = ZoneRoom("Zone 1", 256, 240), onAdd = { added = it.size }, onDismiss = {}) }
        compose.onNodeWithText("Zone 1 holds 256 · room for 240 more").assertExists()
        compose.onNodeWithText("Use 240").performScrollTo().performClick()
        compose.onNodeWithText("Up to 240, nearest first").assertExists()
        compose.onNodeWithText("Add nearby").performClick(); compose.waitForIdle()
        org.junit.Assert.assertEquals(240, added)
    }

    @Test fun aFullZoneOffersNoFillButton() {
        compose.setContent { AddChannelsDialog(queries, { 33.7 to -118.3 }, room = ZoneRoom("Group 2", 30, 0), onAdd = {}, onDismiss = {}) }
        compose.onNodeWithText("Group 2 holds 30 · room for 0 more").assertExists()
        compose.onNodeWithText("Use ", substring = true).assertDoesNotExist()
    }
}
