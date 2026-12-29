package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.Tone
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

fun toneLabel(t: Tone) = when (t) {
    is Tone.Ctcss -> "tone ${t.hz} Hz"
    is Tone.Dcs -> "tone DCS %03d".format(t.code)
    Tone.None -> "no tone"
}

/** The receive tone when it needs saying: it differs from the one to send, or the directory left it out. */
fun receiveToneLabel(s: Station): String? = when {
    s.rxTone != Tone.None -> "receive ${toneLabel(s.rxTone)}".takeIf { s.rxTone != s.txTone }
    s.source == "hearham" && s.mode == "FM" && s.txTone != Tone.None -> "receive tone not listed"
    else -> null
}

fun offsetLabel(s: Station): String {
    val d = BigDecimal(s.inputMhz - s.outputMhz).setScale(4, RoundingMode.HALF_UP)
    if (d.signum() == 0) return "simplex"
    val sign = if (d.signum() > 0) "+" else "−"
    val abs = d.abs()
    // Under 1 MHz reads better in kHz (600 kHz), the usual way hams say it.
    val amount = if (abs < BigDecimal.ONE) "${abs.movePointRight(3).stripTrailingZeros().toPlainString()} kHz"
        else "${abs.stripTrailingZeros().toPlainString()} MHz"
    return "offset $sign$amount"
}

fun freqLabel(mhz: Double): String {
    val value = String.format(Locale.US, "%.4f", mhz)
    return (if (value.endsWith("0")) value.dropLast(1) else value) + " MHz"
}

fun distanceLabel(miles: Double?, compass: String?) =
    if (miles == null) "—" else String.format(Locale.US, "%.1f mi %s", miles, compass.orEmpty()).trim()
