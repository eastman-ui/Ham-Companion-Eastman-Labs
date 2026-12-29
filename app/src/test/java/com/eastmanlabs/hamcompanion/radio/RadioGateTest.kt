package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioGateTest {
    @Test fun waitsUntilProgrammingFinishes() = runTest {
        val busy = MutableStateFlow<String?>("writing radio")
        var ran = false
        launch { whenRadioIdle(busy) { ran = true } }
        advanceUntilIdle(); assertFalse(ran)
        busy.value = null
        advanceUntilIdle(); assertTrue(ran)
    }
}
