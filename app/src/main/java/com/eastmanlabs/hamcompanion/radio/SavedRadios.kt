package com.eastmanlabs.hamcompanion.radio

import android.content.Context
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

const val RADIO_NAME_MAX = 24

/** A radio the user has, by their own name for it. [address] is its Bluetooth address, null until the app has found it once. */
data class SavedRadio(val id: Int, val model: RadioModel, val name: String, val address: String? = null)

/**
 * The user's radios, which can include several of one kind, and the one in use. The rest of the app reads the one in use from
 * [ListenPrefs] (its model and address), so only this class changes those.
 */
class SavedRadios(context: Context) {
    private val app = context.applicationContext
    private val p = app.getSharedPreferences("radios", Context.MODE_PRIVATE)
    private val listen = ListenPrefs(app)

    fun all(): List<SavedRadio> = p.getString("list", null)?.let { runCatching { radiosFrom(it) }.getOrNull() } ?: chosenBefore()

    val current: SavedRadio? get() = all().firstOrNull { it.id == p.getInt("current", -1) }

    /** What to call the radio in use. */
    val currentName: String get() = current?.name ?: listen.radioModel.label

    fun nameOf(address: String): String? = all().firstOrNull { it.address == address }?.name

    /** [wanted], with a number behind it if another radio already has that name. */
    fun freeName(wanted: String): String {
        val used = all().map { it.name.lowercase() }
        return (1..99).map { if (it == 1) wanted else "$wanted $it" }.first { it.lowercase() !in used || it.endsWith(" 99") }
    }

    /** Adds a radio and starts using it. The app finds it the first time it connects. */
    fun add(model: RadioModel, name: String): SavedRadio {
        val list = all()
        val r = SavedRadio((list.maxOfOrNull { it.id } ?: 0) + 1, model, name.trim().take(RADIO_NAME_MAX).ifEmpty { freeName(model.label) })
        save(list + r, r)
        return r
    }

    fun select(id: Int) { val list = all(); list.firstOrNull { it.id == id }?.let { save(list, it) } }

    fun rename(id: Int, name: String) {
        val n = name.trim().take(RADIO_NAME_MAX).ifEmpty { return }
        write(all().map { if (it.id == id) it.copy(name = n) else it }, p.getInt("current", -1))
    }

    /** Takes a radio off the list. If it was in use, none is until the user picks one: APRS must not move to another radio by itself. */
    fun forget(id: Int) {
        val was = current
        val left = all().filterNot { it.id == id }
        if (was?.id == id) save(left, null) else write(left, was?.id ?: -1)
    }

    /** The user picked the device at [address] as the radio in use. If it is another saved radio, that one is used instead. */
    fun found(address: String) {
        val model = listen.radioModel
        val cur = current ?: add(model, freeName(model.label))
        val list = all()
        val known = list.firstOrNull { it.address == address && it.model == cur.model && it.id != cur.id }
        if (known != null) save(list, known) else cur.copy(address = address).let { r -> save(list.map { if (it.id == r.id) r else it }, r) }
    }

    private fun save(list: List<SavedRadio>, use: SavedRadio?) {
        p.edit { putString("list", radiosJson(list)); putInt("current", use?.id ?: -1) }
        listen.useRadio(use?.model ?: RadioModel.UvPro, use?.address)
        _version.value++
    }

    private fun write(list: List<SavedRadio>, current: Int) {
        p.edit { putString("list", radiosJson(list)); putInt("current", current) }
        _version.value++
    }

    /** The one radio of each kind that app versions without names remembered. */
    private fun chosenBefore(): List<SavedRadio> {
        val picked = listen.radioModel.takeIf { listen.radioModelPicked }
        val list = listOf(RadioModel.UvPro to listen.radioAddress, RadioModel.Rt950 to listen.rt950Address, RadioModel.Uv5rMini to listen.miniAddress)
            .filter { (m, a) -> a != null || m == picked }
            .mapIndexed { i, (m, a) -> SavedRadio(i + 1, m, m.label, a) }
        if (list.isNotEmpty()) p.edit { putString("list", radiosJson(list)); putInt("current", list.firstOrNull { it.model == listen.radioModel }?.id ?: -1) }
        return list
    }

    companion object {
        private val _version = MutableStateFlow(0)
        /** Goes up whenever a radio is added, named, picked or forgotten. */
        val version: StateFlow<Int> = _version.asStateFlow()
    }
}

private fun radiosJson(list: List<SavedRadio>) = JSONArray(list.map {
    JSONObject().put("id", it.id).put("model", it.model.name).put("name", it.name).putOpt("address", it.address)
}).toString()

private fun radiosFrom(text: String): List<SavedRadio> = JSONArray(text).let { a ->
    List(a.length()) { a.getJSONObject(it) }.map {
        SavedRadio(it.getInt("id"), RadioModel.valueOf(it.getString("model")), it.getString("name"), if (it.has("address")) it.getString("address") else null)
    }
}
