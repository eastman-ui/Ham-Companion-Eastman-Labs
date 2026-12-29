package com.eastmanlabs.hamcompanion.export

import com.eastmanlabs.hamcompanion.staging.savedReceiveOnly
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.bandOf
import com.eastmanlabs.hamcompanion.station.dmrTarget
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/*
 * qdmr "extensible codeplug" YAML for the RadioFoundry codeplug editor (DM-32UV on RadioFoundry firmware).
 * Fields per RadioFoundry docs/spec/qdmr-yaml.md (qdmr 0.15): contacts carry openGD77.timeSlotOverride None so a TS2
 * call isn't forced onto TS1; zones keep 80 channels; names 16 characters. P25 would go in each channel's
 * radioFoundry block later.
 */

private const val ZONE_MAX = 80
private const val GROUP_MAX = 32

private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
private fun mhz(v: Double) = BigDecimal(v).setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
private fun tone(t: Tone) = when (t) {
    is Tone.Ctcss -> "{ctcss: ${String.format(Locale.US, "%.1f", t.hz)}}"
    is Tone.Dcs -> "{dcs: ${t.code}}"
    Tone.None -> null
}
private fun inRange(m: Double) = m in 136.0..174.0 || m in 400.0..480.0

fun radioFoundryYaml(channels: List<Channel>, dmrId: Int?, callsign: String?): ExportResult {
    val reasons = buildList {
        if (channels.isEmpty()) add("Nothing to export")
        if (channels.any { dmrTarget(it.station) != null } && (dmrId == null || dmrId !in 1..16_776_415))
            add("Set your DMR ID (from radioid.net) before exporting DMR channels")
        channels.forEach { (name, s) ->
            if (name.isBlank() || name.length > DM32_NAME_MAX) add("$name: name must be 1–$DM32_NAME_MAX characters")
            if (!inRange(s.outputMhz) || !inRange(s.inputMhz)) add("$name: out of DM-32UV range (136–174, 400–480 MHz)")
            else if (dmrTarget(s) == null && s.mode.uppercase() !in setOf("FM", "PACKET")) add("$name: ${s.mode} isn't supported in this export")
        }
    }
    if (reasons.isNotEmpty()) return ExportResult.Refused(reasons)

    val contacts = LinkedHashMap<Int, Pair<String, String>>() // talkgroup → (id, name)
    val groups = LinkedHashMap<String, Pair<String, MutableList<String>>>() // "CALL TSn" → (id, contact ids)
    val rows = channels.mapIndexed { i, (name, s) ->
        val id = "ch${i + 1}"
        val rxOnly = s.kind == StationKind.Gmrs || bandOf(s.outputMhz) == Band.Gmrs || s.savedReceiveOnly // DM-32UV may not transmit on GMRS
        val common = "id: $id, name: ${q(name)}, rxFrequency: ${mhz(s.outputMhz)}, txFrequency: ${mhz(s.inputMhz)}, rxOnly: $rxOnly, power: High"
        dmrTarget(s)?.let { t ->
            val cont = contacts.getOrPut(t.tg) { "cont${contacts.size + 1}" to t.name }.first
            val g = groups.getOrPut("${s.callsign ?: name.substringBefore(' ')} TS${t.slot}") { "grp${groups.size + 1}" to mutableListOf() }
            if (cont !in g.second && g.second.size < GROUP_MAX) g.second += cont
            "  - dmr: {$common, colorCode: ${t.colorCode}, timeSlot: TS${t.slot}, contact: $cont, groupList: ${g.first}}"
        } ?: run {
            val narrow = s.notes?.contains("narrow", ignoreCase = true) == true
            val parts = listOfNotNull(common, "bandwidth: ${if (narrow) "Narrow" else "Wide"}",
                tone(s.txTone)?.let { "txTone: $it" }, "squelch: 1") // RX tone off on purpose, as in the CSV exports
            "  - fm: {${parts.joinToString(", ")}}"
        }
    }
    val out = StringBuilder("version: 0.15.1\n")
    if (dmrId != null) {
        out.append("settings:\n  defaultID: id1\nradioIDs:\n  - dmr: {id: id1, name: ${q((callsign ?: "ID $dmrId").take(8))}, number: $dmrId}\n")
    }
    if (contacts.isNotEmpty()) {
        out.append("contacts:\n")
        contacts.forEach { (tg, v) -> out.append("  - dmr: {id: ${v.first}, name: ${q(v.second.take(DM32_NAME_MAX))}, type: GroupCall, number: $tg, ring: false, openGD77: {timeSlotOverride: None}}\n") }
        out.append("groupLists:\n")
        groups.forEach { (name, v) -> out.append("  - {id: ${v.first}, name: ${q(name.take(DM32_NAME_MAX))}, contacts: [${v.second.joinToString(", ")}]}\n") }
    }
    out.append("channels:\n"); rows.forEach { out.append(it).append('\n') }
    out.append("zones:\n")
    val chunks = channels.indices.chunked(ZONE_MAX)
    chunks.forEachIndexed { z, ix ->
        val zname = if (chunks.size == 1) "Ham Companion" else "Ham Companion ${z + 1}"
        out.append("  - {id: zone${z + 1}, name: ${q(zname)}, A: [${ix.joinToString(", ") { "ch${it + 1}" }}]}\n")
    }
    return ExportResult.Ok(out.toString())
}
