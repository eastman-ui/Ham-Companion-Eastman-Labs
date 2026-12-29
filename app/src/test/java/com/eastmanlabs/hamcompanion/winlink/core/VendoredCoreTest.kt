package com.eastmanlabs.hamcompanion.winlink.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Runs PocketPacket's own off-phone test programs (copied unchanged except package and exit) against the vendored core. */
class VendoredCoreTest {
    @Test fun winlinkSuite() {
        val dir = File(javaClass.classLoader!!.getResource("lzhuf/gettysburg.txt")!!.toURI()).parent + "/"
        WinlinkTest.main(arrayOf(dir))
        assertEquals("LZHUF / login / messages / B2F failures", 0, WinlinkTest.f)
    }

    @Test fun linkSuite() {
        LinkTest.main(emptyArray())
        assertEquals("AX.25 connected-mode failures", 0, LinkTest.fails)
    }
}
