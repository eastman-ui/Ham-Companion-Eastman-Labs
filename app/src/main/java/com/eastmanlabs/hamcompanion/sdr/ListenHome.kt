package com.eastmanlabs.hamcompanion.sdr

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Anchor
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.js8.JS8_SDR
import com.eastmanlabs.hamcompanion.js8.isJs8
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

private const val REPORT_URL = "https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues"

/** Something the receiver can be tuned to, with its own button. [band] is null for JS8, which shares 10 m. */
internal enum class ListenMode(val label: String, val sub: String, val icon: ImageVector, val band: SdrBand?, val decodes: Boolean = false, val tried: Boolean = true, val ham: Boolean = false) {
    Weather("Weather", "NOAA", Icons.Filled.Thunderstorm, SdrBand.Weather),
    Air("Air traffic", "118–137", Icons.Filled.HeadsetMic, SdrBand.Air),
    Fm("FM radio", "88–108", Icons.Filled.Radio, SdrBand.Fm),
    Gmrs("GMRS/FRS", "462–467", Icons.Filled.SettingsRemote, SdrBand.Gmrs),
    Marine("Marine", "156–162", Icons.Filled.Anchor, SdrBand.Marine),
    TenMeters("10 m", "28–29.7", Icons.Filled.Waves, SdrBand.TenMeters, ham = true),
    SixMeters("6 m", "50–54", Icons.Filled.Waves, SdrBand.SixMeters, ham = true),
    TwoMeters("2 m", "144–148", Icons.Filled.CellTower, SdrBand.TwoMeters, ham = true),
    OneTwentyFive("1.25 m", "222–225", Icons.Filled.CellTower, SdrBand.OneTwentyFive, ham = true),
    SeventyCm("70 cm", "420–450", Icons.Filled.CellTower, SdrBand.SeventyCm, ham = true),
    Aprs("APRS", "Packets", Icons.Filled.LocationOn, SdrBand.Aprs, decodes = true),
    Ft8("FT8", "Who's on air", Icons.Filled.Public, SdrBand.Ft8, decodes = true, tried = false),
    Js8("JS8", "Messages", Icons.Filled.ChatBubbleOutline, null, decodes = true, tried = false),
    Pictures("Pictures", "SSTV", Icons.Filled.Image, SdrBand.Pictures, decodes = true, tried = false);

    fun tune(radio: SdrRadio) { if (band != null) radio.pickBand(band) else radio.tune(JS8_SDR.first { it.first == "10 m" }.second, SdrMode.Ssb) }

    companion object {
        /** The mode [radio] is tuned to, or null between bands. */
        fun of(hz: Long, mode: SdrMode): ListenMode? = when {
            isJs8(hz, mode) -> Js8
            isFt8(hz, mode) -> Ft8
            isSstv(hz) -> Pictures
            else -> SdrBand.at(hz)?.let { b -> entries.firstOrNull { it.band == b } }
        }
    }
}

/** An icon in a tinted circle. */
@Composable
private fun Badge(icon: ImageVector, color: Color, size: Int) = Box(Modifier.size(size.dp).background(color.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
    Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.56f).dp))
}

@Composable
private fun Dot(modifier: Modifier = Modifier) = Box(modifier.size(7.dp).background(HamColors.Amber, CircleShape))

/** A square button: icon, name, and what it is. The amber dot marks what no one has tried with a real receiver. */
@Composable
private fun Tile(label: String, sub: String, icon: ImageVector, color: Color, tried: Boolean, on: Boolean?, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.fillMaxHeight().clip(shape).background(if (on == true) HamColors.Raised else HamColors.Panel).border(1.dp, if (on == true) HamColors.Accent else HamColors.Border, shape)
        .then(if (on != null) Modifier.selectable(on, role = Role.Button, onClick = onClick) else Modifier.clickable(role = Role.Button, onClick = onClick))
        .then(if (tried) Modifier else Modifier.semantics { contentDescription = "$label, $sub, experimental" })) {
        Column(Modifier.fillMaxWidth().heightIn(min = 96.dp).padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Badge(icon, color, 38)
            Text(label, color = HamColors.Text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Text(sub, color = HamColors.Secondary, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!tried) Dot(Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

/** A small button for a ham band: these differ only by name and frequency, so no icon. */
@Composable
private fun BandButton(m: ListenMode, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.fillMaxHeight().clip(shape).background(if (on) HamColors.Raised else HamColors.Panel).border(1.dp, if (on) HamColors.Accent else HamColors.Border, shape)
        .selectable(on, role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 2.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(m.label, color = HamColors.Text, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
        Text(m.sub, color = HamColors.Secondary, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** [items] in rows of [across], every button in a row as tall as the tallest. A shorter last row fills the width. Fewer fit with larger text. */
@Composable
private fun <T> Tiles(items: List<T>, across: Int, tile: @Composable (T, Modifier) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val text = LocalDensity.current.fontScale
    items.chunked(if (text > 1.6f) 2 else if (text > 1.05f) (across + 1) / 2 else across).forEach { row ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { tile(it, Modifier.weight(1f)) }
        }
    }
}

private class MapMode(val label: String, val sub: String, val icon: ImageVector, val tried: Boolean, val open: () -> Unit)

/** The Receiver page before anything is connected: what to listen to, and how to connect. */
@Composable
internal fun ListenHome(radio: SdrRadio, onUsb: () -> Unit, onAircraft: (Boolean) -> Unit, onShips: () -> Unit, onBalloons: () -> Unit, onSatellites: () -> Unit) {
    val ctx = LocalContext.current
    val plugged = pluggedName()
    val idle = radio.link == SdrLink.Off
    val mode = ListenMode.of(radio.hz, radio.mode)
    fun pick(m: ListenMode) { m.tune(radio); if (plugged != null && idle) onUsb() }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(14.dp)).background(HamColors.Panel).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Badge(Icons.Filled.Usb, if (plugged != null) HamColors.Green else HamColors.Secondary, 40)
            Column(Modifier.weight(1f)) {
                Text(if (plugged != null) "Receiver ready" else "No receiver plugged in", color = HamColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(plugged ?: "Plug one in with a USB-C adapter", color = HamColors.Secondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (plugged != null) PrimaryButton("Listen to ${mode?.label ?: "${mhzText(radio.hz)} MHz"}", enabled = idle, onClick = onUsb, modifier = Modifier.padding(top = 10.dp))
    }
    radio.error?.let { Text(it, color = HamColors.Amber, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp)) }

    val (ham, voice) = ListenMode.entries.filterNot { it.decodes }.partition { it.ham }
    GroupLabel("Listen")
    Tiles(voice, 3) { m, at -> Tile(m.label, m.sub, m.icon, HamColors.Green, m.tried, m == mode, at) { pick(m) } }
    GroupLabel("Ham bands")
    Tiles(ham, 5) { m, at -> BandButton(m, m == mode, at) { pick(m) } }
    GroupLabel("Read messages and pictures")
    Tiles(ListenMode.entries.filter { it.decodes }, 4) { m, at -> Tile(m.label, m.sub, m.icon, HamColors.Blue, m.tried, m == mode, at) { pick(m) } }
    GroupLabel("Follow with the receiver")
    Tiles(listOf(
        MapMode("Aircraft", "On the map", Icons.Filled.Flight, true) { onAircraft(plugged != null) },
        MapMode("Ships", "On the map", Icons.Filled.DirectionsBoat, false, onShips),
        MapMode("Balloons", "On the map", Icons.Filled.Air, false, onBalloons),
        MapMode("Satellites", "Passes", Icons.Filled.SatelliteAlt, false, onSatellites),
    ), 4) { m, at -> Tile(m.label, m.sub, m.icon, HamColors.Amber, m.tried, null, at, m.open) }

    Row(Modifier.padding(start = 6.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Dot()
        Text("Experimental: not tried with a real receiver yet", color = HamColors.Secondary, fontSize = 12.sp)
    }
    OtherWays(radio, idle)
}

/** The network and the driver app, folded away: most people plug the receiver in. */
@Composable
private fun OtherWays(radio: SdrRadio, idle: Boolean) {
    val ctx = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf(radio.host) }
    var getDriver by rememberSaveable { mutableStateOf(false) }
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) radio.connectDriver()
        else radio.error = r.data?.getStringExtra("detailed_exception_message")?.let { "The SDR driver says: ${it.take(200)}" } ?: "The SDR driver didn't start. Check that the receiver is plugged in."
    }
    val connecting = radio.link == SdrLink.Connecting
    FlowRow(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { open = !open }) { Text(if (open) "Hide other ways" else "Other ways to connect", maxLines = 1) }
        TextButton(onClick = {
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPORT_URL))) }
            catch (_: ActivityNotFoundException) { radio.error = "Couldn't open a browser. Reports go to $REPORT_URL" }
        }) { Text("Tell us how it went", maxLines = 1) }
    }
    if (connecting) OutlinedButton(onClick = radio::stop, modifier = Modifier.padding(bottom = 8.dp)) { Text("Cancel connecting") }
    if (open) {
        OutlinedTextField(address, { address = it }, label = { Text("Address of the computer running rtl_tcp") }, placeholder = { Text("192.168.1.20") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = { radio.connectNetwork(address) }, enabled = idle && address.isNotBlank(), modifier = Modifier.padding(vertical = 8.dp)) { Text("Connect to network receiver") }
        OutlinedButton(enabled = idle, modifier = Modifier.padding(bottom = 12.dp), onClick = {
            radio.error = null
            try { driver.launch(driverIntent(radio.hz - SDR_OFFSET)) } catch (_: ActivityNotFoundException) { getDriver = true }
        }) { Text("Use the SDR driver app") }
    }
    if (getDriver) AlertDialog(onDismissRequest = { getDriver = false }, title = { Text("Get the SDR driver app") },
        text = { Text("Most receivers work without it. If yours doesn't, install the free \"SDR driver\" app by SDRtouch, plug in the receiver, then come back here.") },
        confirmButton = { TextButton(onClick = {
            getDriver = false
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$DRIVER_PACKAGE"))) }
            catch (_: ActivityNotFoundException) { radio.error = "Couldn't open Google Play. Search it for \"SDR driver\"." }
        }) { Text("Open Google Play") } },
        dismissButton = { TextButton(onClick = { getDriver = false }) { Text("Cancel") } })
}

/** The same buttons in one row, for switching while listening. */
@Composable
internal fun ModeRow(radio: SdrRadio) {
    val now = ListenMode.of(radio.hz, radio.mode)
    val shape = RoundedCornerShape(12.dp)
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), state = rememberLazyListState((now?.ordinal ?: 0).minus(1).coerceAtLeast(0)), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(ListenMode.entries) { m ->
            val on = m == now
            Row(Modifier.clip(shape).background(if (on) HamColors.Raised else HamColors.Panel).border(1.dp, if (on) HamColors.Accent else HamColors.Border, shape)
                .selectable(on, role = Role.Tab) { m.tune(radio) }.padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Badge(m.icon, if (m.decodes) HamColors.Blue else HamColors.Green, 30)
                Column {
                    Text(m.label, color = HamColors.Text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(m.sub, color = HamColors.Secondary, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                }
            }
        }
    }
}
