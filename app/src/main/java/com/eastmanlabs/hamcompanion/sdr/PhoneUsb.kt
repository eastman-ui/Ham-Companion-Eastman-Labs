package com.eastmanlabs.hamcompanion.sdr

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import androidx.core.content.ContextCompat
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

private const val TIMEOUT_MS = 500
private const val CHUNK = 16_384
/** Waiting requests: an eighth of a second or more, so a busy phone loses nothing. */
private const val CHUNKS = 32

/** The receiver plugged into this phone, if there is one. */
internal fun pluggedReceiver(ctx: Context): UsbDevice? =
    ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.firstOrNull { it.vendorId == 0x0bda && (it.productId == 0x2832 || it.productId == 0x2838) }

/** Asks Android to let the app use [device]; [then] hears the answer. Returns what stops waiting for it. */
internal fun askForUsb(ctx: Context, device: UsbDevice, then: (Boolean) -> Unit): () -> Unit {
    val usb = ctx.getSystemService(UsbManager::class.java)
    if (usb.hasPermission(device)) { then(true); return {} }
    val action = "${ctx.packageName}.USB_ANSWER"
    var waiting = true
    lateinit var stop: () -> Unit
    val receiver = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { stop(); then(usb.hasPermission(device)) } }
    stop = { if (waiting) { waiting = false; ctx.unregisterReceiver(receiver) } }
    ContextCompat.registerReceiver(ctx, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
    // Android adds the answer to the message, so it has to be changeable; naming this app keeps it private.
    usb.requestPermission(device, PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    return stop
}

/** Opens [device] for use by [RtlUsb]. */
internal class PhoneUsb(ctx: Context, device: UsbDevice) : UsbPipe {
    override val maker: String? = device.manufacturerName
    override val model: String? = device.productName
    private val face = device.getInterface(0)
    private val samples = (0 until face.endpointCount).map(face::getEndpoint).firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
        ?: throw IOException("This USB receiver isn't an RTL-SDR.")
    private val line: UsbDeviceConnection = ctx.getSystemService(UsbManager::class.java).openDevice(device) ?: throw IOException("Android didn't open the receiver. Unplug it, plug it back in and try again.")
    private var requests = emptyList<UsbRequest>()
    private var reading: UsbRequest? = null

    init {
        if (!line.claimInterface(face, true)) { line.close(); throw IOException("Another app is using the receiver. Close it and try again.") }
    }

    override fun write(value: Int, index: Int, data: ByteArray) = line.controlTransfer(0x40, 0, value, index, data, data.size, TIMEOUT_MS) == data.size
    override fun read(value: Int, index: Int, length: Int): ByteArray? {
        val b = ByteArray(length); val n = line.controlTransfer(0xc0, 0, value, index, b, length, TIMEOUT_MS)
        return if (n < 0) null else b.copyOf(n)
    }

    private fun queue(r: UsbRequest) { val b = r.clientData as ByteBuffer; b.clear(); if (!r.queue(b)) throw IOException("The receiver disconnected.") }

    override fun samples(block: ByteArray) {
        if (requests.isEmpty()) {
            requests = List(CHUNKS) { UsbRequest().apply { if (!initialize(line, samples)) throw IOException("The receiver disconnected."); clientData = ByteBuffer.allocateDirect(CHUNK) } }
            requests.forEach(::queue)
        }
        var at = 0; var empty = 0
        while (at < block.size) {
            val r = reading ?: (try { line.requestWait(2_000) } catch (e: TimeoutException) { throw IOException("The receiver stopped sending.", e) } ?: throw IOException("The receiver disconnected."))
                .also { val b = it.clientData as ByteBuffer; b.flip(); if (b.hasRemaining()) empty = 0 else if (++empty > CHUNKS) throw IOException("The receiver disconnected.") }
            val b = r.clientData as ByteBuffer; val n = minOf(b.remaining(), block.size - at)
            b.get(block, at, n); at += n
            if (b.hasRemaining()) reading = r else { reading = null; queue(r) }
        }
    }

    override fun close() {
        requests.forEach { it.cancel(); it.close() }; requests = emptyList()
        line.releaseInterface(face); line.close()
    }
}
