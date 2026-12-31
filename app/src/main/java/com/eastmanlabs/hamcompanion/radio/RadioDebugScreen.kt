package com.eastmanlabs.hamcompanion.radio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.launch

/** Diagnostics: connect, capture raw APRS frames, and send a confirmed test packet (the only transmit in the app so far). */
@SuppressLint("MissingPermission")
@Composable
fun RadioDebugScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = remember { Radio.link(ctx) }
    // The link is shared with the APRS listener: only close it if APRS radio listening is off.
    DisposableEffect(Unit) { onDispose { if (!com.eastmanlabs.hamcompanion.aprs.ListenPrefs(ctx).radioOn) link.close() } }
    fun granted() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    var permitted by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    var status by remember { mutableStateOf("") }
    val frames = remember { mutableStateListOf<String>() }
    var frameCount by remember { mutableStateOf(0) }
    var listening by remember { mutableStateOf(false) }
    val linkState by link.connectionState.collectAsState()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("UV-Pro diagnostics", fontSize = 16.sp, modifier = Modifier.weight(1f))
            com.eastmanlabs.hamcompanion.ui.TextButton(onClick = onClose) { Text("Done") }
        }
        Text("Pair the UV-Pro in Android Bluetooth settings first.", color = HamColors.Secondary, fontSize = 12.sp)
        if (!permitted) { OutlinedButton(onClick = { ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Allow Bluetooth") }; return@Column }
        val bonded = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().sortedBy { it.name }
        bonded.forEach { d ->
            OutlinedButton(onClick = {
                scope.launch {
                    runCatching {
                        status = "Connecting to ${d.name}…"
                        // Already connected (e.g. APRS listening): reuse it; reconnecting would knock the listener off.
                        if (link.connectionState.value != LinkState.Connected) link.connect(d.address)
                        status = "Connected to ${d.name}"
                    }.onFailure { status = "Failed: ${it.message}" }
                }
            }, Modifier.fillMaxWidth()) { Text(d.name ?: d.address) }
        }
        KissProbeSection(bonded.map { (it.name ?: it.address) to it.address }, link)
        // Selectable so an error (with the radio's raw bytes) can be long-pressed and copied.
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(status, color = HamColors.Amber, modifier = Modifier.padding(vertical = 8.dp))
        }
        if (linkState == LinkState.Connected) {
            // Hardware spike: shows raw AX.25 frames from DATA_RXD so we can confirm the radio reports packets. Receive only.
            if (!listening) OutlinedButton(onClick = {
                listening = true
                scope.launch {
                    runCatching { link.startPacketReceive(); status = "Listening for APRS. Tune the radio to 144.390." }
                        .onFailure { status = "Listen failed: ${it.message}" }
                    link.frames.collect { f ->
                        frameCount++
                        frames.add(0, f.joinToString("") { "%02X".format(it) })
                        if (frames.size > 50) frames.removeAt(frames.lastIndex)
                    }
                }
            }, Modifier.fillMaxWidth()) { Text("Listen for APRS") }
            if (frames.isNotEmpty()) {
                val clip = LocalClipboardManager.current
                OutlinedButton(onClick = { clip.setText(AnnotatedString(frames.joinToString("\n"))) }, Modifier.fillMaxWidth()) {
                    Text("Copy $frameCount packets heard (last ${frames.size})")
                }
            }
        }
        if (linkState == LinkState.Connected) FreqModeProbe(link)
        if (linkState == LinkState.Connected) TransmitTest(link) { status = it }
        if (frames.isNotEmpty()) LazyColumn(Modifier.weight(1f)) {
            items(frames) { Text(it, fontSize = 11.sp, color = HamColors.Green) }
        }
    }
}

/** Read-only: asks for frequency-mode status so its reply layout can be learned (channel vs VFO). Never sets anything. */
@Composable
private fun FreqModeProbe(link: RadioLink) {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var reply by remember { mutableStateOf<String?>(null) }
    Text("VFO check (read-only)", fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
    Text("Press once with the radio in channel mode and once in VFO mode, then copy both replies.", color = HamColors.Secondary, fontSize = 12.sp)
    OutlinedButton(onClick = {
        scope.launch {
            reply = if (!Radio.busy.compareAndSet(null, "reading frequency mode")) "The radio is busy — try again in a moment."
            else try {
                runCatching { link.call(encodeFreqModeStatus(), REPLY_FREQ_MODE_STATUS).joinToString(" ") { "%02x".format(it) } }
                    .getOrElse { "No reply — radio may not support this (${it.message})" }
            } finally { Radio.busy.value = null }
        }
    }, modifier = Modifier.fillMaxWidth()) { Text("Read frequency mode") }
    reply?.let { r ->
        Text(r, fontSize = 12.sp, color = HamColors.Green)
        OutlinedButton(onClick = { clip.setText(AnnotatedString(r)) }, Modifier.fillMaxWidth()) { Text("Copy reply") }
    }
}

private const val SHORT_TEST = "Ham Companion test"
private const val LONG_TEST = "Ham Companion long transmit test: two radio fragments, 1 2 3 4 5"

/** Hardware spike for transmit: one APRS status packet, sent only after the user confirms the exact text. */
@Composable
private fun TransmitTest(link: RadioLink, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val call = remember { com.eastmanlabs.hamcompanion.aprs.ListenPrefs(ctx).aprsCall }
    if (call.isEmpty()) { Text(com.eastmanlabs.hamcompanion.aprs.NO_CALLSIGN, color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp)); return }
    var confirm by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    Text("Transmit test", fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
    Text("Sends one APRS status packet as $call on the radio's current channel. Tune to 144.390 first.",
        color = HamColors.Secondary, fontSize = 12.sp)
    OutlinedButton(onClick = { confirm = SHORT_TEST }, enabled = !sending, modifier = Modifier.fillMaxWidth()) { Text("Send short test (1 fragment)") }
    OutlinedButton(onClick = { confirm = LONG_TEST }, enabled = !sending, modifier = Modifier.fillMaxWidth()) { Text("Send long test (2 fragments)") }
    confirm?.let { text ->
        val frame = testStatusFrame(call, text)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Transmit now?") },
            text = { Text("The radio will key up and send:\n\n$call>APZHC0,WIDE1-1:>$text\n\n${frame.size} bytes, ${sendDataMessages(frame).size} fragment(s).") },
            confirmButton = {
                com.eastmanlabs.hamcompanion.ui.TextButton(onClick = {
                    confirm = null; sending = true
                    scope.launch {
                        val claimed = Radio.busy.compareAndSet(null, "sending a test packet")
                        val err = if (!claimed) "The radio is busy — try again in a moment."
                            else try { runCatching { link.transmit(frame) }.getOrElse { "Send failed: ${it.message}" } } finally { Radio.busy.value = null }
                        onStatus(err ?: "The radio accepted the packet. Check aprs.fi for $call, or listen on another radio.")
                        sending = false
                    }
                }) { Text("Transmit") }
            },
            dismissButton = { com.eastmanlabs.hamcompanion.ui.TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** Read-only: how the radio answers with KISS TNC on. Results go to the radio Log too, for copying. */
@Composable
private fun KissProbeSection(radios: List<Pair<String, String>>, link: RadioLink) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<String>() }
    var running by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = !open }, Modifier.fillMaxWidth()) { Text("KISS-on probe (listens only)") }
    if (!open) return
    Text("Turn KISS TNC ON on the radio, close PocketPacket, then tap your radio. Takes about 1 minute. Never transmits.",
        color = HamColors.Secondary, fontSize = 12.sp)
    radios.forEach { (name, address) ->
        OutlinedButton(onClick = {
            if (com.eastmanlabs.hamcompanion.aprs.ListenPrefs(ctx).radioOn) { lines.add("Turn off APRS Radio listening first."); return@OutlinedButton }
            running = true; lines.clear()
            scope.launch {
                link.close()
                runCatching { runKissProbe(ctx, address) { l -> lines.add(l); RadioLog.note("probe: $l") } }
                    .onFailure { lines.add("Probe failed: ${it.message}") }
                running = false
            }
        }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text("Probe $name") }
    }
    if (running) Text("Probing… wait for the Summary line before copying.", color = HamColors.Amber, fontSize = 12.sp)
    if (lines.isNotEmpty() && !running) {
        val clip = LocalClipboardManager.current
        OutlinedButton(onClick = { clip.setText(AnnotatedString(lines.joinToString("\n"))) }, Modifier.fillMaxWidth()) { Text("Copy probe results") }
    }
    if (lines.isNotEmpty()) androidx.compose.foundation.text.selection.SelectionContainer {
        Column { lines.forEach { Text(it, fontSize = 11.sp, color = HamColors.Green) } }
    }
}
