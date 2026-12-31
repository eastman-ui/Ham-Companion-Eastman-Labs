package com.eastmanlabs.hamcompanion.station

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * What a favorite is remembered by. An airport is one favorite, not one per frequency, and an APRS station is the same one
 * whether it was just heard or comes from the directory.
 */
val Station.favoriteKey: String get() = when {
    callsign == null -> id
    kind == StationKind.Airport -> "airport:$callsign"
    kind in APRS_KINDS -> "aprs:$callsign"
    else -> id
}

/** The user's starred stations, kept on the phone. One text value, so it moves to a new phone with the other map settings. */
class Favorites(private val prefs: SharedPreferences) {
    constructor(ctx: Context) : this(ctx.getSharedPreferences("map", Context.MODE_PRIVATE))

    val keys: Set<String> get() = prefs.getString(KEY, null).orEmpty().lines().filter { it.isNotEmpty() }.toSet()

    val changes: Flow<Set<String>> = callbackFlow {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k == KEY) trySend(keys) }
        prefs.registerOnSharedPreferenceChangeListener(l)
        trySend(keys)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
    }.distinctUntilChanged()

    fun toggle(s: Station) = save(keys.let { if (s.favoriteKey in it) it - s.favoriteKey else it + s.favoriteKey })

    /** An edited repeater gets a new id: its star goes along. */
    fun moved(from: String, to: Station) { keys.let { if (from in it) save(it - from + to.favoriteKey) } }

    private fun save(k: Set<String>) = prefs.edit { putString(KEY, k.joinToString("\n")) }

    companion object { const val KEY = "favorites" }
}
