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
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

/** The gear that opens Settings, at the top right of every tab. */
@Composable
fun SettingsGear(onClick: () -> Unit) = IconButton(onClick = onClick) { Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = HamColors.Secondary) }

/** Switches between the sections of a tab, with the gear beside them. */
@Composable
fun SectionBar(sections: List<Section>, current: Section, onSection: (Section) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Segmented(sections.map { it.label }, sections.indexOf(current), { onSection(sections[it]) }, Modifier.weight(1f), pad = 9.dp)
        SettingsGear(onSettings)
    }

/** The bottom bar and the topo-sheet background. [full] is for the map, which covers the frame. */
@Composable
fun AppNav(tab: Tab, onTab: (Tab) -> Unit, full: Boolean, content: @Composable () -> Unit) {
    Scaffold(bottomBar = {
        Row(Modifier.fillMaxWidth().background(HamColors.Panel).navigationBarsPadding().padding(vertical = 4.dp)) {
            Tab.entries.forEach {
                val on = it == tab
                Column(Modifier.weight(1f).selectable(selected = on, role = Role.Tab) { onTab(it) }.padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.background(if (on) HamColors.Raised else HamColors.Panel, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 3.dp)) {
                        Icon(it.icon, contentDescription = null, tint = if (on) HamColors.Text else HamColors.Secondary, modifier = Modifier.size(22.dp))
                    }
                    Text(it.label, fontSize = 11.sp, maxLines = 1, color = if (on) HamColors.Text else HamColors.Secondary,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }) { pad ->
        val art = ImageBitmap.imageResource(com.eastmanlabs.hamcompanion.R.drawable.topo_lines)
        Box(Modifier.padding(pad).fillMaxSize().drawBehind { if (HamColors.contours) drawTopo(art, HamColors.palette.topo) }) {
            // Content stays inside the ruled frame, so titles don't sit on the line and lists don't scroll across it. The map covers the frame.
            val framed = HamColors.contours && !full
            Box(Modifier.fillMaxSize().padding(vertical = if (framed) FrameInset + 1.dp else 0.dp)) { content() }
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
