package com.eastmanlabs.hamcompanion.aprs

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AprsMailTest {
    @Test fun emailBecomesSubjectLinesAndEnd() {
        val m = aprsMail("sam@example.com", "Hello", "First line\n\nSecond line")
        assertNull(m.problem)
        assertEquals(listOf("SP sam@example.com Hello", "First line", "Second line", "/EX"), m.lines)
    }

    @Test fun longTextWrapsAtWordsAndLosesNothing() {
        val body = (1..40).joinToString(" ") { "word$it" }
        val l = aprsMail("N0CALL", "S", body).lines
        assertTrue(l.all { it.length <= 67 }); assertEquals(body, l.drop(1).dropLast(1).joinToString(" "))
        val solid = "x".repeat(150); assertEquals(solid, aprsMail("N0CALL", "S", solid).lines.drop(1).dropLast(1).joinToString(""))
        assertTrue(aprsMail("sam@example.com", "a long subject ".repeat(10), "b").lines[0].length <= 67)
    }

    @Test fun textThatLooksLikeACommandIsKeptAsText() {
        assertEquals(listOf("- P", "- SP one", "- /EX", "Please"), aprsMail("N0CALL", "S", "P\nSP one\n/EX\nPlease").lines.drop(1).dropLast(1))
    }

    @Test fun signsAprsCannotCarry() {
        assertEquals("cafe (a) b/c - \"q\"", aprsMail("N0CALL", "S", "café {a} b|c ~ “q”").lines[1])
        assertNotNull(aprsMail("N0CALL", "S", "hi \uD83D\uDE00").problem)
        assertNotNull(aprsMail("N0CALL, W1AW", "S", "b").problem); assertNotNull(aprsMail("N0CALL", "S", "b", attachments = true).problem)
        assertNotNull(aprsMail("N0CALL", "S", "line\n".repeat(40)).problem)
    }

    /** A made-up server: confirms what [hears] lets through, and answers with [says]. */
    private class Server(val scope: TestScope, val hears: (String, Int) -> Boolean = { _, _ -> true }, val says: (String) -> String? = { null }) {
        val got = mutableListOf<String>(); val acks = mutableMapOf<String, Long>(); val out = mutableListOf<Pair<Long, String>>()
        private var n = 0; private val tries = mutableMapOf<String, Int>()
        val sender = AprsMailSender({ "${++n}" }, { t, id ->
            val k = tries.merge(id, 1, Int::plus)!!
            if (hears(t, k)) { got += t; acks[id] = scope.currentTime; says(t)?.let { out += scope.currentTime to it } }
            null
        }, { id, since -> if ((acks[id] ?: -1) >= since) true else null }, { since -> out.filter { it.first >= since }.map { it.second } }, { scope.currentTime })
    }
    private val mail = listOf("SP N0CALL Hi", "one", "two", "/EX")

    @Test fun linesGoInOrderAndTheAnswerIsShown() = runTest {
        val s = Server(this, says = { if (it == "/EX") "Message sent" else null })
        assertEquals(MailResult.Sent("Message sent"), s.sender.send(mail) {}); assertEquals(mail, s.got)
    }

    @Test fun aLostLineIsSentAgainBeforeTheNext() = runTest {
        val s = Server(this, hears = { t, k -> t != "one" || k == 3 })
        assertEquals(MailResult.NoAnswer, s.sender.send(mail) {}); assertEquals(mail, s.got)
    }

    @Test fun onlyMessageSentCountsAsAccepted() = runTest {
        val loop = Server(this, says = { if (it == "/EX") "Message to message sender not allowed -- possible loop" else null })
        assertEquals(MailResult.Failed("Winlink answered: Message to message sender not allowed -- possible loop."), loop.sender.send(mail) {})
        val started = Server(this, says = { if (it == "/EX") "New message to: N0CALL@winlink.org. Send /EX when complete." else null })
        assertEquals(MailResult.NoAnswer, started.sender.send(mail) {})
        val sent = Server(this, says = { if (it == "/EX") "Message sent to: N0CALL@winlink.org" else if (it.startsWith("SP")) "New message to: N0CALL@winlink.org. Send /EX when complete." else null })
        assertEquals(MailResult.Sent("Message sent to: N0CALL@winlink.org"), sent.sender.send(mail) {})
    }

    @Test fun whatWinlinkRefusesIsSaidBeforeSending() {
        for (to in listOf("N0CALL", "n0call@winlink.org", "N0CALL-7")) assertNotNull(aprsMail(to, "S", "b", from = "N0CALL").problem)
        for (to in listOf("N0CALL@example.com", "W1AW", "N0CALLX")) assertNull(aprsMail(to, "S", "b", from = "N0CALL").problem)
        assertNotNull(aprsMail("INQUIRY", "REQUEST", "b").problem); assertNotNull(aprsMail("inquiry@winlink.org", "REQUEST", "b").problem)
    }

    @Test fun loginAskedAgainIsARefusal() = runTest {
        assertNotNull(Server(this, says = { "Login [314]:" }).sender.login("abc123"))
        assertNull(Server(this, says = { "Welcome" }).sender.login("abc123"))
        assertNull(Server(this).sender.login("abc123"))
        assertNotNull(Server(this, hears = { _, _ -> false }).sender.login("abc123"))
    }

    @Test fun onlyWinlinksNumberedMessagesToThisCallAreConfirmed() {
        fun ack(from: String, to: String, id: String?) = winlinkAck(Aprs.MessageTo(from, to, "Login [527]:", id), "N0CALL-7")
        assertEquals(":WLNK-1   :ack33", ack("WLNK-1", "N0CALL-7", "33"))
        assertNull(ack("WLNK-1", "N0CALL-7", null)); assertNull(ack("WLNK-1", "N0CALL-9", "33")); assertNull(ack("W1AW", "N0CALL-7", "33"))
    }

    @Test fun stopsWhenNothingAnswers() = runTest {
        val s = Server(this, hears = { t, _ -> t.startsWith("SP") })
        assertTrue(s.sender.send(mail) {} is MailResult.Failed); assertEquals(listOf("SP N0CALL Hi"), s.got)
    }

    @Test fun stopsAtTheLoginQuestionBeforeTheText() = runTest {
        val s = Server(this, says = { "Login [527]:" })
        assertEquals(MailResult.Login("Login [527]:"), s.sender.send(mail) {}); assertEquals(listOf("SP N0CALL Hi"), s.got)
    }
}
