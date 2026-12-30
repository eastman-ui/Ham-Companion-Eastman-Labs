package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.winlink.WinlinkPrefs
import kotlin.random.Random

/**
 * Answer to a Winlink APRSLink login challenge: the password characters at the challenge's three
 * 1-based positions, then three random ones. Null if there's no challenge or the password is too short.
 */
fun aprsLinkAnswer(challenge: String, password: String, rnd: Random = Random.Default): String? {
    val digits = (Regex("""\[(\d{3})]""").find(challenge) ?: Regex("""(?<!\d)(\d{3})(?!\d)""").find(challenge))
        ?.groupValues?.get(1) ?: return null
    val picked = digits.map { password.getOrNull(it.digitToInt() - 1) ?: return null }
    if ('0' in digits) return null
    val pool = ('a'..'z') + ('A'..'Z') + ('0'..'9')
    return picked.joinToString("") + (1..3).map { pool[rnd.nextInt(pool.size)] }.joinToString("")
}

/** Chips that fill To and Message for the SMS gateway and Winlink APRSLink. Nothing is sent from here. */
@Composable
fun QuickFills(inbox: List<InboxMessage>, onFill: (to: String, text: String) -> Unit, onProblem: (String) -> Unit) {
    val ctx = LocalContext.current
    GroupLabel("Text a phone (SMS)") {
        InfoButton("SMS gateway", "Both phone numbers must opt in at aprs.wiki first. The gateway texts from (866) 352-4096; save that number. " +
            "Replies come back as APRS messages. An alias keeps the number off the air: add it once, then text @name. " +
            "Everything is sent in the clear and archived.")
    }
    Chips("Text a phone" to { onFill("SMS", "@") }, "Text alias" to { onFill("SMS", "@") },
        "Add alias" to { onFill("SMS", "#alias #add ") }, "Missed texts" to { onFill("SMS", "APRSM") })
    GroupLabel("Winlink by APRS") {
        InfoButton("Winlink APRSLink", "Send a position beacon first. Send L to get a login challenge, then Login answer. " +
            "A login lasts about 2 hours. Replies come back through your iGate. Three characters of your Winlink password go out in the clear.")
    }
    Chips(
        "Login answer" to {
            val challenge = inbox.filter { it.from.uppercase() == "WLNK-1" }.maxByOrNull { it.at }?.text
            val pw = WinlinkPrefs(ctx).password
            when {
                challenge == null -> onProblem("No message from WLNK-1 yet. Send it L first.")
                pw == null -> onProblem("Save your Winlink password in Settings → Winlink first.")
                else -> aprsLinkAnswer(challenge, pw)?.let { onFill("WLNK-1", it) }
                    ?: onProblem("WLNK-1's latest message has no login challenge.")
            }
        },
        "List" to { onFill("WLNK-1", "L") }, "Read #" to { onFill("WLNK-1", "R") }, "Reply #" to { onFill("WLNK-1", "Y") },
        "Kill #" to { onFill("WLNK-1", "K") }, "Send mail" to { onFill("WLNK-1", "SP ") }, "Short" to { onFill("WLNK-1", "SMS ") },
        "End" to { onFill("WLNK-1", "/EX") }, "Help" to { onFill("WLNK-1", "H") },
    )
}

@Composable
private fun Chips(vararg items: Pair<String, () -> Unit>) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (label, go) -> AssistChip(onClick = go, label = { Text(label) }) }
    }
}
