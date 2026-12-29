package com.eastmanlabs.hamcompanion.aprs

private const val QUIET_MS = 10 * 60_000L

/** The listening rules, kept apart from the service so they can be tested. */
object ListenPolicy {
    fun shouldRunService(radioOn: Boolean, internetOn: Boolean, sdrOn: Boolean = false) = radioOn || internetOn || sdrOn

    /** Default: the internet feed pauses while the screen is off; the radio keeps listening. */
    fun internetActive(internetOn: Boolean, screenOn: Boolean, keepScreenOff: Boolean) = internetOn && (screenOn || keepScreenOff)

    /** Radio connected but nothing decoded for 10 minutes: probably not on 144.390. */
    fun radioQuiet(connected: Boolean, lastFrameAt: Long?, connectedAt: Long, now: Long) =
        connected && now - maxOf(lastFrameAt ?: connectedAt, connectedAt) > QUIET_MS
}
