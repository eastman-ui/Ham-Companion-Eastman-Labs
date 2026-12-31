package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Shown wherever something can't be sent because the user hasn't entered a callsign. */
const val NO_CALLSIGN = "Set your callsign first: Settings → APRS."

/** By custom, 7 is a handheld. */
const val DEFAULT_APRS_SSID = 7

/** Why [raw] can't be the app's APRS SSID, or null. 0 is Winlink over the radio; [packetSsid] is the packet terminal's. */
fun aprsSsidProblem(raw: String, packetSsid: Int): String? = when (val s = raw.trim().toIntOrNull()) {
    null, !in 0..15 -> "Must be 1 to 15."
    0 -> "0 is used by Winlink in this app. Pick another."
    packetSsid -> "$s is used by the packet terminal in this app. Pick another."
    else -> null
}

/** APRS listening settings. Toggles persist until the user presses Stop. */
class ListenPrefs(context: Context) {
    private val p: SharedPreferences = context.applicationContext.getSharedPreferences("aprs", Context.MODE_PRIVATE)

    var radioOn: Boolean get() = p.getBoolean("radioOn", false); set(v) = p.edit { putBoolean("radioOn", v) }
    var internetOn: Boolean get() = p.getBoolean("internetOn", false); set(v) = p.edit { putBoolean("internetOn", v) }
    /** Listening with an RTL-SDR receiver, plugged in or ([sdrNetwork]) the network one from the Receiver page. */
    var sdrOn: Boolean get() = p.getBoolean("sdrOn", false); set(v) = p.edit { putBoolean("sdrOn", v) }
    var sdrNetwork: Boolean get() = p.getBoolean("sdrNetwork", false); set(v) = p.edit { putBoolean("sdrNetwork", v) }
    var keepInternetScreenOff: Boolean get() = p.getBoolean("keepInternetScreenOff", false); set(v) = p.edit { putBoolean("keepInternetScreenOff", v) }
    /** Your DMR radio ID (radioid.net), for RadioFoundry codeplug export. 0 = not set. */
    var dmrId: Int get() = p.getInt("dmr_id", 0); set(v) = p.edit { putInt("dmr_id", v) }
    /** The user's callsign without SSID; empty until they enter one, and nothing is sent until then. */
    var callsign: String get() = p.getString("callsign", "")!!; set(v) = p.edit { putString("callsign", v) }
    /** Number after the callsign on everything the app sends on APRS, so several radios or phones can share one callsign. */
    var aprsSsid: Int get() = p.getInt("aprsSsid", DEFAULT_APRS_SSID); set(v) = p.edit { putInt("aprsSsid", v) }
    /** The callsign the app sends APRS as, like W1AW-7; empty without a callsign. */
    val aprsCall: String get() = if (hasCallsign) "$callsign-$aprsSsid" else ""
    val hasCallsign: Boolean get() = callsign.isNotEmpty()
    var radiusKm: Int get() = p.getInt("radiusKm", 100); set(v) = p.edit { putInt("radiusKm", v) }
    var retentionHours: Int get() = p.getInt("retentionHours", 24); set(v) = p.edit { putInt("retentionHours", v) }
    var messageSound: Boolean get() = p.getBoolean("messageSound", true); set(v) = p.edit { putBoolean("messageSound", v) }
    var batteryAsked: Boolean get() = p.getBoolean("batteryAsked", false); set(v) = p.edit { putBoolean("batteryAsked", v) }
    var heardFilter: HeardFilter
        get() = runCatching { HeardFilter.valueOf(p.getString("heardFilter", null)!!) }.getOrDefault(HeardFilter.All)
        set(v) = p.edit { putString("heardFilter", v.name) }
    /** Auto-beacon interval in minutes, 0 = off (see BEACON_INTERVALS). */
    var beaconMinutes: Int get() = p.getInt("beaconMinutes", 0); set(v) = p.edit { putInt("beaconMinutes", v) }
    var beaconComment: String get() = p.getString("beaconComment", "Ham Companion")!!; set(v) = p.edit { putString("beaconComment", v) }
    var lastBeaconAt: Long get() = p.getLong("lastBeaconAt", 0); set(v) = p.edit { putLong("lastBeaconAt", v) }
    /** Why the last automatic beacon was skipped (wrong frequency), or null. */
    var beaconNote: String? get() = p.getString("beaconNote", null); set(v) = p.edit { putString("beaconNote", v) }
    var radioAddress: String? get() = p.getString("radioAddress", null); set(v) = p.edit { putString("radioAddress", v) }
    var radioModel: com.eastmanlabs.hamcompanion.radio.RadioModel
        get() = runCatching { com.eastmanlabs.hamcompanion.radio.RadioModel.valueOf(p.getString("radioModel", null) ?: "") }.getOrDefault(com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro)
        set(v) = p.edit { putString("radioModel", v.name) }
    /** False until the user has picked a kind of radio. */
    val radioModelPicked: Boolean get() = p.contains("radioModel")
    /** Switches radios in one step, so nothing sees the new kind with the old address. */
    fun useRadio(model: com.eastmanlabs.hamcompanion.radio.RadioModel, address: String?) = p.edit {
        putString("radioModel", model.name)
        if (model == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32) return@edit // on a cable: no address
        putString(when (model) {
            com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro -> "radioAddress"
            com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini -> "miniAddress"
            else -> "rt950Address"
        }, address)
    }
    var rt950Address: String? get() = p.getString("rt950Address", null); set(v) = p.edit { putString("rt950Address", v) }
    var rt950Name: String? get() = p.getString("rt950Name", null); set(v) = p.edit { putString("rt950Name", v) }
    var miniAddress: String? get() = p.getString("miniAddress", null); set(v) = p.edit { putString("miniAddress", v) }
    var miniName: String? get() = p.getString("miniName", null); set(v) = p.edit { putString("miniName", v) }

    /** Saves a valid base callsign (no SSID, at most the 6 characters a packet can carry); blank clears it. Returns false and keeps the old one otherwise. */
    fun setCallsign(raw: String): Boolean {
        val c = raw.trim().uppercase()
        if (c.isNotEmpty() && (!Regex("^(?=.*[A-Z])(?=.*[0-9])[A-Z0-9]{3,6}$").matches(c) || c == "N0CALL")) return false
        callsign = c
        return true
    }

    /**
     * [setCallsign] for a field that saves on every keystroke: an invalid entry clears the callsign, so the last
     * valid beginning of it ("N0CAL" of "N0CALL") is never left behind to send with.
     */
    fun typeCallsign(raw: String): Boolean = setCallsign(raw).also { if (!it) callsign = "" }

    /** Emits whenever any setting changes. */
    val changes: Flow<Unit> = callbackFlow {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        p.registerOnSharedPreferenceChangeListener(l)
        awaitClose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }
}
