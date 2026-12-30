package com.eastmanlabs.hamcompanion.drone

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat

/** Both belong to Android's "Nearby devices" question. */
val DRONE_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.NEARBY_WIFI_DEVICES)
fun mayHearDrones(ctx: Context) = DRONE_PERMISSIONS.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** The part of a Bluetooth advertisement after its 16-bit service number: 0x0D for Remote ID, a counter, then the message. */
internal fun fromBluetooth(service: ByteArray?): List<DroneMessage> = if (service == null || service.size < 3 || service[0].toInt() != APP) emptyList() else droneMessages(service, 2)

/** A Wi-Fi beacon's vendor element: FA-0B-BC, 0x0D, a counter, then the messages. */
internal fun fromBeacon(vendor: ByteArray): List<DroneMessage> =
    if (vendor.size < 6 || vendor[0] != 0xFA.toByte() || vendor[1] != 0x0B.toByte() || vendor[2] != 0xBC.toByte() || vendor[3].toInt() != APP) emptyList() else droneMessages(vendor, 5)

/** Wi-Fi Aware: a counter, then the messages. */
internal fun fromAware(info: ByteArray?): List<DroneMessage> = if (info == null) emptyList() else droneMessages(info, 1)

private const val APP = 0x0D
private const val VENDOR_ELEMENT = 221
/** Android allows an open app four Wi-Fi scans in two minutes. */
private const val WIFI_EVERY_MS = 31_000L
/** Android goes quiet on an app that starts Bluetooth scans too often. */
private const val AGAIN_MS = 10_000L

/** Listens with the phone's own Bluetooth and Wi-Fi. It only listens: nothing is sent to a drone or over the internet. */
@SuppressLint("MissingPermission")
class DroneEars(private val ctx: Context, private val tracker: DroneTracker) {
    private val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
    private val aware: WifiAwareManager? = if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)) ctx.getSystemService(WifiAwareManager::class.java) else null
    private var scanner: BluetoothLeScanner? = null
    private var bluetoothAt = -AGAIN_MS; private var wifiAt = -WIFI_EVERY_MS
    private var session: WifiAwareSession? = null; private var attaching = false; private var stopped = false
    /** The last beacon seen from each sender, since a scan's list also repeats old ones. */
    private val seen = HashMap<String, Long>()

    val bluetoothOn get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    val wifiOn get() = wifi?.isWifiEnabled == true

    private val found = object : ScanCallback() {
        override fun onScanResult(type: Int, r: android.bluetooth.le.ScanResult) = tracker.heard("bt " + r.device.address, fromBluetooth(r.scanRecord?.getServiceData(SERVICE)))
        override fun onScanFailed(code: Int) { scanner = null }
    }
    private val scanned = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = beacons() }

    init { ContextCompat.registerReceiver(ctx, scanned, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED) }

    /** Call every few seconds: starts what isn't running, also after Bluetooth or Wi-Fi was switched on. */
    fun keepUp() {
        if (stopped || !mayHearDrones(ctx)) return
        val now = SystemClock.elapsedRealtime()
        if (!bluetoothOn) scanner = null
        else if (scanner == null && now - bluetoothAt >= AGAIN_MS) { bluetoothAt = now; startBluetooth() }
        if (!wifiOn) { session = null; return }
        if (now - wifiAt >= WIFI_EVERY_MS) { wifiAt = now; @Suppress("DEPRECATION") try { wifi?.startScan() } catch (_: SecurityException) {} }
        if (session == null && !attaching && aware?.isAvailable == true) attach(aware)
    }

    private fun startBluetooth() {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return; val s = adapter.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        // Long range, for phones that have it. This still hears the ordinary kind.
        if (adapter.isLeCodedPhySupported && adapter.isLeExtendedAdvertisingSupported) settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        try { s.startScan(listOf(ScanFilter.Builder().setServiceData(SERVICE, byteArrayOf(APP.toByte())).build()), settings.build(), found); scanner = s } catch (_: RuntimeException) {}
    }

    private fun beacons() {
        val l = try { wifi?.scanResults } catch (_: SecurityException) { null } ?: return
        for (r in l) {
            val messages = r.informationElements.filter { it.id == VENDOR_ELEMENT }.flatMap { e -> fromBeacon(ByteArray(e.bytes.remaining()).also { e.bytes.get(it) }) }
            if (messages.isEmpty() || seen.put(r.BSSID, r.timestamp) == r.timestamp) continue
            val age = (SystemClock.elapsedRealtime() - r.timestamp / 1000).coerceAtLeast(0)
            tracker.heard("wifi " + r.BSSID, messages, System.currentTimeMillis() - age)
        }
    }

    private fun attach(m: WifiAwareManager) {
        attaching = true
        try {
            m.attach(object : AttachCallback() {
                override fun onAttached(s: WifiAwareSession) {
                    attaching = false; if (stopped) { s.close(); return }
                    session = s
                    s.subscribe(SubscribeConfig.Builder().setServiceName("org.opendroneid.remoteid").build(), object : DiscoverySessionCallback() {
                        override fun onServiceDiscovered(peer: PeerHandle, info: ByteArray?, filter: List<ByteArray>?) = tracker.heard("aware ${peer.hashCode()}", fromAware(info))
                    }, null)
                }
                override fun onAttachFailed() { attaching = false }
                override fun onAwareSessionTerminated() { session = null }
            }, null)
        } catch (_: RuntimeException) { attaching = false }
    }

    fun stop() {
        if (stopped) return
        stopped = true; ctx.unregisterReceiver(scanned); session?.close(); session = null
        try { scanner?.stopScan(found) } catch (_: RuntimeException) {} // Bluetooth was switched off meanwhile
        scanner = null
    }

    private companion object { val SERVICE: ParcelUuid = ParcelUuid.fromString("0000fffa-0000-1000-8000-00805f9b34fb") }
}
