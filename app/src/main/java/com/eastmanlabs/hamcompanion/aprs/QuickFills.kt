package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Drafts
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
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

/** A shortcut on the send page: [text] goes in the message box, or [run] does something else. Nothing is sent from here. */
class SendTile(val label: String, val icon: ImageVector, val text: String = "", val run: (() -> Unit)? = null)

val SMS_TILES = listOf(
    SendTile("Text a number", Icons.Filled.Sms, "@"), SendTile("Text an alias", Icons.Filled.Person, "@"),
    SendTile("Add an alias", Icons.Filled.PersonAdd, "#alias #add "), SendTile("Missed texts", Icons.Filled.History, "APRSM"),
)

/** The Winlink server's commands. [onLogin] answers its login question. */
fun winlinkTiles(onLogin: () -> Unit) = listOf(
    SendTile("Check mail", Icons.Filled.Inbox, "L"), SendTile("Log in", Icons.Filled.Key, run = onLogin), SendTile("Read #", Icons.Filled.Drafts, "R"),
    SendTile("Reply #", Icons.AutoMirrored.Filled.Reply, "Y"), SendTile("Delete #", Icons.Filled.Delete, "K"), SendTile("Short mail", Icons.AutoMirrored.Filled.ShortText, "SMS "),
    SendTile("New email", Icons.Filled.Edit, "SP "), SendTile("End email", Icons.Filled.Check, "/EX"), SendTile("Help", Icons.AutoMirrored.Filled.HelpOutline, "H"),
)

/** What to answer the server's latest login question with, or why there's no answer. */
fun loginAnswer(inbox: List<InboxMessage>, password: String?): Result<String> {
    val question = inbox.filter { it.from.uppercase() == APRS_LINK }.maxByOrNull { it.at }?.text
    return when {
        question == null -> Result.failure(IllegalStateException("No message from $APRS_LINK yet. Send Check mail first."))
        password == null -> Result.failure(IllegalStateException("Save your Winlink password in Settings → Winlink first."))
        else -> aprsLinkAnswer(question, password)?.let { Result.success(it) } ?: Result.failure(IllegalStateException("$APRS_LINK's latest message has no login question."))
    }
}

/** The shortcuts in even rows of [columns], all in view at once. */
@Composable
fun SendTiles(tiles: List<SendTile>, columns: Int, onPick: (SendTile) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    tiles.chunked(columns).forEach { row ->
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { t ->
                Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(HamColors.Raised).clickable(role = Role.Button) { onPick(t) }.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(t.icon, contentDescription = null, tint = HamColors.Accent, modifier = Modifier.size(18.dp))
                    Text(t.label, color = HamColors.Text, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2)
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
