package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.radio.REPLY_READ_RF_CH
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.radio.currentChannel
import com.eastmanlabs.hamcompanion.radio.decodeReadRfCh
import com.eastmanlabs.hamcompanion.radio.encodeReadRfCh
import com.eastmanlabs.hamcompanion.radio.tuneLabel
import com.eastmanlabs.hamcompanion.station.Station
import java.util.Locale

sealed class ConnectTarget {
    data class Gateway(val station: Station) : ConnectTarget()
    data object Internet : ConnectTarget()
    /** [builtIn]: with the modem inside the app, not the separate XARA app. */
    data class Hf(val gateway: HfGateway, val builtIn: Boolean = false) : ConnectTarget()
}

data class ConnectPrompt(val title: String, val text: String, val warning: String?, val canConnect: Boolean)

private fun mhz(v: Double) = String.format(Locale.US, "%.3f", v)

/** What the Winlink page asks before connecting, and how the radio gets to the gateway's frequency. */
class WinlinkPrompts(private val hasPassword: () -> Boolean) {
    fun connectPrompt(target: ConnectTarget): ConnectPrompt {
        val warning = if (hasPassword()) null else "Set your Winlink password in Settings first"
        return when (target) {
            is ConnectTarget.Gateway -> ConnectPrompt("Connect over the radio",
                "Key up on ${mhz(target.station.outputMhz)} MHz and connect to ${target.station.callsign}?", warning, warning == null)
            is ConnectTarget.Hf -> target.gateway.let { g -> if (target.builtIn) ConnectPrompt("Connect on HF",
                "The app sets the radio to ${g.dialMhz} MHz, upper sideband, and calls ${g.call}. The radio will transmit. Listen there first: don't call over a contact in progress.\n\n" +
                    "Keep the radio's power switch in reach. If the USB cable comes loose while it's transmitting, the app can't stop it.", warning, warning == null)
            else ConnectPrompt("Connect on HF",
                "Set the radio to ${g.dialMhz} MHz, upper sideband, and listen first: don't call over a contact in progress. Then connect to ${g.call}? The radio will transmit.", warning, warning == null) }
            ConnectTarget.Internet -> ConnectPrompt("Connect over the internet",
                "Send and receive mail through the Winlink server (CMS) over your phone's internet connection? The radio isn't used.", warning, warning == null)
        }
    }

    /** What Connect will do to the radio's channel or frequency. */
    fun tuneText(plan: TunePlan, gatewayMhz: Double, byHand: Boolean = true): String = when (plan) {
        is TunePlan.OnIt -> "Radio is on the gateway's frequency."
        is TunePlan.Use -> "The app switches the radio to ${tuneLabel(plan)} for this session and puts it back after."
        is TunePlan.Add -> "No saved channel has ${mhz(gatewayMhz)}. The app adds it as channel ${plan.slot + 1} in group ${plan.group + 1}, which stays on the radio, and goes back to your channel after."
        is TunePlan.Set -> "The app sets the radio to ${tuneLabel(plan)} for this session and puts it back after."
        is TunePlan.Cannot -> plan.why + if (byHand) " Put the radio on ${mhz(gatewayMhz)} yourself first." else ""
    }
}

/** Receive frequency of the radio's current channel. Read-only; channel mode only (VFO is Task 10). */
suspend fun RadioLink.currentRxMhz(): Double? {
    if (this is com.eastmanlabs.hamcompanion.radio.ferrite.FerriteHybridLink) return aprsMhz
    if (this is com.eastmanlabs.hamcompanion.radio.uv5rmini.HrlTncLink) return null // KISS has no way to ask
    val ch = currentChannel() ?: return null
    return decodeReadRfCh(call(encodeReadRfCh(ch), REPLY_READ_RF_CH))?.rxHz?.div(1e6)
}
