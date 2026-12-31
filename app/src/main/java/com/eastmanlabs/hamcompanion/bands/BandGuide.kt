package com.eastmanlabs.hamcompanion.bands

import android.content.Context
import androidx.core.content.edit
import java.util.Locale

/** US license classes, least first. [code] is the FCC's letter. */
enum class OpClass(val code: String, val label: String) {
    Technician("T", "Technician"), General("G", "General"), Advanced("A", "Advanced"), Extra("E", "Extra");
    companion object {
        /** "P" is Technician Plus, which has the same rights as Technician. */
        fun of(code: String?): OpClass? = entries.firstOrNull { it.code == code } ?: Technician.takeIf { code == "P" }
    }
}

enum class Use(val label: String) { Cw("CW"), Data("data"), Voice("voice"), Image("image") }

/** One piece of a band where the same things are allowed, in MHz. */
data class Piece(val from: Double, val to: Double, val uses: Set<Use>)

/** An amateur band. [note] is what else to know about it. */
data class HamBand(val name: String, val from: Double, val to: Double, val note: String? = null)

private typealias Spans = List<ClosedFloatingPointRange<Double>>

val HAM_BANDS = listOf(
    HamBand("2200 m", 0.1357, 0.1378, "1 W EIRP at most. Tell the Utilities Technology Council before you start."),
    HamBand("630 m", 0.472, 0.479, "5 W EIRP at most. Tell the Utilities Technology Council before you start."),
    HamBand("160 m", 1.8, 2.0),
    HamBand("80 m", 3.5, 4.0),
    HamBand("60 m", 5.3305, 5.4065, "Four channels, up to 100 W ERP, and 5.3515–5.3665 MHz, up to 9.15 W ERP. Signals up to 2.8 kHz wide. For voice, set the radio 1.5 kHz below the channel's center: 5.3305, 5.3465, 5.3715 or 5.4035 MHz, USB."),
    HamBand("40 m", 7.0, 7.3, "Alaska, Hawaii and the Pacific have voice from 7.075 to 7.1 MHz too."),
    HamBand("30 m", 10.1, 10.15, "200 W at most."),
    HamBand("20 m", 14.0, 14.35),
    HamBand("17 m", 18.068, 18.168),
    HamBand("15 m", 21.0, 21.45),
    HamBand("12 m", 24.89, 24.99),
    HamBand("10 m", 28.0, 29.7, "FM as used on repeaters only above 29 MHz."),
    HamBand("6 m", 50.0, 54.0),
    HamBand("2 m", 144.0, 148.0),
    HamBand("1.25 m", 219.0, 225.0, "219–220 MHz is only for fixed stations that pass digital messages, after notice."),
    HamBand("70 cm", 420.0, 450.0, "Not 420–430 MHz near Canada (north of Line A). 50 W at most near some military bases."),
    HamBand("33 cm", 902.0, 928.0, "Parts are closed in Colorado, Wyoming, Texas and New Mexico."),
    HamBand("23 cm", 1240.0, 1300.0),
)

// 47 CFR 97.301, for ITU Region 2: where each class may transmit. As amended January 2026.
private val VHF_UP = listOf(50.0..54.0, 144.0..148.0, 219.0..220.0, 222.0..225.0, 420.0..450.0, 902.0..928.0, 1240.0..1300.0)
private val SIXTY = listOf(5.3305..5.3335, 5.3465..5.3495, 5.3515..5.3665, 5.3715..5.3745, 5.4035..5.4065)
private val ALL_HF = listOf(0.1357..0.1378, 0.472..0.479, 1.8..2.0, 10.1..10.15, 18.068..18.168, 24.89..24.99, 28.0..29.7) + SIXTY
private val TECH_CW = listOf(3.525..3.6, 7.025..7.125, 21.025..21.2)
private val ALLOWED: Map<OpClass, Spans> = mapOf(
    OpClass.Technician to TECH_CW + listOf(28.0..28.5) + VHF_UP,
    OpClass.General to ALL_HF + VHF_UP + listOf(3.525..3.6, 3.8..4.0, 7.025..7.125, 7.175..7.3, 14.025..14.15, 14.225..14.35, 21.025..21.2, 21.275..21.45),
    OpClass.Advanced to ALL_HF + VHF_UP + listOf(3.525..3.6, 3.7..4.0, 7.025..7.3, 14.025..14.15, 14.175..14.35, 21.025..21.2, 21.225..21.45),
    OpClass.Extra to ALL_HF + VHF_UP + listOf(3.5..4.0, 7.0..7.3, 14.0..14.35, 21.0..21.45),
)

// 47 CFR 97.305: what may be sent where. Morse code goes everywhere but 219 MHz.
private val BOTH: Spans = listOf(0.1357..0.1378, 0.472..0.479, 1.8..2.0, 50.1..54.0, 144.1..148.0, 222.0..225.0, 420.0..450.0, 902.0..928.0, 1240.0..1300.0)
private val DATA: Spans = BOTH + SIXTY + listOf(3.5..3.6, 7.0..7.125, 10.1..10.15, 14.0..14.15, 18.068..18.11, 21.0..21.2, 24.89..24.93, 28.0..28.3, 219.0..220.0)
private val IMAGE: Spans = BOTH + listOf(3.6..4.0, 7.125..7.3, 14.15..14.35, 18.11..18.168, 21.2..21.45, 24.93..24.99, 28.3..29.7)
private val VOICE: Spans = IMAGE + SIXTY

private fun Spans.cover(mhz: Double) = any { mhz in it }

/** What [c] may send on [mhz]; empty when they may not transmit there. */
fun allowed(mhz: Double, c: OpClass): Set<Use> {
    if (!ALLOWED.getValue(c).cover(mhz)) return emptySet()
    // 97.307(f)(9) and (10): Technicians have only Morse code on 80, 40 and 15 m, and Morse code and SSB voice on 10 m from 28.3.
    if (c == OpClass.Technician && TECH_CW.cover(mhz)) return setOf(Use.Cw)
    val tenVoice = c == OpClass.Technician && mhz in 28.3..28.5
    return buildSet {
        if (mhz !in 219.0..220.0) add(Use.Cw)
        if (DATA.cover(mhz)) add(Use.Data)
        if (VOICE.cover(mhz)) add(Use.Voice)
        if (IMAGE.cover(mhz) && !tenVoice) add(Use.Image)
    }
}

/** [b] cut wherever what [c] may do changes. Pieces where they may not transmit are there too, with no uses. */
fun pieces(b: HamBand, c: OpClass): List<Piece> {
    val cuts = (listOf(b.from, b.to, 28.3) + (ALLOWED.getValue(c) + DATA + VOICE).flatMap { listOf(it.start, it.endInclusive) }).filter { it in b.from..b.to }.distinct().sorted()
    return cuts.zipWithNext { x, y -> Piece(x, y, allowed((x + y) / 2, c)) }.fold(emptyList()) { l, p ->
        val last = l.lastOrNull(); if (last != null && last.uses == p.uses) l.dropLast(1) + last.copy(to = p.to) else l + p
    }
}

fun hamBand(mhz: Double): HamBand? = HAM_BANDS.firstOrNull { mhz in it.from..it.to }

/** The most power, where it's less than the usual 1,500 W and the band's note doesn't say it. */
fun powerNote(b: HamBand, c: OpClass): String? = if (c == OpClass.Technician && b.to < 30 && pieces(b, c).any { it.uses.isNotEmpty() }) "200 W at most." else null

fun usesText(u: Set<Use>): String = Use.entries.filter { it in u }.joinToString(", ") { it.label }

/** One line on a frequency for [c]: "20 m · General: CW, data". Null outside the ham bands. */
fun bandLine(mhz: Double, c: OpClass): String? {
    val b = hamBand(mhz) ?: return null; val u = allowed(mhz, c)
    if (u.isNotEmpty()) return "${b.name} · ${c.label}: ${usesText(u)}"
    val who = OpClass.entries.firstOrNull { allowed(mhz, it).isNotEmpty() } ?: return "${b.name} · not a frequency hams may use"
    return "${b.name} · outside ${c.label}. Needs ${who.label}" + if (who == OpClass.Extra) "" else " or higher"
}

/** Why [c] may not send voice on a channel's transmit frequency; null when they may, or it isn't a ham frequency. */
fun channelLimit(mhz: Double, c: OpClass): String? {
    hamBand(mhz) ?: return null
    return if (Use.Voice in allowed(mhz, c)) null else String.format(Locale.US, "Your %s license doesn't allow voice on %.4f MHz", c.label, mhz)
}

/** The class picked by the user, or else the one on their callsign's license. */
class LicensePrefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("bands", Context.MODE_PRIVATE)
    private fun read(k: String) = OpClass.of(p.getString(k, null))
    val current: OpClass? get() = read("picked") ?: read("found")
    val picked: Boolean get() = read("picked") != null
    fun pick(c: OpClass) = p.edit { putString("picked", c.code) }
    /** From the FCC list on the phone. Null, as for a new callsign, forgets an earlier one. */
    fun found(code: String?) = p.edit { putString("found", OpClass.of(code)?.code) }
}
