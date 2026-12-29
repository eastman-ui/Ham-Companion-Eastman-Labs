package com.eastmanlabs.hamcompanion.staging

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.radio.emptyCh
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class DeleteGroupDialogTest {
    @get:Rule val rule = createComposeRule()
    private val snap = RadioSnapshot("AA:BB", "1.5", listOf(RadioGroup(0, "HOME", listOf(ch(0), ch(1))), RadioGroup(1, "TRIP", listOf(ch(0), emptyCh(1)))),
        startGroup = 0, txBands = emptyList(), readAt = 0, writable = true, notes = emptyList())

    @Test fun saysWhatMovesAndAsksFirst() {
        var deleted = 0; var closed = 0
        rule.setContent { DeleteGroupDialog(snap, snap.groups[0], onDismiss = { closed++ }) { deleted++ } }
        rule.onNodeWithText("Delete group 1 HOME?").assertExists()
        rule.onNodeWithText("Its 2 channels are erased. Later groups move up one", substring = true).assertExists()
        rule.onNodeWithText("Cancel").performClick(); assertEquals(0 to 1, deleted to closed)
        rule.onNodeWithText("Delete group").performClick(); assertEquals(1, deleted)
    }

    @Test fun lastGroupOnlyEmpties() {
        rule.setContent { DeleteGroupDialog(snap, snap.groups[1], onDismiss = {}) {} }
        rule.onNodeWithText("Its 1 channel is erased. The radio always has 2 groups, so this one stays, empty.").assertExists()
    }
}
