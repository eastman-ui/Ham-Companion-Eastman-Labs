package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.sendNow
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.launch

/** Asks WXBOT for the forecast at your location: shows the exact packet, transmits only on "Transmit". Reply lands in the Inbox. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WeatherRequestDialog(prefs: ListenPrefs, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val here by lastLocation.collectAsStateWithLifecycle()
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val log = remember { SentLog(ctx) }
    val id = remember { log.nextId() }
    val call = prefs.aprsCall
    val internetPrefs = remember { AprsInternetPrefs(ctx) }
    val hiram = com.eastmanlabs.hamcompanion.radio.ferrite.rememberHiramSelected() // no packet on Hiram: internet only
    var pickedInternet by remember { mutableStateOf(false) }
    val viaInternet = hiram || pickedInternet
    val success = if (viaInternet) "Submitted to APRS-IS. Delivery is not confirmed." else "Sent on the air."
    var whenWord by remember { mutableStateOf("current") }
    var bot by remember { mutableStateOf(WeatherBot.WXBOT) }
    var locationText by remember(here) { mutableStateOf(here?.let { (lat, lon) -> weatherQuery(lat, lon) }.orEmpty()) }
    var count by remember { mutableStateOf(3) }
    val query = botWeatherQuery(bot, locationText, whenWord, count)
    val info = query?.let { messageInfo(bot.name, it, id) }
    var airport by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!sending) onDone() }, title = { Text("Request weather") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val free = !sending && status == null
                    if (!hiram) androidx.compose.material3.FilterChip(!airport && !viaInternet, { airport = false; pickedInternet = false }, enabled = free, label = { Text("Radio") })
                    androidx.compose.material3.FilterChip(!airport && viaInternet, { airport = false; pickedInternet = true }, enabled = free, label = { Text(if (hiram) "APRS" else "Internet") })
                    androidx.compose.material3.FilterChip(airport, { airport = true }, enabled = free, label = { Text("Airport") })
                }
                if (airport) { com.eastmanlabs.hamcompanion.weather.AirportWeather(here); return@Column }
                if (!prefs.hasCallsign) Text(NO_CALLSIGN, fontSize = 12.sp, color = HamColors.Amber)
                else if (viaInternet && !internetPrefs.configured) Text("Set your passcode in APRS → Send → Internet.", fontSize = 12.sp, color = HamColors.Amber)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WeatherBot.entries.forEach { b ->
                        androidx.compose.material3.FilterChip(selected = bot == b, enabled = status == null,
                            onClick = { bot = b; whenWord = if (b == WeatherBot.WXYO) "brief" else if (b == WeatherBot.MPAD) "" else "current" }, label = { Text(b.name) })
                    }
                }
                Text(when (bot) {
                    WeatherBot.WXBOT -> "US forecasts and conditions"
                    WeatherBot.WXYO -> "Worldwide forecasts and CWOP"
                    WeatherBot.WXNOW -> "Nearest weather station reports"
                    WeatherBot.MPAD -> "Worldwide weather, METAR/TAF or CWOP commands"
                }, fontSize = 13.sp, color = HamColors.Secondary)
                if (prefs.hasCallsign && needsBeacon(bot, query)) Text("Uses the last position beaconed as $call, not your current location. With no beacon it can't find you.",
                    fontSize = 13.sp, color = HamColors.Secondary)
                if (bot == WeatherBot.WXNOW) {
                    androidx.compose.foundation.layout.FlowRow {
                        (1..5).forEach { n -> androidx.compose.material3.FilterChip(count == n, { count = n }, label = { Text(n.toString()) }) }
                    }
                } else {
                    androidx.compose.material3.OutlinedTextField(locationText, { locationText = it }, singleLine = true,
                        label = { Text("Location, grid or command") })
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        weatherWords(bot).forEach { w -> androidx.compose.material3.FilterChip(whenWord == w, { whenWord = w }, label = { Text(w.ifEmpty { "Default" }) }) }
                    }
                }
                Text(if (viaInternet) "Submit to APRS-IS. Packets may be gated to radio." else "Reply arrives in the Inbox. Transmits on the radio's current channel (a UV-Pro must be on a saved channel, not in VFO mode; a UV-5R Mini needs its APRS screen open):")
                Text(if (info != null && prefs.hasCallsign) (if (viaInternet) internetPacket(call, info).orEmpty() else call + ">APZHC0,WIDE1-1,WIDE2-1:" + info) else if (info != null) "" else "Enter a valid request.",
                    fontSize = 12.sp, color = HamColors.Secondary)
                status?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            if (airport) TextButton(onClick = onDone) { Text("Done") }
            else if (status == success) TextButton(onClick = onDone) { Text("Done") }
            else TextButton(enabled = info != null && prefs.hasCallsign && !sending && (!viaInternet || internetPrefs.configured), onClick = {
                sending = true; status = "Sending…"
                scope.launch {
                    val err = if (viaInternet) {
                        val code = internetPrefs.passcode()
                        if (code == null) "Set your APRS-IS passcode first."
                        else AprsInternetSender().send(call, code, info!!)
                    } else sendNow(Radio.aprsLink(ctx), Radio.aprsAddress(ctx), aprsFrame(call, info!!), keepOpen = prefs.radioOn)
                    if (err == null) log.add(SentMessage(bot.name, query!!, id, System.currentTimeMillis()))
                    status = err ?: success
                    sending = false
                }
            }) { Text("Transmit") }
        },
        dismissButton = { if (status != success && !airport) TextButton(enabled = !sending, onClick = onDone) { Text("Cancel") } })
}
