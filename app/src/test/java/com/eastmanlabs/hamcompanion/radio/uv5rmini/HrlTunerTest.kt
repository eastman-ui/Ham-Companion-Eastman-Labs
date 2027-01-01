package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.TunePlan
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu and settings of a UV-5R Mini on HRL firmware, as a real one answered (Dec 31, 2026). */
internal class FakeHrl(private val hrl: Boolean = true) : MiniPort, AutoCloseable {
    private class Item(val name: String, val from: Int = 0, val to: Int = 0)
    private val menu = listOf(Item("CHANNEL", 1, 15), Item("SCAN", 16, 25), Item("TRANSMIT", 26, 41), Item("FM RADIO"), Item("WEATHER"), Item("CW"),
        Item("PACKET"), Item("APRS"), Item("BAND SCOPE"), Item("SIGNAL FIND"), Item("BLUETOOTH"), Item("THEMES"), Item("SYSTEM", 42, 72), Item("ABOUT"))
    var screen = "MAIN"; var app: String? = null
    var at = 12 // the menu comes up where it was left
    var channels = true; var vfo = 144_390_000L; val channelHz = 162_550_000L
    var txOff = false; var deafKeys = false; var ignoresFrequency = false
    val sent = mutableListOf<String>(); var closes = 0
    override val inPlace get() = hrl
    override val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    override suspend fun reopen() {}
    override val log: (String) -> Unit = {}
    override fun close() { closes++ }
    private val hz get() = if (channels) channelHz else vfo
    private fun mhz(v: Long) = (v / 1e6).toString()

    private fun screen(): List<String> = when (screen) {
        "MENU" -> {
            val top = (at - 3).coerceIn(0, menu.size - 7)
            listOf("04|  MENU          97% |") + (0 until 7).map { i -> menu[top + i].let { "%02X| %-13s%-7s|".format(0x10 + 12 * i, it.name, if (it.to > 0) "${it.from}-${it.to}" else "") } } +
                menu[at].let { if (it.to > 0) "6C|  ${"${it.to - it.from + 1}".toList().joinToString(" ")}   I T E M S    |" else "6C|      O P E N        |" } + "78|SAVED                |"
        }
        else -> listOf("10|  011 162.550        |")
    }

    private fun answer(c: String): List<String> {
        val w = c.split(' ')
        return when {
            c == "state" -> listOf("screen $screen ${app?.let { "app $it " }.orEmpty()}freq ${"%.3f".format(java.util.Locale.US, hz / 1e6)} RX rssi -80 quiet ${if (channels) "MR 10" else "VFO -1"} up_ms 1 tick 4")
            c == "screen" -> screen()
            c == "set" -> listOf("conf save=1 boot=32768 font=2", "sec 0 13 CHANNEL", "sec 1 8 SCAN", "sec 2 14 TRANSMIT")
            c == "set sec 0" -> listOf("set 21 dec 18 1300 FREQUENCY|${mhz(hz)} MHZ", "set 20 text 12 0 CH NAME|NOAA7", "set 10 list 262 0 RX TONE|OFF", "more")
            c.startsWith("set sec 0 ") -> listOf("set 14 list 3 ${if (txOff) 2 else 0} TX POWER|${if (txOff) "OFF" else "HIGH"}", "set 8 list 2 0 BANDWIDTH|WIDE")
            c == "set sec 1" -> listOf("set 0 list 2 0 A/B|A", "set 2 list 2 ${if (channels) 1 else 0} MEMORY|${if (channels) "CHANNELS" else "VFO"}")
            c.startsWith("set put 2 ") -> { channels = w[3] == "1"; emptyList() }
            c.startsWith("set put 21 ") -> { if (app != null) error("an app is open"); if (!ignoresFrequency) vfo = w[3].toBigDecimal().movePointRight(6).toLong(); emptyList() }
            c.startsWith("key ") -> { if (!deafKeys) press(w[1]); emptyList() }
            else -> error("unexpected: $c")
        }
    }

    private fun press(k: String) = when (k) {
        "EXIT" -> { screen = if (screen == "APP") "MENU" else "MAIN"; app = null }
        "MENU" -> if (screen == "MAIN") screen = "MENU" else if (menu[at].to == 0) { screen = "APP"; app = menu[at].name } else error("opened ${menu[at].name}")
        "UP" -> at = (at + menu.size - 1) % menu.size
        "DOWN" -> at = (at + 1) % menu.size
        else -> error("unexpected key $k")
    }

    override suspend fun write(bytes: ByteArray) {
        val c = String(bytes).trim().removePrefix("!"); sent += c
        incoming.trySend((answer(c).joinToString("") { "@$it\r\n" } + "@ok\r\n").toByteArray())
    }
}

class HrlTunerTest {
    private suspend fun why(block: suspend () -> Unit) = (runCatching { block() }.exceptionOrNull() as? RadioError)?.message.orEmpty()

    @Test fun tunesOpensPacketAndPutsItBack() = runTest {
        for (start in 0..13) {
            val r = FakeHrl().apply { at = start }; val t = HrlTuner({ r })
            t.go(t.plan(145_050_000, null))
            assertEquals("menu left at $start", "PACKET", r.app); assertEquals(145_050_000L, r.vfo); assertFalse(r.channels)
            assertEquals(145.05, t.mhz()!!, 1e-9); assertEquals("its link is let go for the packet one", 1, r.closes)
            assertNull(t.back())
            assertEquals("MAIN", r.screen); assertEquals(144_390_000L, r.vfo); assertTrue(r.channels); assertNull(t.mhz())
            assertNull(t.back())
            assertTrue("keys that could transmit or change something", r.sent.filter { it.startsWith("key") }.all { it.substring(4) in setOf("MENU", "UP", "DOWN", "EXIT") })
        }
    }

    @Test fun secondFrequencyStillGoesBackToTheFirstPlace() = runTest {
        val r = FakeHrl().apply { channels = false }; val t = HrlTuner({ r })
        t.go(TunePlan.Set(145_050_000)); t.go(TunePlan.Set(446_012_500)); assertEquals(446_012_500L, r.vfo); assertEquals("PACKET", r.app)
        t.back(); assertEquals(144_390_000L, r.vfo); assertFalse(r.channels)
    }

    @Test fun notConfirmedIsAnErrorAndGoesBack() = runTest {
        val r = FakeHrl().apply { ignoresFrequency = true }; val t = HrlTuner({ r })
        assertTrue(why { t.go(TunePlan.Set(145_050_000)) }.contains("didn't go to 145.050"))
        assertTrue(r.channels); assertEquals(144_390_000L, r.vfo); assertEquals("MAIN", r.screen); assertNull(t.mhz())
    }

    @Test fun refusals() = runTest {
        val off = FakeHrl().apply { txOff = true }
        assertTrue(why { HrlTuner({ off }).go(TunePlan.Set(145_050_000)) }.contains("TX POWER")); assertTrue(off.channels)
        assertTrue(why { HrlTuner({ FakeHrl().apply { deafKeys = true } }).go(TunePlan.Set(145_050_000)) }.contains("menu didn't open"))
        val stock = FakeHrl(hrl = false)
        assertTrue(why { HrlTuner({ stock }).go(TunePlan.Set(145_050_000)) }.contains("HRL firmware")); assertTrue(stock.sent.isEmpty())
        val t = HrlTuner({ FakeHrl() })
        assertTrue((t.plan(162_550_000, null) as TunePlan.Cannot).why.contains("ham band")); assertTrue(t.plan(145_051_000, null) is TunePlan.Cannot)
    }

    @Test fun unreachableRadioIsSaid() = runTest {
        var up = true; val r = FakeHrl()
        val t = HrlTuner({ if (up) r else throw RadioError("gone") })
        t.go(TunePlan.Set(145_050_000)); up = false
        assertTrue(t.back()!!.contains("Press EXIT")); up = true
        assertNull(t.back()); assertEquals(144_390_000L, r.vfo)
    }
}
