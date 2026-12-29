package com.eastmanlabs.hamcompanion.radio.rt950

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Rt950ConnectTest {
    @Test fun scanListsRadiosBeforeStrongerDevices() = org.junit.Assert.assertEquals(
        listOf("walkie-talkie" to "C", "Lamp" to "A", "Watch" to "B"),
        radiosFirst(mapOf("A" to ("Lamp" to -40), "B" to ("Watch" to -60), "C" to ("walkie-talkie" to -80))),
    )

    /** A radio that never answers must fail as an error callers can show and retry, not as a coroutine cancellation. */
    @Test fun connectTimeoutIsAnErrorAndIsRetried() = runTest {
        RadioLog.clear()
        val link = Rt950Link(ApplicationProvider.getApplicationContext<Context>(), "50:F8:00:00:00:01", unlock = false)
        try { link.connect(); fail("connected") } catch (e: CancellationException) {
            fail("a timeout looked like a cancellation: $e")
        } catch (e: RadioError) {
            assertTrue(e.message, e.message!!.contains("didn't answer"))
        }
        assertTrue(RadioLog.lines.value.toString(), RadioLog.lines.value.any { it.contains("Connect try 2") })
    }
}
