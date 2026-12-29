package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TuningNoticeTest {
    @Test fun okIsRememberedAfterARestart() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        TuningBanner.reset(); TuningBanner.load(ctx); assertTrue(TuningBanner.visible.value)
        TuningBanner.dismiss()
        TuningBanner.reset(); TuningBanner.load(ctx); assertFalse(TuningBanner.visible.value)
    }
}
