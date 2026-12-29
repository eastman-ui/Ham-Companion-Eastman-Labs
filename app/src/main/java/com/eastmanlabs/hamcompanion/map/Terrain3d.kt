package com.eastmanlabs.hamcompanion.map

import android.annotation.SuppressLint
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.geo.Clearance
import com.eastmanlabs.hamcompanion.geo.GroundPath
import com.eastmanlabs.hamcompanion.geo.SightPath
import com.eastmanlabs.hamcompanion.geo.Terrain
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import kotlin.math.ceil

/** Never leaves the phone: WebView requests to this name are answered by [Terrain3dFiles]. */
internal const val TERRAIN_3D_HOST = "appassets.androidplatform.net"
private const val MAP_HOST = "tiles.openfreemap.org"
/** Hills are drawn this much taller than real, and the line with them, so what blocks it stays the same. */
private const val EXAGGERATION = 2.0

/** What the 3D page draws: heights in metres above sea level, without the earth's curve since its map is flat. */
internal fun sceneJson(name: String, ground: GroundPath, sight: SightPath, others: List<Station> = emptyList()): String {
    val step = ceil(sight.points.size / 600.0).toInt().coerceAtLeast(1)
    val points = JSONArray()
    // Thin out long paths, but always keep the ends and, within each step, the point with the least room.
    val keep = listOf(0) + (1 until sight.points.lastIndex).chunked(step).map { c -> c.minBy { sight.points[it].margin } } + sight.points.lastIndex
    keep.forEach { i ->
        val s = sight.points[i]; val g = ground.points[i].ground
        points.put(JSONArray(listOf(s.lon, s.lat, g + s.margin, g, s.clearance.ordinal)))
    }
    return JSONObject().put("name", name).put("style", MAP_STYLE_URL).put("exaggeration", EXAGGERATION).put("points", points)
        .put("stations", JSONArray(others.map { JSONArray(listOf(it.lon, it.lat, it.callsign ?: freqLabel(it.outputMhz), hexColor(kindColor(it.kind)))) }))
        .put("colors", JSONArray(Clearance.entries.map { hexColor(clearanceColor(it, HamColors.onMap)) })).toString()
}

private fun hexColor(c: Color) = String.format("#%06X", c.toArgb() and 0xFFFFFF)

internal class LocalFile(val code: Int, val mime: String, val bytes: ByteArray)

/** Answers the 3D page's requests: bundled files, the scene and height tiles come from the phone; only the base map may use the internet. */
internal class Terrain3dFiles(private val scene: String, private val asset: (String) -> ByteArray, private val tile: (Int, Int, Int) -> ByteArray) {
    /** Null means: let the web view fetch it. */
    fun answer(url: String): LocalFile? {
        val u = runCatching { URI(url) }.getOrNull() ?: return BLOCKED
        if (u.scheme == "blob" || u.scheme == "data") return null
        if (u.scheme != "https") return BLOCKED
        if (u.host == MAP_HOST) return null
        if (u.host != TERRAIN_3D_HOST) return BLOCKED
        return try {
            TILE.matchEntire(u.path)?.destructured?.let { (z, x, y) -> return LocalFile(200, "image/png", tile(z.toInt(), x.toInt(), y.toInt())) }
            val name = u.path.removePrefix("/3d/")
            when {
                name == "scene.json" -> LocalFile(200, "application/json", scene.toByteArray())
                name in FILES -> LocalFile(200, FILES.getValue(name), asset(name))
                else -> BLOCKED
            }
        } catch (e: Exception) { // a missing tile must never take the app down
            Log.w("Terrain3d", "No answer for ${u.path}", e);  LocalFile(404, "text/plain", ByteArray(0)) }
    }

    private companion object {
        val BLOCKED = LocalFile(403, "text/plain", ByteArray(0))
        val TILE = Regex("/dem/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png")
        val FILES = mapOf("index.html" to "text/html", "view.mjs" to "text/javascript", "maplibre-gl.mjs" to "text/javascript",
            "maplibre-gl-worker.mjs" to "text/javascript", "maplibre-gl.css" to "text/css")
    }
}

/** Full-screen 3D map of the hills between you and a station, with the line of sight drawn above them. */
@SuppressLint("SetJavaScriptEnabled") // only runs the page bundled with the app
@Composable
internal fun Terrain3dDialog(name: String, ground: GroundPath, sight: SightPath, others: List<Station>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // The other stations as they were when it opened: new packets must not reload the page.
    val files = remember(name, ground, sight) {
        val terrain = Terrain(File(ctx.filesDir, "terrain"))
        Terrain3dFiles(sceneJson(name, ground, sight, others), { ctx.assets.open("terrain3d/$it").use { s -> s.readBytes() } }, terrain::tile)
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding()) {
            AndroidView(modifier = Modifier.fillMaxSize(), onRelease = { it.destroy() }, factory = { c ->
                WebView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) // else the page is 0 high
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    setBackgroundColor(HamColors.Background.toArgb())
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val f = files.answer(request.url.toString()) ?: return null
                            return WebResourceResponse(f.mime, if (f.mime == "image/png") null else "utf-8", f.code, if (f.code == 200) "OK" else "Unavailable",
                                mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(f.bytes))
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true // links don't leave the page
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            Toast.makeText(c, "The 3D view ran out of memory and was closed", Toast.LENGTH_LONG).show()
                            onClose()
                            return true
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(m: ConsoleMessage): Boolean { Log.i("Terrain3d", m.message()); return true }
                    }
                    loadUrl("https://$TERRAIN_3D_HOST/3d/index.html")
                }
            })
            SmallFloatingActionButton(onClick = onClose, containerColor = HamColors.Panel, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Close 3D view", tint = HamColors.Text)
            }
        }
    }
}
