package com.eastmanlabs.hamcompanion.winlink

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TIME = SimpleDateFormat("HH:mm:ss", Locale.US)

/** Connection log like PocketPacket's: summary lines (*), and with "Show protocol" the raw B2F lines sent (>) and received (<). */
@Composable
fun WinlinkLog(log: SessionLog) {
    val lines by log.lines.collectAsStateWithLifecycle()
    var protocol by remember { mutableStateOf(false) }
    var openPast by remember { mutableStateOf<Int?>(null) }
    val past = remember(lines.size) { log.past() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("This session", Modifier.weight(1f))
        Text("Show protocol", fontSize = 12.sp, color = HamColors.Secondary); Switch(protocol, { protocol = it })
    }
    HamCard { LogLines(lines, protocol, empty = "Nothing yet. Connect to a gateway or the internet.") }
    if (past.isNotEmpty()) SectionLabel("Past sessions")
    past.forEachIndexed { i, (title, ls) ->
        HamCard(onClick = { openPast = if (openPast == i) null else i }) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(ls.lastOrNull()?.let { "${TIME.format(Date(it.at))} · ${it.text}" }.orEmpty(), color = HamColors.Secondary, fontSize = 12.sp)
            if (openPast == i) LogLines(ls, protocol, empty = "")
        }
    }
}

@Composable
private fun LogLines(lines: List<LogLine>, protocol: Boolean, empty: String) = Column(Modifier.fillMaxWidth()) {
    val shown = lines.filter { protocol || it.kind == '*' }
    if (shown.isEmpty() && empty.isNotEmpty()) Text(empty, color = HamColors.Secondary, fontSize = 13.sp)
    shown.forEach { l ->
        Text("${TIME.format(Date(l.at))} ${if (l.kind == '*') "" else "${l.kind} "}${l.text}",
            fontFamily = if (l.kind == '*') null else FontFamily.Monospace, fontSize = if (l.kind == '*') 13.sp else 11.sp,
            color = when (l.kind) { '>' -> HamColors.Amber; '<' -> HamColors.Green; else -> HamColors.Text })
    }
}
