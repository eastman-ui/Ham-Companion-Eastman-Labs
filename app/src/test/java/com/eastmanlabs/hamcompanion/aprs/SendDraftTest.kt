package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.winlink.Compose
import com.eastmanlabs.hamcompanion.winlink.OpenDraft
import com.eastmanlabs.hamcompanion.winlink.WinlinkDb
import com.eastmanlabs.hamcompanion.winlink.composeOutbox
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "h900dp")
class SendDraftTest {
    @get:Rule val compose = createComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(ctx, AprsDb::class.java).build()

    @After fun tidy() { OpenDraft.close(); db.close() }

    @Test fun outboxAndTheOneBeingWrittenCanBeSentFromTheAprsPage() {
        val prefs = ListenPrefs(ctx).apply { setCallsign("W1XYZ"); radioOn = true }
        runBlocking { WinlinkDb.get(ctx).mail().insert(composeOutbox("W1XYZ", "sam@example.com", "Hello", "From the trail")) }
        OpenDraft.current.value = Compose("W1AW", "Draft", "Not done")
        compose.setContent { AprsSendSheet(db.aprs(), prefs, null) }
        compose.onNodeWithText("Winlink").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("To sam@example.com")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Draft · Not saved yet · 3 messages").assertExists()
        compose.onAllNodes(hasText("Send"))[1].performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("SP sam@example.com Hello\nFrom the trail\n/EX", substring = true).assertExists()
    }
}
