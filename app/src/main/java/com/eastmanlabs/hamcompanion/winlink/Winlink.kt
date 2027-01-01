package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.aprs.lastLocation
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.radio.LinkState
import kotlinx.coroutines.launch
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.radio.tuneLabel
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

    /** How the radio would get to [mhz]. Connects the UV-Pro if needed (left open for the session), to look at its channels. Changes nothing on the radio. */
    suspend fun planTune(ctx: Context, mhz: Double): TunePlan {
        Radio.busy.value?.let { return TunePlan.Cannot("The radio is busy ($it).") }
        val model = ListenPrefs(ctx).radioModel
        if (model == RadioModel.Dm32) return TunePlan.Cannot("The app can't use the DM-32UV for Winlink. Pick another radio on the Radio page.")
        val link = Radio.aprsLink(ctx)
        return try {
            if (model == RadioModel.UvPro && link.connectionState.value != LinkState.Connected) link.connect(ListenPrefs(ctx).radioAddress ?: return TunePlan.Cannot("Choose your radio first."))
            link.tuner().plan(Math.round(mhz * 1e6), RadioFiles(File(ctx.filesDir, "radio")).loadSnapshot())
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
            is ConnectTarget.Gateway -> {
                val link = Radio.aprsLink(c)
                val tuner = link.tuner()
                var moved = false
                session.start(RadioTransport(link, scope, log), call, target.station.callsign.orEmpty(), locator(), scope, usesRadio = true,
                    prepare = {
                        val address = Radio.aprsAddress(c) ?: throw java.io.IOException("choose your radio first (on the Radio tab, then turn on Radio in Messages → APRS once)")
                        // The RT-950 sends packets on its APRS frequency, so it never calls a gateway without moving that first.
                        if (ListenPrefs(c).radioModel == RadioModel.Rt950 && tune !is TunePlan.Set) throw java.io.IOException((tune as? TunePlan.Cannot)?.why ?: "the radio isn't tuned")
                        if (!tuner.beforeLink && link.connectionState.value != LinkState.Connected) link.connect(address)
                        // Not confirmed on the frequency: this throws, and nothing is transmitted.
                        if (tune != null && tune !is TunePlan.Cannot) {
                            if (tuner.beforeLink) { log.add('*', "Tuning the radio to ${tuneLabel(tune)}"); link.close() }
                            tuner.go(tune, learned = { g, l -> link.connectedAddress?.let { RadioFiles(File(c.filesDir, "radio")).updateGroup(it, g, l) } })
                                ?.let { moved = true; log.add('*', "Radio switched to $it") }
                        }
                        if (link.connectionState.value != LinkState.Connected) link.connect(address)
                    },
                    restore = {
                        if (moved && tuner.beforeLink) link.close()
                        val problem = tuner.back()
                        if (problem != null) log.add('*', problem) else if (moved) log.add('*', "Radio put back where it was")
                    })?.invokeOnCompletion { releaseRadio(c) }
            }
        }
    }
}
