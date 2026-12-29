package com.eastmanlabs.hamcompanion.callsign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.geo.greatCircle
import com.eastmanlabs.hamcompanion.map.DEFAULT_SPOT
import com.eastmanlabs.hamcompanion.map.DEFAULT_ZOOM
import com.eastmanlabs.hamcompanion.map.MAP_STYLE_URL
import com.eastmanlabs.hamcompanion.map.rememberMapView
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** The map part: the placed contacts, and the grid square that was tapped. Tests swap it out: it needs a real phone. */
typealias ContactsMap = @Composable (contacts: List<CallLogEntry>, onTap: (String?) -> Unit) -> Unit

/** Every contact with a known place, with lines from where the user was. Tapping a dot lists the contacts there. */
@Composable
internal fun ContactMap(entries: List<CallLogEntry>, status: String?, onDismiss: () -> Unit, onEdit: (CallLogEntry) -> Unit, map: ContactsMap = { c, tap -> ContactMapView(c, tap) }) {
    val placed = remember(entries) { entries.filter { it.theirSpot != null } }
    var tapped by rememberSaveable { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Contacts", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = HamColors.Text)
                    Text(status ?: contactMapSummary(entries), color = HamColors.Secondary, fontSize = 13.sp)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) { map(placed) { tapped = it } }
            val here = placed.filter { it.theirGrid.equals(tapped, ignoreCase = true) }
            if (here.isNotEmpty()) Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Group { here.forEachIndexed { i, e -> GroupRow(listOfNotNull(e.call, e.name).joinToString("  "), sub = contactLine(e), first = i == 0, onClick = { onEdit(e) }) } }
            } else Text(if (placed.isEmpty()) "Tap a contact in the log to add their grid square." else "Tap a dot to see the contact. A hollow dot is the town on their license.",
                color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}

/** "12 contacts · farthest W1AW, 2,481 mi NE · 2 without a place" */
internal fun contactMapSummary(entries: List<CallLogEntry>): String {
    val placed = entries.count { it.theirSpot != null }; val far = entries.filter { it.miles != null }.maxByOrNull { it.miles!! }
    return listOfNotNull("$placed contact${if (placed == 1) "" else "s"}", far?.let { "farthest ${it.call}, ${it.distanceText()}" },
        (entries.size - placed).takeIf { it > 0 }?.let { "$it without a place" }).joinToString(" · ")
}

private fun point(p: Pair<Double, Double>) = Point.fromLngLat(p.second, p.first)

/** [follow] off frames the contacts only once, for a list that keeps growing while the user looks around. */
@Composable
internal fun ContactMapView(contacts: List<CallLogEntry>, onTap: (String?) -> Unit, follow: Boolean = true) {
    var framed by remember { mutableStateOf(false) }
    val mapView = rememberMapView()
    val tap by rememberUpdatedState(onTap)
    var ready by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }
    val ink = HamColors.onMap
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.cameraPosition = CameraPosition.Builder().target(LatLng(DEFAULT_SPOT.first, DEFAULT_SPOT.second)).zoom(DEFAULT_ZOOM).build()
            m.addOnMapClickListener { p ->
                val at = m.projection.toScreenLocation(p)
                tap(m.queryRenderedFeatures(android.graphics.RectF(at.x - 36, at.y - 36, at.x + 36, at.y + 36), "contacts").firstOrNull()?.getStringProperty("grid"))
                true
            }
            m.setStyle(Style.Builder().fromUri(MAP_STYLE_URL)) { s ->
                s.addSource(GeoJsonSource("lines")); s.addSource(GeoJsonSource("contacts")); s.addSource(GeoJsonSource("mine"))
                s.addLayer(LineLayer("lines", "lines").withProperties(lineColor(ink.blue.toArgb()), lineWidth(2f), lineOpacity(0.7f)))
                s.addLayer(CircleLayer("mine", "mine").withProperties(circleRadius(5f), circleColor(ink.text.toArgb()), circleStrokeWidth(2f), circleStrokeColor(ink.background.toArgb())))
                s.addLayer(CircleLayer("contacts", "contacts").withProperties(circleRadius(7f),
                    circleColor(org.maplibre.android.style.expressions.Expression.switchCase(get("guessed"), org.maplibre.android.style.expressions.Expression.color(ink.background.toArgb()),
                        org.maplibre.android.style.expressions.Expression.color(ink.amber.toArgb()))),
                    circleStrokeWidth(2.5f), circleStrokeColor(ink.amber.toArgb())))
                s.addLayer(SymbolLayer("names", "contacts").withProperties(textField(get("label")), textFont(arrayOf("Noto Sans Regular")), textSize(13f),
                    textColor(ink.text.toArgb()), textHaloColor(ink.background.toArgb()), textHaloWidth(1.5f), textAnchor("top"), textOffset(arrayOf(0f, 0.8f))))
                ready = m to s
            }
        }
    }
    LaunchedEffect(ready, contacts) {
        val (m, s) = ready ?: return@LaunchedEffect
        fun set(id: String, f: List<Feature>) = s.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(f))
        // One dot for each square, however many contacts are in it.
        val groups = contacts.groupBy { it.theirGrid!!.uppercase() }
        set("contacts", groups.map { (grid, l) ->
            val calls = l.map { it.call }.distinct()
            Feature.fromGeometry(point(l.first().theirSpot!!)).apply {
                addStringProperty("grid", grid); addBooleanProperty("guessed", l.all { it.gridGuessed })
                addStringProperty("label", calls.first() + if (calls.size > 1) " +${calls.size - 1}" else "")
            }
        })
        val paths = contacts.mapNotNull { e -> e.mySpot?.let { it to e.theirSpot!! } }.distinct()
        set("mine", paths.map { it.first }.distinct().map { Feature.fromGeometry(point(it)) })
        set("lines", paths.filter { it.first != it.second }.map { (a, b) -> Feature.fromGeometry(LineString.fromLngLats(greatCircle(a, b).map(::point))) })
        val spots = (paths.map { it.first } + contacts.map { it.theirSpot!! }).distinct().map { LatLng(it.first, it.second) }
        if (framed && !follow) return@LaunchedEffect
        framed = contacts.isNotEmpty()
        when {
            spots.size > 1 -> m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(spots).build(), (56 * mapView.resources.displayMetrics.density).toInt()))
            spots.size == 1 -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(spots[0], 8.0))
        }
    }
    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
}
