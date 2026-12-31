package com.eastmanlabs.hamcompanion.radio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.eastmanlabs.hamcompanion.radio.rt950.RT_MEMORY
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Image
import com.eastmanlabs.hamcompanion.radio.rt950.rt950Snapshot
import com.eastmanlabs.hamcompanion.radio.ferrite.ferriteRecords
import com.eastmanlabs.hamcompanion.radio.ferrite.ferriteSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun String.unhex() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

fun RadioSnapshot.toJson(): String = if (model == RadioModel.Rt950 || model == RadioModel.Ferrite || model == RadioModel.Uv5rMini || model == RadioModel.Dm32) JSONObject()
    .put("version", 1).put("model", model.name).put("address", address).put("firmware", firmware).put("readAt", readAt)
    .put("image", (image ?: throw IOException("${model.label} snapshot without its records")).hex())
    .toString(1)
else JSONObject()
    .put("version", 1).put("address", address).put("firmware", firmware).put("startGroup", startGroup)
    .put("readAt", readAt).put("writable", writable).put("notes", JSONArray(notes))
    .put("txBands", JSONArray(txBands.map { JSONArray(listOf(it.lowMhz, it.highMhz)) }))
    .put("groups", JSONArray(groups.map { g ->
        JSONObject().put("index", g.index).put("name", g.name).put("channels", JSONArray(g.channels.map { (it as RfChannel).encode().hex() }))
    }))
    .toString(1)

/** Throws [IOException] if [s] isn't a complete snapshot with decodable channels. */
fun radioSnapshotFromJson(s: String): RadioSnapshot = try {
    val o = JSONObject(s)
    fun <T> JSONArray.list(f: (Int) -> T) = List(length()) { f(it) }
    if (o.optString("model") == RadioModel.Ferrite.name) {
        val probe = RadioSnapshot(o.getString("address"), o.getString("firmware"), emptyList(), 0, emptyList(), 0, true, emptyList(), RadioModel.Ferrite, o.getString("image").unhex())
        ferriteSnapshot(probe.address, ferriteRecords(probe), o.getLong("readAt"))
    } else if (o.optString("model") == RadioModel.Rt950.name) {
        val img = o.getString("image").unhex()
        if (img.size != RT_MEMORY + 128) throw IOException("RT-950 file has the wrong size")
        rt950Snapshot(o.getString("address"), Rt950Image(o.getString("firmware"), img.copyOf(RT_MEMORY), img.copyOfRange(RT_MEMORY, img.size)), o.getLong("readAt"))
    } else if (o.optString("model") == RadioModel.Uv5rMini.name) {
        val img = o.getString("image").unhex()
        if (img.size != com.eastmanlabs.hamcompanion.radio.uv5rmini.MINI_IMAGE) throw IOException("UV-5R Mini file has the wrong size")
        com.eastmanlabs.hamcompanion.radio.uv5rmini.miniSnapshot(o.getString("address"), o.getString("firmware"), img, o.getLong("readAt"))
    } else if (o.optString("model") == RadioModel.Dm32.name) {
        com.eastmanlabs.hamcompanion.radio.dm32.dm32Snapshot(o.getString("address"), o.getString("firmware"), com.eastmanlabs.hamcompanion.radio.dm32.Dm32Image.unpack(o.getString("image").unhex()), o.getLong("readAt"))
    } else RadioSnapshot(
        address = o.getString("address"), firmware = o.getString("firmware"),
        groups = o.getJSONArray("groups").list { i ->
            val g = o.getJSONArray("groups").getJSONObject(i)
            RadioGroup(g.getInt("index"), g.getString("name"), g.getJSONArray("channels").list { c ->
                decodeRfChannel(g.getJSONArray("channels").getString(c).unhex()) ?: throw IOException("Bad channel in file")
            })
        },
        startGroup = o.getInt("startGroup"),
        txBands = o.getJSONArray("txBands").list { o.getJSONArray("txBands").getJSONArray(it).let { b -> TxBand(b.getInt(0), b.getInt(1)) } },
        readAt = o.getLong("readAt"), writable = o.getBoolean("writable"),
        notes = o.getJSONArray("notes").list { o.getJSONArray("notes").getString(it) },
    )
} catch (e: org.json.JSONException) {
    throw IOException("Not a readable radio file", e)
}

/** Latest read and backups, under [dir] (filesDir/radio). */
class RadioFiles(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    private fun latest(model: RadioModel) = File(dir, when (model) {
        RadioModel.UvPro -> "latest.json"
        RadioModel.Uv5rMini -> "latest-uv5rmini.json"
        RadioModel.Dm32 -> "latest-dm32.json"
        else -> "latest-rt950.json"
    })
    private val backupDir get() = File(dir, "backups")

    private fun pendingRead(model: RadioModel) = File(dir, latest(model).name + ".needs-read")
    fun needsRead(model: RadioModel) = pendingRead(model).exists()
    fun markNeedsRead(model: RadioModel) = writeAtomically(pendingRead(model), "Read the radio again.")
    fun clearNeedsRead(model: RadioModel) { pendingRead(model).delete() }

    fun saveSnapshot(s: RadioSnapshot) {
        writeAtomically(latest(s.model), s.toJson())
        clearNeedsRead(s.model)
    }

    /** Puts one group as just seen on the UV-Pro at [address] into its last read. Not a full read, so a needs-read mark stays. */
    fun updateGroup(address: String, group: Int, channels: List<RfChannel>) {
        val s = loadSnapshot(RadioModel.UvPro)?.takeIf { it.address == address && it.groups.any { g -> g.index == group && g.channels.size == channels.size } } ?: return
        writeAtomically(latest(RadioModel.UvPro), s.copy(groups = s.groups.map { if (it.index == group) it.copy(channels = channels) else it }).toJson())
    }

    fun loadSnapshot(model: RadioModel = RadioModel.UvPro): RadioSnapshot? = latest(model).takeIf { it.exists() }?.let { runCatching { radioSnapshotFromJson(it.readText()) }.getOrNull() }

    /** Writes a backup and reads it back; throws unless it decodes to exactly [s]. */
    fun saveBackup(s: RadioSnapshot): File {
        // Millis in the name keep backups unique and sortable newest-first by name.
        var t = now()
        fun at(ms: Long) = File(backupDir, "backup-" + SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(ms)) + ".json")
        while (at(t).exists()) t++ // never overwrite an earlier backup
        val f = at(t)
        try {
            writeAtomically(f, s.toJson())
            if (loadBackup(f) != s) throw IOException("mismatch")
        } catch (e: Exception) {
            throw IOException("Backup didn't save: ${e.message}", e)
        }
        return f
    }

    fun backups(): List<File> = backupDir.listFiles { f -> f.name.startsWith("backup-") && f.name.endsWith(".json") }
        .orEmpty().sortedByDescending { it.name }

    fun loadBackup(f: File): RadioSnapshot = radioSnapshotFromJson(f.readText())

    /** The RT-950's raw memory (64 KB + APRS block) for a .bin copy; null for a UV-Pro backup. */
    fun binCopy(f: File): ByteArray? = loadBackup(f).image

    /** The user's own channel presets. */
    val presets get() = File(dir, "presets.json")
}

internal fun writeAtomically(f: File, text: String) {
    f.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Can't create ${it.name}") }
    val tmp = File(f.parentFile, f.name + ".tmp")
    tmp.writeText(text)
    // Not File.renameTo: on Windows, where the tests also run, it won't replace an existing file.
    try { Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
    catch (e: IOException) { tmp.delete(); throw IOException("Can't save ${f.name}", e) }
}
