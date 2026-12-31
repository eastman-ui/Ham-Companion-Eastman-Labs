// Where RadioFoundry points at its talkgroups is from its specifications (https://github.com/RadioFoundry/RadioFoundry), MIT. See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot

/** The radio's two VFOs, laid out like channels. */
internal const val OPEN_VFOS = 0x7590
/** Its lists of talkgroups to hear: a byte for each (0 or FF = none, else how many it has plus 1), then, from 0x80 on, a name and 32 places each. */
internal const val OPEN_LISTS = 0xAD620
internal const val OPEN_LISTS_MAX = 76
internal const val OPEN_LIST = 80
internal const val OPEN_LISTS_SIZE = 0x80 + OPEN_LISTS_MAX * OPEN_LIST

/** A talkgroup or person at place [n] in the radio's list. [number] is null for "everyone". [usedBy]: the channels, VFOs and receive lists that point at it. */
class Dm32Talkgroup internal constructor(val n: Int, internal val record: ByteArray, val name: String, val number: Int?, val person: Boolean, val usedBy: List<String>) {
    val what: String get() = when { number == null -> "All call"; person -> "ID $number"; else -> "TG $number" }
}

/** Changes the talkgroup list of a radio that keeps one. */
interface TalkgroupWriter {
    /** Reads the radio: what it holds now, and its talkgroups. */
    suspend fun talkgroups(progress: (String) -> Unit): Pair<RadioSnapshot, List<Dm32Talkgroup>>
    /**
     * Deletes [gone] after reading the radio again and saving a backup. Stops before writing anything if one has changed or something points at it:
     * a talkgroup added in its place later would be called by mistake.
     */
    suspend fun deleteTalkgroups(gone: List<Dm32Talkgroup>, files: RadioFiles, progress: (String) -> Unit): Pair<RadioSnapshot, List<Dm32Talkgroup>>
}

/** What to send to blank [gone], once [now] shows they are still there and nothing uses them. */
internal fun talkgroupDeletes(now: List<Dm32Talkgroup>, gone: List<Dm32Talkgroup>): List<Pair<Int, ByteArray>> = gone.map { g ->
    val t = now.firstOrNull { it.n == g.n && it.record.contentEquals(g.record) } ?: throw RadioError("${g.name} isn't where it was in the radio's list. Open the list again. Nothing was written.")
    if (t.usedBy.isNotEmpty()) throw RadioError("${t.name} is used by ${t.usedBy.first()}. Nothing was written.")
    OPEN_CONTACTS + (t.n - 1) * OPEN_CONTACT to ByteArray(OPEN_CONTACT) { -1 }
}
