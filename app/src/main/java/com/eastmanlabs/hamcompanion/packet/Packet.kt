package com.eastmanlabs.hamcompanion.packet

import android.content.Context
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.winlink.SessionLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The app's one packet terminal, on whichever radio is picked on the Radio tab. Outlives the screen, so turning the phone doesn't drop a session. */
object Packet {
    private var held: Pair<RadioLink, PacketTerminal>? = null
    private var log: SessionLog? = null
    fun terminal(ctx: Context): PacketTerminal = synchronized(this) {
        val c = ctx.applicationContext
        val link = Radio.aprsLink(c)
        // Another radio was picked: a new terminal for it, unless the old one is still hanging up.
        held?.takeIf { (l, t) -> l === link || t.status.value.phase != Phase.Off }?.second ?: run {
            PacketTerminal(link, Radio.busy, log ?: SessionLog(File(c.filesDir, "packet/sessions.json")).also { log = it },
                CoroutineScope(SupervisorJob() + Dispatchers.Default), keepLinkOpen = { ListenPrefs(c).radioOn },
                framesFile = File(c.filesDir, "packet/frames.txt"), saved = { com.eastmanlabs.hamcompanion.radio.RadioFiles(File(c.filesDir, "radio")).loadSnapshot() },
                learned = { g, l -> Radio.link(c).connectedAddress?.let { com.eastmanlabs.hamcompanion.radio.RadioFiles(File(c.filesDir, "radio")).updateGroup(it, g, l) } },
                notBack = { m -> android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show() } })
        }.also { held = link to it }
    }
}

/** A node worth calling again. [mhz]: its frequency; the app offers to tune there before calling. */
data class PacketRoute(val to: String, val via: String = "", val mhz: Double? = null, val label: String = "")

class PacketPrefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("packet", Context.MODE_PRIVATE)

    var settings: PacketSettings
        get() = PacketSettings(p.getInt("ssid", DEFAULT_SSID), p.getInt("paclen", 128), p.getInt("maxframe", 2), p.getInt("retries", 10))
        set(v) = p.edit { putInt("ssid", v.ssid); putInt("paclen", v.paclen); putInt("maxframe", v.maxframe); putInt("retries", v.retries) }

    var routes: List<PacketRoute>
        get() = p.getString("routes", null)?.let { raw ->
            runCatching {
                val a = JSONArray(raw)
                (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                    PacketRoute(o.getString("to"), o.optString("via"), if (o.has("mhz")) o.getDouble("mhz") else null, o.optString("label"))
                }
            }.getOrNull()
        } .orEmpty()
        set(v) = p.edit { putString("routes", JSONArray().also { a ->
            v.forEach { r -> a.put(JSONObject().put("to", r.to).put("via", r.via).put("label", r.label).also { o -> r.mhz?.let { o.put("mhz", it) } }) }
        }.toString()) }
}

/** Settings as typed, or what's wrong with them. [aprsSsid]: the one the app sends APRS with. */
fun checkSettings(ssid: String, paclen: String, maxframe: String, retries: String, aprsSsid: Int): Pair<PacketSettings?, String?> {
    val s = ssid.trim().toIntOrNull(); val p = paclen.trim().toIntOrNull(); val m = maxframe.trim().toIntOrNull(); val r = retries.trim().toIntOrNull()
    val problem = when {
        s == null || s !in 0..15 -> "SSID must be 1 to 15."
        s == 0 || s == aprsSsid -> "SSID $s is used by ${if (s == 0) "Winlink" else "APRS"} in this app. Pick another."
        p == null || p !in 64..255 -> "Packet length must be 64 to 255."
        m == null || m !in 1..7 -> "Frames at a time must be 1 to 7."
        r == null || r !in 1..20 -> "Tries must be 1 to 20."
        else -> return PacketSettings(s, p, m, r) to null
    }
    return null to problem
}
