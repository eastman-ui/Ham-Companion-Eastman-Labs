package com.eastmanlabs.hamcompanion.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

enum class Tab(val label: String, val icon: ImageVector) {
    Map("Map", Icons.Filled.Map),
    Trip("Trip", Icons.Filled.Route),
    Radio("Radio", Icons.Filled.Radio),
    Js8("JS8", Icons.Filled.GraphicEq),
    Aprs("APRS", Icons.Filled.SettingsInputAntenna),
    Winlink("Winlink", Icons.Filled.Email),
    Lookup("Lookup", Icons.Filled.Search),
    More("More", Icons.Filled.MoreHoriz),
}

/** Compact bottom bar: small icon + label per tab so eight fit on a phone. */
@Composable
fun AppNav(tab: Tab, onTab: (Tab) -> Unit, content: @Composable (Tab) -> Unit) {
    Scaffold(bottomBar = {
        Row(Modifier.fillMaxWidth().background(HamColors.Panel).navigationBarsPadding().padding(vertical = 4.dp)) {
            Tab.entries.forEach {
                val on = it == tab
                Column(Modifier.weight(1f).clickable { onTab(it) }.padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.background(if (on) HamColors.Raised else HamColors.Panel, RoundedCornerShape(12.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
                        Icon(it.icon, contentDescription = it.label, tint = if (on) HamColors.Text else HamColors.Secondary, modifier = Modifier.size(20.dp))
                    }
                    Text(it.label, fontSize = 9.sp, maxLines = 1, color = if (on) HamColors.Text else HamColors.Secondary,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }) { pad ->
        val art = ImageBitmap.imageResource(com.eastmanlabs.hamcompanion.R.drawable.topo_lines)
        Box(Modifier.padding(pad).fillMaxSize().drawBehind { if (HamColors.contours) drawTopo(art, HamColors.palette.topo) }) {
            // Content stays inside the ruled frame, so titles don't sit on the line and lists don't scroll across it. The map covers the frame.
            val framed = HamColors.contours && tab != Tab.Map
            Box(Modifier.fillMaxSize().padding(vertical = if (framed) FrameInset + 1.dp else 0.dp)) { content(tab) }
        }
    }
}

/** Distance from the screen edge to the ruled frame. Keep it well under the 12 dp side margin the tabs use. */
internal val FrameInset = 6.dp

/** Topo-sheet background: generated contour art (tools/topo) tinted per theme, inside a ruled frame with tick marks. */
private fun DrawScope.drawTopo(art: ImageBitmap, color: Color) {
    val scale = maxOf(size.width / art.width, size.height / art.height) // cover, crop the overflow
    val w = (art.width * scale).toInt(); val h = (art.height * scale).toInt()
    drawImage(art, dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
        dstSize = IntSize(w, h), alpha = 0.3f, colorFilter = ColorFilter.tint(color))
    val inset = FrameInset.toPx(); val tick = 4.dp.toPx(); val gap = 36.dp.toPx(); val line = color.copy(alpha = 0.35f)
    val r = Rect(inset, inset, size.width - inset, size.height - inset)
    drawRect(line, r.topLeft, r.size, style = Stroke(1.dp.toPx()))
    var x = r.left + gap
    while (x < r.right) { drawLine(line, Offset(x, r.top), Offset(x, r.top - tick)); drawLine(line, Offset(x, r.bottom), Offset(x, r.bottom + tick)); x += gap }
    var y = r.top + gap
    while (y < r.bottom) { drawLine(line, Offset(r.left, y), Offset(r.left - tick, y)); drawLine(line, Offset(r.right, y), Offset(r.right + tick, y)); y += gap }
}

@Composable
fun Placeholder(text: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text) }
