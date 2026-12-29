package com.eastmanlabs.hamcompanion.staging

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.ferrite.JS8_BANDS
import com.eastmanlabs.hamcompanion.radio.ferrite.JS8_DRAFT_MAX
import com.eastmanlabs.hamcompanion.radio.ferrite.js8BandFor
import com.eastmanlabs.hamcompanion.radio.ferrite.js8BandLabel
import com.eastmanlabs.hamcompanion.radio.ferrite.js8Draft
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

/** Hiram JS8 on its own tab. Send, Answer and CQ transmit on the radio's next 15-second slot. */
@Composable
fun Js8Screen(prog: RadioProgramViewModel, prefs: ListenPrefs) {
    val model by prog.radioModel.collectAsStateWithLifecycle()
    val watching by prog.js8Watching.collectAsStateWithLifecycle()
    val js8 by prog.js8.collectAsStateWithLifecycle()
    val progress by prog.progress.collectAsStateWithLifecycle()
    val message by prog.message.collectAsStateWithLifecycle()
    val pinReq by prog.pinRequest.collectAsStateWithLifecycle()
    val rt = rememberWithRt950(prefs)
    var draft by remember { mutableStateOf("") }
    if (pinReq) PinDialog(onDone = { prog.answerPin(it) }, onDismiss = { prog.answerPin(null) })
    val waiting by prog.waitingRequest.collectAsStateWithLifecycle()
    waiting?.let { com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessagesDialog(it, prog::answerWaiting) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        LargeTitle("JS8") {
            InfoButton("JS8", "Hiram's JS8 screen, from the phone. Send, Answer and CQ transmit on the radio's next 15-second slot. APRS and Winlink by radio need a Hiram with APRS (standard Hiram from Dec 28, 2026) or standard Ferrite.")
        }
        if (model != RadioModel.Rt950) {
            Text("Choose the RT-950 on the Radio tab. JS8 needs that radio on Hiram firmware.", color = HamColors.Secondary, fontSize = 14.sp)
            return@Column
        }
        progress?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(it, color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        }
        message?.let { AlertCard(it) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (watching) Button(onClick = { prog.js8Stop() }) { Text("Stop watching") }
            else PrimaryButton("Watch JS8", onClick = { rt { prog.js8Watch(it) } }, modifier = Modifier.weight(1f))
            if (watching) OutlinedButton(onClick = { prog.js8Halt() }) { Text("Stop TX") }
        }
        if (watching && js8 == null && progress == null) {
            Text("Opening JS8…", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }

        val snap = js8
        if (snap != null) {
            val band = js8BandFor(snap.dialHz)
            Spacer(Modifier.height(8.dp))
            HamCard {
                Text(js8BandLabel(snap.dialHz), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                val bits = listOfNotNull(
                    snap.title.ifEmpty { null },
                    if (snap.utcReady) "UTC ${snap.clock.ifEmpty { "locked" }}" else "Need UTC",
                    band?.takeUnless { it.tx }?.let { "RX only" },
                    snap.stage.ifEmpty { null },
                    snap.txText.ifEmpty { null }?.let { "TX $it" },
                )
                Text(bits.joinToString(" · "), fontSize = 13.sp, color = HamColors.Secondary, modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    JS8_BANDS.forEach { b ->
                        FilterChip(selected = band?.index == b.index, onClick = { prog.js8Band(b.index) },
                            label = { Text(if (b.tx) b.name else "${b.name} RX") })
                    }
                }
            }
            GroupLabel("Heard · ${snap.heard.size}")
            Group {
                if (snap.heard.isEmpty()) GroupRow("No JS8 lines decoded yet.", first = true)
                snap.heard.forEachIndexed { i, row ->
                    GroupRow(
                        row.text.ifBlank { "(no text)" },
                        sub = "${row.snrDb} dB · ${row.audioHz} Hz",
                        first = i == 0,
                        trailing = { TextButton(onClick = { prog.js8Answer(row.index) }) { Text("Answer") } },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                draft, { typed -> draft = js8Draft(typed) }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Up to 36 characters") },
                supportingText = { Text("${draft.length}/$JS8_DRAFT_MAX · 13 per slot") },
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Send", onClick = { prog.js8Send(draft) }, enabled = draft.isNotBlank())
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { prog.js8Cq() }, Modifier.fillMaxWidth()) { Text("CQ") }
        }
        Spacer(Modifier.height(24.dp))
    }
}
