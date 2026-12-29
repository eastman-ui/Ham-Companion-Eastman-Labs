package com.eastmanlabs.hamcompanion.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val MOST_BYTES = 20_000_000

/** Writes [text] to a file the user just picked, replacing what was in it. */
internal fun writeTo(ctx: Context, uri: Uri, text: String) {
    (ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Can't open that file.")).use { it.write(text.toByteArray()) }
}

private fun readFrom(ctx: Context, uri: Uri): String {
    val bytes = (ctx.contentResolver.openInputStream(uri) ?: throw IOException("Can't open that file.")).use { it.readNBytes(MOST_BYTES + 1) }
    if (bytes.size > MOST_BYTES) throw IOException("That isn't a file made by Export in Ham Companion.")
    return String(bytes)
}

/** Export to, and restore from, one file. [onRestored] rebuilds the screens so they show the restored data. */
@Composable
internal fun MovePage(move: MoveFile, scope: CoroutineScope, onRestored: () -> Unit) {
    val ctx = LocalContext.current
    var status by rememberSaveable { mutableStateOf("") } // saveable: onRestored starts the screen over
    var found by remember { mutableStateOf<MoveData?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            status = withContext(Dispatchers.IO) { runCatching { move.export().also { writeTo(ctx, uri, it) } } }.fold(
                { "Saved: ${MoveFile.read(it).summary}. Copy the file to the new phone, then tap Restore there." }, { "Export failed: ${it.message}" })
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            status = ""
            withContext(Dispatchers.IO) { runCatching { MoveFile.read(readFrom(ctx, uri)) } }.fold({ found = it }, { status = it.message ?: "Can't read that file." })
        }
    }
    if (status.isNotEmpty()) AlertCard(status)
    Group {
        GroupRow("Export to a file", sub = "Settings, contact log, presets, your repeaters and trips", first = true,
            onClick = { save.launch("ham-companion-${LocalDate.now()}.json") })
        GroupRow("Restore from a file", sub = "Shows what's in it before anything changes", onClick = { pick.launch(arrayOf("*/*")) })
    }
    Text("Not in the file: your Winlink password, APRS-IS passcode, mail, messages, maps and radio backups. On the new phone, enter the password and " +
        "passcode again and pick your radio. Listening, automatic beacons and ATAK sharing start switched off.\n\n" +
        "The file holds your callsign, your contacts and where you were when you logged them, so keep it private. " +
        "If you'll use both phones on APRS, give one of them another SSID.",
        color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))

    found?.let { d ->
        AlertDialog(onDismissRequest = { found = null },
            title = { Text("Restore this file?") },
            text = {
                Text("${d.summary}, saved ${Instant.ofEpochMilli(d.madeAt).atZone(ZoneId.systemDefault()).toLocalDate()}.\n\n" +
                    "Contacts already on this phone stay. Presets, repeaters and trips with the same name are replaced, and so are your settings.")
            },
            confirmButton = {
                TextButton(onClick = {
                    found = null
                    // Starting the screens over would cut off a read or write.
                    Radio.busy.value?.let { status = "The radio is busy ($it). Try again when it's done."; return@TextButton }
                    scope.launch {
                        val done = withContext(Dispatchers.IO) { runCatching { move.restore(d) } }
                        status = done.fold({ "Restored: ${d.summary}." }, { "Restore stopped partway: ${it.message}. It's safe to try again." })
                        onRestored()
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { found = null }) { Text("Cancel") } })
    }
}
