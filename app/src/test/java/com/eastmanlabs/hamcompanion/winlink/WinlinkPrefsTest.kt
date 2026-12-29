package com.eastmanlabs.hamcompanion.winlink

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WinlinkPrefsTest {
    private val box = object : SecretBox { override fun seal(plain: String) = plain; override fun open(sealed: String) = sealed }

    @Test fun connectViaRemembered() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("internet", WinlinkPrefs(ctx, box).connectVia)
        WinlinkPrefs(ctx, box).connectVia = "radio"
        assertEquals("radio", WinlinkPrefs(ctx, box).connectVia)
    }
}
