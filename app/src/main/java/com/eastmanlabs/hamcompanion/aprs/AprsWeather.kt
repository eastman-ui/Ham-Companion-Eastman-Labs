package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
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

/** Weather two ways: an airport's newest report over the internet, or a forecast asked for by APRS, sent only on the button. APRS replies land in the Inbox. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WeatherScreen(prefs: ListenPrefs, onDone: () -> Unit) {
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
    val ready = prefs.hasCallsign && (!viaInternet || internetPrefs.configured)
    val open = !sending && status != success
    fun send() {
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
    }
    // Full-screen dialog, not a bottom sheet, for the same reason as sending a message.
    Dialog(onDismissRequest = { if (!sending) onDone() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().imePadding(), color = HamColors.Panel) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LargeTitle("Weather") {
                    IconButton(onClick = onDone, enabled = !sending) { Icon(Icons.Filled.Close, "Close", tint = HamColors.Secondary) }
                }
                Segmented(listOf("Ask by APRS", "Airport report"), if (airport) 1 else 0, { airport = it == 1 }, enabled = !sending)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (airport) { com.eastmanlabs.hamcompanion.weather.AirportWeather(here); return@Column }
                    if (!prefs.hasCallsign) Text(NO_CALLSIGN, fontSize = 13.sp, color = HamColors.Amber)
                    else if (viaInternet && !internetPrefs.configured) Text("Set your passcode in APRS → Message → Internet.", fontSize = 13.sp, color = HamColors.Amber)
                    if (!hiram) {
                        GroupLabel("Send by")
                        Segmented(listOf("Radio", "Internet"), if (viaInternet) 1 else 0, { pickedInternet = it == 1 }, enabled = open)
                    }
                    GroupLabel("Who to ask")
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(HamColors.Raised)) {
                        WeatherBot.entries.forEach { b ->
                            Row(Modifier.fillMaxWidth().selectable(bot == b, enabled = open, role = Role.RadioButton) {
                                bot = b; whenWord = if (b == WeatherBot.WXYO) "brief" else if (b == WeatherBot.MPAD) "" else "current"
                            }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RadioButton(bot == b, null, enabled = open)
                                Column {
                                    Text(b.name, fontSize = 15.sp, color = HamColors.Text)
                                    Text(when (b) {
                                        WeatherBot.WXBOT -> "US forecasts and conditions"
                                        WeatherBot.WXYO -> "Worldwide forecasts and home weather stations"
                                        WeatherBot.WXNOW -> "Reports from the nearest weather stations"
                                        WeatherBot.MPAD -> "Worldwide weather and airport reports"
                                    }, fontSize = 12.sp, color = HamColors.Secondary)
                                }
                            }
                        }
                    }
                    if (bot == WeatherBot.WXNOW) {
                        GroupLabel("How many stations")
                        Segmented((1..5).map { it.toString() }, count - 1, { count = it + 1 }, enabled = open)
                    } else {
                        OutlinedTextField(locationText, { locationText = it }, singleLine = true, enabled = open, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Location, grid or command") })
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            weatherWords(bot).forEach { w -> FilterChip(whenWord == w, { whenWord = w }, enabled = open, label = { Text(w.ifEmpty { "Default" }) }) }
                        }
                    }
                    if (prefs.hasCallsign && needsBeacon(bot, query)) Text("Uses the last position beaconed as $call, not your current location. With no beacon it can't find you.",
                        fontSize = 13.sp, color = HamColors.Secondary)
                    Text(if (viaInternet) "Goes to APRS-IS. It may also be sent on the air by others' stations. The reply arrives in the Inbox."
                        else "Transmits on the radio's current channel. The reply arrives in the Inbox. A UV-Pro must be on a saved channel, not in VFO mode. A UV-5R Mini needs its APRS screen open.", fontSize = 13.sp, color = HamColors.Secondary)
                    if (info == null) Text("Enter a valid request.", fontSize = 12.sp, color = HamColors.Secondary)
                    else if (prefs.hasCallsign) Text(if (viaInternet) internetPacket(call, info).orEmpty() else "$call>APZHC0,WIDE1-1,WIDE2-1:$info", fontSize = 12.sp, color = HamColors.Secondary)
                }
                if (airport) return@Column
                status?.let { Text(it, color = if (it == success) HamColors.Green else HamColors.Amber, fontSize = 13.sp) }
                if (status == success) PrimaryButton("Done", onDone)
                else PrimaryButton(if (viaInternet) "Send" else "Transmit", ::send, enabled = info != null && ready && !sending)
            }
        }
    }
}
