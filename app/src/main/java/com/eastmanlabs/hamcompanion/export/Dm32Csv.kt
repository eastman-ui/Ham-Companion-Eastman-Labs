package com.eastmanlabs.hamcompanion.export

import com.eastmanlabs.hamcompanion.staging.savedReceiveOnly
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.bandOf
import java.util.Locale

const val DM32_NAME_MAX = 16

// Header and analog-row defaults copied verbatim from the DM-32UV official CPS export.
private const val DM32_HEADER = """No.,Channel Name,Channel Type,RX Frequency[MHz],TX Frequency[MHz],Power,Band Width,Scan List,TX Admit,Emergency System,Squelch Level,APRS Report Type,Forbid TX,APRS Receive,Forbid Talkaround,Auto Scan,Lone Work,Emergency Indicator,Emergency ACK,Analog APRS PTT Mode,Digital APRS PTT Mode,TX Contact,RX Group List,Color Code,Time Slot,Encryption,Encryption ID,APRS Report Channel,Direct Dual Mode,Private Confirm,Short Data Confirm,DMR ID,CTC/DCS Decode,CTC/DCS Encode,Scramble,RX Squelch Mode,Signaling Type,PTT ID,VOX Function,PTT ID Display"""
private val DM32_ANALOG_TEMPLATE = "1,L 2M-1 NI6BB,Analog,146.88000,146.28000,High,25KHz,None,Channel Idle,None,3,Off,0,0,0,0,0,0,0,0,0,None,None,0,Slot 1,0,None,1,0,0,0,Radio 1,None,88.5,None,Carrier/CTC,None,OFF,0,0".split(",")

private const val COL_NO = 0
private const val COL_NAME = 1
private const val COL_RX = 3
private const val COL_TX = 4
private const val COL_BW = 6
private const val COL_DECODE = 32
private const val COL_ENCODE = 33

private fun mhz(v: Double) = String.format(Locale.US, "%.5f", v)

/** "88.5"; DCS as D023N (unverified on the CPS); none = "None". */
private fun dm32Tone(t: Tone) = when (t) {
    is Tone.Ctcss -> String.format(Locale.US, "%.1f", t.hz)
    is Tone.Dcs -> "D%03dN".format(t.code)
    Tone.None -> "None"
}

private fun inDm32Range(m: Double) = m in 136.0..174.0 || m in 400.0..480.0

private fun dm32Problems(s: Station) = buildList {
    if (!inDm32Range(s.outputMhz) || !inDm32Range(s.inputMhz)) add("Out of DM-32UV range")
    if (!s.mode.equals("FM", ignoreCase = true)) add("Digital mode (${s.mode.uppercase()}) — analog only")
    if (s.kind == StationKind.Gmrs || bandOf(s.outputMhz) == Band.Gmrs) add("GMRS transmit not allowed on DM-32UV")
    if (s.savedReceiveOnly) add("Receive only — this export can't keep it from transmitting")
}

fun dm32Csv(channels: List<Channel>): ExportResult {
    val reasons = buildList {
        if (channels.isEmpty()) add("Nothing to export")
        channels.filter { it.name.isBlank() || it.name.length > DM32_NAME_MAX || it.name.any { c -> c == ',' || c == '"' } }
            .forEach { add("${it.name}: name must be 1–$DM32_NAME_MAX characters without , or \"") }
        channels.forEach { c -> dm32Problems(c.station).forEach { add("${c.name}: $it") } }
    }
    if (reasons.isNotEmpty()) return ExportResult.Refused(reasons)
    val rows = channels.mapIndexed { i, (name, s) ->
        DM32_ANALOG_TEMPLATE.toMutableList().apply {
            this[COL_NO] = (i + 1).toString()
            this[COL_NAME] = name
            this[COL_RX] = mhz(s.outputMhz)
            this[COL_TX] = mhz(s.inputMhz)
            this[COL_BW] = if (s.notes?.contains("narrow", ignoreCase = true) == true) "12.5KHz" else "25KHz"
            this[COL_DECODE] = "None" // RX tone off on purpose; see uvProCsv
            this[COL_ENCODE] = dm32Tone(s.txTone)
        }.joinToString(",")
    }
    return ExportResult.Ok((listOf(DM32_HEADER) + rows).joinToString("\r\n", postfix = "\r\n"))
}
