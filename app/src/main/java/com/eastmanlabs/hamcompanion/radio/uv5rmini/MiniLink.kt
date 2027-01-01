package com.eastmanlabs.hamcompanion.radio.uv5rmini

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioHealth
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
private val CCCD = uuid16("2902")
// HRL and Open UV-5R Mini firmware carry the same programming protocol on the Nordic UART service, for paired phones only.
private val NUS = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
private val NUS_WRITE = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
private val NUS_NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
private val KISS = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb")
private const val PIECE = 20
/** How to make either firmware ready to be read. */
const val MINI_READY = "Stock firmware: MENU → Wireless CPS ON. HRL firmware: leave the APRS or PACKET screen, stay on the main screen with Bluetooth ON."
private const val PAIR_HELP = "The radio only talks to a paired phone. On the radio, turn Bluetooth off and on again, " +
    "tap Read, and type the code from the radio's main screen into the phone (you have 2 minutes)."
/** [RadioError.status] when trying again without the person's help is pointless. */
internal const val NO_RETRY = -5
/** ATT: insufficient authentication, authorization, encryption key size, encryption; Android: authentication failed. */
private val NEEDS_PAIRING = setOf(5, 8, 12, 15, 137)
private const val PIECE_GAP_MS = 20L

object MiniHealth {
    val last = kotlinx.coroutines.flow.MutableStateFlow<RadioHealth?>(null)
    fun update(f: (RadioHealth) -> RadioHealth) {
        last.value = f(last.value ?: RadioHealth(null, null))
    }
}

/** BLE serial link to the UV-5R Mini: stock's FFE0/FFE1 (no pairing), or the Nordic UART service of HRL and Open firmware (paired). */
@SuppressLint("MissingPermission")
class MiniLink(private val context: Context, private val address: String) : MiniPort, AutoCloseable {
    private var ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming get() = ch
    override val log: (String) -> Unit = { RadioLog.note(it) }
    override val inPlace get() = notifyId == NUS_NOTIFY
    private var gatt: BluetoothGatt? = null
    /** Where the radio is now; HRL firmware changes its address every 15 minutes. */
    private var at = address
    private var data: BluetoothGattCharacteristic? = null // the phone writes here
    @Volatile private var notifyId: UUID = DATA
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
            val stock = g.getService(SERVICE)?.getCharacteristic(DATA)
            val w = stock ?: g.getService(NUS)?.getCharacteristic(NUS_WRITE)
            val d = stock ?: g.getService(NUS)?.getCharacteristic(NUS_NOTIFY)
            if (w == null || d == null) {
                ready?.completeExceptionally(RadioError(if (g.getService(KISS) != null) "The radio is on its APRS or PACKET screen. Press EXIT on the radio to leave it, then try again"
                    else "This device doesn't look like a UV-5R Mini (no serial link)", NO_RETRY)); return
            }
            data = w; notifyId = d.uuid
            log("Services: " + g.services.joinToString(" ") { it.uuid.toString().substring(4, 8) })
            g.setCharacteristicNotification(d, true)
            val cccd = d.getDescriptor(CCCD) ?: run { ready?.completeExceptionally(RadioError("UV-5R Mini offers no notifications")); return }
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            if (status in NEEDS_PAIRING) ready?.completeExceptionally(RadioError(PAIR_HELP, NO_RETRY))
            else if (status != BluetoothGatt.GATT_SUCCESS) ready?.completeExceptionally(RadioError("UV-5R Mini notifications failed (code $status)"))
            else {
                // Every block waits for an answer, so the time between Bluetooth exchanges is most of the transfer.
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                ready?.complete(Unit)
            }
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (g === gatt) writeDone.trySend(status)
        }
        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (g === gatt && status == BluetoothGatt.GATT_SUCCESS) MiniHealth.update { it.copy(rssi = rssi) }
            extra?.complete(Unit)
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g === gatt && c.uuid == notifyId) ch.trySend(value)
        }
    }

    suspend fun connect() {
        var last: Exception? = null
        var tries = 4
        if (miniChangingAddress(address)) {
            val last = answeredAt[address]
            val seen = runCatching { scanSeen(context, 25_000, listOf(NUS, SERVICE, KISS)) { s, ms -> miniSearched(address, last, s, ms) } }.getOrDefault(emptyList())
            at = miniResolve(address, seen, last)
            if (seen.none { it.address == at }) { at = last ?: address; tries = 1; log("The radio wasn't heard") }
            if (at != address) log("The radio's address changed to $at")
        }
        repeat(tries) { attempt ->
            try { connectOnce(attempt); return } catch (e: CancellationException) {
                close(); throw e
            } catch (e: Exception) {
                last = e; log("Connect try ${attempt + 1}: ${e.message}")
                close()
                if ((e as? RadioError)?.status == NO_RETRY) throw e
                delay(1_200)
            }
        }
        throw RadioError("Couldn't connect to the UV-5R Mini: ${last?.message}. $MINI_READY")
    }

    private suspend fun connectOnce(attempt: Int) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw RadioError("No Bluetooth")
        ch = Channel(Channel.UNLIMITED)
        val r = CompletableDeferred<Unit>().also { ready = it }
        // HRL's own address is a random one, which Android only knows right after a scan; every second try says so.
        val device = if (attempt % 2 == 1 && miniRandomAddress(at)) adapter.getRemoteLeDevice(at, BluetoothDevice.ADDRESS_TYPE_RANDOM)
            else adapter.getRemoteDevice(at)
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        // Subscribing makes Android ask for the radio's pairing code: give the person time to type it.
        if (withTimeoutOrNull(15_000) { r.await(); true } == null) {
            if (device.bondState != BluetoothDevice.BOND_BONDING) throw RadioError("The radio didn't answer")
            log("Waiting for the pairing code")
            withTimeoutOrNull(75_000) { r.await(); true } ?: throw RadioError(PAIR_HELP, NO_RETRY)
        }
        log("Connected to UV-5R Mini $address")
        if (miniChangingAddress(address)) answeredAt[address] = at
        val g = gatt ?: return
        val e = CompletableDeferred<Unit>().also { extra = it }
        if (g.readRemoteRssi()) withTimeoutOrNull(1_500) { e.await() }
    }

    @Volatile private var extra: CompletableDeferred<Unit>? = null

    private companion object {
        /** Saved address to the one that radio last answered on, so the next search can stop as soon as it's heard. */
        val answeredAt = java.util.concurrent.ConcurrentHashMap<String, String>()
    }

    override suspend fun write(bytes: ByteArray) {
        if (gatt == null) connect()
        val g = gatt ?: throw RadioError("Not connected")
        val d = data ?: throw RadioError("Not connected")
        var i = 0
        while (i < bytes.size) {
            if (i > 0) delay(PIECE_GAP_MS)
            val part = bytes.copyOfRange(i, minOf(i + PIECE, bytes.size))
            writeDone.tryReceive()
            gattWrite({ g.writeCharacteristic(d, part, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) }) {
                val status = withTimeoutOrNull(1_000) { writeDone.receive() }
                    ?: throw RadioError("Bluetooth couldn't confirm sending to the UV-5R Mini")
                if (status != BluetoothGatt.GATT_SUCCESS) throw RadioError("Phone couldn't send to the UV-5R Mini (code $status)")
            }
            i += part.size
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

/** Whether [address] can be a random static Bluetooth address (its top two bits are set). */
internal fun miniRandomAddress(address: String) = (address.substringBefore(':').toIntOrNull(16) ?: 0) >= 0xC0

/** A resolvable private address (top bits 01) doesn't last. */
internal fun miniChangingAddress(address: String) = (address.substringBefore(':').toIntOrNull(16) ?: 0) shr 6 == 1

/** Whether the search can stop: the radio is among the addresses [heard]. */
internal fun miniHeard(heard: Set<String>, address: String, last: String?) = address in heard || (last != null && last in heard)

/** [address] if it's still there, else where it [last] answered, else the one radio of this kind in range. Two or more: no guessing. */
internal fun miniResolve(address: String, seen: Collection<MiniSeen>, last: String? = null): String =
    listOfNotNull(address, last).firstOrNull { a -> seen.any { it.address == a } } ?: seen.filter { it.serial }.singleOrNull()?.address ?: address

/**
 * Whether the search for the Mini can stop after [ms]. With its PACKET screen open, HRL takes turns offering its packet link and this one
 * under two addresses, and this one can take over 10 seconds to be heard. Other radios get 6 seconds to show up before one is taken.
 */
internal fun miniSearched(address: String, last: String?, seen: Collection<MiniSeen>, ms: Long) =
    miniHeard(seen.map { it.address }.toSet(), address, last) || (ms >= 6_000 && seen.any { it.serial })

/** What the Mini at [address] can be recognised by when its address changes; empty when the address is enough. */
internal fun miniServices(address: String): Set<UUID> = if (miniChangingAddress(address)) setOf(NUS, SERVICE) else emptySet()

/** One device from a scan. [serial]: it offers one of the Mini's serial links. */
internal data class MiniSeen(val name: String?, val address: String, val serial: Boolean, val rssi: Int)

/** Devices to choose from as (name, address), likely radios first, then strongest. HRL hides its name once pairing mode is over, so its service names it. */
internal fun miniChoices(seen: Collection<MiniSeen>): List<Pair<String, String>> = seen
    .filter { it.serial || !it.name.isNullOrBlank() }
    .sortedWith(compareBy({ !(it.serial || it.name.orEmpty().contains("walkie", ignoreCase = true) || it.name.orEmpty().contains("5R", ignoreCase = true)) }, { -it.rssi }))
    .map { (it.name?.takeIf(String::isNotBlank) ?: "UV-5R Mini, HRL firmware") to it.address }

/** Looks for the Mini for 10 seconds. Stock advertises as "walkie-talkie". */
suspend fun scanMini(context: Context): List<Pair<String, String>> = miniChoices(scanSeen(context, 10_000) { _, _ -> false })

/** Every device heard in [ms], or until what was heard in so many ms is [enough]. With [services] only devices offering one of them, which also works
 *  with the screen off: Android stops a search for everything then. */
@SuppressLint("MissingPermission")
private suspend fun scanSeen(context: Context, ms: Long, services: List<UUID> = emptyList(), enough: (Collection<MiniSeen>, Long) -> Boolean): Collection<MiniSeen> {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw RadioError("No Bluetooth")
    if (!adapter.isEnabled) throw RadioError("Bluetooth is off — turn it on, then try again")
    val scanner = adapter.bluetoothLeScanner ?: throw RadioError("Bluetooth scan permission is needed to find the radio")
    val seen = java.util.concurrent.ConcurrentHashMap<String, MiniSeen>()
    val cb = object : android.bluetooth.le.ScanCallback() {
        override fun onScanResult(type: Int, r: android.bluetooth.le.ScanResult) {
            val ids = r.scanRecord?.serviceUuids.orEmpty().map { it.uuid }
            val was = seen[r.device.address]
            seen[r.device.address] = MiniSeen(r.scanRecord?.deviceName ?: r.device.name ?: was?.name, r.device.address,
                was?.serial == true || NUS in ids || SERVICE in ids, r.rssi)
        }
    }
    val filters = services.map { android.bluetooth.le.ScanFilter.Builder().setServiceUuid(android.os.ParcelUuid(it)).build() }.ifEmpty { null }
    scanner.startScan(filters, android.bluetooth.le.ScanSettings.Builder().setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
    try { withTimeoutOrNull(ms) { val from = System.currentTimeMillis(); while (!enough(seen.values, System.currentTimeMillis() - from)) delay(200) } } finally { scanner.stopScan(cb) }
    return seen.values
}
