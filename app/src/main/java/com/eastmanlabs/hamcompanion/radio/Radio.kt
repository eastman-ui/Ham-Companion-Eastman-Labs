package com.eastmanlabs.hamcompanion.radio

import android.content.Context
import kotlinx.coroutines.flow.first

/** One BLE link for the whole app: the APRS service and the Radio tab share it. */
object Radio {
    /** Non-null ("reading radio", "writing radio") while channel programming owns the link; APRS radio listening pauses. */
    val busy = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Battery and Bluetooth signal while connected and the app is on screen; null otherwise. */
    val health = kotlinx.coroutines.flow.MutableStateFlow<RadioHealth?>(null)
    /** True while the Radio page keeps the UV-Pro connected to see whether it's still on. */
    @Volatile var watching = false
    @Volatile private var instance: UvProLink? = null
    fun link(context: Context): UvProLink =
        instance ?: synchronized(this) { instance ?: UvProLink(context.applicationContext).also { instance = it } }

    @Volatile private var hybrid: com.eastmanlabs.hamcompanion.radio.ferrite.FerriteHybridLink? = null
    private fun hybrid(context: Context) = hybrid ?: synchronized(this) {
        hybrid ?: run {
            val app = context.applicationContext
            com.eastmanlabs.hamcompanion.radio.ferrite.FerriteHybridLink({ a -> com.eastmanlabs.hamcompanion.radio.rt950.Rt950Link(app, a, unlock = false) }, busy,
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
                restore = com.eastmanlabs.hamcompanion.radio.ferrite.Rt950Prefs(app).aprsRestore)
        }.also { hybrid = it }
    }

    @Volatile private var hrlTnc: com.eastmanlabs.hamcompanion.radio.uv5rmini.HrlTncLink? = null
    private fun hrlTnc(context: Context) = hrlTnc ?: synchronized(this) {
        hrlTnc ?: run {
            val app = context.applicationContext
            com.eastmanlabs.hamcompanion.radio.uv5rmini.HrlTncLink({ com.eastmanlabs.hamcompanion.radio.uv5rmini.HrlTncPort(app) }, busy,
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
                remote = {
                    val a = com.eastmanlabs.hamcompanion.aprs.ListenPrefs(app).miniAddress ?: throw RadioError(com.eastmanlabs.hamcompanion.radio.uv5rmini.HRL_NOT_READ)
                    com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniLink(app, a).also { it.connect() }
                })
        }.also { hrlTnc = it }
    }

    /** The radio APRS (and Winlink over radio) uses: the one picked on the Radio tab. */
    fun aprsLink(context: Context): RadioLink = when (com.eastmanlabs.hamcompanion.aprs.ListenPrefs(context).radioModel) {
        RadioModel.Rt950 -> hybrid(context)
        RadioModel.Uv5rMini -> hrlTnc(context)
        else -> link(context)
    }

    /** Bluetooth address of [aprsLink]'s radio, or null if not chosen yet. */
    fun aprsAddress(context: Context): String? = com.eastmanlabs.hamcompanion.aprs.ListenPrefs(context).let {
        when (it.radioModel) {
            RadioModel.Rt950 -> it.rt950Address
            RadioModel.Uv5rMini -> com.eastmanlabs.hamcompanion.radio.uv5rmini.HRL_TNC_NAME // found by name, so there's nothing to choose
            RadioModel.Dm32 -> null // on a cable, and the app can't use it for packets
            else -> it.radioAddress
        }
    }

    /** Closes every APRS radio link (only when nothing is programming the radio). */
    fun closeAprs(context: Context) { link(context).close(); hybrid?.close(); hrlTnc?.close() }

    /** Call after another radio is picked: an open link may still be to the old one, even when both are the same kind. */
    fun switched(context: Context) {
        com.eastmanlabs.hamcompanion.radio.rt950.Rt950Health.last.value = null
        com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniHealth.last.value = null
        com.eastmanlabs.hamcompanion.radio.ferrite.FerriteSlots.last.value = emptyList()
        if (busy.value == null) closeAprs(context)
    }

    /** The RT-950's own waiting messages, while the app holds it for APRS. */
    val waitingMessages = object : com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessages {
        override suspend fun waitingMessages() = hybrid?.waitingMessages().orEmpty()
        override suspend fun stopMessages(list: List<com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessage>) { hybrid?.stopMessages(list) }
    }

    /** Drops the RT-950 APRS link and waits, so JS8 can open its own connection. */
    suspend fun releaseAprsForJs8() { hybrid?.closeAndWait() }
}

/** Runs [block] once no read/write owns the radio, so APRS never connects or closes the link mid-write. */
suspend fun <T> whenRadioIdle(busy: kotlinx.coroutines.flow.StateFlow<String?> = Radio.busy, block: suspend () -> T): T {
    busy.first { it == null }
    return block()
}
