package com.eastmanlabs.hamcompanion.aprs

import java.text.Normalizer
import kotlinx.coroutines.delay

/** The Winlink server's APRS address. */
const val APRS_LINK = "WLNK-1"
private const val LINE = 67
/** More than this keeps a shared channel busy for too long. */
const val APRS_MAIL_MAX = 30
/** A body line the server would take for a command: play back, start over, or finish. */
private val COMMAND_LINE = Regex("^(P|SP(\\s.*)?|/EX.*)$", RegexOption.IGNORE_CASE)

/** An email as APRS messages to [APRS_LINK], in order; or why it can't go that way. */
data class AprsMail(val lines: List<String>, val problem: String? = null)

/** "SP address subject", the text in lines of at most 67 characters, then "/EX". Blank lines are left out: APRS can't carry an empty message. */
fun aprsMail(to: String, subject: String, body: String, attachments: Boolean = false): AprsMail {
    val addr = to.trim()
    val start = "SP $addr "
    return when {
        addr.isEmpty() -> AprsMail(emptyList(), "It has no address.")
        addr.any { it.isWhitespace() || it in ",;" } -> AprsMail(emptyList(), "APRS can only send to one address at a time.")
        start.length > LINE - 5 -> AprsMail(emptyList(), "The address is too long for APRS.")
        attachments -> AprsMail(emptyList(), "APRS can't send attachments.")
        else -> {
            val lines = listOf(start + aprsText(subject).replace('\n', ' ').trim().ifEmpty { "(no subject)" }.take(LINE - start.length).trim()) +
                aprsText(body).lines().flatMap(::wrapLine) + "/EX"
            when {
                lines.any { l -> l.any { it.code !in 32..126 } } -> AprsMail(lines, "APRS can't send emoji or this kind of letters.")
                lines.size > APRS_MAIL_MAX -> AprsMail(lines, "Too long for APRS: it would take ${lines.size} messages. Connect on the Winlink page instead.")
                else -> AprsMail(lines)
            }
        }
    }
}

/** Plain characters in place of accents and the three signs APRS messages can't hold. */
private fun aprsText(s: String) = Normalizer.normalize(plainAprs(s), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    .replace('\t', ' ').replace("\r", "").replace('|', '/').replace('~', '-').replace('{', '(').replace('}', ')')

private fun wrapLine(line: String): List<String> {
    val out = mutableListOf<String>()
    var rest = line.trim()
    while (rest.isNotEmpty()) {
        if (COMMAND_LINE.matches(rest.take(LINE).trim())) rest = "- $rest"
        val cut = if (rest.length <= LINE) rest.length else rest.lastIndexOf(' ', LINE).takeIf { it > 2 } ?: LINE
        out += rest.take(cut).trim(); rest = rest.drop(cut).trim()
    }
    return out
}

/** The server's question before it takes commands, such as "Login [527]:". */
fun isLoginQuestion(text: String) = text.contains("login", ignoreCase = true) && Regex("""\[\d{3}]""").containsMatchIn(text)

/** How sending an email by APRS went. */
sealed class MailResult {
    /** [reply]: what the server answered, or null if that wasn't heard. */
    data class Sent(val reply: String?) : MailResult()
    /** The server wants a login first; [question] is its message. */
    data class Login(val question: String) : MailResult()
    data class Failed(val why: String) : MailResult()
}

/**
 * Sends the messages of one email in order. Each waits until the server confirms the one before, because a lost or late line
 * would leave a hole in the email. [transmit] sends one message with an id and says what went wrong, or null.
 */
class AprsMailSender(
    private val nextId: () -> String,
    private val transmit: suspend (text: String, id: String) -> String?,
    /** Whether the server confirmed message [id] since then: true, false for refused, null for nothing yet. */
    private val acked: suspend (id: String, since: Long) -> Boolean?,
    /** The server's messages since then, oldest first. */
    private val replies: suspend (since: Long) -> List<String>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private suspend fun <T : Any> waitFor(ms: Long, look: suspend () -> T?): T? {
        var left = ms
        while (true) { look()?.let { return it }; if (left <= 0) return null; delay(POLL_MS); left -= POLL_MS }
    }

    /** Sends one message until it's confirmed; returns what went wrong, or null. */
    suspend fun sendLine(text: String): String? {
        val id = nextId(); val since = now()
        repeat(TRIES) {
            transmit(text, id)?.let { return it }
            when (waitFor(ACK_MS) { acked(id, since) }) { true -> return null; false -> return "Winlink refused a message."; null -> {} }
        }
        return "No answer from Winlink. Check that an iGate can hear you, or send over the internet."
    }

    suspend fun send(lines: List<String>, onLine: (Int) -> Unit): MailResult {
        val began = now()
        suspend fun question() = replies(began).lastOrNull(::isLoginQuestion)
        var last = began
        lines.forEachIndexed { i, text ->
            last = now()
            onLine(i)
            sendLine(text)?.let { why -> return question()?.let(MailResult::Login) ?: MailResult.Failed(why) }
            // The question comes as its own message, a little after the first one is confirmed.
            if (i == 0) waitFor(REPLY_MS) { replies(began).lastOrNull() }
            question()?.let { return MailResult.Login(it) }
        }
        // Said of the whole email, so only messages since "/EX" count.
        val reply = waitFor(REPLY_MS) { replies(last).lastOrNull() }
        return if (reply != null && isLoginQuestion(reply)) MailResult.Login(reply) else MailResult.Sent(reply)
    }

    companion object {
        private const val POLL_MS = 1_000L
        private const val ACK_MS = 30_000L
        private const val REPLY_MS = 20_000L
        private const val TRIES = 3
    }
}
