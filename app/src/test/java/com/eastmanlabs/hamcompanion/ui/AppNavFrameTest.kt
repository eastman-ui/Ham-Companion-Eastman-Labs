package com.eastmanlabs.hamcompanion.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppNavFrameTest {
    @get:Rule val compose = createComposeRule()
    @After fun reset() { HamColors.contours = true }

    @Test fun tabsStayInsideTheFrameAndTheMapFillsTheScreen() {
        HamColors.contours = true
        val tab = mutableStateOf(Tab.Lookup)
        compose.setContent { AppNav(tab.value, {}) { Box(Modifier.fillMaxSize().testTag("content")) } }
        compose.onNodeWithTag("content").assertTopPositionInRootIsEqualTo(FrameInset + 1.dp)
        tab.value = Tab.Map; compose.waitForIdle()
        compose.onNodeWithTag("content").assertTopPositionInRootIsEqualTo(0.dp)
        tab.value = Tab.Lookup; HamColors.contours = false; compose.waitForIdle() // no frame, no gap
        compose.onNodeWithTag("content").assertTopPositionInRootIsEqualTo(0.dp)
    }
}
