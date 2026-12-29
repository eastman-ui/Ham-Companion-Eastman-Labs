package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.radio.LinkState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AprsViewModelTest {
    @Test fun bannerDismissStaysForSession() {
        TuningBanner.reset()
        assertTrue(TuningBanner.visible.value)
        TuningBanner.dismiss()
        assertFalse(TuningBanner.visible.value)
    }

    @Test fun quietHintFollowsPolicy() {
        var clock = 0L
        val status = MutableStateFlow(ListenStatus(radio = LinkState.Connected, radioConnectedAt = 0))
        val vm = AprsViewModel(flowOf(emptyList()), flowOf(emptyList()), status, MutableStateFlow(null), now = { clock }, tick = flowOf(Unit))
        clock = 9 * 60_000L; assertFalse(vm.quietNow())
        clock = 11 * 60_000L; assertTrue(vm.quietNow())
        status.value = status.value.copy(lastFrameAt = 10 * 60_000L); assertFalse(vm.quietNow())
    }
}
