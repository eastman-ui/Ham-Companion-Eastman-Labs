package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.AprsDb
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.ui.QuickMessage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** A Winlink message being written survives Back, tab changes and "message this station" until the user drops it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WinlinkDraftTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AprsDb::class.java).allowMainThreadQueries().build()
    private val queries = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { self, m, args ->
        when (m.name) { "equals" -> self === args[0]; "hashCode" -> 1; "toString" -> "no stations"; else -> emptyList<Any>() }
    } as StationQueries
    private var onTab by mutableStateOf(true)

    // The database stays open: the screen is still reading it here, and closing it under a read fails the test now and then.
    @After fun close() { OpenDraft.close(); QuickMessage.winlink.value = null }
    private fun show() = compose.setContent { if (onTab) WinlinkScreen(queries, db.aprs(), onAddToRadio = {}) }
    private fun back() { compose.waitForIdle(); compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }
    private fun write() {
        compose.onNodeWithContentDescription("New message").performClick()
        compose.onNodeWithText("Subject").performTextInput("Net tonight")
    }

    @Test fun backAsksBeforeLosingIt() {
        show(); write(); back()
        compose.onNodeWithText("Discard this message?").assertExists()
        compose.onNodeWithText("Keep writing").performClick()
        compose.onNodeWithText("Net tonight").assertExists()
        back(); compose.onNodeWithText("Discard").performClick()
        compose.onAllNodesWithText("Net tonight").assertCountEquals(0)
    }

    @Test fun backFromAnUntouchedMessageJustCloses() {
        show(); compose.onNodeWithContentDescription("New message").performClick(); back()
        compose.onAllNodesWithText("Discard this message?").assertCountEquals(0)
        compose.onNodeWithContentDescription("New message").assertExists()
    }

    @Test fun anotherTabAndBackKeepsIt() {
        show(); write()
        compose.runOnIdle { onTab = false }; compose.waitForIdle()
        compose.runOnIdle { onTab = true }
        compose.onNodeWithText("Net tonight").assertExists()
    }

    @Test fun messageAStationAsksToo() {
        show(); write()
        compose.runOnIdle { QuickMessage.winlink.value = "N0CALL-7" }
        compose.onNodeWithText("Discard this message?").assertExists()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("N0CALL").assertExists()
    }
}
