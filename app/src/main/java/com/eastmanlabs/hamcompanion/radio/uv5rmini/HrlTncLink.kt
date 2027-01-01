// The Bluetooth connection follows PocketPacket BtTnc.java (MIT, Copyright (c) 2026 Bub's Garage,
// https://github.com/BubsGarage/PocketPacket). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.radio.uv5rmini

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import com.eastmanlabs.hamcompanion.packet.PACKET_BUSY
import com.eastmanlabs.hamcompanion.radio.KissDecoder
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.radio.RadioLog
import com.eastmanlabs.hamcompanion.radio.gattWrite
import com.eastmanlabs.hamcompanion.radio.kissFrame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** Bluetooth name of a UV-5R Mini on HRL firmware while its APRS or PACKET screen is open. Found by name: nothing to pair or pick. */
const val HRL_TNC_NAME = "HRL-TNC"
const val HRL_NOT_FOUND = "Couldn't find the UV-5R Mini. It needs HRL firmware with its APRS screen open (PACKET for packet and Winlink), and no other app (PocketPacket) connected to it."
const val HRL_NOT_READ = "The app doesn't know this UV-5R Mini yet. Read its channels once on the Radio page, then it can tune it."

/** KISS bytes to and from a TNC. [incoming] closes when the connection is lost. */
interface KissPort {
    val incoming: ReceiveChannel<ByteArray>
    suspend fun open()
    suspend fun write(bytes: ByteArray)
    fun close()
}

/** Radio.busy labels that use this link rather than taking the radio away from it. */
private val SHARES_LINK = setOf("transmitting", "winlink", PACKET_BUSY)

/**
 * The UV-5R Mini on HRL firmware as a packet radio: its APRS and PACKET screens are a KISS TNC over Bluetooth. The radio does
 * the modem, keying and channel access, on whatever frequency it shows. KISS has no way to read or set that, or to
 * learn whether a frame went out; [tuner] sets it over the [remote] control link, which is another connection.
 */
class HrlTncLink(
    private val port: () -> KissPort,
    private val busy: StateFlow<String?>,
    private val scope: CoroutineScope,
    private val remote: suspend () -> MiniPort = { throw RadioError(HRL_NOT_READ) },
) : RadioLink {
    private val state = MutableStateFlow(LinkState.Off)
    override val connectionState: StateFlow<LinkState> = state.asStateFlow()
    @Volatile override var connectedAddress: String? = null; private set
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val frames: SharedFlow<ByteArray> = _frames
    @Volatile private var open: KissPort? = null
    private var jobs = emptyList<Job>()
    private val connectLock = Mutex()
    private val writeLock = Mutex()

    override suspend fun connect(address: String) = connectLock.withLock {
        if (state.value == LinkState.Connected) return@withLock
        close()
        state.value = LinkState.Connecting
        val p = port()
        try { p.open() } catch (e: Exception) { p.close(); state.value = LinkState.Off; throw e }
        synchronized(this) {
            open = p; connectedAddress = address
            state.value = LinkState.Connected
            jobs = listOf(
                scope.launch {
                    val decoder = KissDecoder()
                    for (b in p.incoming) {
                        RadioLog.note("HRL-TNC < ${miniHex(b, 40)}")
                        decoder.feed(b).forEach { _frames.emit(it) }
                    }
                    closeIf(p) // the radio left that screen, or went out of range
                },
                scope.launch { busy.first { it != null && it !in SHARES_LINK }; closeIf(p) },
            )
        }
    }

    /** Hands one frame to the radio's TNC, which transmits it. Null when handed over, else why not. */
    override suspend fun transmitFrame(frame: ByteArray): String? = writeLock.withLock {
        val p = open ?: return "The UV-5R Mini isn't connected. Open its APRS or PACKET screen."
        try { p.write(kissFrame(frame)); null } catch (e: RadioError) { e.message ?: "The UV-5R Mini didn't take the packet." }
    }

    private val tuning by lazy { HrlTuner(remote) }
    override fun tuner() = tuning
    override suspend fun confirmKeyed(): String? = null // KISS doesn't say
    override suspend fun startAprsReceive() {} // heard frames come by themselves
    override suspend fun position(): Pair<Double, Double>? = null
    override suspend fun call(msg: ByteArray, replyCommand: Int, timeoutMs: Long): ByteArray = throw RadioError("Not on the UV-5R Mini.")
    override suspend fun send(msg: ByteArray) = throw RadioError("Not on the UV-5R Mini.")
    override suspend fun readRssi(): Int? = null

    @Synchronized private fun closeIf(p: KissPort) { if (open === p) close() }

    @Synchronized override fun close() {
        val p = open
        open = null; connectedAddress = null
        state.value = LinkState.Off
        p?.close()
        jobs.forEach { it.cancel() }; jobs = emptyList()
    }
}

private val KISS_SERVICE = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb")
private val KISS_TX = UUID.fromString("00000002-ba2a-46c9-ae49-01b0961f68bb")
private val KISS_RX = UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb")
private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** The standard KISS-over-BLE service (Mobilinkd's), on the device advertising as [HRL_TNC_NAME]. */
@SuppressLint("MissingPermission")
class HrlTncPort(private val context: Context) : KissPort {
    private val ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<ByteArray> get() = ch
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var tx: BluetoothGattCharacteristic? = null
    @Volatile private var mtu = 23
    @Volatile private var stage = "connecting"
    private val ready = CompletableDeferred<Unit>()
    private val writeDone = Channel<Int>(Channel.CONFLATED)

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                stage = "agreeing on packet size"
                if (!g.requestMtu(247)) g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready.completeExceptionally(RadioError("The UV-5R Mini disconnected while $stage (status $status)", status))
                ch.close()
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, size: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = size
            if (tx == null) { stage = "finding its packet service"; g.discoverServices() }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val s = g.getService(KISS_SERVICE)
            val rx = s?.getCharacteristic(KISS_RX); val w = s?.getCharacteristic(KISS_TX); val d = rx?.getDescriptor(CCCD)
            if (rx == null || w == null || d == null) { ready.completeExceptionally(RadioError("The radio has no KISS service. Is its APRS or PACKET screen open?")); return }
            tx = w
            stage = "turning on received packets"
            g.setCharacteristicNotification(rx, true)
            g.writeDescriptor(d, if (rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) ready.complete(Unit)
            else ready.completeExceptionally(RadioError("The UV-5R Mini refused to report packets (code $status)"))
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeDone.trySend(status) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { if (c.uuid == KISS_RX) ch.trySend(value) }
    }

    override suspend fun open() {
        val device = find() ?: throw RadioError(HRL_NOT_FOUND)
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) ?: throw RadioError("Bluetooth couldn't connect")
        try { withTimeout(20_000) { ready.await() } }
        catch (e: TimeoutCancellationException) { throw RadioError("The UV-5R Mini didn't answer while $stage.") }
        RadioLog.note("HRL-TNC connected, $mtu byte packets")
    }

    /** Scans by name every time: the radio may change its Bluetooth address. The filter lets this work with the screen off. */
    private suspend fun find(): BluetoothDevice? {
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            throw RadioError("The app needs Bluetooth permission to find the UV-5R Mini. Turn on Radio in Messages → APRS to allow it.")
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw RadioError("No Bluetooth")
        if (!adapter.isEnabled) throw RadioError("Bluetooth is off. Turn it on, then try again.")
        val scanner = adapter.bluetoothLeScanner ?: throw RadioError("Bluetooth is off. Turn it on, then try again.")
        val hit = CompletableDeferred<BluetoothDevice>()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) { hit.complete(r.device) }
            override fun onScanFailed(code: Int) { hit.completeExceptionally(RadioError("Bluetooth scan failed (code $code). Try again in a minute.")) }
        }
        scanner.startScan(listOf(ScanFilter.Builder().setDeviceName(HRL_TNC_NAME).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        return try { withTimeoutOrNull(12_000) { hit.await() } } finally { runCatching { scanner.stopScan(cb) } }
    }

    override suspend fun write(bytes: ByteArray) {
        val g = gatt ?: throw RadioError("The UV-5R Mini isn't connected.")
        val c = tx ?: throw RadioError("The UV-5R Mini isn't connected.")
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val size = maxOf(20, mtu - 3)
        for (i in bytes.indices step size) {
            writeDone.tryReceive()
            gattWrite({ g.writeCharacteristic(c, bytes.copyOfRange(i, minOf(i + size, bytes.size)), type) }) {
                val status = withTimeoutOrNull(2_000) { writeDone.receive() } ?: throw RadioError("The UV-5R Mini didn't confirm the packet.")
                if (status != BluetoothGatt.GATT_SUCCESS) throw RadioError("The UV-5R Mini refused the packet (code $status).")
            }
        }
    }

    override fun close() {
        val g = gatt; gatt = null; tx = null
        g?.disconnect(); g?.close()
        ch.close()
    }
}
