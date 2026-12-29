package com.eastmanlabs.hamcompanion.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID

// Finds out how the UV-Pro answers with KISS TNC on. Listens and asks "who are you" only: it never sends
// a KISS frame (no 0xC0 byte), so the radio's TNC is never asked to transmit.

private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
private val GAIA_SERVICE = UUID.fromString("00001100-d102-11e1-9b23-00025b00a5a5")
private val GAIA_WRITE = UUID.fromString("00001101-d102-11e1-9b23-00025b00a5a5")
private val GAIA_INDICATE = UUID.fromString("00001102-d102-11e1-9b23-00025b00a5a5")
private val KISS_SERVICE = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb")
private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** A command as benlink frames it on classic Bluetooth: ff 01 flags len(payload after 4 command bytes) message. */
fun gaiaWrap(msg: ByteArray): ByteArray = byteArrayOf(0xFF.toByte(), 1, 0, (msg.size - 4).toByte()) + msg

/** Messages inside classic-Bluetooth command frames; other bytes are skipped. */
fun gaiaUnwrap(stream: ByteArray): List<ByteArray> {
    val out = mutableListOf<ByteArray>()
    var i = 0
    while (i + 4 <= stream.size) {
        if (stream[i] != 0xFF.toByte() || stream[i + 1] != 1.toByte()) { i++; continue }
        val checksum = if (stream[i + 2].toInt() and 1 != 0) 1 else 0
        val end = i + 4 + (stream[i + 3].toInt() and 0xFF) + 4
        if (end + checksum > stream.size) break
        out += stream.copyOfRange(i + 4, end)
        i = end + checksum
    }
    return out
}

/** The probe's safety guard: 0xC0 starts a KISS frame, which the TNC would transmit. */
fun requireNoKissFrame(b: ByteArray) = require(b.none { it == 0xC0.toByte() }) { "Probe refused to send a KISS frame byte" }

/** What a byte stream looks like, or null when nothing came. */
fun classifyStream(b: ByteArray): String? = when {
    b.isEmpty() -> null
    gaiaUnwrap(b).isNotEmpty() -> "command frames"
    b.count { it == 0xC0.toByte() } >= 2 -> "KISS frames"
    else -> "unknown bytes"
}

private fun hex(b: ByteArray, max: Int = 64) = b.take(max).joinToString(" ") { "%02x".format(it) } + if (b.size > max) " … (${b.size} bytes)" else ""

private fun devInfoText(msg: ByteArray) = decodeDevInfo(msg)?.let { "answered: firmware ${it.firmware}, ${it.groupCount} groups" } ?: "reply ${hex(msg, 16)}"

/** Runs every check in turn and reports each line to [log]. Close the app's own radio link first. */
@SuppressLint("MissingPermission")
suspend fun runKissProbe(ctx: Context, address: String, log: (String) -> Unit) = withContext(Dispatchers.IO) {
    val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: run { log("No Bluetooth"); return@withContext }
    val dev = adapter.getRemoteDevice(address)
    log("Radio ${dev.name ?: ""} $address. Nothing is transmitted.")
    val uuids = dev.uuids?.map { it.uuid }.orEmpty()
    log("Classic services: ${uuids.joinToString().ifEmpty { "none listed" }}")
    runCatching { adapter.cancelDiscovery() } // discovery slows or breaks classic connects
    // The serial port, then any service that isn't a standard Bluetooth one (a likely command channel).
    val targets = listOf("serial port" to SPP) + uuids.filter { !it.toString().endsWith("-0000-1000-8000-00805f9b34fb") }.map { "service ${it.toString().take(8)}" to it }
    val results = mutableListOf<String>()
    for ((label, uuid) in targets) results += "$label: " + probeClassic(dev, label, uuid, log)
    val classic = results.joinToString(" · ")
    val ble = probeBle(ctx, dev, log)
    log("Summary — $classic · BLE: $ble")
}

/**
 * Connects with a hard time limit. The connect runs on its own thread that nobody waits for: a hung connect can't be
 * cancelled, only abandoned (closing the socket usually ends it).
 */
private suspend fun connectWithin(s: BluetoothSocket, ms: Long): Boolean {
    val done = CompletableDeferred<Boolean>()
    Thread { done.complete(runCatching { s.connect() }.isSuccess) }.apply { isDaemon = true }.start()
    return withTimeoutOrNull(ms) { done.await() } ?: run { runCatching { s.close() }; false }
}

@SuppressLint("MissingPermission")
private suspend fun probeClassic(dev: BluetoothDevice, label: String, uuid: UUID, log: (String) -> Unit): String {
    var sock: BluetoothSocket? = null
    for ((how, make) in listOf<Pair<String, () -> BluetoothSocket>>(
        "secure" to { dev.createRfcommSocketToServiceRecord(uuid) },
        "insecure" to { dev.createInsecureRfcommSocketToServiceRecord(uuid) })) {
        log("Classic $label: trying $how connect (up to 8 s)…")
        val s = runCatching { make() }.getOrNull() ?: continue
        if (connectWithin(s, 8_000)) { sock = s; log("Classic $label: connected ($how)"); break }
        runCatching { s.close() }
        log("Classic $label: $how connect failed or timed out")
    }
    val s = sock ?: return "no connection"
    try {
        val heard = readFor(s, 6_000)
        log("Classic $label, listening 6 s: ${classifyStream(heard) ?: "nothing"} ${hex(heard)}")
        val ask = gaiaWrap(encodeGetDevInfo())
        requireNoKissFrame(ask)
        s.outputStream.write(ask); s.outputStream.flush()
        val got = readFor(s, 3_000)
        val reply = gaiaUnwrap(got).firstOrNull { decodeDevInfo(it) != null }
        log("Classic $label, asked who-are-you: ${reply?.let(::devInfoText) ?: "no answer"} ${if (reply == null) hex(got) else ""}")
        return listOfNotNull(classifyStream(heard), if (reply != null) "answers commands" else "no command answer").joinToString(", ")
    } catch (e: Exception) {
        log("Classic $label error: ${e.message}"); return "error"
    } finally { runCatching { s.close() } }
}

private suspend fun readFor(s: BluetoothSocket, ms: Long): ByteArray {
    val out = ByteArrayOutputStream()
    val end = System.currentTimeMillis() + ms
    val buf = ByteArray(512)
    while (System.currentTimeMillis() < end) {
        val n = s.inputStream.available()
        if (n > 0) out.write(buf, 0, s.inputStream.read(buf, 0, minOf(n, buf.size))) else delay(50)
    }
    return out.toByteArray()
}

@SuppressLint("MissingPermission")
private suspend fun probeBle(ctx: Context, dev: BluetoothDevice, log: (String) -> Unit): String {
    val ready = CompletableDeferred<BluetoothGatt?>()
    val replies = Channel<ByteArray>(Channel.UNLIMITED)
    val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
            else if (state == BluetoothProfile.STATE_DISCONNECTED) ready.complete(null)
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { ready.complete(g) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { replies.trySend(value) }
    }
    log("BLE: connecting (up to 15 s)…")
    val gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
    try {
        val g = withTimeoutOrNull(15_000) { ready.await() } ?: run { log("BLE: couldn't connect"); return "no connection" }
        log("BLE services: ${g.services.joinToString { it.uuid.toString().take(8) }}")
        if (g.getService(KISS_SERVICE) != null) log("BLE: has the KISS service (Mobilinkd style)")
        val svc = g.getService(GAIA_SERVICE) ?: run { log("BLE: no command service"); return "no command service" }
        val ind = svc.getCharacteristic(GAIA_INDICATE); val wr = svc.getCharacteristic(GAIA_WRITE)
        g.setCharacteristicNotification(ind, true)
        ind.getDescriptor(CCCD)?.let { g.writeDescriptor(it, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE) }
        delay(800)
        val ask = encodeGetDevInfo()
        requireNoKissFrame(ask)
        g.writeCharacteristic(wr, ask, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        val reply = withTimeoutOrNull(3_000) { var r: ByteArray; do { r = replies.receive() } while (decodeDevInfo(r) == null); r }
        log("BLE command service, asked who-are-you: ${reply?.let(::devInfoText) ?: "no answer"}")
        return if (reply != null) "answers commands" else "silent"
    } catch (e: Exception) {
        log("BLE error: ${e.message}"); return "error"
    } finally { gatt.disconnect(); gatt.close() }
}
