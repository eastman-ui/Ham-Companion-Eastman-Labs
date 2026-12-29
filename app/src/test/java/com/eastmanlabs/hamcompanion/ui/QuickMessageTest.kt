package com.eastmanlabs.hamcompanion.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickMessageTest {
    @Test fun winlinkDropsSsid() = assertEquals("W6ABC", winlinkAddress(" w6abc-9 "))

    @Test fun aprsCallOnlyForCallsignSenders() {
        assertEquals("N0CALL", callsignSender("n0call"))
        assertEquals("N0CALL", callsignSender("N0CALL@winlink.org"))
        assertNull(callsignSender("SERVICE"))
        assertNull(callsignSender("someone@gmail.com"))
        assertNull(callsignSender("INQUIRY"))
    }
}
