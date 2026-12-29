package com.eastmanlabs.hamcompanion.map

import android.graphics.PointF
import android.graphics.RectF
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

/** The dot closest to a tap, among those within [reach] pixels. The map's own answer isn't in order of distance. */
internal fun MapLibreMap.dotNear(at: PointF, reach: Float, vararg layers: String, shift: (Feature) -> PointF = { PointF(0f, 0f) }): Feature? =
    queryRenderedFeatures(RectF(at.x - reach, at.y - reach, at.x + reach, at.y + reach), *layers).minByOrNull { dot ->
        val spot = dot.geometry() as? Point ?: return@minByOrNull Float.MAX_VALUE
        val drawn = projection.toScreenLocation(LatLng(spot.latitude(), spot.longitude()))
        val moved = shift(dot)
        val dx = drawn.x + moved.x - at.x
        val dy = drawn.y + moved.y - at.y
        dx * dx + dy * dy
    }
