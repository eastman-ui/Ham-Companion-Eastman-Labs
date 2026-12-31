package com.eastmanlabs.hamcompanion.radio.rt950

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioLog
import com.eastmanlabs.hamcompanion.radio.gattWrite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private fun uuid16(s: String) = UUID.fromString("0000$s-0000-1000-8000-00805f9b34fb")
private val SERVICE = uuid16("ffe0")
private val DATA = uuid16("ffe1")
private val UNLOCK_CHAR = uuid16("ff31")
private val CCCD = uuid16("2902")
// Unlock bytes for stock firmware's Bluetooth programming (Blue950 / VK3NWG).
private val UNLOCK = "3F3F3F3F022E171D5E57252F57136256044B2342".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private const val NO_ANSWER = "the radio didn't answer. Check that its Bluetooth is on, it's in range, and no other app or computer is connected to it."

/** Pause between 20-byte pieces of one frame (Blue950 uses 25 ms for Ferrite; we use it on stock firmware too). */
internal const val PIECE_GAP_MS = 25L

internal fun chunks(bytes: ByteArray, size: Int = 20): List<ByteArray> = (bytes.indices step size).map { bytes.copyOfRange(it, minOf(it + size, bytes.size)) }

private val BATTERY_SERVICE = java.util.UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
private val BATTERY_LEVEL = java.util.UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

/** Last Bluetooth signal and battery seen on an RT-950 connection, and when (millis). */
object Rt950Health {
    val last = kotlinx.coroutines.flow.MutableStateFlow<com.eastmanlabs.hamcompanion.radio.RadioHealth?>(null)
    val at = kotlinx.coroutines.flow.MutableStateFlow(0L)
    fun update(f: (com.eastmanlabs.hamcompanion.radio.RadioHealth) -> com.eastmanlabs.hamcompanion.radio.RadioHealth) {
        last.value = f(last.value ?: com.eastmanlabs.hamcompanion.radio.RadioHealth(null, null)); at.value = System.currentTimeMillis()
    }
}

/** BLE link to an RT-950 Pro (HM-10 style serial). No pairing: connect by address. */
@SuppressLint("MissingPermission")
/** [unlock] false for Ferrite, which starts at the Bluetooth chip's normal speed; [speedUp] changes it once the radio agrees. */
class Rt950Link(private val context: Context, private val address: String, private val unlock: Boolean = true) : Rt950Port, AutoCloseable {
    private var ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming get() = ch
    override val log: (String) -> Unit = { RadioLog.note(it) }
    override fun flavour(name: String) = com.eastmanlabs.hamcompanion.radio.ferrite.Rt950Prefs(context).setFlavour(address, name)
    private var gatt: BluetoothGatt? = null
    private var data: BluetoothGattCharacteristic? = null
    private val writeDone = Channel<Int>(Channel.CONFLATED)
    private var ready: CompletableDeferred<Unit>? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready?.completeExceptionally(RadioError("Disconnected (status $status)"))
                ch.close()
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            val svc = g.getService(SERVICE) ?: run { ready?.completeExceptionally(RadioError("This device doesn't look like an RT-950 (no FFE0 service)")); return }
            val d = svc.getCharacteristic(DATA); val u = svc.getCharacteristic(UNLOCK_CHAR)
            if (d == null || (unlock && u == null)) { ready?.completeExceptionally(RadioError("RT-950 service is missing FFE1/FF31")); return }
            data = d
            log("Services: " + g.services.joinToString(" ") { it.uuid.toString().substring(4, 8) })
            g.setCharacteristicNotification(d, true)
            val cccd = d.getDescriptor(CCCD) ?: run { ready?.completeExceptionally(RadioError("RT-950 offers no notifications")); return }
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ready?.completeExceptionally(RadioError("RT-950 notifications failed (code $status)")); return
            }
            if (!unlock) { ready?.complete(Unit); return }
            val u = g.getService(SERVICE)?.getCharacteristic(UNLOCK_CHAR) ?: return
            g.writeCharacteristic(u, UNLOCK, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (g !== gatt) return
            if (c.uuid == UNLOCK_CHAR && !unlock) speedDone?.complete(status)
            else if (c.uuid == UNLOCK_CHAR) {
                if (status == BluetoothGatt.GATT_SUCCESS) ready?.complete(Unit)
                else ready?.completeExceptionally(RadioError("RT-950 unlock failed (code $status)"))
            } else writeDone.trySend(status)
        }
        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (g === gatt && status == BluetoothGatt.GATT_SUCCESS) Rt950Health.update { it.copy(rssi = rssi) }
            extra?.complete(Unit)
        }
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (g === gatt && c.uuid == BATTERY_LEVEL && status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty())
                Rt950Health.update { it.copy(batteryPercent = value[0].toInt() and 0xFF) }
            extra?.complete(Unit)
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g !== gatt) return
            if (c.uuid == DATA) ch.trySend(value)
        }
    }

    /** Connects and unlocks; up to 6 tries, 1.5 s apart (as Blue950), or 2 when the radio never answers (15 s each). */
    suspend fun connect() {
        var last: Exception? = null
        var silent = 0
        for (attempt in 0 until 6) {
            try { connectOnce(); return } catch (e: CancellationException) {
                close(); throw e
            } catch (e: Exception) {
                last = e; log("Connect try ${attempt + 1}: ${e.message}")
                close()
                if (e.message == NO_ANSWER && ++silent == 2) break
                delay(1_500)
            }
        }
        throw RadioError("Couldn't connect to the RT-950: ${last?.message}")
    }

    private suspend fun connectOnce() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw RadioError("No Bluetooth")
        ch = Channel(Channel.UNLIMITED)
        val r = CompletableDeferred<Unit>().also { ready = it }
        gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        // Not withTimeout: its exception is a CancellationException, which would skip the retries and end callers silently.
        withTimeoutOrNull(15_000) { r.await() } ?: throw RadioError(NO_ANSWER)
        log("Connected to RT-950 $address")
        readHealth()
    }

    override val canSpeedUp get() = !unlock && gatt?.getService(SERVICE)?.getCharacteristic(UNLOCK_CHAR) != null

    /** The same FF31 write stock firmware's programming starts with: its fifth byte (02) picks 115200. */
    override suspend fun speedUp() {
        val g = gatt ?: throw RadioError("Not connected")
        val u = g.getService(SERVICE)?.getCharacteristic(UNLOCK_CHAR) ?: throw RadioError("RT-950 service is missing FF31")
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) // for the rest of this connection
        val done = CompletableDeferred<Int>().also { speedDone = it }
        gattWrite({ g.writeCharacteristic(u, UNLOCK, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }) {
            val status = withTimeoutOrNull(2_000) { done.await() } ?: throw RadioError("the Bluetooth chip didn't confirm the fast rate")
            if (status != BluetoothGatt.GATT_SUCCESS) throw RadioError("the Bluetooth chip refused the fast rate (code $status)")
        }
    }
    @Volatile private var speedDone: CompletableDeferred<Int>? = null

    @Volatile private var extra: CompletableDeferred<Unit>? = null

    /** Bluetooth signal on every connect, and battery if the radio's Bluetooth chip offers the standard battery service. */
    private suspend fun readHealth() {
        val g = gatt ?: return
        suspend fun once(start: () -> Boolean) {
            val e = CompletableDeferred<Unit>().also { extra = it }
            if (start()) withTimeoutOrNull(1_500) { e.await() }
        }
        once { g.readRemoteRssi() }
        g.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)?.let { b -> once { g.readCharacteristic(b) } }
        Rt950Health.last.value?.let { h -> log("Signal ${h.rssi ?: "?"} dBm, battery ${h.batteryPercent?.let { "$it%" } ?: "not offered"}") }
    }

    override suspend fun write(bytes: ByteArray) {
        if (gatt == null) connect()
        val g = gatt ?: throw RadioError("Not connected")
        val d = data ?: throw RadioError("Not connected")
        for ((i, part) in chunks(bytes).withIndex()) {
            // Give the radio's Bluetooth chip time to pass each piece on; a write once stored 4 garbled name bytes (Dec 23).
            if (i > 0) kotlinx.coroutines.delay(PIECE_GAP_MS)
            writeDone.tryReceive()
            gattWrite({ g.writeCharacteristic(d, part, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) }) {
                val status = withTimeoutOrNull(1_000) { writeDone.receive() }
                    ?: throw RadioError("Bluetooth couldn't confirm sending to the RT-950")
                if (status != BluetoothGatt.GATT_SUCCESS) throw RadioError("Phone couldn't send to the RT-950 (code $status)")
            }
        }
    }

    override suspend fun reopen() {
        close()
        delay(1_500)
        connect()
    }

    override fun close() {
        val old = gatt
        gatt = null; data = null; ready = null
        ch.close()
        old?.disconnect(); old?.close()
    }
}

/** Scan results ordered for picking: radios (they advertise as "walkie-talkie") first, then by signal. */
internal fun radiosFirst(seen: Map<String, Pair<String, Int>>): List<Pair<String, String>> =
    seen.entries.sortedWith(compareBy({ !it.value.first.contains("walkie", ignoreCase = true) }, { -it.value.second }))
        .map { it.value.first to it.key }

/** Named BLE devices seen in [ms], radios first, then strongest first: (name, address). The RT-950 isn't paired, so it's found this way. */
@SuppressLint("MissingPermission")
suspend fun scanBle(context: Context, ms: Long = 10_000): List<Pair<String, String>> {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        ?: throw RadioError("No Bluetooth")
    if (adapter.isEnabled != true) throw RadioError("Bluetooth is off — turn it on, then try again")
    val scanner = adapter.bluetoothLeScanner
        ?: throw RadioError("Bluetooth scan permission is needed to find the radio")
    val seen = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()
    val cb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: r.device.name ?: return
            seen[r.device.address] = name to r.rssi
        }
    }
    scanner.startScan(cb)
    try { delay(ms) } finally { scanner.stopScan(cb) }
    return radiosFirst(seen)
}
