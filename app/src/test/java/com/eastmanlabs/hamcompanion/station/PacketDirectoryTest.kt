package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class PacketDirectoryTest {
    private val kml = """<?xml version="1.0" encoding="UTF-8"?><kml><Document><name>Packet</name>
      <Folder><name>BPQ</name>
        <Placemark><name>Info: BPQ</name><description>BPQ by G8BPQ</description><Point><coordinates>-63.2,35.8,0</coordinates></Point></Placemark>
        <Placemark><name>145.010 223.480 N1XP</name><description><![CDATA[BPQ N1XP-1 BBS<br>sysop n1xp@example.com 603-555-1212 11/2023]]></description>
          <Point><coordinates>-71.5,43.2,0</coordinates></Point></Placemark>
        <Placemark><name>145.010 N1ZRL OFF AIR</name><description>x</description><Point><coordinates>-71.0,42.0,0</coordinates></Point></Placemark>
        <Placemark><name>No freq W1ABC</name><description>node</description><Point><coordinates>-71.0,42.0,0</coordinates></Point></Placemark>
      </Folder>
      <Folder><name>Winlink</name>
        <Placemark><name>145.050 W1WL</name><description>RMS</description><Point><coordinates>-70.0,42.0,0</coordinates></Point></Placemark>
      </Folder></Document></kml>"""

    @Test fun nodesWithVhfFrequencyBecomePacketBbs() {
        val got = parsePacketDirectory(kml.byteInputStream(), LocalDate.of(2026, 12, 25))
        val s = got.single()
        assertEquals(StationKind.PacketBbs, s.kind); assertEquals("N1XP", s.callsign); assertEquals("PACKET", s.mode)
        assertEquals(145.01, s.outputMhz, 1e-6); assertEquals(43.2, s.lat, 0.0); assertEquals(-71.5, s.lon, 0.0)
        assertTrue(s.notes!!.startsWith("BPQ · Frequencies: 145.010, 223.480 MHz"))
        assertTrue(s.notes!!.contains("N1XP-1 BBS"))
        assertFalse(s.notes!!.contains("@")); assertFalse(s.notes!!.contains("555-1212"))
        assertEquals("ww2bsa", s.source)
    }

    @Test fun bundledDirectoryParses() {
        val got = java.io.File("src/main/assets/seed/packet-directory.kml").inputStream().use { parsePacketDirectory(it, LocalDate.of(2026, 12, 25)) }
        println("bundled packet nodes: ${got.size}, 2 m: ${got.count { it.outputMhz in 144.0..148.0 }}")
        assertTrue(got.size > 400)
        assertTrue(got.none { it.notes!!.contains(Regex("""\(?\b\d{3}\)?[ .-]\d{3}[.-]\d{4}\b""")) })
    }

    private val hfKml = """<kml><Document>
      <Folder><name>Network 105 and ROBUST Packet (RPR)</name>
        <Placemark><name>K4RPR</name><description>RPR 10.1473 USB 300 baud, 14105 kHz, since 2019</description><Point><coordinates>-80.0,35.0,0</coordinates></Point></Placemark>
      </Folder>
      <Folder><name>BPQ</name>
        <Placemark><name>N1XP</name><description>145.010 and HF 3.584</description><Point><coordinates>-71.5,43.2,0</coordinates></Point></Placemark>
      </Folder></Document></kml>"""

    @Test fun hfOnlyNodesShownAsHf() {
        val (rpr, vhf) = parsePacketDirectory(hfKml.byteInputStream(), LocalDate.of(2026, 12, 25))
        assertEquals(10.1473, rpr.outputMhz, 1e-6); assertEquals(Band.Hf, bandOf(rpr.outputMhz)); assertEquals("HF", rpr.mode)
        assertTrue(rpr.notes!!.contains("10.1473, 14.105 MHz")) // year 2019 is not 2.019 MHz
        assertEquals(145.01, vhf.outputMhz, 1e-6); assertEquals("PACKET", vhf.mode)
        assertTrue(vhf.notes!!.contains("145.010 MHz · HF: 3.584 MHz"))
    }

    @Test fun network105WithoutFrequencyDefaultsTo14105() {
        val k = """<kml><Document><Folder><name>Network 105 and ROBUST Packet (RPR)</name><Placemark><name>AB0AF Network105 09/2023</name>
            <Point><coordinates>-117.0,33.75,0</coordinates></Point></Placemark></Folder></Document></kml>"""
        val s = parsePacketDirectory(k.byteInputStream(), LocalDate.of(2026, 12, 25)).single()
        assertEquals(14.105, s.outputMhz, 1e-9); assertEquals("HF", s.mode); assertTrue(s.notes!!.contains("Network 105 default"))
    }
}
