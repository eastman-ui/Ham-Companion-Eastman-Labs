package com.eastmanlabs.hamcompanion.sdr

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SstvPageTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private fun picture(rows: Int = 240) = SstvPicture(SstvMode.Robot36).apply { pixels.fill(0xFF336699.toInt()); this.rows = rows }
    private val dir by lazy { File(tmp.root, "sstv") }
    private fun store(most: Int = 100) = SstvStore(dir, most) { it() }

    @Test fun keepsTheNewestAndOnlyTheRowsThatCameIn() {
        val s = store(2); s.add(picture(), 437_550_000, 1000); s.add(picture(100), 28_680_000, 3000); s.add(picture(), 145_800_000, 2000)
        assertEquals(listOf(3000L, 2000L), s.list.map { it.at }); assertEquals(2, dir.listFiles()!!.size)
        val p = store().list.first(); assertEquals(28_680_000, p.hz); assertEquals("Robot 36", p.label)
        val b = p.bitmap()!!; assertEquals(320, b.width); assertEquals(100, b.height); assertEquals(0xFF336699.toInt(), b.getPixel(5, 5))
        s.delete(p); assertFalse(p.file.exists()); assertEquals(1, s.list.size); assertNull(SavedPicture.of(File("other.png")))
    }

    @Test fun saysWhenAPictureCannotBeKept() {
        dir.writeText("in the way"); val s = store(); s.add(picture(), 1, 1); assertTrue(s.problem!!, s.problem!!.contains("couldn't be kept")); assertTrue(s.list.isEmpty())
    }

    @Test fun opensAKeptPictureAndAsksBeforeDeleting() {
        val r = SdrRadio(ApplicationProvider.getApplicationContext<android.app.Application>().getSharedPreferences("sstv-page", 0)); r.pictures = store().apply { add(picture(), 437_550_000, 1000) }
        r.pickBand(SdrBand.Pictures); assertEquals(SdrMode.Ssb, r.mode)
        rule.setContent { SstvPanel(r) }
        rule.onNodeWithText("Listening for pictures").assertIsDisplayed()
        rule.onNodeWithText("ISS 437.550").performClick(); assertEquals(437_550_000, r.hz); assertEquals(SdrMode.Fm, r.mode)
        rule.onNodeWithContentDescription("Picture from", substring = true, useUnmergedTree = true).performClick()
        rule.onNodeWithText("437.550 MHz").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick(); assertEquals(1, r.pictures!!.list.size)
        rule.onNodeWithText("A copy saved to Pictures stays.").assertIsDisplayed()
    }

    @Test fun saysHowFarAPictureIs() {
        assertEquals("Listening for pictures", sstvStatus(null, 0)); assertEquals("Robot 36 · 50%", sstvStatus(picture(), 120))
    }
}
