package com.eastmanlabs.hamcompanion.map

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

const val MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"

data class MapArea(val name: String, val south: Double, val west: Double, val north: Double, val east: Double)

data class SavedArea(val name: String, val tiles: Long, val bytes: Long, val complete: Boolean)

/** Thin wrapper over MapLibre's OfflineManager; tiles are fetched once and served offline afterwards. */
class OfflineMaps(context: Context) {
    private val manager = OfflineManager.getInstance(context).apply { setOfflineMapboxTileCountLimit(100_000) }
    private val density = context.resources.displayMetrics.density

    private suspend fun list(): Array<OfflineRegion> = suspendCancellableCoroutine { c ->
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) = c.resume(offlineRegions ?: emptyArray())
            override fun onError(error: String) = c.resumeWithException(IllegalStateException(error))
        })
    }

    private suspend fun status(r: OfflineRegion): OfflineRegionStatus = suspendCancellableCoroutine { c ->
        r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
            override fun onStatus(status: OfflineRegionStatus?) = c.resume(status!!)
            override fun onError(error: String?) = c.resumeWithException(IllegalStateException(error))
        })
    }

    suspend fun regions(): List<SavedArea> = list().map { r ->
        val s = status(r)
        SavedArea(String(r.metadata), s.completedResourceCount, s.completedResourceSize, s.isComplete)
    }

    /** Starts the download; [onProgress] gets 0..1, [onDone] gets null or an error message. */
    suspend fun download(
        area: MapArea, minZoom: Double = 6.0, maxZoom: Double = 14.0,
        onProgress: (Float) -> Unit = {}, onDone: (String?) -> Unit = {},
    ) {
        val def = OfflineTilePyramidRegionDefinition(
            MAP_STYLE_URL, LatLngBounds.from(area.north, area.east, area.south, area.west), minZoom, maxZoom, density,
        )
        val region = suspendCancellableCoroutine { c ->
            manager.createOfflineRegion(def, area.name.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) = c.resume(offlineRegion)
                override fun onError(error: String) = c.resumeWithException(IllegalStateException(error))
            })
        }
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                if (status.requiredResourceCount > 0) onProgress(status.completedResourceCount.toFloat() / status.requiredResourceCount)
                if (status.isComplete) { region.setDownloadState(OfflineRegion.STATE_INACTIVE); onDone(null) }
            }
            override fun onError(error: OfflineRegionError) { onDone(error.message) }
            override fun mapboxTileCountLimitExceeded(limit: Long) { region.setDownloadState(OfflineRegion.STATE_INACTIVE); onDone("Area too large (over $limit tiles)") }
        })
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }
}
