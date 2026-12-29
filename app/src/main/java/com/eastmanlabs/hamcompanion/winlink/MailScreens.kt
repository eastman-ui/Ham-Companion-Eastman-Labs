package com.eastmanlabs.hamcompanion.winlink

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.graphics.asImageBitmap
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

/** One mail row. Unread inbox mail is bold. [onEdit]/[onDelete] only for the outbox. */
@Composable
fun MailRow(m: WlMail, onOpen: () -> Unit, onEdit: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    val bold = if (m.folder == "inbox" && !m.read) FontWeight.Bold else FontWeight.Normal
    HamCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (m.folder == "inbox") m.from else "To ${m.to}", fontWeight = bold, fontSize = 14.sp)
                Text(m.subject.ifEmpty { "(no subject)" }, fontWeight = bold, fontSize = 13.sp)
                Text("${WHEN.format(Date(m.date))} · ${m.body.take(60).replace('\n', ' ')}", color = HamColors.Secondary, fontSize = 12.sp, maxLines = 1)
            }
            onEdit?.let { IconButton(onClick = it) { Icon(Icons.Filled.Edit, "Edit", tint = HamColors.Secondary) } }
            onDelete?.let { IconButton(onClick = it) { Icon(Icons.Filled.Close, "Delete", tint = HamColors.Secondary) } }
        }
    }
}

@Composable
fun ReadMail(m: WlMail, onBack: () -> Unit, onDelete: (() -> Unit)? = null, onAprs: ((String) -> Unit)? = null, onReply: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onBack) { Text("Back") }
        if (m.folder == "inbox") Button(onClick = onReply) { Text("Reply") }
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
    HamCard {
        Text(m.subject.ifEmpty { "(no subject)" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("From ${m.from} · To ${m.to}", color = HamColors.Secondary, fontSize = 12.sp)
        Text(WHEN.format(Date(m.date)), color = HamColors.Secondary, fontSize = 12.sp)
        Text(m.body, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        val files = remember(m.mid, m.folder) { attachmentsOf(m) }
        files.forEach { f ->
            Text("Attachment · ${f.name} · ${f.data.size / 1024} KB", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            TextButton(onClick = { pendingFile = f.data; saveFile.launch(f.name) }) { Text("Save attachment") }
            if (f.name.substringAfterLast('.', "").lowercase() == "txt") {
                Text(String(f.data, Charsets.ISO_8859_1).take(100_000), fontSize = 12.sp)
            }
            if (isImage(f.name)) remember(f) { android.graphics.BitmapFactory.decodeByteArray(f.data, 0, f.data.size) }?.let { bmp ->
                androidx.compose.foundation.Image(bmp.asImageBitmap(), f.name, Modifier.fillMaxWidth(), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
            }
        }
    }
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
