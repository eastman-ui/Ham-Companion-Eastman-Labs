package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Stands in for a receiver: answers like the one the reference messages were recorded with. */
class FakeDongle(private val chip: Int = 0x34, override val maker: String? = "Realtek", override val model: String? = "RTL2838UHIDIR", private val locks: Boolean = true) : UsbPipe {
    val log = java.util.concurrent.CopyOnWriteArrayList<String>(); private val sys = HashMap<Int, Int>(); var closed = 0; @Volatile var dead = false
    var next: () -> ByteArray = { ByteArray(2 * SDR_BLOCK) { 127 } }
    override fun write(value: Int, index: Int, data: ByteArray): Boolean {
        log += "o %x %x %s".format(index, value, data.joinToString("") { "%02x".format(it) })
        if (index and 0xf00 == 0x200) sys[value] = data[0].toInt() and 255
        return !dead && (index and 0xf00 != 0x600 || value == chip)
    }
    override fun read(value: Int, index: Int, length: Int): ByteArray? {
        log += "i %x %x %d".format(index, value, length); val b = ByteArray(length)
        if (index and 0xf00 == 0x200) b[0] = (sys[value] ?: 0).toByte()
        if (index and 0xf00 == 0x600) { if (value != chip) return null; b[0] = 0x69; b[2] = if (locks) 0x02 else 0; b[4] = 0x14 }
        return if (dead) null else b
    }
    override fun samples(block: ByteArray) { if (dead) throw IOException("The receiver disconnected."); next().copyInto(block); Thread.sleep(3) }
    override fun close() { closed++ }
}

/** The USB messages must match those of Web RTL-SDR, which this driver was rewritten from. rtlsdr-usb-trace.txt was recorded by running it. */
class RtlUsbTest {
    private fun check(name: String, dongle: FakeDongle) {
        val want = javaClass.getResource("/rtlsdr-usb-trace.txt")!!.readText().lines().map { it.trim() }.filter { it.isNotEmpty() }
            .dropWhile { !it.startsWith("# $name ") }.let { l -> l.take(l.indexOfFirst { it.startsWith("#") && !it.startsWith("# $name ") }.let { if (it < 0) l.size else it }) }
        var r: RtlUsb? = null; var steps = 0; var i = 0
        while (i < want.size) {
            val step = want[i].removePrefix("# $name "); val end = (i + 1 until want.size).firstOrNull { want[it].startsWith("#") } ?: want.size
            dongle.log.clear(); val v = step.substringAfterLast(' ')
            when (step.substringBefore(' ')) {
                "open" -> r = RtlUsb.open(dongle)
                "rate" -> r!!.sampleRate(v.toInt()); "frequency" -> r!!.frequency(v.toLong()); "correction" -> r!!.correction(v.toInt())
                "gain" -> r!!.gain(v.toIntOrNull()); "start" -> r!!.start(); "close" -> r!!.close()
                else -> error(step)
            }
            assertEquals("$name $step", want.subList(i + 1, end).joinToString("\n"), dongle.log.joinToString("\n"))
            steps++; i = end
        }
        assertTrue("$steps steps", steps > 20); assertEquals(1, dongle.closed)
    }

    @Test fun r820tMessagesMatch() = check("R820T", FakeDongle())
    @Test fun r828dMessagesMatch() = check("R828D", FakeDongle(0x74, "Generic", "R828D"))
    @Test fun blogV4MessagesMatch() = check("V4", FakeDongle(0x74, "RTLSDRBlog", "Blog V4"))

    @Test fun failuresLetGoOfTheReceiver() {
        for ((d, says) in listOf(FakeDongle(0x50) to "tuner chip", FakeDongle(locks = false) to "didn't start", FakeDongle().apply { dead = true } to "stopped answering")) {
            val e = assertThrows(IOException::class.java) { RtlUsb.open(d) }
            assertTrue(e.message!!, says in e.message!!); assertEquals(1, d.closed)
        }
    }

    @Test fun mostGainTurnsUpEveryStage() {
        val d = FakeDongle(); val r = RtlUsb.open(d); r.mostGain()
        val sent = d.log.filter { it.startsWith("o 610 34 ") }.map { it.takeLast(4) }
        assertEquals("the last stage goes up after the others", "0c6d", sent.last())
        assertTrue("$sent", sent.any { it == "051f" } && sent.any { it == "076f" })
        d.log.clear(); r.gain(30); assertTrue("back to the usual level", "o 610 34 0c68" in d.log)
        r.close()
    }

    @Test fun nothingIsSentAfterClosing() {
        val d = FakeDongle(); val r = RtlUsb.open(d); r.close(); d.log.clear()
        r.frequency(162_294_000); r.gain(3); r.close()
        assertFalse(d.log.any()); assertEquals(1, d.closed)
    }
}
