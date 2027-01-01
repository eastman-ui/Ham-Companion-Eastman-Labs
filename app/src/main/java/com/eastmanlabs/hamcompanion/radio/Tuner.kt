package com.eastmanlabs.hamcompanion.radio

/**
 * Puts a radio on a frequency for a packet session and back where it was afterwards. Never transmits. One is kept per session: it
 * remembers where the radio was before the first move.
 */
interface Tuner {
    /** True for a radio that is tuned before its packet link is opened, because tuning uses another link. */
    val beforeLink: Boolean get() = false
    /** What tuning does to this radio, for the person about to do it. */
    val how: String
    /** The frequency the radio sends packets on, in MHz, or null if it can't be read. */
    suspend fun mhz(): Double?
    /** What [go] would do. Changes nothing. [saved]: the last full read of the radio. */
    suspend fun plan(hz: Long, saved: RadioSnapshot?): TunePlan
    /** Carries out [plan] and checks the radio really is there. Says where it was put, or null if nothing moved. Throws [RadioError] if it isn't confirmed. */
    suspend fun go(plan: TunePlan, learned: (Int, List<RfChannel>) -> Unit = { _, _ -> }, trace: (String) -> Unit = {}): String?
    /** Puts the radio back, if [go] moved it. Null when fine, else what went wrong. */
    suspend fun back(): String?
}

/** The UV-Pro: picks a saved channel, or adds one. */
class UvProTuner(private val link: RadioLink, private val rxMhz: suspend () -> Double?) : Tuner {
    @Volatile private var spot: RadioSpot? = null
    override val how get() = "Switches the radio to a saved channel with this frequency, with dual watch and scan off. Closing the terminal puts it all back."
    override suspend fun mhz() = rxMhz()
    override suspend fun plan(hz: Long, saved: RadioSnapshot?) = link.planTune(hz, saved)
    override suspend fun go(plan: TunePlan, learned: (Int, List<RfChannel>) -> Unit, trace: (String) -> Unit): String? {
        val was = link.applyTune(plan, learned, trace) ?: return null
        spot = spot?.movedTo(was) ?: was // going back means the first place, not the last
        return was.at
    }
    override suspend fun back(): String? { val s = spot ?: return null; spot = null; return link.restoreSpot(s) }
}

/** Why the app won't put a radio on [hz] for packets, or null. */
internal fun packetBandProblem(hz: Long, stepHz: Long, radio: String): String? = when {
    hz !in 144_100_000..148_000_000 && hz !in 420_000_000..450_000_000 -> "${"%.3f".format(java.util.Locale.US, hz / 1e6)} MHz isn't in a ham band where the $radio can send packets."
    hz % stepHz != 0L -> "The $radio can only use frequencies in steps of ${if (stepHz % 1000 == 0L) "${stepHz / 1000}" else "${stepHz / 1000.0}"} kHz for packets."
    else -> null
}
