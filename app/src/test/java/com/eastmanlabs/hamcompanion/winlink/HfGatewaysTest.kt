package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.station.HF_GATEWAY_FILE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class HfGatewaysTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private fun channel(hz: Long, mode: String, code: String = "PUBLIC") = """{"Frequency":$hz,"SupportedModes":"$mode","ServiceCode":"$code","OperatingHours":"00-23"}"""
    private fun json(day: String, vararg c: String) =
        """{"Gateways":[{"Callsign":"w1aw ","Latitude":41.7,"Longitude":-72.7,"LastStatus":"$day 15:07:00 UTC","GatewayChannels":[${c.joinToString()}]}]}"""

    @Test fun keepsPublicHfVaraAndGivesTheDialFrequency() {
        val (asOf, all) = parseHfGateways(json("Sun, 06 Dec 2026", channel(7_102_500, "VARA 2750"), channel(3_587_200, "VARA"), channel(14_105_000, "VARA 500"),
            channel(145_030_000, "VARA FM WIDE"), channel(7_103_500, "ARDOP 2000"), channel(7_104_500, "VARA", "EMCOMM"), channel(5_000_000, "VARA")).byteInputStream())
        assertEquals(LocalDate.of(2026, 12, 6), asOf)
        assertEquals(listOf("W1AW 7.1010 2750", "W1AW 3.5857 2300", "W1AW 14.1035 500"), all.map { "${it.call} ${it.dialMhz} ${it.bandwidth}" })
    }

    /** The callsign becomes part of a command to the modem. */
    @Test fun leavesOutACallsignThatHoldsMoreThanACallsign() {
        fun calls(call: String) = parseHfGateways(json("Sun, 06 Dec 2026", channel(7_102_500, "VARA")).replace("w1aw ", call).byteInputStream()).second.map { it.call }
        assertEquals(emptyList<String>(), calls("W1AW\\rCONNECT N0CALL W1AW")); assertEquals(emptyList<String>(), calls("W1AW N0CALL")); assertEquals(listOf("VE3/W1AW-10"), calls("ve3/w1aw-10"))
    }

    @Test fun nearestFirstOnTheChosenBand() {
        fun g(call: String, lat: Double, hz: Long) = HfGateway(call, hz, 500, lat, -83.0, "")
        val all = listOf(g("FAR", 48.0, 7_100_000), g("NEAR", 41.5, 7_101_000), g("OTHER", 41.0, 14_100_000))
        assertEquals(listOf("NEAR", "FAR"), nearestHf(all, HfBand.M40, 41.0, -83.0).map { it.first.call })
    }

    @Test fun aNewerDownloadReplacesTheBundledList() {
        val bundled = loadHfGateways(ctx)
        assertTrue("${bundled.size}", bundled.size > 1000)
        val f = File(ctx.filesDir, HF_GATEWAY_FILE)
        fun save(day: String) = GZIPOutputStream(f.outputStream()).use { it.write(json(day, channel(7_102_500, "VARA")).toByteArray()) }
        try {
            save("Wed, 01 Jan 2020"); assertEquals(bundled.size, loadHfGateways(ctx).size)
            save("Fri, 01 Jan 2100"); assertEquals(listOf("W1AW"), loadHfGateways(ctx).map { it.call })
            f.writeText("broken"); assertEquals(bundled.size, loadHfGateways(ctx).size)
        } finally { f.delete() }
    }
}
