package com.eastmanlabs.hamcompanion.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/** How long a radio may stay silent before it counts as gone. */
private const val LINK_GRACE_MS = 6_000L
private const val RETRY_MS = 3_000L
private const val QUIET_MS = 15_000L
/** Android slows down a search that runs for half an hour, which would look like a radio going silent. */
private const val SCAN_RESTART_MS = 10 * 60_000L

/**
 * Keeps the UV-Pro at [address] connected and reports in [reachable] whether it answers. Never transmits.
 * Waits while [idle] is false, because then something else is using the radio.
 */
suspend fun watchLink(link: RadioLink, address: String, idle: Flow<Boolean>, reachable: MutableStateFlow<Boolean>): Unit = coroutineScope {
    while (true) {
        idle.first { it }
        // A short dropout shouldn't make the channels blink away.
        val late = launch { delay(LINK_GRACE_MS); reachable.value = false }
        while (!connects(link, address)) { delay(RETRY_MS); idle.first { it } }
        late.cancel()
        reachable.value = true
        link.connectionState.first { it != LinkState.Connected }
    }
}

private suspend fun connects(link: RadioLink, address: String): Boolean =
    try { link.connect(address); true } catch (e: CancellationException) { throw e } catch (e: Exception) { false }

/**
 * Reports in [reachable] whether a radio is still heard in [adverts] (its Bluetooth signal in dBm, passed on to [onSignal]).
 * While [held] says the app is connected or working with it, it doesn't advertise, so that counts as heard.
 * A radio that was never heard stays reachable: some may not advertise, and hiding their channels would be wrong.
 */
suspend fun watchAdverts(adverts: Flow<Int>, held: () -> Boolean, reachable: MutableStateFlow<Boolean>, now: () -> Long = System::currentTimeMillis, onSignal: (Int) -> Unit = {}): Unit = coroutineScope {
    var heard: Long? = null
    launch { adverts.collect { heard = now(); reachable.value = true; onSignal(it) } }
    while (true) {
        if (held()) { heard = now(); reachable.value = true }
        else if (heard?.let { now() - it >= QUIET_MS } == true) reachable.value = false
        delay(1_000)
    }
}

/** Reports in [reachable] whether [plugged] is true, for a radio on a cable. */
suspend fun watchCable(reachable: MutableStateFlow<Boolean>, plugged: () -> Boolean) {
    while (true) { reachable.value = plugged(); delay(2_000) }
}

/** The signal of the device at [address] each time it advertises, or of any device offering one of [services]. Only listens; needs BLUETOOTH_SCAN. */
@SuppressLint("MissingPermission")
fun advertsOf(context: Context, address: String, services: Set<UUID> = emptySet()): Flow<Int> = callbackFlow {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    val cb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            if (r.device.address == address || services.isNotEmpty() && r.scanRecord?.serviceUuids.orEmpty().any { it.uuid in services }) trySend(r.rssi)
        }
    }
    launch {
        while (true) {
            // Null while Bluetooth is off; the next round finds it when it's back on.
            val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
            if (scanner == null) { delay(RETRY_MS); continue }
            var left = SCAN_RESTART_MS
            try {
                scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
                while (left > 0 && adapter.isEnabled) { delay(RETRY_MS); left -= RETRY_MS }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { RadioLog.note("Watching for the radio: ${e.message}"); delay(RETRY_MS) }
            finally { runCatching { scanner.stopScan(cb) } }
        }
    }
    awaitClose { }
}
