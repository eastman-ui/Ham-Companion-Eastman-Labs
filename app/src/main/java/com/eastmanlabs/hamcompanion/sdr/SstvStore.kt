package com.eastmanlabs.hamcompanion.sdr

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** A picture kept on the phone. Its file name holds what is known about it: when, where and what kind. */
data class SavedPicture(val file: File, val at: Long, val hz: Long, val label: String) {
    companion object {
        /** Null for a file that isn't one of these. */
        fun of(f: File): SavedPicture? {
            val p = f.name.removeSuffix(".png").split('_').takeIf { f.name.endsWith(".png") && it.size == 3 } ?: return null
            return SavedPicture(f, p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2].replace('-', ' '))
        }
    }
}

/** The pictures heard, newest first. The oldest go when there are more than [most]. */
@Stable
class SstvStore internal constructor(private val dir: File, private val most: Int = 100, private val run: (() -> Unit) -> Unit) {
    var list by mutableStateOf(emptyList<SavedPicture>()); private set
    var problem by mutableStateOf<String?>(null); private set
    init { run(::load) }

    private fun load() { list = dir.listFiles().orEmpty().mapNotNull(SavedPicture::of).sortedByDescending { it.at } }

    /** Leaves out the part that never came in. */
    internal fun add(p: SstvPicture, hz: Long, at: Long = System.currentTimeMillis()) = run {
        try {
            dir.mkdirs(); val file = File(dir, "${at}_${hz}_${p.label.replace(' ', '-')}.png"); val part = File(dir, "part")
            val b = Bitmap.createBitmap(p.pixels, 0, p.width, p.width, p.rows, Bitmap.Config.ARGB_8888)
            part.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; b.recycle()
            if (!part.renameTo(file)) throw IOException("rename")
            load(); list.drop(most).forEach { it.file.delete() }; list = list.take(most); problem = null
        } catch (_: IOException) { problem = "The last picture couldn't be kept. Is the phone's storage full?" }
    }
    fun delete(p: SavedPicture) = run { p.file.delete(); load() }

    companion object {
        @Volatile private var one: SstvStore? = null
        fun of(ctx: Context): SstvStore = one ?: synchronized(this) {
            one ?: Executors.newSingleThreadExecutor().let { e -> SstvStore(File(ctx.applicationContext.filesDir, "sstv")) { w -> e.execute(w) } }.also { one = it }
        }
    }
}

/** Copies a picture to the phone's own Pictures, where the gallery shows it. */
internal fun SavedPicture.toGallery(ctx: Context) {
    val r = ctx.contentResolver
    val at = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "SSTV ${file.name}"); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Ham Companion")
    }) ?: throw IOException("no place for it")
    try { (r.openOutputStream(at) ?: throw IOException("can't write")).use { o -> file.inputStream().use { it.copyTo(o) } } }
    catch (e: IOException) { r.delete(at, null, null); throw e }
}

internal fun SavedPicture.bitmap(): Bitmap? = BitmapFactory.decodeFile(file.path)
