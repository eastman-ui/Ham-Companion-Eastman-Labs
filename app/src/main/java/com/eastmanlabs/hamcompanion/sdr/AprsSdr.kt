package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Where APRS is sent in North America. */
const val APRS_HZ = 144_390_000L

/**
 * Listens for packets on [APRS_HZ] with the receiver [open] gives, until it fails or is cancelled, or a page wants the receiver.
 * [listening] is called once packets can be heard.
 */
internal suspend fun listenForPackets(open: () -> SdrSource, ppm: Int, gain: Int?, listening: () -> Unit, found: (ByteArray) -> Unit) = coroutineScope {
    val source = AtomicReference<SdrSource?>(); val over = AtomicBoolean()
    // Reading waits for the receiver, so stopping means letting go of it.
    fun letGo() { over.set(true); source.get()?.cancel() }
    val watch = launch(Dispatchers.Default) { try { SdrTurn.pages.first { it > 0 } } finally { letGo() } }
    try {
        withContext(Dispatchers.IO) {
            runInterruptible {
                SdrTurn.background {
                    if (!over.get()) open().use { r ->
                        source.set(r)
                        r.sampleRate(SDR_RATE); r.correction(ppm); r.gain(gain?.takeIf { it < r.tuner.gains }); r.frequency(APRS_HZ - SDR_OFFSET)
                        val packets = PacketReceiver(found); val dsp = SdrReceiver().apply { picture = false; plain = packets::process }
                        val block = ByteArray(2 * SDR_BLOCK)
                        if (!over.get()) listening()
                        try { while (!over.get() && !Thread.interrupted()) { r.read(block); dsp.process(block) } } catch (e: IOException) { if (!over.get()) throw e }
                    }
                }
            }
        }
    } finally { watch.cancel() }
}

/** The receiver APRS uses: the one plugged in, or the network one from the Receiver page. Null when it isn't there. */
internal fun aprsSource(ctx: Context, network: Boolean): (() -> SdrSource)? =
    if (network) networkReceiver(ctx)?.let { at -> { RtlTcp.connect(at) } }
    else pluggedReceiver(ctx)?.takeIf { ctx.getSystemService(android.hardware.usb.UsbManager::class.java).hasPermission(it) }?.let { d -> { RtlUsb.open(PhoneUsb(ctx, d)) } }

internal fun receiverGain(ctx: Context): Int? = ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE).getInt("gain", -1).takeIf { it >= 0 }
