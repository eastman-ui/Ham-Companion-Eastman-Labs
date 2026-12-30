package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.eastmanlabs.hamcompanion.map.Aircraft
import kotlin.concurrent.thread

/** Listens for aircraft with the user's own receiver. It can't be used for anything else meanwhile. */
@Stable
class AirReceiver(private val clock: () -> Long = System::currentTimeMillis) {
    var link by mutableStateOf(SdrLink.Off); private set
    var error by mutableStateOf<String?>(null)
    /** When listening began. */
    var since by mutableStateOf<Long?>(null); private set
    private val planes = Planes()
    /** Messages heard since listening began. */
    val messages: Long get() = planes.messages
    @Volatile private var run = 0
    @Volatile private var source: SdrSource? = null
    private var worker: Thread? = null

    fun list(me: Pair<Double, Double>?): List<Aircraft> { planes.me = me; return planes.list(clock()) }

    fun start(at: SdrAddress?, ppm: Int, open: () -> SdrSource) {
        stop(); error = null; link = SdrLink.Connecting
        val me = synchronized(this) { ++run }; val before = worker
        worker = thread(name = "aircraft") {
            try {
                before?.join(5_000)
                SdrTurn.page { open().use { r ->
                    synchronized(this) { if (run != me) return@use; source = r }
                    r.sampleRate(ADSB_RATE); r.correction(ppm); r.frequency(ADSB_HZ)
                    r.mostGain()
                    val adsb = AdsbReceiver(planes::knows) { planes.add(it, clock()) }
                    planes.countAgain() // only now has the listening before this one ended
                    synchronized(this) { if (run == me) { since = clock(); link = SdrLink.On } }
                    val block = ByteArray(2 * SDR_BLOCK)
                    while (run == me) { r.read(block); adsb.process(block) }
                } }
            } catch (e: Exception) { synchronized(this) { if (run == me) error = problem(e, at) } }
            finally { synchronized(this) { if (run == me) { source = null; link = SdrLink.Off; since = null } } }
        }
    }

    @Synchronized fun stop() { run++; source?.cancel(); source = null; link = SdrLink.Off; since = null }
}

/** Where aircraft come from. */
enum class AirFrom(val label: String) { Internet("Internet (adsb.lol)"), Usb("My receiver, plugged in"), Network("My receiver on the network") }

/** The network receiver used on the Receiver page, if any. */
internal fun networkReceiver(ctx: Context): SdrAddress? = ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE).getString("host", "").orEmpty().let(::parseSdrAddress)
internal fun receiverPpm(ctx: Context): Int = ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE).getInt("ppm", 0)

/** Starts [receiver] on [from], asking for the USB receiver if needed. Returns what stops it. */
internal fun startAircraft(ctx: Context, receiver: AirReceiver, from: AirFrom): () -> Unit {
    val app = ctx.applicationContext; var stopAsking = {}
    receiver.error = null
    if (from == AirFrom.Network) networkReceiver(app)?.let { at -> receiver.start(at, receiverPpm(app)) { RtlTcp.connect(at) } }
    else pluggedReceiver(app)?.let { device ->
        stopAsking = askForUsb(app, device) { yes ->
            if (yes) receiver.start(null, receiverPpm(app)) { RtlUsb.open(PhoneUsb(app, device)) } else receiver.error = "The app can't use the receiver without your OK."
        }
    }
    return { stopAsking(); receiver.stop() }
}
