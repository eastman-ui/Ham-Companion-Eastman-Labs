package com.eastmanlabs.hamcompanion.sdr

import android.app.Application
import android.app.Notification
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** Listening with the phone locked. */
@RunWith(RobolectricTestRunner::class)
class SdrServiceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val quiet = object : SdrSource {
        @Volatile var gone = false
        override val tuner = SdrTuner(5, 29)
        override fun read(block: ByteArray) { if (gone) throw java.io.EOFException(); Thread.sleep(5); block.fill(127) }
        override fun frequency(hz: Long) {}
        override fun sampleRate(hz: Int) {}
        override fun gain(step: Int?) {}
        override fun correction(ppm: Int) {}
        override fun cancel() { gone = true }
        override fun close() { gone = true }
    }
    private val silent = object : SdrSound { override fun play(audio: FloatArray) {}; override fun close() {} }
    private val radio = SdrRadio(app.getSharedPreferences("sdr-service", Context.MODE_PRIVATE), { silent }, { quiet })
    private fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 8_000; while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(10) } }
    private fun Notification.says() = extras.getString(Notification.EXTRA_TITLE) + " / " + extras.getString(Notification.EXTRA_TEXT)

    @Test fun playsOnUntilStoppedFromTheNotification() {
        assertFalse("nothing to keep before it starts", SdrService.keeps(radio))
        radio.connectNetwork("127.0.0.1"); until("connected") { radio.link == SdrLink.On }
        assertFalse("not kept without the notification", SdrService.keeps(radio))
        SdrService.start(app, radio, radio::stop)
        assertTrue(SdrService.keeps(radio))
        val service = Robolectric.buildService(SdrService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        val shadow = shadowOf(service.get())
        assertEquals("Listening · 162.550 MHz / FM", shadow.lastForegroundNotification.says())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertFalse(shadow.isStoppedBySelf); assertEquals(SdrLink.On, radio.link)

        val stop = shadowOf(shadow.lastForegroundNotification.actions.single().actionIntent).savedIntent
        service.get().onStartCommand(stop, 0, 2)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(SdrLink.Off, radio.link); assertTrue(shadow.isStoppedBySelf); assertFalse(SdrService.keeps(radio))
        service.destroy()
    }

    @Test fun endsWhenTheReceiverIsUnplugged() {
        radio.connectNetwork("127.0.0.1"); until("connected") { radio.link == SdrLink.On }
        SdrService.start(app, radio, radio::stop)
        val service = Robolectric.buildService(SdrService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        quiet.gone = true; until("noticed") { radio.link == SdrLink.Off }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertTrue(shadowOf(service.get()).isStoppedBySelf); assertFalse(SdrService.keeps(radio))
        service.destroy()
    }

    @Test fun saysWhatIsPlaying() {
        radio.tune(28_074_000); assertEquals("Listening · 28.074 MHz" to "FT8 · 0 heard", listeningText(radio))
        radio.tune(146_520_000); radio.toggleSaved("Simplex"); assertEquals("Listening · 146.520 MHz" to "Simplex", listeningText(radio))
        radio.muted = true; assertEquals("Muted while another app uses the sound", listeningText(radio).second)
    }
}
