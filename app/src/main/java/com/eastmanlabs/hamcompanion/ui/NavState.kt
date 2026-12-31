package com.eastmanlabs.hamcompanion.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Radio
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector

enum class Tab(val label: String, val icon: ImageVector) {
    Map("Map", Icons.Filled.Map),
    Messages("Messages", Icons.AutoMirrored.Filled.Chat),
    Radio("Radio", Icons.Filled.Radio),
    Listen("Listen", Icons.Filled.Hearing),
    Log("Log", Icons.AutoMirrored.Filled.MenuBook),
}

/** The screens inside each tab. The first of a tab is where it starts. */
enum class Section(val tab: Tab, val label: String) {
    Map(Tab.Map, "Map"), Trip(Tab.Map, "Trip"),
    Aprs(Tab.Messages, "APRS"), Winlink(Tab.Messages, "Winlink"), Packet(Tab.Messages, "Packet"), Js8(Tab.Messages, "JS8"),
    Radio(Tab.Radio, "Radio"),
    Receiver(Tab.Listen, "Receiver"), Satellites(Tab.Listen, "Satellites"), Hf(Tab.Listen, "HF conditions"), Bands(Tab.Listen, "Bands"),
    Lookup(Tab.Log, "Lookup"), Contacts(Tab.Log, "Contacts"), Activate(Tab.Log, "Activate"), Nets(Tab.Log, "Nets"),
}

/** The sections to offer in [tab]. The packet terminal doesn't work with the RT-950. */
fun sectionsOf(tab: Tab, rt950: Boolean): List<Section> = Section.entries.filter { it.tab == tab && !(rt950 && it == Section.Packet) }

/** Which tab and section is open. Each tab reopens where it was left; [remember] keeps the last Messages section for the next start. */
class NavState(messages: Section = Section.Aprs, private val remember: (Section) -> Unit = {}) {
    var tab by mutableStateOf(Tab.Map); private set
    /** Settings are open on top of the tab. */
    var settings by mutableStateOf(false)
    /** The packet terminal is open on top of Messages. It is never reopened by itself, because it takes over the radio. */
    var packet by mutableStateOf(false)
    private val last = mutableStateMapOf(Tab.Messages to messages.takeIf { it.tab == Tab.Messages && it != Section.Packet }.let { it ?: Section.Aprs })

    fun section(rt950: Boolean): Section = sectionsOf(tab, rt950).let { l -> last[tab]?.takeIf { it in l } ?: l.first() }

    fun open(s: Section) {
        tab = s.tab; settings = false
        if (s == Section.Packet) { packet = true; return }
        last[s.tab] = s
        if (s.tab == Tab.Messages) remember(s)
    }

    /** Tapping Map while on a trip goes back to the map. */
    fun open(t: Tab) {
        if (t == Tab.Map && tab == t && !settings) last.remove(t)
        tab = t; settings = false
    }

    companion object {
        /** Survives turning the phone. */
        fun saver(remember: (Section) -> Unit) = Saver<NavState, ArrayList<String>>(
            save = { n -> ArrayList(listOf(n.tab.name, n.settings.toString(), n.packet.toString()) + n.last.values.map { it.name }) },
            restore = { l ->
                NavState(remember = remember).apply {
                    tab = Tab.valueOf(l[0]); settings = l[1].toBoolean(); packet = l[2].toBoolean()
                    l.drop(3).map(Section::valueOf).forEach { last[it.tab] = it }
                }
            },
        )
    }
}
