package com.eastmanlabs.hamcompanion.aprs

import kotlinx.coroutines.flow.flatMapLatest
import com.eastmanlabs.hamcompanion.winlink.currentRxMhz

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.eastmanlabs.hamcompanion.MainActivity
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.followKiss
import com.eastmanlabs.hamcompanion.radio.startPacketReceive
import com.eastmanlabs.hamcompanion.radio.whenRadioIdle
import com.eastmanlabs.hamcompanion.sdr.SdrTurn
import com.eastmanlabs.hamcompanion.sdr.aprsSource
import com.eastmanlabs.hamcompanion.sdr.listenForPackets
import com.eastmanlabs.hamcompanion.sdr.networkReceiver
import com.eastmanlabs.hamcompanion.sdr.problem
import com.eastmanlabs.hamcompanion.sdr.receiverGain
import com.eastmanlabs.hamcompanion.sdr.receiverPpm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** What the APRS page shows about the two sources. */
data class ListenStatus(
    val radio: LinkState = LinkState.Off,
    val internet: LinkState = LinkState.Off,
    val radioConnectedAt: Long = 0,
    val lastFrameAt: Long? = null,
    val sdr: LinkState = LinkState.Off,
    /** Packets the SDR receiver has heard since it was turned on. */
    val sdrHeard: Int = 0,
)

/**
 * Keeps APRS listening with the screen off. The only thing it transmits is the auto beacon the person turned on
 * in the Beacon dialog (exact packet shown there). The APRS-IS login uses passcode -1.
 */
class AprsService : Service() {
    companion object {
        /** Why radio listening stopped by itself (e.g. the RT-950 has a PIN); outlives the service so the APRS page can show it. */
        val radioProblem = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        /** The same for the SDR receiver. */
        val sdrProblem = MutableStateFlow<String?>(null)
        private const val CH_LISTEN = "listening"
        private const val CH_MESSAGES = "messages"
        private const val CH_MESSAGES_QUIET = "messages_quiet"
        private const val NOTIF_ID = 1
        private const val ACTION_STOP = "com.eastmanlabs.hamcompanion.aprs.STOP"
        private val RADIO_BACKOFF = listOf(2_000L, 5_000L, 15_000L, 60_000L)
        /** How long to wait before looking for the radio again. The UV-5R Mini drops the link each time its screen is changed, so while someone may be watching, keep looking often. */
        internal fun radioRetryMs(attempt: Int, mini: Boolean, screenOn: Boolean): Long =
            RADIO_BACKOFF[minOf(attempt, RADIO_BACKOFF.lastIndex)].coerceAtMost(if (mini && screenOn) 5_000L else Long.MAX_VALUE)

        private val _status = MutableStateFlow(ListenStatus())
        val status: StateFlow<ListenStatus> = _status

        /** Starts or stops the service to match the Radio/Internet toggles. Safe to call any time the app is visible. */
        fun sync(context: Context) {
            val p = ListenPrefs(context)
            val i = Intent(context, AprsService::class.java)
            if (ListenPolicy.shouldRunService(p.radioOn, p.internetOn, p.sdrOn)) ContextCompat.startForegroundService(context, i)
            else context.stopService(i)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var prefs: ListenPrefs
    private lateinit var repo: AprsRepository
    private lateinit var db: AprsDb
    private val isClient = AprsIsClient()
    private val screenOn = MutableStateFlow(true)
    private var radioKey: String? = null
    private var radioJob: Job? = null
    private var isJob: Job? = null
    private var sdrJob: Job? = null
    private var sdrFrom: Boolean? = null
    private var isCall: String? = null
    @Volatile private var center: Pair<Double, Double>? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn.value = i.action != Intent.ACTION_SCREEN_OFF
        }
    }
    private val locationListener = LocationListener { onLocation(it) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = ListenPrefs(this)
        db = AprsDb.get(this)
        repo = AprsRepository.of(this)
        createChannels()
        startForeground(NOTIF_ID, listeningNotification(0), foregroundTypes())
        screenOn.value = getSystemService(PowerManager::class.java).isInteractive
        registerReceiver(screenReceiver, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) })
        startLocation()

        scope.launch {
            // Follows the radio picked on the Radio tab.
            val radioState = prefs.changes.onStart { emit(Unit) }.flatMapLatest { Radio.aprsLink(this@AprsService).connectionState }
            combine(radioState, isClient.state) { r, i -> r to i }.collect { (r, i) ->
                _status.update { it.copy(
                    radio = r, internet = i,
                    radioConnectedAt = if (r == LinkState.Connected && it.radio != LinkState.Connected) System.currentTimeMillis() else it.radioConnectedAt,
                ) }
            }
        }
        scope.launch { combine(prefs.changes.onStart { emit(Unit) }, screenOn) { _, _ -> }.collect { reconcile() } }
        scope.launch { db.aprs().stationsFlow().collect { notify(NOTIF_ID, listeningNotification(it.size)) } }
        scope.launch { watchInbox() }
        // Auto beacon: radio only, needs a position; skipped (retried next minute) while the radio is busy.
        scope.launch {
            while (isActive) {
                val here = lastLocation.value
                if (prefs.radioOn && prefs.hasCallsign && here != null && Radio.busy.value == null &&
                    beaconDue(prefs.lastBeaconAt, prefs.beaconMinutes, System.currentTimeMillis())) runCatching {
                    prefs.lastBeaconAt = System.currentTimeMillis() // an attempt counts: no retry every minute if the reply was lost
                    val rx = runCatching { Radio.aprsLink(this@AprsService).currentRxMhz() }.getOrNull()
                    val skip = beaconFrequencyProblem(rx, canRead = prefs.radioModel != com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini)
                    prefs.beaconNote = skip
                    if (skip == null) beaconOnce(this@AprsService, prefs, here)
                }
                delay(60_000L)
            }
        }
        scope.launch { while (isActive) { runCatching { repo.prune(prefs.retentionHours) }; delay(15 * 60_000L) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.radioOn = false; prefs.internetOn = false; prefs.sdrOn = false
            stopSelf()
        }
        // Not sticky: Android 14+ blocks restarting this kind of service from the background; listening resumes when the app opens.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(locationListener) }
        scope.cancel()
        // Mid-write, leave the link to the Radio tab: it closes it when done (APRS radio is off by then).
        if (Radio.busy.value == null) Radio.closeAprs(this)
        _status.value = ListenStatus()
        super.onDestroy()
    }

    // ---- sources

    private fun reconcile() {
        val addr = Radio.aprsAddress(this)
        val key = "${prefs.radioModel}/$addr"
        // The Radio tab picker changed radios: drop the old radio's link and listen through the new one.
        if (radioJob?.isActive == true && radioKey != key) { radioJob?.cancel(); radioJob = null; if (Radio.busy.value == null) Radio.closeAprs(this) }
        if (prefs.radioOn && addr != null) { if (radioJob?.isActive != true) { radioKey = key; radioJob = scope.launch { radioLoop(addr) } } }
        // Only close the link if this service opened it; the debug screen may be using it.
        else if (radioJob != null) { radioJob?.cancel(); radioJob = null; if (Radio.busy.value == null) Radio.closeAprs(this) }

        if (prefs.hasCallsign && ListenPolicy.internetActive(prefs.internetOn, screenOn.value, prefs.keepInternetScreenOff)) {
            val call = prefs.callsign
            if (isJob?.isActive == true && isCall != call) { isJob?.cancel(); isJob = null } // new login needed
            if (isJob?.isActive != true) {
                isCall = call
                isJob = scope.launch {
                    isClient.lines(call) { filter() }.collect { line -> parseTnc2(line)?.let { repo.ingest(it) } }
                }
            } else scope.launch { isClient.setFilter(filter()) } // radius may have changed
        } else { isJob?.cancel(); isJob = null }

        if (sdrJob?.isActive == true && sdrFrom != prefs.sdrNetwork) { sdrJob?.cancel(); sdrJob = null }
        if (prefs.sdrOn) { if (sdrJob?.isActive != true) { sdrFrom = prefs.sdrNetwork; sdrJob = scope.launch { sdrLoop(prefs.sdrNetwork) } } }
        else { sdrJob?.cancel(); sdrJob = null }

        if (!ListenPolicy.shouldRunService(prefs.radioOn, prefs.internetOn, prefs.sdrOn)) stopSelf()
    }

    @SuppressLint("MissingPermission")
    private suspend fun radioLoop(address: String) {
        val radio = Radio.aprsLink(this)
        radioProblem.value = null
        var attempt = 0
        var shown: String? = null // each problem is shown once, so a dismissed notice doesn't return on every retry
        while (scope.isActive) {
            try {
                // Never connect (which may close and reopen) or register while the Radio tab is reading/writing.
                val kiss = whenRadioIdle { radio.connect(address); radio.startPacketReceive() }
                attempt = 0
                shown = null; radioProblem.value = null
                coroutineScope {
                    val frames = launch {
                        radio.frames.collect { f ->
                            // The Radio tab is switching groups (retuning): these frames aren't from the APRS channel.
                            if (Radio.busy.value != null) return@collect
                            _status.update { it.copy(lastFrameAt = System.currentTimeMillis()) }
                            decodeAx25(f)?.let { repo.ingest(it) }
                        }
                    }
                    val follow = launch { radio.followKiss(kiss, Radio.busy) }
                    radio.connectionState.first { it == LinkState.Off }
                    frames.cancel(); follow.cancel()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                com.eastmanlabs.hamcompanion.radio.RadioLog.note("APRS radio: ${e.message}")
                // Retrying can't help with a PIN (can't be typed into a background service) or firmware without packet: stop and say why.
                if (e is com.eastmanlabs.hamcompanion.radio.RadioError &&
                    (e.status == com.eastmanlabs.hamcompanion.radio.ferrite.FE_PIN_NEEDED || e.status == com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_PACKET)) {
                    prefs.radioOn = false; radioProblem.value = e.message; return // the switch first: the screen reads it when the message changes
                }
                if (e.message != shown) { shown = e.message; radioProblem.value = "Radio not connected, still trying. ${e.message.orEmpty()}" }
            }
            delay(radioRetryMs(attempt++, prefs.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini, screenOn.value))
        }
    }

    /** Listens with the SDR receiver. Steps aside while a page uses it. */
    private suspend fun sdrLoop(network: Boolean) {
        fun show(l: LinkState, heard: Int? = null) = _status.update { it.copy(sdr = l, sdrHeard = heard ?: it.sdrHeard) }
        var attempt = 0
        try {
            sdrProblem.value = null; show(LinkState.Connecting, 0)
            while (true) {
                SdrTurn.pages.first { it == 0 }
                try {
                    val open = aprsSource(this, network) ?: throw IOException(if (network) "Set the network receiver's address in Listen → Receiver first." else "Plug in the receiver, then tap SDR.")
                    staysAwake { listenForPackets(open, receiverPpm(this), receiverGain(this), { attempt = 0; sdrProblem.value = null; show(LinkState.Connected) }) { f ->
                        decodeAx25(f)?.let { p -> _status.update { it.copy(sdrHeard = it.sdrHeard + 1) }; scope.launch { repo.ingest(p) } }
                    } }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    val why = problem(e, networkReceiver(this))
                    // Android asks again after each time a receiver is plugged in, which only the app's own screen can do.
                    if (!network) { prefs.sdrOn = false; sdrProblem.value = why; return }
                    sdrProblem.value = "$why Still trying."
                    show(LinkState.Connecting); delay(RADIO_BACKOFF[minOf(attempt++, RADIO_BACKOFF.lastIndex)])
                }
                show(LinkState.Connecting)
            }
        } finally { show(LinkState.Off) }
    }

    /** Android would stop the phone, and the receiver with it, soon after the screen goes off. */
    private suspend fun staysAwake(block: suspend () -> Unit) = coroutineScope {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HamCompanion:sdr").apply { setReferenceCounted(false) }
        val renew = launch { while (true) { lock.acquire(10 * 60_000L); delay(5 * 60_000L) } }
        try { block() } finally { withContext(NonCancellable) { renew.cancelAndJoin(); lock.release() } }
    }

    private fun filter(): String {
        val (lat, lon) = center ?: return callFilter(prefs.callsign)
        return rangeFilter(lat, lon, prefs.radiusKm, prefs.callsign)
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!granted(Manifest.permission.ACCESS_COARSE_LOCATION) && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) return
        val lm = getSystemService(LocationManager::class.java)
        val provider = if (lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.NETWORK_PROVIDER
        runCatching { lm.getLastKnownLocation(provider)?.let { onLocation(it) } }
        runCatching { lm.requestLocationUpdates(provider, 120_000L, 0f, locationListener, mainLooper) }
    }

    private fun onLocation(l: Location) {
        val c = center
        if (c == null || needsRefilter(c.first, c.second, l.latitude, l.longitude, prefs.radiusKm)) {
            center = l.latitude to l.longitude
            scope.launch { isClient.setFilter(filter()) }
        }
        lastLocation.value = l.latitude to l.longitude
    }

    // ---- notifications

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LISTEN, "APRS listening", NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, "APRS messages to you", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES_QUIET, "APRS messages to you (no sound)", NotificationManager.IMPORTANCE_LOW))
    }

    private fun openApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun listeningNotification(stations: Int): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, AprsService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH_LISTEN)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("APRS listening · $stations stations")
            .setContentIntent(openApp())
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private suspend fun watchInbox() {
        var seen = -1L
        db.aprs().inboxFlow().collect { list ->
            val newest = list.maxOfOrNull { it.id } ?: 0L
            if (seen >= 0) list.filter { it.id > seen && !it.read }.forEach { m ->
                notify(m.id.toInt() + 100, Notification.Builder(this, if (prefs.messageSound) CH_MESSAGES else CH_MESSAGES_QUIET)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle("APRS message from ${m.from}")
                    .setContentText(m.text)
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .build())
            }
            seen = maxOf(seen, newest)
        }
    }

    private fun notify(id: Int, n: Notification) {
        if (granted(Manifest.permission.POST_NOTIFICATIONS)) getSystemService(NotificationManager::class.java).notify(id, n)
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun foregroundTypes(): Int {
        var t = 0
        if (granted(Manifest.permission.BLUETOOTH_CONNECT)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (granted(Manifest.permission.ACCESS_COARSE_LOCATION) || granted(Manifest.permission.ACCESS_FINE_LOCATION))
            t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        // Internet-only with neither permission: still a user-started listener the user can stop from the notification.
        return if (t == 0) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else t
    }
}

/** Last known position from the listening service, for distances in the APRS page. */
val lastLocation = MutableStateFlow<Pair<Double, Double>?>(null)
