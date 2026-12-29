package com.eastmanlabs.hamcompanion.hf

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HfPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsSavedBandRatingsOffline() {
        val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().filesDir, "hf").apply { mkdirs() }
        File(dir, "solar.xml").writeText("""<solar><solardata><updated> 25 Dec 2026 0310 GMT</updated><solarflux>92</solarflux>
            <kindex> 3</kindex><calculatedconditions><band name="30m-20m" time="day">Good</band>
            <band name="30m-20m" time="night">Fair</band></calculatedconditions></solardata></solar>""")
        File(dir, "kp.json").writeText("[]")
        compose.setContent { HfConditionsPage() }
        compose.onNodeWithText("30–20 m").assertExists()
        compose.onNodeWithText("Day Good · Night Fair").assertExists()
        compose.onNodeWithText("92").assertExists()
    }
}
