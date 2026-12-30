package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AprsParserTest {
    private fun rf(info: String, src: String = "W6ABC-9", dest: String = "APRS") = RawPacket(src, dest, emptyList(), info, Via.RF)
    private fun pos(info: String) = parseAprs(rf(info)) as Aprs.Position

    @Test fun uncompressedPosition() {
        val p = pos("!3345.00N/11817.00W>")
        assertEquals(33.75, p.lat, 1e-4); assertEquals(-118.2833, p.lon, 1e-4)
        assertEquals('/', p.symTable); assertEquals('>', p.symCode); assertEquals("W6ABC-9", p.station)
    }

    @Test fun positionWithTimestampAndCourseSpeed() {
        val p = pos("@092345z3345.00N/11817.00W>088/036Heading out")
        assertEquals(88, p.courseDeg); assertEquals(41.4, p.speedMph!!, 0.1); assertEquals("Heading out", p.comment)
    }

    @Test fun altitudeInComment() = assertEquals(1234, pos("=3345.00N/11817.00W>/A=001234 hi").altFt)

    @Test fun compressedPosition() {
        val p = pos("=/5L!!<*e7>7P[")
        assertEquals(49.5, p.lat, 1e-3); assertEquals(-72.75, p.lon, 1e-3)
        assertEquals('/', p.symTable); assertEquals('>', p.symCode)
        assertEquals(88, p.courseDeg); assertEquals(36.2 * 1.15078, p.speedMph!!, 0.5)
    }

    /** Real packets from the corpus; expected values from PocketPacket's independent decoder (MIT). */
    @Test fun micE() {
        val a = parseTnc2("K6VE-9>S3TYYR,EDOM*,WIDE2-1,qAR,AA6HF:`,;+l L>/`\"5e}_\$")!!.let { parseAprs(it) } as Aprs.Position
        assertEquals(33.83200, a.lat, 1e-5); assertEquals(-116.51917, a.lon, 1e-5)
        assertEquals(48, a.courseDeg); assertEquals(0.0, a.speedMph!!, 1e-9); assertEquals('>', a.symCode); assertEquals('/', a.symTable)
        val b = parseTnc2("KJ6ARC>S4PYRY,WIDE1-1,WIDE2-1,qAR,W2AYZ-10:`.Jpl -/`Say Hi. qrz.com/db/kj6arc_1")!!.let { parseAprs(it) } as Aprs.Position
        assertEquals(34.15483, b.lat, 1e-5); assertEquals(-118.78067, b.lon, 1e-5)
        assertEquals(17, b.courseDeg) // spec: DC=4, SE=17 -> 417-400; PocketPacket hides course when speed is 0
        assertEquals("the radio code _1 is left out", "Say Hi. qrz.com/db/kj6arc", b.comment)
        val c = parseTnc2("N6RVI>3R4RVQ,WIDE1-1,WIDE2-1,qAR,XE2SI-10:'-X)l -1]449.820MHz=")!!.let { parseAprs(it) } as Aprs.Position
        assertEquals(32.71017, c.lat, 1e-5); assertEquals(-117.00217, c.lon, 1e-5)
        assertEquals("449.820MHz=", c.comment)
    }

    @Test fun positionlessWeather() {
        val w = (parseAprs(rf("_10090556c220s004g005t077r000p000P000h50b09900")) as Aprs.WeatherOnly).weather
        assertEquals(220, w.windDirDeg); assertEquals(4, w.windMph); assertEquals(5, w.gustMph)
        assertEquals(77, w.tempF); assertEquals(50, w.humidityPct); assertEquals(990.0, w.pressureMb!!, 1e-6)
        assertEquals(0.0, w.rain1hIn!!, 1e-9)
    }

    @Test fun weatherPositionWindNotCourse() {
        val p = pos("!3345.00N/11817.00W_220/004g005t077")
        assertNull(p.courseDeg); assertNull(p.speedMph)
        assertEquals(220, p.weather!!.windDirDeg); assertEquals(4, p.weather!!.windMph); assertEquals(77, p.weather!!.tempF)
    }

    @Test fun weatherMissingFieldsAndNegatives() {
        val w = pos("!3345.00N/11817.00W_.../...g...t-05r010h00b.....").weather!!
        assertNull(w.windDirDeg); assertNull(w.windMph); assertNull(w.gustMph)
        assertEquals(-5, w.tempF); assertEquals(0.10, w.rain1hIn!!, 1e-9); assertEquals(100, w.humidityPct); assertNull(w.pressureMb)
    }

    @Test fun messageToMe() = assertEquals(Aprs.MessageTo("W6ABC-9", "N0CALL", "hello", "12"), parseAprs(rf(":N0CALL   :hello{12")))
    @Test fun messageNoId() = assertEquals(Aprs.MessageTo("W6ABC-9", "N0CALL-7", "hi there", null), parseAprs(rf(":N0CALL-7 :hi there")))
    @Test fun ackNotMessage() = assertEquals(Aprs.Ack("W6ABC-9", "N0CALL", "12"), parseAprs(rf(":N0CALL   :ack12")))
    @Test fun rejNotMessage() = assertEquals(Aprs.Rej("W6ABC-9", "N0CALL", "12"), parseAprs(rf(":N0CALL   :rej12")))

    @Test fun objectIsPositionNamedForObject() {
        val p = pos(";LEADER   *092345z3345.00N/11817.00W>")
        assertEquals("LEADER", p.station); assertEquals(33.75, p.lat, 1e-4)
    }
    @Test fun killedObject() = assertEquals(Aprs.Unknown("LEADER"), parseAprs(rf(";LEADER   _092345z3345.00N/11817.00W>")))
    @Test fun item() = assertEquals("AID1", pos(")AID1!3345.00N/11817.00W>").station)

    @Test fun thirdParty() = assertEquals(Aprs.Status("W6ABC", "hi"), parseAprs(rf("}W6ABC>APRS,TCPIP,N6PV*:>hi")))
    @Test fun status() = assertEquals(Aprs.Status("W6ABC-9", "On the air"), parseAprs(rf(">On the air")))

    @Test fun positionAmbiguity() {
        val p = pos("!3345.  N/11817.  W>")
        assertEquals(33.75, p.lat, 1e-4); assertEquals(-118.2833, p.lon, 1e-4)
        assertEquals(Aprs.Unknown("W6ABC-9"), parseAprs(rf("!9945.00N/11817.00W>")))
    }

    @Test fun garbageNeverThrows() {
        val r = Random(42)
        repeat(500) {
            val s = String(ByteArray(r.nextInt(0, 60)) { r.nextInt(0, 256).toByte() }, Charsets.ISO_8859_1)
            parseAprs(rf(s))
            parseAprs(rf(listOf("!", "=", "@", "`", "'", ";", ")", ":", "_", "}").random(r) + s))
        }
        assertTrue(true)
    }

    @Test fun messageKeepsTrailingSpaceForSplitReplies() {
        val m = parseAprs(RawPacket("WXBOT", "APRS", emptyList(), ":N0CALL-7 :Cloudy, 41F, wind W {12", Via.IS)) as Aprs.MessageTo
        assertEquals("Cloudy, 41F, wind W ", m.text)
    }
}
