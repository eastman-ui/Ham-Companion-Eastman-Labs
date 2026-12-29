package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.WlMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InquiryTest {
    @Test fun attachmentsComeBackFromRaw() {
        // a catalog reply as it arrives over B2F: File header, body, then the attachment bytes
        val img = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val raw = "Mid: ABC123\r\nFrom: SERVICE\r\nTo: N0CALL\r\nSubject: SESTATE.JPG\r\nBody: 1\r\nFile: 5 SESTATE.JPG\r\n\r\nx\r\n".toByteArray() + img + "\r\n".toByteArray()
        val mail = WlMail("ABC123", "inbox", "SERVICE", "N0CALL", "SESTATE.JPG", "x", 1L, raw)
        val files = attachmentsOf(mail)
        assertEquals(listOf("SESTATE.JPG"), files.map { it.name })
        assertTrue(files.single().data.contentEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)))
        assertEquals(emptyList<WlMessage.Attachment>(), attachmentsOf(mail.copy(raw = null)))
    }

    @Test fun callsignAndServiceAddressesAreUppercased() {
        // a hand-typed "inquiry" went out lowercase; Pat always sends INQUIRY
        val m = composeOutbox("n0call", " inquiry ", "REQUEST", "SESTATE.JPG", 1L)
        assertEquals("INQUIRY", m.to)
        assertEquals("INQUIRY", WlMessage.parse(m.raw!!).get("To"))
        assertEquals("Someone@Example.com", composeOutbox("N0CALL", "Someone@Example.com", "hi", "x", 1L).to)
    }
    @Test fun outgoingBodyHasSeparateB2fTerminator() {
        val message = WlMessage.create("N0CALL", listOf("TEST"), emptyList(), "Test", "LIST", 1L)
        val raw = message.toBytes()
        val tail = "LIST\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        assertTrue(raw.takeLast(tail.size).toByteArray().contentEquals(tail))
        assertEquals("6", message.get("Body"))
        assertEquals("LIST\n", WlMessage.parse(raw).bodyText())
    }

    @Test fun echoTestUsesWinlinkServiceAddress() {
        val mail = echoTestRequest("N0CALL", 1000L)
        val parsed = com.eastmanlabs.hamcompanion.winlink.core.WlMessage.parse(mail.raw!!)
        org.junit.Assert.assertEquals(listOf("TEST"), parsed.to())
        org.junit.Assert.assertEquals("Ham Companion echo test", parsed.subject())
        org.junit.Assert.assertTrue(parsed.bodyText().contains("round-trip test"))
    }
}
