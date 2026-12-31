package com.eastmanlabs.hamcompanion.map

import android.content.Context
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class AresStationsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val eoc = AresStation("County EOC", ARES_PLACES[0], 39.7392, -104.9903, "Denver, \"D1\"", "W0EOC", 146.94, "103.5", "Ask for the key, room 2")

    @Test fun fileComesBackTheSame() {
        val plain = AresStation("Shelter", "Shelter", 39.0, -105.0); val (l, bad) = readAresCsv(aresCsv(listOf(eoc, plain))); assertEquals(listOf(eoc, plain), l); assertEquals(0, bad)
    }

    @Test fun readsOtherPeoplesFiles() {
        val (l, bad) = readAresCsv("\uFEFFStation,Type,Latitude,Longitude,Freq\nCity EOC,eoc,40.0,-105.0,147.0\nSt. Mary,Medical Center,40.1,-105.1,\nNowhere,EOC,,,\nNull Island,EOC,0,0,\nBad,EOC,95,-105,\n")
        assertEquals(listOf("City EOC" to ARES_PLACES[0], "St. Mary" to "Hospital"), l.map { it.name to it.place }); assertEquals(147.0, l[0].mhz!!, 0.0); assertNull(l[1].mhz); assertEquals(3, bad)
        assertEquals("The file needs columns called name, lat and lon.", assertThrows(IOException::class.java) { readAresCsv("a,b\n1,2") }.message); assertThrows(IOException::class.java) { readAresCsv("") }
    }

    @Test fun keptOnThePhoneWithoutDoubles() {
        val s = AresStations(ctx); s.save(eoc); s.add(listOf(eoc.copy(call = "W0NEW"), AresStation("A", "Other", 1.0, 1.0)))
        assertEquals(listOf("A", "County EOC"), AresStations(ctx).list.map { it.name }); assertEquals("W0NEW", AresStations(ctx).list[1].call)
        s.save(eoc.copy(name = "Moved"), old = eoc.key); assertEquals(listOf("A", "Moved"), s.list.map { it.name })
        s.remove(s.list[0].key); assertEquals(1, AresStations(ctx).list.size); assertTrue(aresFrom("junk").isEmpty())
    }

    @Test fun addOneByHand() {
        val s = AresStations(ctx); val map: PinMap = { _, _, tap -> Button(onClick = { tap(39.7 to -105.0) }) { Text("Drop") } }
        rule.setContent { AresList(s, null, { null }, map, {}, {}) }
        rule.onNodeWithText("Add a station").performClick(); rule.onNodeWithText("Name").performTextInput("Clinic"); rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithText("Hospital").performScrollTo().performClick(); rule.onNodeWithText("Pick the place on the map").performScrollTo().performClick()
        rule.onNodeWithText("Drop").performClick(); rule.onNodeWithText("Use this spot").performClick(); rule.onNodeWithText("Save").performClick()
        assertEquals(AresStation("Clinic", "Hospital", 39.7, -105.0), s.list.single())
    }
}
