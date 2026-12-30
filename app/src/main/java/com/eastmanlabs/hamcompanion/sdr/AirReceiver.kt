package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.eastmanlabs.hamcompanion.map.Aircraft
import com.eastmanlabs.hamcompanion.map.Balloon
import com.eastmanlabs.hamcompanion.map.Balloons
import com.eastmanlabs.hamcompanion.map.Ship
import kotlin.concurrent.thread

/** Listens with the user's own receiver to show something on the map. It can't be used for anything else meanwhile. */
@Stable
abstract class MapReceiver(private val clock: () -> Long) {
    var link by mutableStateOf(SdrLink.Off); private set
    var error by mutableStateOf<String?>(null)
    /** When listening began. */
    var since by mutableStateOf<Long?>(null); private set
    /** Messages heard since listening began. */
    abstract val messages: Long
    @Volatile private var run = 0
    @Volatile private var source: SdrSource? = null
    private var worker: Thread? = null

    /** Sets [r] to what is listened to. */
    protected abstract fun tune(r: SdrSource)
    /** Counts messages from 0 and gives what takes the samples. Only called once the listening before this has ended. */
    protected abstract fun begin(): (ByteArray) -> Unit

    fun start(at: SdrAddress?, ppm: Int, open: () -> SdrSource) {
        stop(); error = null; link = SdrLink.Connecting
        val me = synchronized(this) { ++run }; val before = worker
        worker = thread(name = "map receiver") {
            try {
                before?.join(5_000)
                SdrTurn.page { open().use { r ->
                    synchronized(this) { if (run != me) return@use; source = r }
                    r.correction(ppm); tune(r); val take = begin()
                    synchronized(this) { if (run == me) { since = clock(); link = SdrLink.On } }
                    val block = ByteArray(2 * SDR_BLOCK)
                    while (run == me) { r.read(block); take(block) }
                } }
            } catch (e: Exception) { synchronized(this) { if (run == me) error = problem(e, at) } }
            finally { synchronized(this) { if (run == me) { source = null; link = SdrLink.Off; since = null } } }
        }
    }

    @Synchronized fun stop() { run++; source?.cancel(); source = null; link = SdrLink.Off; since = null }
}

/** Listens for aircraft. */
class AirReceiver(private val clock: () -> Long = System::currentTimeMillis) : MapReceiver(clock) {
    private val planes = Planes()
    override val messages: Long get() = planes.messages
    fun list(me: Pair<Double, Double>?): List<Aircraft> { planes.me = me; return planes.list(clock()) }
    override fun tune(r: SdrSource) { r.sampleRate(ADSB_RATE); r.frequency(ADSB_HZ); r.mostGain() }
    override fun begin(): (ByteArray) -> Unit { planes.countAgain(); return AdsbReceiver(planes::knows) { planes.add(it, clock()) }::process }
}

/** Listens for ships, on both of their channels at once. [gain] is the step picked on the Receiver page. */
class ShipReceiver(private val clock: () -> Long = System::currentTimeMillis) : MapReceiver(clock) {
    private val ships = Ships()
    var gain: Int? = null
    override val messages: Long get() = ships.messages
    fun list(me: Pair<Double, Double>?): List<Ship> { ships.me = me; return ships.list(clock()) }
    override fun tune(r: SdrSource) { r.sampleRate(SDR_RATE); r.gain(gain?.takeIf { it < r.tuner.gains }); r.frequency(AIS_TUNED) }
    override fun begin(): (ByteArray) -> Unit { ships.countAgain(); return AisReceiver { ships.add(it, clock()) }::process }
}

/** Searches for weather balloons and follows one. [gain] is the step picked on the Receiver page. */
class BalloonReceiver(private val clock: () -> Long = System::currentTimeMillis) : MapReceiver(clock) {
    private val balloons = Balloons()
    private var source: SdrSource? = null
    @Volatile private var search: BalloonSearch? = null
    var gain: Int? = null
    override val messages: Long get() = balloons.messages
    /** The frequency being searched around, or null while following a balloon. */
    var searching by mutableStateOf<Long?>(null); private set
    fun list(): List<Balloon> = balloons.list(clock())
    fun others() { search?.others() }
    override fun tune(r: SdrSource) { r.sampleRate(SDR_RATE); r.gain(gain?.takeIf { it < r.tuner.gains }); source = r }
    override fun begin(): (ByteArray) -> Unit {
        val r = source!!; source = null; balloons.countAgain()
        val s = BalloonSearch(r::frequency) { f, hz -> balloons.add(f, hz, clock()) }; search = s
        return { s.process(it); if (searching != s.searching) searching = s.searching }
    }
}

/** Where aircraft come from. */
enum class AirFrom(val label: String) { Internet("Internet (adsb.lol)"), Usb("My receiver, plugged in"), Network("My receiver on the network") }

/** The network receiver used on the Receiver page, if any. */
internal fun networkReceiver(ctx: Context): SdrAddress? = ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE).getString("host", "").orEmpty().let(::parseSdrAddress)
internal fun receiverPpm(ctx: Context): Int = ctx.getSharedPreferences("sdr", Context.MODE_PRIVATE).getInt("ppm", 0)

/** Starts [receiver] on [from], asking for the USB receiver if needed. Returns what stops it. */
internal fun startListening(ctx: Context, receiver: MapReceiver, from: AirFrom): () -> Unit {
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
