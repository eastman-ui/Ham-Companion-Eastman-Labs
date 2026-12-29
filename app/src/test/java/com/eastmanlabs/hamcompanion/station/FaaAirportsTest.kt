package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class FaaAirportsTest {
    private val apt = """"EFF_DATE","SITE_NO","SITE_TYPE_CODE","STATE_CODE","ARPT_ID","CITY","FACILITY_USE_CODE","ARPT_NAME","LAT_DECIMAL","LONG_DECIMAL","ARPT_STATUS","PHONE_NO","ICAO_ID"
"2026/12/24","17574.","A","OH","I69","BATAVIA","PU","CLERMONT COUNTY",39.07839611,-84.21020777,"O","513-555-0100",""
"2026/12/24","1.","A","KY","CVG","COVINGTON","PU","CINCINNATI/NORTHERN KENTUCKY INTL",39.0488,-84.6678,"O","","KCVG"
"2026/12/24","2.","H","OH","9OH1","BATAVIA","PU","SOME HELIPORT",39.0,-84.0,"O","",""
"2026/12/24","3.","A","OH","OH99","BATAVIA","PR","PRIVATE STRIP",39.0,-84.1,"O","",""
"""
    private val frq = """"EFF_DATE","FACILITY","FACILITY_TYPE","SERVICED_FACILITY","SERVICED_SITE_TYPE","TOWER_OR_COMM_CALL","FREQ","SECTORIZATION","FREQ_USE","REMARK"
"2026/12/24","I69","NON-ATCT","I69","AIRPORT","","122.975","","CTAF","ACTVT REIL RWY 04 & 22; PAPI RWY 04 & 22 - CTAF."
"2026/12/24","CVG","ATCT-TRACON","I69","AIRPORT","","121.0","","APCH/P DEP/P",""
"2026/12/24","I69","ASOS_AWOS","I69","AWOS-3","","127.275","","I69 AWOS-3",""
"2026/12/24","CVG","ATCT","CVG","AIRPORT","CINCINNATI","118.3","RWY 09/27, 18C/36C","LCL/P",""
"2026/12/24","CVG","ATCT","CVG","AIRPORT","","134.375","ARR","D-ATIS",""
"2026/12/24","CVG","ATCT","CVG","AIRPORT","","116.65/113Y","","ATIS",""
"2026/12/24","9OH1","NON-ATCT","9OH1","HELIPORT","","123.05","","CTAF",""
"2026/12/24","OH99","NON-ATCT","OH99","AIRPORT","","122.9","","CTAF",""
"""

    @Test fun buildsReceiveOnlyStationsFromFaaRows() {
        val (asOf, stations) = parseFaaAirports(apt.byteInputStream(), frq.byteInputStream())
        assertEquals(LocalDate.of(2026, 12, 24), asOf)
        assertEquals(setOf("KI69", "KCVG"), stations.map { it.callsign }.toSet()) // heliport and private strip skipped
        val ki69 = stations.filter { it.callsign == "KI69" }.associate { it.airportType to it.outputMhz }
        assertEquals(mapOf("CTAF" to 122.975, "AWOS" to 127.275), ki69) // approach freq dropped
        val awos = stations.first { it.callsign == "KI69" && it.airportType == "AWOS" }
        assertEquals("AWOS · Clermont County · AWOS-3", awos.notes)
        assertEquals("Batavia", awos.city)
        assertEquals("FAA NASR", awos.source)
        val cvg = stations.filter { it.callsign == "KCVG" }.associate { it.airportType to it.notes!!.substringAfterLast(" · ") }
        assertEquals(mapOf("TWR" to "CINCINNATI RWY 09/27, 18C/36C", "ATIS" to "D-ATIS ARR"), cvg) // 116.65 VOR-ATIS is outside 118–137
        stations.forEach { assertEquals("AM", it.mode); assertEquals(it.outputMhz, it.inputMhz, 0.0) }
    }

    @Test fun cycleIsLatestEffectiveTwentyEightDayDate() {
        assertEquals(LocalDate.of(2026, 12, 24), faaCycle(LocalDate.of(2027, 1, 20)))
        assertEquals(LocalDate.of(2027, 1, 21), faaCycle(LocalDate.of(2027, 1, 21)))
        assertEquals(LocalDate.of(2026, 11, 26), faaCycle(LocalDate.of(2026, 12, 1)))
        assertEquals("https://nfdc.faa.gov/webContent/28DaySub/extra/21_Jan_2027_FRQ_CSV.zip", faaCsvUrl(LocalDate.of(2027, 1, 21), "FRQ"))
    }
}
