// The CH340 setup follows usb-serial-for-android's Ch34xSerialDriver (https://github.com/mik3y/usb-serial-for-android),
// MIT License, copyright (c) 2011-2013 Google Inc. and (c) 2013 Mike Wakerly. See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

/** Held while something uses the radio's cable: Winlink and JS8 take turns. */
internal val CABLE_IN_USE = java.util.concurrent.atomic.AtomicBoolean(false)

private const val GONE = "the USB cable came unplugged"

/** The (tr)uSDX's USB serial chip, if one is plugged in. Other radios and gadgets use the same chip. */
fun pluggedCh340(ctx: Context): UsbDevice? =
    ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.firstOrNull(::isCh340)

internal fun isCh340(d: UsbDevice) = d.vendorId == 0x1a86 && (d.productId == 0x7523 || d.productId == 0x5523)

/** Sets a CH340 to [speed] 8N1, with [dtr] and [rts] on or off. [out] sends a request, value and index; [ask] reads two bytes. Each is false when refused. */
internal fun setUpCh340(dtr: Boolean, rts: Boolean, out: (Int, Int, Int) -> Boolean, ask: (Int, Int) -> Boolean, speed: Int = 115_200) {
    fun need(ok: Boolean) { if (!ok) throw IOException("the radio's USB port didn't answer. Unplug it, plug it back in and try again") }
    var factor = 1_532_620_800 / speed; var divisor = 3
    while (factor > 0xfff0 && divisor > 0) { factor = factor shr 3; divisor-- }
    factor = 0x10000 - factor
    fun setSpeed() { need(out(0x9a, 0x1312, (factor and 0xff00) or 0x80 or divisor)); need(out(0x9a, 0x0f2c, factor and 0xff)) }
    need(ask(0x5f, 0)); need(out(0xa1, 0, 0)); setSpeed()
    need(ask(0x95, 0x2518)); need(out(0x9a, 0x2518, 0xc3)); need(ask(0x95, 0x0706))
    need(out(0xa1, 0x501f, 0xd90a)); setSpeed()
    need(out(0xa4, ((if (dtr) 0x20 else 0) or (if (rts) 0x40 else 0)).inv() and 0xffff, 0)); need(ask(0x95, 0x0706))
}

/** A CH340 cable or radio. The (tr)uSDX wants DTR on and RTS off. */
class Ch340Cable(ctx: Context, device: UsbDevice, dtr: Boolean = true, rts: Boolean = false, speed: Int = 115_200) : UsbSerialCable(ctx, device, device.getInterface(device.interfaceCount - 1), { line ->
    setUpCh340(dtr, rts, line::send, { r, v -> line.controlTransfer(0xc0, r, v, 0, ByteArray(2), 2, 1_000) == 2 }, speed)
})

/** A setup request with no data. False when the chip refused it. */
internal fun UsbDeviceConnection.send(request: Int, value: Int, index: Int) = controlTransfer(0x40, request, value, index, null, 0, 1_000) >= 0

/** A USB serial chip on [face], made ready by [setUp]. [tidy] takes out what the chip adds to the first n bytes read and returns how many are left. Needs Android's permission for [device] first. */
open class UsbSerialCable(ctx: Context, device: UsbDevice, private val face: UsbInterface, setUp: (UsbDeviceConnection) -> Unit, private val tidy: (ByteArray, Int) -> Int = { _, n -> n }) : RadioCable {
    private val line = ctx.getSystemService(UsbManager::class.java).openDevice(device) ?: throw IOException("Android didn't open the radio's USB port. Unplug it, plug it back in and try again")
    private val ends = (0 until face.endpointCount).map(face::getEndpoint).filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
    private val output = ends.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT }
    private var waiting = emptyList<UsbRequest>()

    init {
        try {
            if (!line.claimInterface(face, true)) throw IOException("another app is using the radio's USB port. Close it and try again")
            val input = ends.firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
            if (input == null || output == null) throw IOException("this USB device isn't a radio or a serial cable")
            setUp(line)
            waiting = List(8) { UsbRequest().apply { if (!initialize(line, input)) throw IOException(GONE); clientData = ByteBuffer.allocateDirect(512) } }
            waiting.forEach(::queue)
        } catch (e: IOException) { close(); throw e }
    }

    private fun queue(r: UsbRequest) { val b = r.clientData as ByteBuffer; b.clear(); if (!r.queue(b)) throw IOException(GONE) }

    /** [buf] holds at least 512 bytes. */
    override fun read(buf: ByteArray): Int {
        val r = try { line.requestWait(100) } catch (_: TimeoutException) { return 0 } ?: throw IOException(GONE)
        val b = r.clientData as ByteBuffer; b.flip()
        val n = b.remaining(); b.get(buf, 0, n)
        queue(r) // refused once the cable is gone
        return tidy(buf, n)
    }

    override fun write(bytes: ByteArray, n: Int) {
        var at = 0
        while (at < n) { val sent = line.bulkTransfer(output, bytes, at, n - at, 1_000); if (sent <= 0) throw IOException(GONE); at += sent }
    }

    override fun close() {
        waiting.forEach { it.cancel(); it.close() }; waiting = emptyList()
        line.releaseInterface(face); line.close()
    }
}
