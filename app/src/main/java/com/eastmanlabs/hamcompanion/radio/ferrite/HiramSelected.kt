package com.eastmanlabs.hamcompanion.radio.ferrite

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.RadioModel

/** A Hiram without the APRS engine: Hiram Experimental, and every Hiram before Dec 28, 2026. */
const val HIRAM = "hiram"
/** A Hiram with the APRS engine. The app's own name for it: the radio says "hiram" either way. */
const val HIRAM_APRS = "hiram-aprs"

private const val HIRAM_UPDATED = "If you've updated to a Hiram with APRS, tap Read on the Radio tab once."
const val HIRAM_APRS_TEXT = "This RT-950 last answered as a Hiram without APRS, so it can't send or receive APRS for the app. APRS over the internet or from a USB receiver still works. $HIRAM_UPDATED"
const val HIRAM_WINLINK_TEXT = "This RT-950 last answered as a Hiram without APRS, so Winlink can't use it. $HIRAM_UPDATED"
const val HIRAM_PACKET_TEXT = "This RT-950 last answered as a Hiram without APRS, so the packet terminal can't use it. $HIRAM_UPDATED"

/** True when the radio picked on the Radio tab is an RT-950 that last answered as a Hiram with no packet engine. */
fun hiramSelected(ctx: Context): Boolean {
    val listen = ListenPrefs(ctx)
    return listen.radioModel == RadioModel.Rt950 && listen.rt950Address?.let { Rt950Prefs(ctx).flavour(it) } == HIRAM
}

/** [hiramSelected], kept current while on screen: another radio is picked, or this one answers with other firmware. */
@Composable
fun rememberHiramSelected(): Boolean {
    val ctx = LocalContext.current
    var hiram by remember { mutableStateOf(hiramSelected(ctx)) }
    DisposableEffect(ctx) {
        val files = listOf("aprs", "rt950").map { ctx.applicationContext.getSharedPreferences(it, Context.MODE_PRIVATE) }
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> hiram = hiramSelected(ctx) }
        files.forEach { it.registerOnSharedPreferenceChangeListener(l) }
        hiram = hiramSelected(ctx)
        onDispose { files.forEach { it.unregisterOnSharedPreferenceChangeListener(l) } }
    }
    return hiram
}
