package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.aprs.lastLocation
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.radio.LinkState
import kotlinx.coroutines.launch
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioSpot
import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.radio.applyTune
import com.eastmanlabs.hamcompanion.radio.planTune
import com.eastmanlabs.hamcompanion.radio.restoreSpot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * App-wide Winlink state, so a session keeps running when you switch tabs.
 * shortcut: not a foreground service; if Android kills the app mid-session the exchange stops (outbox mail stays), upgrade if that bites in the field.
 */
object Winlink {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var held: Triple<WinlinkSession, SessionLog, WinlinkPrefs>? = null

    private fun parts(ctx: Context) = held ?: synchronized(this) {
        held ?: run {
            val c = ctx.applicationContext
            val prefs = WinlinkPrefs(c)
            val log = SessionLog(File(c.filesDir, "winlink/sessions.json"))
            Triple(WinlinkSession(WinlinkDb.get(c).mail(), { prefs.password }, log), log, prefs).also { held = it }
        }
    }
    fun session(ctx: Context) = parts(ctx).first
    fun log(ctx: Context) = parts(ctx).second
    fun prompts(ctx: Context) = WinlinkPrompts({ parts(ctx).third.hasPassword })

    /** What the built-in HF modem's radio is doing; null when no session has it. */
    val hfRadio = kotlinx.coroutines.flow.MutableStateFlow<HfRadio?>(null)

    private fun locator() = lastLocation.value?.let { (la, lo) -> maidenhead(la, lo) }.orEmpty()

    /** How the UV-Pro would get to [mhz]; connects the link if needed (left open for the session). Changes nothing on the radio. */
    suspend fun planTune(ctx: Context, mhz: Double): TunePlan {
        Radio.busy.value?.let { return TunePlan.Cannot("The radio is busy ($it).") }
        if (ListenPrefs(ctx).radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini)
            return TunePlan.Cannot(com.eastmanlabs.hamcompanion.radio.uv5rmini.HRL_TUNE_YOURSELF)
        if (ListenPrefs(ctx).radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32) return TunePlan.Cannot("The app can't use the DM-32UV for Winlink. Pick another radio on the Radio page.")
        val link = Radio.link(ctx)
        return try {
            if (link.connectionState.value != LinkState.Connected) link.connect(ListenPrefs(ctx).radioAddress ?: return TunePlan.Cannot("Choose your radio first."))
            link.planTune(Math.round(mhz * 1e6), RadioFiles(File(ctx.filesDir, "radio")).loadSnapshot())
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { TunePlan.Cannot("Couldn't read the radio's channel.") }
    }

    /** Closes the link if Winlink opened it and APRS radio listening isn't using it. */
    fun releaseRadio(ctx: Context) {
        if (!ListenPrefs(ctx).radioOn && Radio.busy.value == null) Radio.aprsLink(ctx).close()
    }

    fun checkInbox(ctx: Context) {
        val c = ctx.applicationContext
        val (session, log, _) = parts(c)
        session.start(TelnetTransport(log = log), ListenPrefs(c).callsign, "WL2K", locator(), scope,
            usesRadio = false, receiveOnly = true)
    }

    fun connect(ctx: Context, target: ConnectTarget, tune: TunePlan? = null) {
        val c = ctx.applicationContext
        val (session, log) = parts(c).let { it.first to it.second }
        val call = ListenPrefs(c).callsign
        when (target) {
            ConnectTarget.Internet -> session.start(TelnetTransport(log = log), call, "WL2K", locator(), scope, usesRadio = false)
            is ConnectTarget.Hf -> session.start(if (target.builtIn) BuiltInHfTransport(target.gateway.dialHz, target.gateway.bandwidth, log, XaraModem,
                { Ch340Cable(c, pluggedCh340(c) ?: throw java.io.IOException("the (tr)uSDX isn't plugged in")) }, status = hfRadio)
                else HfModemTransport(target.gateway.bandwidth, log), call, target.gateway.call, locator(), scope, usesRadio = false)
            is ConnectTarget.Gateway -> if (ListenPrefs(c).radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950) {
                // RT-950: Hybrid frames go out on the radio's APRS frequency, so move it to the gateway's and always put it back.
                val link = Radio.aprsLink(c) as com.eastmanlabs.hamcompanion.radio.ferrite.FerriteHybridLink
                val hz = Math.round(target.station.outputMhz * 1_000_000)
                session.start(RadioTransport(link, scope, log), call, target.station.callsign.orEmpty(), locator(), scope, usesRadio = true,
                    prepare = {
                        link.connect(ListenPrefs(c).rt950Address ?: throw java.io.IOException("choose the RT-950 on the Radio tab first"))
                        link.useFrequency(hz)
                        log.add('*', "RT-950 APRS frequency set to ${"%.3f".format(java.util.Locale.US, hz / 1e6)} for this session")
                    })?.invokeOnCompletion {
                        scope.launch(kotlinx.coroutines.NonCancellable) {
                            val addr = ListenPrefs(c).rt950Address
                            // Nothing was changed (it never connected): no reconnect, and nothing to report.
                            if (addr == null || !link.restorePending(addr)) {
                                if (!ListenPrefs(c).radioOn && Radio.busy.value == null) link.close()
                                return@launch
                            }
                            val err = runCatching { if (link.connectionState.value != LinkState.Connected) link.connect(ListenPrefs(c).rt950Address ?: return@runCatching); link.restoreFrequency() }.exceptionOrNull()
                            log.add('*', if (err == null) "RT-950 APRS frequency put back" else "Couldn't put the RT-950's APRS frequency back yet (${err.message}); the app retries on the next connection")
                            if (!ListenPrefs(c).radioOn && Radio.busy.value == null) link.close()
                        }
                    }
            } else {
                val link = Radio.aprsLink(c) // UV-Pro or UV-5R Mini
                var spot: RadioSpot? = null
                session.start(RadioTransport(link, scope, log), call, target.station.callsign.orEmpty(), locator(), scope, usesRadio = true,
                    prepare = {
                        if (link.connectionState.value != LinkState.Connected)
                            link.connect(Radio.aprsAddress(c) ?: throw java.io.IOException("choose your radio first (turn on Radio in Messages → APRS once)"))
                        // Not confirmed on the frequency: this throws, and nothing is transmitted.
                        if (tune != null && tune !is TunePlan.Cannot) {
                            spot = link.applyTune(tune, learned = { g, l -> link.connectedAddress?.let { RadioFiles(File(c.filesDir, "radio")).updateGroup(it, g, l) } })
                            spot?.let { log.add('*', "Radio switched to ${it.at}") }
                        }
                    },
                    restore = { spot?.let { s -> log.add('*', link.restoreSpot(s) ?: "Radio put back on its earlier channel") } })?.invokeOnCompletion { releaseRadio(c) }
            }
        }
    }
}
