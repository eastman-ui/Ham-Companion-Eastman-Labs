// The FTDI setup follows usb-serial-for-android's FtdiSerialDriver (https://github.com/mik3y/usb-serial-for-android),
// MIT License, copyright (c) 2011-2013 Google Inc. and (c) 2013 Mike Wakerly. See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.radio.dm32

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.eastmanlabs.hamcompanion.winlink.Ch340Cable
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import com.eastmanlabs.hamcompanion.winlink.UsbSerialCable
import com.eastmanlabs.hamcompanion.winlink.pluggedCh340
import com.eastmanlabs.hamcompanion.winlink.send
import java.io.IOException

private const val FTDI = 0x0403
private val FTDI_CHIPS = setOf(0x6001, 0x6010, 0x6011, 0x6014, 0x6015)

/** The programming cable plugged into this phone, if its chip is one the app knows. */
fun pluggedCable(ctx: Context): UsbDevice? = pluggedCh340(ctx)
    ?: ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.firstOrNull { it.vendorId == FTDI && it.productId in FTDI_CHIPS }

/** What to tell someone when [pluggedCable] finds nothing. */
fun noCable(ctx: Context): String {
    val other = ctx.getSystemService(UsbManager::class.java)?.deviceList?.values?.firstOrNull()
        ?: return "No programming cable found. Plug it into the phone with a USB-C adapter and push its other end all the way into the radio."
    return "This USB device won't work (%04x:%04x). The app needs a programming cable with a CH340 or FTDI chip.".format(other.vendorId, other.productId)
}

/** Opens the cable the way the DM-32UV needs it: RTS on, DTR off. */
fun openCable(ctx: Context): RadioCable {
    val device = pluggedCable(ctx) ?: throw IOException(noCable(ctx))
    if (device.vendorId != FTDI) return Ch340Cable(ctx, device, dtr = false, rts = true)
    val face = device.getInterface(0)
    val packet = face.getEndpoint(0).maxPacketSize
    return UsbSerialCable(ctx, device, face, { line ->
        val version = line.rawDescriptors?.getOrNull(13)?.toInt() ?: 0
        setUpFtdi(withPort = version in 7..9 || device.interfaceCount > 1, line::send)
    }) { b, n -> dropStatus(b, n, packet) }
}

/** Sets an FTDI chip to 115200 8N1 with RTS on and DTR off. [withPort]: chips that want the port number with the speed. [out] sends a request, value and index. */
internal fun setUpFtdi(withPort: Boolean, out: (Int, Int, Int) -> Boolean) {
    listOf(
        Triple(0, 0, 1),                          // reset
        Triple(1, 0x0302, 1),                     // RTS on, DTR off
        Triple(2, 0, 1),                          // no flow control
        Triple(3, 26, if (withPort) 1 else 0),    // 3 MHz / 26 = 115385
        Triple(4, 8, 1),                          // 8N1
        Triple(9, 4, 1),                          // hand over what it has every 4 ms, not 16
    ).forEach { (r, v, i) -> if (!out(r, v, i)) throw IOException("the cable didn't answer. Unplug it, plug it back in and try again") }
}

/** An FTDI chip starts every [packet] with two status bytes. Closes those gaps in place and returns what is left. */
internal fun dropStatus(b: ByteArray, n: Int, packet: Int): Int {
    var to = 0
    for (from in 0 until n step packet) {
        val end = minOf(from + packet, n)
        if (end - from > 2) { b.copyInto(b, to, from + 2, end); to += end - from - 2 }
    }
    return to
}
