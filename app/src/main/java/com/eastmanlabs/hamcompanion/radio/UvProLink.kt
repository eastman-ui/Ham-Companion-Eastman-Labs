package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.sync.withLock

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

private val SERVICE = UUID.fromString("00001100-d102-11e1-9b23-00025b00a5a5")
private val WRITE = UUID.fromString("00001101-d102-11e1-9b23-00025b00a5a5")
private val INDICATE = UUID.fromString("00001102-d102-11e1-9b23-00025b00a5a5")
private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
// The radio's KISS TNC over BLE (Mobilinkd-style), used when KISS TNC is on.
private val KISS_SERVICE = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb")
private val KISS_TX = UUID.fromString("00000002-ba2a-46c9-ae49-01b0961f68bb")
private val KISS_RX = UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb")

/** BLE GATT command link to a BTECH UV-Pro / Benshi radio. Caller must hold BLUETOOTH_CONNECT. Transmits only through transmit(), which callers run after a user confirm. */
@SuppressLint("MissingPermission")
private const val GATT_BUSY = 201 // BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY

/**
 * One GATT write: retries while the stack is still busy with the previous write (code 201, seen when uploading
 * channels), then waits for that write's completion callback so the next one never collides.
 */
internal suspend fun gattWrite(write: () -> Int, awaitDone: suspend () -> Unit) {
    repeat(50) {
        val rc = write()
        if (rc == 0) { awaitDone(); return }
        if (rc != GATT_BUSY) throw RadioError("Phone couldn't send to the radio (code $rc)")
        delay(20)
    }
    throw RadioError("Phone's Bluetooth stayed busy; try again")
}

class UvProLink(private val context: Context) : RadioLink {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private val oneAtATime = Mutex()
    private val writeDone = Channel<Int>(Channel.CONFLATED)
    private val kissSubscribed = Channel<Int>(Channel.CONFLATED)

    private suspend fun writeFrame(g: BluetoothGatt, w: BluetoothGattCharacteristic, msg: ByteArray) {
        writeDone.tryReceive() // drop a stale completion
        gattWrite({ g.writeCharacteristic(w, msg, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }) {
            kotlinx.coroutines.withTimeoutOrNull(2_000) { writeDone.receive() } // radio didn't confirm: carry on, the reply wait catches real failures
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: Job? = null
    private var router: RadioRouter? = null
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val frames: Flow<ByteArray> = _frames
    private val _state = MutableStateFlow(LinkState.Off)
    override val connectionState: StateFlow<LinkState> = _state
    private var connected = CompletableDeferred<Unit>()
    private var subscribed = CompletableDeferred<Unit>()

    @Volatile private var stage = "connecting"
    /** Last raw messages from the radio, shown when a request times out so the reply format can be checked. */
    private val recent = ArrayDeque<ByteArray>()
    @Volatile private var askMtu = true
    @Volatile private var rssiReply: CompletableDeferred<Int?>? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                stage = "connected"
                // Some radios hang up if the first request arrives straight after connecting; give it a moment.
                scope.launch {
                    delay(600)
                    // Default ATT MTU carries 20 bytes; a READ_RF_CH reply is 30. Ask for more unless the retry skips it.
                    if (askMtu) { stage = "asking for larger packets"; if (!g.requestMtu(517)) discover(g) } else discover(g)
                }
            } else {
                val hint = if (status == 19) " — the radio hung up. Close the BTECH app, HTCommander or PocketPacket if they are connected, then try again." else ""
                listOf(connected, subscribed).forEach { it.completeExceptionally(RadioError("Disconnected (status $status) while $stage$hint", status)) }
                _state.value = LinkState.Off
            }
        }
        private fun discover(g: BluetoothGatt) { stage = "finding the radio service"; g.discoverServices() }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { if (status == BluetoothGatt.GATT_SUCCESS) this@UvProLink.mtu = mtu; discover(g) }
        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            rssiReply?.complete(if (status == BluetoothGatt.GATT_SUCCESS) rssi else null)
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SERVICE)
            val ind = svc?.getCharacteristic(INDICATE)
            writeChar = svc?.getCharacteristic(WRITE)
            kissChar = g.getService(KISS_SERVICE)?.getCharacteristic(KISS_TX)
            if (ind == null || writeChar == null) {
                connected.completeExceptionally(RadioError("Radio service not found — is this a UV-Pro?")); return
            }
            stage = "subscribing to radio messages"
            g.setCharacteristicNotification(ind, true)
            // Subscribe the way the radio supports (benlink/bleak does the same): indications if offered, else notifications.
            val value = if (ind.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val cccd = ind.getDescriptor(CCCD)
            if (cccd == null) { connected.completeExceptionally(RadioError("Radio offers no subscription descriptor")); return }
            g.writeDescriptor(cccd, value)
            connected.complete(Unit)
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeDone.trySend(status) }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (d.characteristic.uuid == KISS_RX) { kissSubscribed.trySend(status); return }
            if (status == BluetoothGatt.GATT_SUCCESS) subscribed.complete(Unit) else subscribed.completeExceptionally(RadioError("Subscribe failed ($status)"))
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == KISS_RX) kissIn.trySend(value)
            if (c.uuid == INDICATE) { incoming.trySend(value); synchronized(recent) { recent.addLast(value); if (recent.size > 8) recent.removeFirst() } }
        }
    }

    @Volatile override var connectedAddress: String? = null; private set
    @Volatile private var mtu = 23
    @Volatile private var kissChar: BluetoothGattCharacteristic? = null

    /** KISS bytes to the radio's TNC, split to fit the connection's packet size; the TNC reassembles them. */
    override suspend fun writeKiss(bytes: ByteArray) = oneAtATime.withLock {
        val g = gatt ?: throw RadioError("Not connected")
        val k = kissChar ?: throw RadioError("This radio has no KISS service")
        val type = if (k.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        for (part in bytes.toList().chunked(maxOf(20, mtu - 3)).map { it.toByteArray() }) {
            writeDone.tryReceive()
            gattWrite({ g.writeCharacteristic(k, part, type) }) { kotlinx.coroutines.withTimeoutOrNull(2_000) { writeDone.receive() } }
        }
    }

    @Volatile private var kissIn = Channel<ByteArray>(Channel.UNLIMITED)
    private val ways = TwoWayFilter(now = android.os.SystemClock::elapsedRealtime)

    override val hasKissSetting get() = true
    override suspend fun startKissReceive() = oneAtATime.withLock {
        val g = gatt ?: throw RadioError("Not connected")
        val c = g.getService(KISS_SERVICE)?.getCharacteristic(KISS_RX)
        val d = c?.getDescriptor(CCCD)
        if (c == null || d == null) { RadioLog.note("KISS TNC is on, but the radio offers no KISS service"); return@withLock }
        kissSubscribed.tryReceive() // drop a stale answer
        g.setCharacteristicNotification(c, true)
        g.writeDescriptor(d, if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
        val answer = kotlinx.coroutines.withTimeoutOrNull(2_000) { kissSubscribed.receive() }
        RadioLog.note("KISS TNC is on: " + when (answer) { 0 -> "listening there too"; null -> "no answer to listening there"; else -> "listening there failed ($answer)" })
    }

    // Winlink, APRS listening and the Radio tab can all ask to connect; one at a time, or a failing attempt closes another's GATT.
    private val connectLock = kotlinx.coroutines.sync.Mutex()
    override suspend fun connect(address: String) = connectLock.withLock { connectUnlocked(address) }

    private suspend fun connectUnlocked(address: String) {
        if (_state.value == LinkState.Connected && connectedAddress == address) return
        try { connectOnce(address, mtu = true) }
        catch (e: RadioError) {
            // Hung up before setup finished: try once more without the larger-packet request.
            if (e.status == null || stage == "subscribing to radio messages") throw e
            delay(1_000)
            connectOnce(address, mtu = false)
        }
    }

    private suspend fun connectOnce(address: String, mtu: Boolean) {
        close()
        askMtu = mtu; stage = "connecting"
        _state.value = LinkState.Connecting
        connected = CompletableDeferred(); subscribed = CompletableDeferred()
        incoming = Channel(Channel.UNLIMITED)
        val job = SupervisorJob(); session = job
        val r = RadioRouter(CoroutineScope(scope.coroutineContext + job), incoming); router = r
        val assembler = FragmentAssembler()
        scope.launch(job) {
            r.events.collect { e ->
                if (e.type == EVENT_DATA_RXD && e.body.isNotEmpty()) assembler.add(decodeTncFragment(e.body))?.let { if (ways.isNew(false, it)) _frames.emit(it) }
            }
        }
        val kiss = Channel<ByteArray>(Channel.UNLIMITED).also { kissIn = it }
        val decoder = KissDecoder()
        scope.launch(job) { for (b in kiss) decoder.feed(b).forEach { if (ways.isNew(true, it)) _frames.emit(it) } }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw RadioError("No Bluetooth")
        gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        try {
            withTimeout(15_000) { connected.await(); subscribed.await() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            close(); throw RadioError("No answer from the radio while $stage. Is Bluetooth on the radio enabled?")
        } catch (e: Exception) { close(); throw e }
        connectedAddress = address
        _state.value = LinkState.Connected
    }

    override suspend fun call(msg: ByteArray, replyCommand: Int, timeoutMs: Long): ByteArray = oneAtATime.withLock {
        val g = gatt ?: throw RadioError("Not connected")
        val w = writeChar ?: throw RadioError("Not connected")
        val r = router ?: throw RadioError("Not connected")
        try {
            r.awaitReply(replyCommand, timeoutMs) {
                writeFrame(g, w, msg)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            val heard = synchronized(recent) { recent.joinToString(" | ") { it.joinToString("") { b -> "%02x".format(b) } } }
            if (heard.isEmpty()) throw RadioError("The radio didn't answer. Close other apps using it (PocketPacket, BTECH app), then try again.")
            throw RadioError("No reply from the radio. Sent ${msg.joinToString("") { "%02x".format(it) }}; radio sent: $heard")
        }
    }

    override suspend fun send(msg: ByteArray) = oneAtATime.withLock {
        val g = gatt ?: throw RadioError("Not connected")
        val w = writeChar ?: throw RadioError("Not connected")
        writeFrame(g, w, msg)
    }

    /** REGISTER_NOTIFICATION gets no reply (benlink: "fire and forget"); the radio just starts sending events. */
    override suspend fun startAprsReceive() = send(encodeRegisterEvent(EVENT_HT_STATUS_CHANGED))

    override suspend fun position(): Pair<Double, Double>? = decodePositionReply(call(encodeGetPosition(), 0x8000 or 76))

    @SuppressLint("MissingPermission")
    override suspend fun readRssi(): Int? {
        val g = gatt ?: return null
        val d = CompletableDeferred<Int?>().also { rssiReply = it }
        if (!g.readRemoteRssi()) return null
        return kotlinx.coroutines.withTimeoutOrNull(2_000) { d.await() }
    }

    override fun close() {
        connectedAddress = null
        gatt?.close(); gatt = null; writeChar = null
        session?.cancel(); session = null; router = null; incoming.close()
        _state.value = LinkState.Off
    }
}
