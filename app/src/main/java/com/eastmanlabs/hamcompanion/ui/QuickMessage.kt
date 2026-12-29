package com.eastmanlabs.hamcompanion.ui

import kotlinx.coroutines.flow.MutableStateFlow

/** Hand-off for "message this station" buttons: the tab that owns the compose screen opens it addressed to this callsign. */
object QuickMessage {
    val aprs = MutableStateFlow<String?>(null)
    val winlink = MutableStateFlow<String?>(null)
}

/** Winlink addresses a callsign without its SSID (W6ABC-9 → W6ABC). */
fun winlinkAddress(call: String) = call.trim().uppercase().substringBefore('-')

private val CALLSIGN = Regex("^[A-Z0-9]{1,2}[0-9][A-Z]{1,4}$")

/** The sender's callsign if a Winlink mail came from a ham (W6ABC or W6ABC@winlink.org), else null (services, internet email). */
fun callsignSender(from: String): String? =
    from.trim().uppercase().removeSuffix("@WINLINK.ORG").takeIf { '@' !in it && CALLSIGN.matches(it) }
