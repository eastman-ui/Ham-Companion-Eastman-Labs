package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import com.eastmanlabs.hamcompanion.station.StationKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkerBitmapTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyKindDrawsAMarker() {
        val sizes = mutableListOf<Int>()
        compose.setContent {
            val d = LocalDensity.current
            StationKind.entries.forEach { sizes += markerBitmap(it, rememberVectorPainter(kindIcon(it)), Color(0xFF4FC3F7), Color.Black, d).width }
        }
        compose.waitForIdle()
        assertEquals(StationKind.entries.size, sizes.toSet().let { if (it.size == 1 && it.first() > 0) sizes.size else -1 })
    }
}
