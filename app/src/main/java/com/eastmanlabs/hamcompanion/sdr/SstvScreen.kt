package com.eastmanlabs.hamcompanion.sdr

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.DateFormat
import java.util.Date

/** Where pictures are usually sent, for receivers that start at 24 MHz. The space station used 437.550 for its 2026 events, and 145.800 before. */
internal val SSTV_SPOTS = listOf(Triple("10 m", 28_680_000L, SdrMode.Ssb), Triple("ISS 437.550", 437_550_000L, SdrMode.Fm), Triple("ISS 145.800", 145_800_000L, SdrMode.Fm))
internal fun isSstv(hz: Long) = SSTV_SPOTS.any { it.second == hz }

private const val SSTV_ABOUT = "$UNTESTED So far it has only run with simulated signals.\n\n" +
    "SSTV (slow-scan television) sends a photo as sound, line by line. One takes from half a minute to five minutes. The app draws it as it comes in, " +
    "whatever kind it is: Robot, Martin, Scottie or PD. If you tune in late, you get the rest of the picture.\n\n" +
    "• 10 m: hams, mostly in daylight when the band is open. Tune by ear if people are a little off 28.680.\n" +
    "• The space station: only during events, a few times a year. ARISS announces them at ariss.org. Start it from Listen → Satellites, so the receiver stays tuned as the station moves.\n\n" +
    "Pictures are looked for on every FM and SSB frequency you listen to, except where FT8 and JS8 are used. They are kept on this phone, up to 100."

/** What to say above the picture. */
internal fun sstvStatus(p: SstvPicture?, rows: Int): String = if (p == null) "Listening for pictures" else "${p.label} · ${100 * rows / p.height}%"

/** The picture coming in, and the ones kept. */
@Composable
internal fun SstvPanel(radio: SdrRadio) {
    val now = radio.picture; val rows = radio.pictureRows; val kept = radio.pictures; var open by remember { mutableStateOf<SavedPicture?>(null) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sstvStatus(now, rows), color = if (now != null) HamColors.Green else HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Tag("Experimental", HamColors.Amber)
            InfoButton("Pictures (SSTV)", SSTV_ABOUT)
        }
        if (isSstv(radio.hz)) Segmented(SSTV_SPOTS.map { it.first }, SSTV_SPOTS.indexOfFirst { it.second == radio.hz }, { radio.tune(SSTV_SPOTS[it].second, SSTV_SPOTS[it].third) }, Modifier.padding(vertical = 6.dp))
        if (now != null) {
            val b = remember(now) { Bitmap.createBitmap(now.width, now.height, Bitmap.Config.ARGB_8888) }
            val shown = remember(now, rows) { b.setPixels(now.pixels, 0, now.width, 0, 0, now.width, now.height); b.asImageBitmap() }
            Image(shown, "Picture coming in, ${100 * rows / now.height}% done", Modifier.fillMaxWidth().padding(vertical = 6.dp).aspectRatio(now.width / now.height.toFloat()).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
        } else if (radio.following == null && radio.hz > 100_000_000 && isSstv(radio.hz)) Text("For the space station, start from Listen → Satellites. The app then follows its frequency.", color = HamColors.Secondary, fontSize = 13.sp)
        kept?.problem?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
        if (kept != null && kept.list.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kept.list.take(20).forEach { p -> androidx.compose.runtime.key(p.file.name) { Thumbnail(p) { open = p } } }
        }
    }
    open?.let { p -> PictureDialog(p, onDelete = { kept?.delete(p); open = null }) { open = null } }
}

@Composable
private fun picture(p: SavedPicture) = produceState<Bitmap?>(null, p) { value = withContext(Dispatchers.IO) { p.bitmap() } }.value

private fun whenText(p: SavedPicture) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.at))

@Composable
private fun Thumbnail(p: SavedPicture, onClick: () -> Unit) {
    val b = picture(p)
    Box(Modifier.height(72.dp).aspectRatio(4 / 3f).clip(RoundedCornerShape(8.dp)).background(HamColors.Raised).clickable(onClickLabel = "Open the picture", onClick = onClick)) {
        if (b != null) Image(b.asImageBitmap(), "Picture from ${whenText(p)}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** One picture, large, to share, copy to the gallery or delete. */
@Composable
internal fun PictureDialog(p: SavedPicture, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val b = picture(p); var sure by remember { mutableStateOf(false) }
    fun say(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${mhzText(p.hz)} MHz", color = HamColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("${whenText(p)} · ${p.label}", color = HamColors.Secondary, fontSize = 13.sp)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { if (b != null) Image(b.asImageBitmap(), "The picture", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                    try {
                        val at = FileProvider.getUriForFile(ctx, "${ctx.packageName}.photos", p.file)
                        // The clip shows the picture on the share sheet and lets the chosen app read it.
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, at).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, at) }, null))
                    } catch (_: ActivityNotFoundException) { say("Nothing on this phone can share a picture") }
                }) { Text("Share", maxLines = 1) }
                OutlinedButton(modifier = Modifier.weight(1f), onClick = { scope.launch {
                    val ok = withContext(Dispatchers.IO) { try { p.toGallery(ctx); true } catch (_: IOException) { false } }
                    say(if (ok) "Saved to Pictures" else "Couldn't save it. Is the phone's storage full?")
                } }) { Text("Save", maxLines = 1) }
                OutlinedButton(modifier = Modifier.weight(1f), onClick = { sure = true }) { Text("Delete", color = HamColors.Red, maxLines = 1) }
            }
        }
    }
    if (sure) AlertDialog(onDismissRequest = { sure = false }, title = { Text("Delete this picture?") }, text = { Text("A copy saved to Pictures stays.") },
        confirmButton = { TextButton(onClick = { sure = false; onDelete() }) { Text("Delete", color = HamColors.Red) } }, dismissButton = { TextButton(onClick = { sure = false }) { Text("Cancel") } })
}
