package com.eastmanlabs.hamcompanion.export

import com.eastmanlabs.hamcompanion.staging.savedReceiveOnly
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX
import com.eastmanlabs.hamcompanion.station.gmrsLowerPower
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import com.eastmanlabs.hamcompanion.station.isAmateur
import com.eastmanlabs.hamcompanion.station.nameClashes
import com.eastmanlabs.hamcompanion.station.uvProProblems
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class Channel(val name: String, val station: Station)

sealed interface ExportResult {
    data class Ok(val csv: String) : ExportResult
    data class Refused(val reasons: List<String>) : ExportResult
}

const val UV_PRO_GROUP_MAX = 30

// Copied verbatim from a BTECH-app export that has been imported successfully.
private const val UV_PRO_HEADER = """title,tx_freq,rx_freq,tx_sub_audio(CTCSS=freq/DCS=number),rx_sub_audio(CTCSS=freq/DCS=number),tx_power(H/M/L),bandwidth(12500/25000),"scan(0=OFF, 1=ON)","talk around(0=OFF, 1=ON)","pre_de_emph_bypass(0=OFF, 1=ON)","sign(0=OFF, 1=ON)","tx_dis(0=OFF, 1=ON)","mute(0=OFF, 1=ON)","rx_modulation(0=FM, 1=AM)","tx_modulation(0=FM, 1=AM)""""

private fun hz(mhz: Double) = (mhz * 1_000_000).roundToLong()

/** CTCSS in hundredths of Hz; DCS as its code number (unverified on hardware); none = 0. */
private fun uvProTone(t: Tone) = when (t) {
    is Tone.Ctcss -> (t.hz * 100).roundToInt().toString()
    is Tone.Dcs -> t.code.toString()
    Tone.None -> "0"
}

private fun bandwidth(s: Station) = if (s.notes?.contains("narrow", ignoreCase = true) == true) "12500" else "25000"

// RX tone is always none: directory "decode" tones are often just copies of the TX tone, and a wrong one silences the channel.
fun uvProCsv(channels: List<Channel>): ExportResult {
    val reasons = buildList {
        if (channels.isEmpty()) add("Nothing to export")
        if (channels.size > UV_PRO_GROUP_MAX) add("$UV_PRO_GROUP_MAX channels max per group (you have ${channels.size})")
        channels.filter { it.name.length > UV_PRO_NAME_MAX }.forEach { add("${it.name}: name over $UV_PRO_NAME_MAX characters") }
        channels.filter { it.name.isBlank() || it.name.any { c -> c == ',' || c == '"' } }.forEach { add("${it.name}: name can't be blank or contain , or \"") }
        nameClashes(channels.map { it.name }).forEach { add("$it: name used more than once") }
        channels.forEach { c -> uvProProblems(c.station).forEach { add("${c.name}: $it") } }
    }
    if (reasons.isNotEmpty()) return ExportResult.Refused(reasons)
    val rows = channels.map { (name, s) ->
        listOf(name, hz(s.inputMhz), hz(s.outputMhz), uvProTone(s.txTone), "0", if (s.gmrsLowerPower) "M" else "H", bandwidth(s),
            1, 0, 0, 0, if (s.gmrsTransmit || isAmateur(s.inputMhz) && !s.savedReceiveOnly) 0 else 1, 0, 0, 0).joinToString(",") // tx_dis: ham, and GMRS when turned on
    }
    return ExportResult.Ok((listOf(UV_PRO_HEADER) + rows).joinToString("\r\n", postfix = "\r\n"))
}
