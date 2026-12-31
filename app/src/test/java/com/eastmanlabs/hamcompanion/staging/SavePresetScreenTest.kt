package com.eastmanlabs.hamcompanion.staging

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.FakeRadio
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.station.StationDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The whole path on screen: read, pick channels, save them, add the preset back from + Add channels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2000dp")
class SavePresetScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java).allowMainThreadQueries().build()
    @After fun close() = db.close()

    private fun tap(text: String) {
        val m = hasText(text).and(hasClickAction())
        until { compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(m).onFirst().performClick(); compose.waitForIdle()
    }
    private fun until(done: () -> Boolean) = compose.waitUntil(15_000) { compose.waitForIdle(); done() }

    @Test fun pickSaveAndAddBack() {
        val radio = FakeRadio(listOf(listOf(ch(0, "ALPHA"), ch(1, "BRAVO"), ch(2, "CHARLIE"), emptyCh(3))))
        val staging = StagingViewModel(db.staging())
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true })
        vm.read("AA:BB")
        val prefs = ListenPrefs(ApplicationProvider.getApplicationContext())
        compose.setContent { RadioScreen(staging, vm, prefs, db.stations(), mapCenter = { null }) { null } }
        until { vm.snapshot.value != null }
        tap("ALPHA"); tap("CHARLIE")
        compose.onNodeWithText("2 selected").assertExists()
        compose.onNodeWithText("Save as preset").assertExists()
        // The name box itself can't be opened here: a text field in a dialog never settles under Robolectric.
        vm.savePreset("Trip", 0, setOf(0, 2))
        until { vm.presets.value.isNotEmpty() }
        tap("+ Add channels"); tap("My presets")
        compose.onNodeWithText("ALPHA, CHARLIE").performScrollTo().assertExists()
        tap("Add 2")
        until { staging.items.value.size == 2 }
        assertEquals(listOf("ALPHA", "CHARLIE"), staging.items.value.map { it.channel.name })
        assertTrue(radio.writes.isEmpty())
    }

    /** Two radios of one kind: nothing read from the first may stay on screen, or be written, once the second is picked. */
    @Test fun pickingTheOtherRadioOfTheSameKindDropsWhatWasRead() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val saved = com.eastmanlabs.hamcompanion.radio.SavedRadios(ctx)
        saved.add(com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro, "Truck"); saved.found("AA:BB")
        saved.add(com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro, "Base"); saved.found("CC:DD")
        saved.select(1)
        val staging = StagingViewModel(db.staging())
        val vm = RadioProgramViewModel(FakeRadio(listOf(listOf(ch(0, "ALPHA"), emptyCh(1)))), RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true })
        vm.read(ListenPrefs(ctx).radioAddress!!)
        compose.setContent { RadioScreen(staging, vm, ListenPrefs(ctx), db.stations(), mapCenter = { null }) { null } }
        until { vm.snapshot.value != null }
        vm.renameSlot(0, 0, "ZULU"); compose.waitForIdle()
        tap("Truck"); tap("Base")
        assertEquals("CC:DD", ListenPrefs(ctx).radioAddress)
        org.junit.Assert.assertNull(vm.snapshot.value); assertTrue(vm.changes.value.isEmpty())
        assertEquals("Changes for Truck were dropped.", vm.message.value)
        tap("Base")
        compose.onNodeWithContentDescription("Rename Truck").assertExists()
        compose.onNodeWithContentDescription("Forget Base").performClick(); compose.waitForIdle(); tap("Forget")
        org.junit.Assert.assertNull(ListenPrefs(ctx).radioAddress)
        compose.onNodeWithText("Choose a radio").assertExists(); compose.onNodeWithText("Add radio").assertExists()
    }
}
