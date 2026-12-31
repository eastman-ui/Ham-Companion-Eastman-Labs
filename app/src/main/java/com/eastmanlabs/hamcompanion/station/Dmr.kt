package com.eastmanlabs.hamcompanion.station

import org.json.JSONObject
import java.io.InputStream
import java.time.LocalDate
import kotlin.math.abs

data class Talkgroup(val tg: Int, val slot: Int, val name: String)
/** [outputMhz] and [offsetMhz] are what the repeater's owner registered; null in lists saved by older versions. */
data class DmrRepeater(val colorCode: Int?, val network: String?, val talkgroups: List<Talkgroup>, val outputMhz: Double? = null, val offsetMhz: Double? = null)

/** One DMR channel's target: color code, timeslot, talkgroup. [guess] = the repeater has no published list (TG 9 local, slot 2). */
data class DmrTarget(val colorCode: Int, val slot: Int, val tg: Int, val name: String, val guess: Boolean)

/** RadioID repeater list (tools/dmr/build.py): repeater ID → color code, network, talkgroups, frequency and offset. */
fun parseDmrIndex(input: InputStream): Pair<LocalDate, Map<String, DmrRepeater>> {
    val root = JSONObject(input.reader().readText())
    val reps = root.getJSONObject("repeaters")
    val out = HashMap<String, DmrRepeater>(reps.length() * 2)
    for (id in reps.keys()) {
        val r = reps.getJSONObject(id); val t = r.getJSONArray("tgs")
        out[id] = DmrRepeater(r.optInt("cc", -1).takeIf { it in 0..15 }, r.optString("net").takeIf { it.isNotEmpty() && it != "null" },
            (0 until t.length()).map { t.getJSONArray(it).let { a -> Talkgroup(a.getInt(0), a.getInt(1), a.optString(2)) } },
            r.optDouble("f").takeIf { it > 0 }, r.optDouble("o").takeIf { !it.isNaN() })
    }
    return LocalDate.parse(root.getString("asOf")) to out
}

/** Talkgroup lists in memory, loaded with the station data (seed, then refresh). */
object DmrIndex {
    @Volatile var repeaters: Map<String, DmrRepeater> = emptyMap()
    @Volatile var asOf: LocalDate? = null
}

private val RADIO_ID = Regex("""RadioID (\d+)""")
private val HEARHAM_CC = Regex("""\bCC(\d{1,2})\b""")
private val TARGET = Regex("""^DMR · CC(\d{1,2}) · TS([12]) · TG (\d+) · ([^\n]*?)( \(guess\))?$""", RegexOption.MULTILINE)

/** HearHam's internet_node for a DMR repeater: its RadioID / BrandMeister repeater number. */
val Station.radioId: String? get() = notes?.let { RADIO_ID.find(it)?.groupValues?.get(1) }

/** The channel's DMR target, for a channel made by [dmrChannels]; null for anything else. */
fun dmrTarget(s: Station): DmrTarget? = s.notes?.let { TARGET.find(it) }?.destructured?.let { (cc, ts, tg, name, guess) ->
    DmrTarget(cc.toInt(), ts.toInt(), tg.toInt(), name, guess.isNotEmpty())
}

/** What a station's notes say about [t]; [dmrTarget] reads it back. */
fun dmrNote(t: DmrTarget) = "DMR · CC${t.colorCode} · TS${t.slot} · TG ${t.tg} · ${t.name}" + if (t.guess) " (guess)" else ""

/** A 2 m offset on a 70 cm repeater: about 200 in HearHam's list have one, and would transmit where nothing listens. */
val Station.hasOddOffset: Boolean get() = source == "hearham" && outputMhz in 420.0..450.0 && abs(abs(inputMhz - outputMhz) - 0.6) < 0.001

/**
 * [s] with the offset RadioID has for it, when its own is a 2 m one ([hasOddOffset]) and RadioID's [rpt] is on the same
 * frequency with an offset that makes sense for 70 cm. Null = nothing to correct it with.
 */
fun withRadioIdOffset(s: Station, rpt: DmrRepeater?): Station? {
    if (!s.hasOddOffset || rpt == null) return null
    val offset = rpt.offsetMhz ?: return null
    if (abs((rpt.outputMhz ?: return null) - s.outputMhz) > 0.0006 || abs(offset) !in 1.0..10.0) return null
    val input = Math.round((s.outputMhz + offset) * 1e6) / 1e6
    return if (input in 420.0..450.0) s.copy(inputMhz = input, notes = listOfNotNull(s.notes, "Offset from RadioID.net").joinToString("\n")) else null
}

/** One channel per talkgroup and slot of [s] (a DMR repeater). Without a published list: TG 9 local on slot 2, marked a guess. */
fun dmrChannels(s: Station, rpt: DmrRepeater? = s.radioId?.let { DmrIndex.repeaters[it] }): List<Station> {
    val cc = rpt?.colorCode ?: s.notes?.let { HEARHAM_CC.find(it) }?.groupValues?.get(1)?.toInt() ?: 1
    val targets = rpt?.talkgroups?.takeIf { it.isNotEmpty() }?.map { DmrTarget(cc, it.slot, it.tg, it.name.ifEmpty { "TG ${it.tg}" }, false) }
        ?: listOf(DmrTarget(cc, 2, 9, "Local", true))
    return targets.map { t ->
        s.copy(id = "${s.id}:tg${t.tg}:s${t.slot}",
            notes = listOfNotNull(dmrNote(t),
                rpt?.network?.let { "Network: $it" }, s.notes).joinToString("\n"))
    }
}

/** A few owners typed their email as the network; those are dropped.
 * RadioID's rptrs.json → the slim talkgroup file (see tools/dmr/build.py; keep the two in step). */
fun slimRadioId(rptrsJson: String, today: LocalDate = LocalDate.now()): String {
    val list = JSONObject(rptrsJson).getJSONArray("rptrs")
    val out = JSONObject()
    for (i in 0 until list.length()) {
        val r = list.getJSONObject(i)
        if (r.optString("identity_type") != "DMR" || r.optString("status").uppercase() !in setOf("ACTIVE", "ON-AIR")) continue
        val seen = HashSet<Pair<Int, Int>>(); val tgs = org.json.JSONArray()
        val raw = r.optJSONArray("talkgroups") ?: org.json.JSONArray()
        (0 until raw.length()).map { raw.getJSONObject(it) }
            .mapNotNull { t -> val tg = t.optInt("talkgroup"); val ts = t.optInt("timeslot"); if (tg > 0 && ts in 1..2) Triple(tg, ts, t.optString("description").trim().take(16)) else null }
            .sortedWith(compareBy({ it.second }, { it.first }))
            .forEach { (tg, ts, name) -> if (seen.add(tg to ts)) tgs.put(org.json.JSONArray().put(tg).put(ts).put(name)) }
        out.put(r.get("id").toString(), JSONObject().put("cc", r.opt("color_code") ?: JSONObject.NULL)
            .put("net", r.optString("ipsc_network").trim().take(24).takeIf { it.isNotEmpty() && '@' !in it } ?: JSONObject.NULL).put("tgs", tgs)
            .putOpt("f", r.optString("frequency").trim().toDoubleOrNull()?.takeIf { it.isFinite() })
            .putOpt("o", r.optString("offset").trim().toDoubleOrNull()?.takeIf { it.isFinite() }))
    }
    return JSONObject().put("asOf", today.toString()).put("repeaters", out).toString()
}
