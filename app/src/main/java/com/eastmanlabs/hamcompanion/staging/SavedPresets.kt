package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.writeAtomically
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.defaultName
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate

const val PRESET_NAME_MAX = 30
private const val SAVED_SOURCE = "saved"
internal const val NOTE_NARROW = "Narrow FM" // the note every radio's withStation looks for
internal const val NOTE_KEPT_RX = "Receive only"

/** Saved from a radio channel that couldn't transmit; it must not start transmitting on another radio. */
val Station.savedReceiveOnly: Boolean get() = source == SAVED_SOURCE && notes?.contains(NOTE_KEPT_RX) == true

/** What [channelsToSave] kept, and why it left the others out ("NAME: reason"). */
data class ToSave(val channels: List<Channel>, val leftOut: List<String>)

/** Radio channels as ones any radio can take: name, frequencies, tones, FM width or AM, receive-only. Empty ones are skipped. */
fun channelsToSave(from: List<RadioChannel>): ToSave {
    val kept = mutableListOf<Channel>(); val leftOut = mutableListOf<String>()
    from.filterNot { it.isEmpty }.forEach { c ->
        val tx = savedTone(c.toneText); val rx = savedTone(c.rxToneText)
        val reason = when {
            c.rxHz <= 0 || c.txHz < 0 -> "unreadable frequency"
            c.sound == ChannelSound.Other -> "not an FM or AM channel"
            tx == null || rx == null -> "reversed DCS tone"
            else -> null
        }
        if (reason != null) { leftOut += "${c.nameText.ifEmpty { "Channel without a name" }}: $reason"; return@forEach }
        val notes = listOfNotNull(NOTE_NARROW.takeIf { c.sound == ChannelSound.NarrowFm }, NOTE_KEPT_RX.takeIf { c.txDisabled }).joinToString(" · ").ifEmpty { null }
        val s = savedStation("saved:${kept.size}", c.rxHz / 1e6, (if (c.txHz > 0) c.txHz else c.rxHz) / 1e6, tx!!, rx!!,
            if (c.sound == ChannelSound.Am) "AM" else "FM", notes)
        kept += Channel(c.nameText.ifEmpty { defaultName(s) }, s)
    }
    return ToSave(kept, leftOut)
}

internal fun savedStation(id: String, rx: Double, tx: Double, txTone: Tone, rxTone: Tone, mode: String, notes: String?) =
    Station(id, StationKind.Repeater, null, rx, tx, txTone, rxTone, mode, 0.0, 0.0, null, notes, SAVED_SOURCE, LocalDate.now())

/** Null for a reversed DCS code ("D023I"), which other radios can't be given yet. */
private fun savedTone(text: String): Tone? = if (text.endsWith("I")) null else parseTone(text)

private fun toneText(t: Tone) = when (t) {
    Tone.None -> ""
    is Tone.Ctcss -> t.hz.toString()
    is Tone.Dcs -> "D%03d".format(t.code)
}

/** The user's own presets, in one file. */
class SavedPresets(private val file: File) {
    /** Throws [IOException] when the file is there but can't be read. */
    fun load(): List<PresetSet> {
        if (!file.exists()) return emptyList()
        return try { presetsFromJson(JSONObject(file.readText())) } catch (e: JSONException) { throw IOException("The saved presets file can't be read", e) }
    }

    /** Adds the preset, replacing one with the same name (any case). */
    @Synchronized fun save(name: String, channels: List<Channel>, groups: List<PresetGroup> = emptyList()): List<PresetSet> {
        val old = load(); val at = old.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        val new = set(name, channels, groups)
        return write(if (at < 0) old + new else old.toMutableList().also { it[at] = new })
    }

    @Synchronized fun delete(name: String): List<PresetSet> = write(load().filterNot { it.name == name })

    private fun write(sets: List<PresetSet>): List<PresetSet> {
        writeAtomically(file, presetsJson(sets).toString(1))
        return load()
    }
}

/** Groups that don't add up to the channels are dropped: the channels still count. */
private fun set(name: String, channels: List<Channel>, groups: List<PresetGroup>): PresetSet {
    val kept = groups.takeIf { it.size > 1 && it.all { g -> g.count > 0 } && it.sumOf { g -> g.count } == channels.size }.orEmpty()
    val about = if (kept.isEmpty()) channels.take(4).joinToString { it.name } + if (channels.size > 4) "…" else ""
        else "${kept.size} groups: " + kept.take(4).joinToString { it.name } + if (kept.size > 4) "…" else ""
    return PresetSet(name, about, channels, kept)
}

internal fun presetsJson(sets: List<PresetSet>): JSONObject = JSONObject().put("version", 1).put("presets", JSONArray(sets.map { p ->
    JSONObject().put("name", p.name).put("channels", JSONArray(p.channels.map { (name, s) ->
        JSONObject().put("name", name).put("rx", s.outputMhz).put("tx", s.inputMhz).put("txTone", toneText(s.txTone))
            .put("rxTone", toneText(s.rxTone)).put("mode", s.mode).put("notes", s.notes.orEmpty())
    })).apply { if (p.groups.isNotEmpty()) put("groups", JSONArray(p.groups.map { JSONObject().put("name", it.name).put("count", it.count) })) }
}))

/** Throws JSONException or [IOException] when a preset can't be read. */
internal fun presetsFromJson(o: JSONObject): List<PresetSet> {
    fun tone(text: String) = parseTone(text) ?: throw IOException("The saved presets file can't be read")
    val sets = o.getJSONArray("presets")
    return List(sets.length()) { i ->
        val p = sets.getJSONObject(i); val name = p.getString("name"); val list = p.getJSONArray("channels")
        set(name, List(list.length()) { n ->
            val c = list.getJSONObject(n)
            Channel(c.getString("name"), savedStation("saved:$name:$n", c.getDouble("rx"), c.getDouble("tx"),
                tone(c.getString("txTone")), tone(c.getString("rxTone")), c.getString("mode"), c.optString("notes").ifEmpty { null }))
        }, p.optJSONArray("groups")?.let { g -> List(g.length()) { n -> g.getJSONObject(n).run { PresetGroup(getString("name"), getInt("count")) } } }.orEmpty())
    }
}
