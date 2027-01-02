package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.ToField
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val WHEN = SimpleDateFormat("MMM d HH:mm", Locale.US)

/** Draft being written; [replaces] = outbox MID being edited (deleted when the new version is saved). */
data class Compose(val to: String = "", val subject: String = "", val body: String = "", val replaces: String? = null)

/** The message being written. Kept here, not in the screen, so switching tabs doesn't lose it. */
object OpenDraft {
    private val start = mutableStateOf<Compose?>(null)
    val current = mutableStateOf<Compose?>(null)
    fun open(c: Compose) { start.value = c; current.value = c }
    fun close() { start.value = null; current.value = null }
    /** Something was typed that closing would lose. */
    val changed: Boolean get() = current.value != start.value
}

fun replyTo(m: WlMail) = Compose(m.from, if (m.subject.startsWith("Re:", true)) m.subject else "Re: ${m.subject}",
    "\n\n--- ${m.from} wrote:\n" + m.body.lines().joinToString("\n") { "> $it" })

/** Who a message is from and what it's about, for the lists. Weather replies get words instead of a web address. */
internal fun mailHeading(m: WlMail): Pair<String, String> = weatherReply(m)?.let { it.title to it.place } ?: ((if (m.folder == "inbox") m.from else "To ${m.to}") to m.subject.ifEmpty { "(no subject)" })

/** Marks mail that hasn't been opened, in every list. */
@Composable
internal fun UnreadDot() = Box(Modifier.size(8.dp).clip(CircleShape).background(HamColors.Accent).semantics { contentDescription = "Unread" })

/** One mail row. Unread inbox mail has a dot and is bold. [onEdit]/[onDelete] only for the outbox. [picked] is null unless messages are being selected. */
@Composable
fun MailRow(m: WlMail, onOpen: () -> Unit, picked: Boolean? = null, onLongClick: (() -> Unit)? = null, onEdit: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    val unread = m.folder == "inbox" && !m.read
    val bold = if (unread) FontWeight.Bold else FontWeight.Normal
    val (title, sub) = remember(m.mid, m.folder) { mailHeading(m) }
    val weather = remember(m.mid, m.folder) { weatherReply(m) != null }
    HamCard(onClick = onOpen, onLongClick = onLongClick, selected = picked == true) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            picked?.let { Icon(if (it) Icons.Filled.CheckCircle else Icons.Outlined.Circle, if (it) "Selected" else "Not selected", tint = if (it) HamColors.Accent else HamColors.Secondary, modifier = Modifier.size(22.dp)) }
            if (unread) UnreadDot()
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = bold, fontSize = 14.sp)
                Text(sub, fontWeight = bold, fontSize = 13.sp)
                Text(WHEN.format(Date(m.date)) + if (weather) "" else " · ${m.body.take(60).replace('\n', ' ')}", color = HamColors.Secondary, fontSize = 12.sp, maxLines = 1)
            }
            onEdit?.let { IconButton(onClick = it) { Icon(Icons.Filled.Edit, "Edit", tint = HamColors.Secondary) } }
            onDelete?.let { IconButton(onClick = it) { Icon(Icons.Filled.Close, "Delete", tint = HamColors.Secondary) } }
        }
    }
}

@Composable
fun ReadMail(m: WlMail, here: Pair<Double, Double>? = null, onBack: () -> Unit, onDelete: (() -> Unit)? = null, onAprs: ((String) -> Unit)? = null, onReply: () -> Unit) {
    val reply = remember(m.mid, m.folder) { weatherReply(m) }
    var original by remember(m.mid) { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onBack) { Text("Back") }
        if (m.folder == "inbox" && reply == null) Button(onClick = onReply) { Text("Reply") }
        onDelete?.let { OutlinedButton(onClick = it) { Text("Delete") } }
        if (m.folder == "inbox") com.eastmanlabs.hamcompanion.ui.callsignSender(m.from)?.let { call ->
            onAprs?.let { OutlinedButton(onClick = { it(call) }) { Text("APRS message") } }
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingFile by remember(m.mid) { mutableStateOf<ByteArray?>(null) }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingFile
        if (uri != null && bytes != null) {
            val saved = runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("No output stream") }.isSuccess
            if (!saved) android.widget.Toast.makeText(context, "Couldn't save attachment", android.widget.Toast.LENGTH_LONG).show()
        }
        pendingFile = null
    }
    if (reply != null) {
        Text(reply.place.ifEmpty { reply.title }, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
        Text("${reply.title} · received ${WHEN.format(Date(m.date))}", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
        WeatherReplyView(reply)
    }
    if (reply == null || reply is WeatherPicture || original) HamCard {
        if (reply == null) {
            Text(m.subject.ifEmpty { "(no subject)" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("From ${m.from} · To ${m.to}", color = HamColors.Secondary, fontSize = 12.sp)
            Text(WHEN.format(Date(m.date)), color = HamColors.Secondary, fontSize = 12.sp)
        }
        if (reply == null || original) Text(if (m.from == "SERVICE" || "saildocs.com" in m.from) withoutFooter(m.body) else m.body, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        val files = remember(m.mid, m.folder) { attachmentsOf(m) }
        files.forEach { f ->
            val picture = if (isImage(f.name)) remember(f) { openPicture(f.data, (reply as? WeatherPicture)?.turn ?: 0) } else null
            if (picture != null) MarkedPicture(picture, f.name, reply as? WeatherPicture, here)
            if (reply == null || original || picture == null) Text("Attachment · ${f.name} · ${f.data.size / 1024} KB", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            TextButton(onClick = { pendingFile = f.data; saveFile.launch(f.name) }) { Text("Save attachment") }
            if (f.name.substringAfterLast('.', "").lowercase() == "txt") {
                Text(String(f.data, Charsets.ISO_8859_1).take(100_000), fontSize = 12.sp)
            }
        }
    }
    if (reply != null) TextButton(onClick = { original = !original }) { Text(if (original) "Hide original" else "View original") }
}

/** Compose form; [onSave] puts it in the outbox (sent at the next connect). */
@Composable
fun ComposeMail(c: Compose, onChange: (Compose) -> Unit, candidates: List<String>, onCancel: () -> Unit, onSave: (Compose) -> Unit) {
    SectionLabel(if (c.replaces != null) "Edit message" else "New message")
    ToField(c.to, { onChange(c.copy(to = it)) }, candidates, "To (callsign or email)", Modifier.fillMaxWidth())
    OutlinedTextField(c.subject, { onChange(c.copy(subject = it)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Subject") })
    OutlinedTextField(c.body, { onChange(c.copy(body = it)) }, Modifier.fillMaxWidth(), minLines = 5, label = { Text("Message") })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCancel) { Text("Cancel") }
        Button(enabled = c.to.isNotBlank() && (c.subject.isNotBlank() || c.body.isNotBlank()), modifier = Modifier.weight(1f),
            onClick = { onSave(c) }) { Text("Save to outbox") }
    }
    Text("Mail in the outbox is sent the next time you connect.", color = HamColors.Secondary, fontSize = 12.sp)
}

/** Stays at the bottom while messages are being selected. */
@Composable
internal fun SelectFooter(picked: Int, all: Int, onAll: () -> Unit, onDelete: () -> Unit) =
    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = onAll, shape = RoundedCornerShape(10.dp)) { Text(if (picked == all) "Select none" else "Select all") }
        PrimaryButton(if (picked > 0) "Delete $picked" else "Delete", onDelete, Modifier.weight(1f), enabled = picked > 0)
    }
