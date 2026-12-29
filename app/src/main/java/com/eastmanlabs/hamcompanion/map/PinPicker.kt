package com.eastmanlabs.hamcompanion.map

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOffset
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

typealias Spot = Pair<Double, Double>

/** The map under the picker: shows [Spot] as the pin, starts at the second one, and reports taps. Tests swap it out: it needs a real phone. */
typealias PinMap = @Composable (pin: Spot?, start: Spot?, onTap: (Spot) -> Unit) -> Unit

private val spotSaver = listSaver<Spot?, Double>(save = { it?.toList().orEmpty() }, restore = { l -> if (l.size == 2) l[0] to l[1] else null })

/** [PinPickerDialog] on the real map, or on [map] when a test gives one. */
@Composable
internal fun PinPicker(title: String, pin: Spot?, start: Spot?, map: PinMap?, onDismiss: () -> Unit, onPick: (Spot) -> Unit) =
    PinPickerDialog(title, pin, start ?: com.eastmanlabs.hamcompanion.aprs.lastLocation.value, onDismiss, map ?: { p, s, tap -> PinMapView(p, s, tap) }, onPick)

/** Full-screen map to choose a place: tap to drop the pin, tap elsewhere to move it. [pin] is the place set so far; without one the map opens at [start]. */
@Composable
private fun PinPickerDialog(title: String, pin: Spot?, start: Spot?, onDismiss: () -> Unit, map: PinMap, onPick: (Spot) -> Unit) {
    var at by rememberSaveable(stateSaver = spotSaver) { mutableStateOf(pin) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = HamColors.Text)
                Text(if (at == null) "Tap the map to drop a pin." else "Tap somewhere else to move the pin.", color = HamColors.Secondary, fontSize = 13.sp)
            }
            Box(Modifier.fillMaxWidth().weight(1f)) { map(at, at ?: start) { at = it } }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(enabled = at != null, onClick = { at?.let(onPick) }) { Text("Use this spot") }
            }
        }
    }
}

/** Empty space under the pin's tip in the 44 dp picture (2 of its 24 units), so the tip lands on the tapped point. */
private const val PIN_GAP_DP = 44f * 2 / 24

private fun pinBitmap(glyph: VectorPainter, density: Density) = ImageBitmap((44 * density.density).toInt(), (44 * density.density).toInt()).also { img ->
    val size = androidx.compose.ui.geometry.Size(img.width.toFloat(), img.height.toFloat())
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), size) {
        with(glyph) { draw(size, colorFilter = ColorFilter.tint(Color(0xFFFF5252))) }
    }
}.asAndroidBitmap()

/** A map that starts, stops and is thrown away with the screen it's on. */
@Composable
internal fun rememberMapView(): MapView {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { darkMapView(ctx) }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); mapView.onPause(); mapView.onStop(); mapView.onDestroy() }
    }
    return mapView
}

@SuppressLint("MissingPermission") // checked with hasLocation
@Composable
private fun PinMapView(pin: Spot?, start: Spot?, onTap: (Spot) -> Unit) {
    val ctx = LocalContext.current
    val tapped by rememberUpdatedState(onTap)
    val glyph = rememberVectorPainter(Icons.Filled.Place)
    val density = LocalDensity.current
    val mapView = rememberMapView()
    var style by remember { mutableStateOf<Style?>(null) }
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m: MapLibreMap ->
            val from = start ?: DEFAULT_SPOT
            m.cameraPosition = CameraPosition.Builder().target(LatLng(from.first, from.second)).zoom(if (pin != null) 13.0 else if (start == null) DEFAULT_ZOOM else 10.0).build()
            m.addOnMapClickListener { p -> tapped(p.latitude to p.longitude); true }
            m.setStyle(Style.Builder().fromUri(MAP_STYLE_URL)) { s ->
                s.addImage("pin", pinBitmap(glyph, density))
                s.addSource(GeoJsonSource("pin"))
                s.addLayer(SymbolLayer("pin", "pin").withProperties(iconImage("pin"), iconAnchor("bottom"), iconOffset(arrayOf(0f, PIN_GAP_DP)), iconAllowOverlap(true), iconIgnorePlacement(true)))
                if (hasLocation(ctx)) {
                    m.locationComponent.activateLocationComponent(LocationComponentActivationOptions.builder(ctx, s).build())
                    m.locationComponent.isLocationComponentEnabled = true
                }
                style = s
            }
        }
    }
    LaunchedEffect(style, pin) {
        style?.getSourceAs<GeoJsonSource>("pin")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(pin?.let { Feature.fromGeometry(Point.fromLngLat(it.second, it.first)) })))
    }
    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
}
