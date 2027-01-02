package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.AprsDb
import com.eastmanlabs.hamcompanion.station.StationQueries
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "h1400dp")
class SelectMailTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val aprs = Room.inMemoryDatabaseBuilder(ctx, AprsDb::class.java).allowMainThreadQueries().build()
    private val mail get() = WinlinkDb.get(ctx).mail()
    private val queries = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { self, m, args ->
        when (m.name) { "equals" -> self === args[0]; "hashCode" -> 1; "toString" -> "no stations"; else -> emptyList<Any>() }
    } as StationQueries

    private fun left(folder: String) = runBlocking { mail.folder(folder).first().map { it.subject } }
    private fun empty() = runBlocking { listOf("inbox", "outbox", "sent").forEach { f -> mail.deleteAll(mail.folder(f).first().map { it.mid }, f) } }
    private fun has(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun unread(n: Int) = compose.onAllNodesWithContentDescription("Unread", useUnmergedTree = true).assertCountEquals(n)

    @Before fun fill() = runBlocking {
        empty()
        // The same message can be in two folders. Only the one on screen may go.
        for (f in listOf("inbox", "outbox")) for (i in 1..5)
            mail.insert(WlMail("MID$i", f, "K${i}ABC", "N0CALL", "$f $i", "", i * 1000L, null, read = f == "outbox" || i > 2))
    }
    @After fun clear() = empty()

    @Test fun deletesOnlyThePickedInboxMessages() {
        compose.setContent { WinlinkScreen(queries, aprs.aprs(), onAddToRadio = {}) }
        has("Show all 5"); compose.onNodeWithText("Show all 5").performClick()
        unread(2); compose.onNodeWithText("Select").performClick(); compose.onNodeWithText("Delete").assertIsNotEnabled()
        compose.onNodeWithText("inbox 1").performClick(); compose.onNodeWithText("inbox 4").performClick(); compose.onNodeWithText("inbox 5").performClick(); compose.onNodeWithText("inbox 5").performClick()
        compose.onNodeWithText("2 selected").assertExists(); unread(2) // picking doesn't open or mark anything
        compose.onNodeWithText("Delete 2").performClick(); compose.onNodeWithText("Delete 2 messages?").assertExists(); assertEquals(5, left("inbox").size)
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { left("inbox").size == 3 }
        assertEquals(listOf("inbox 5", "inbox 3", "inbox 2"), left("inbox")); assertEquals(5, left("outbox").size)
        has("Inbox"); compose.onNodeWithText("Select").assertExists()
    }

    @Test fun holdingAMessageStartsSelectingAndAllCanGo() {
        compose.setContent { WinlinkScreen(queries, aprs.aprs(), onAddToRadio = {}) }
        has("Outbox 5"); compose.onNodeWithText("Outbox 5").performClick(); has("outbox 5")
        compose.onNodeWithText("outbox 5").performTouchInput { longClick() }
        has("1 selected"); compose.onNodeWithText("Select all").performClick(); compose.onNodeWithText("5 selected").assertExists()
        compose.onNodeWithText("Select none").performClick(); compose.onNodeWithText("0 selected").assertExists(); compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Delete 5").performClick(); compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { left("outbox").isEmpty() }; assertEquals(5, left("inbox").size)
        has("Nothing waiting to send."); compose.onAllNodesWithText("Select").assertCountEquals(0)
    }

    @Test fun backStopsSelectingAndKeepsEverything() {
        compose.setContent { WinlinkScreen(queries, aprs.aprs(), onAddToRadio = {}) }
        has("Show all 5"); compose.onNodeWithText("Show all 5").performClick(); compose.onNodeWithText("Select").performClick(); compose.onNodeWithText("inbox 2").performClick()
        compose.waitForIdle(); compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()
        compose.onNodeWithText("Inbox").assertExists(); compose.onNodeWithText("Select").assertExists(); assertEquals(5, left("inbox").size)
    }
}
