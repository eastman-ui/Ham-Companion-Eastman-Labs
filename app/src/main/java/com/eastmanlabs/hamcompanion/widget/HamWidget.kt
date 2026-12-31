package com.eastmanlabs.hamcompanion.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.MainActivity
import com.eastmanlabs.hamcompanion.R
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.hf.HfConditionsStore
import com.eastmanlabs.hamcompanion.hf.Solar
import com.eastmanlabs.hamcompanion.hf.parseSolar
import com.eastmanlabs.hamcompanion.map.distanceLabel
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.map.offsetLabel
import com.eastmanlabs.hamcompanion.map.phoneLocation
import com.eastmanlabs.hamcompanion.map.toneLabel
import com.eastmanlabs.hamcompanion.staging.stationsNear
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationDb
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalTime

private const val PREFS = "widget"
private const val HF_OLD_MS = 60 * 60_000L
/** How long the system lets a widget update run, less a margin. */
private const val MAX_MS = 9_000L
private const val MOST_ROWS = 6

/** What a widget says, worked out before any of it is drawn. */
data class WidgetText(val where: String, val rows: List<Row>, val hf: String, val note: String) {
    data class Row(val title: String, val sub: String, val far: String)
}

/** The bands as "80m-40m Good · 30m-20m Fair", by day from 6 to 18 on the clock. */
internal fun hfText(s: Solar?, hour: Int): String {
    s ?: return "HF: open the app once with internet"
    val day = hour in 6..17
    return "HF by ${if (day) "day" else "night"}: " + s.bands.joinToString(" · ") { "${it.bands} ${(if (day) it.day else it.night).ifEmpty { "?" }}" }.ifEmpty { "no reading" }
}

internal fun ageText(ms: Long): String = (ms / 3_600_000).let { h -> if (h < 1) "under an hour ago" else if (h < 48) "$h h ago" else "${h / 24} days ago" }

internal fun row(s: Station, lat: Double, lon: Double) = WidgetText.Row("${s.callsign ?: "Repeater"}  ${freqLabel(s.outputMhz)}", listOfNotNull(offsetLabel(s).removePrefix("offset "), toneLabel(s.txTone), s.city).joinToString(" · "),
    distanceLabel(distanceMiles(lat, lon, s.lat, s.lon), bearingCompass(lat, lon, s.lat, s.lon)))

internal suspend fun widgetText(q: StationQueries, at: Pair<Double, Double>?, solar: Solar?, solarAt: Long?, now: Long, hour: Int): WidgetText {
    val near = at?.let { stationsNear(q, it.first, it.second, 60.0, setOf(StationKind.Repeater), setOf(Band.TwoMeter, Band.OneTwentyFive, Band.SeventyCm), MOST_ROWS) }
    return WidgetText(when { at == null -> "Open the app to find repeaters near you"; near!!.isEmpty() -> "No repeaters within 60 miles"; else -> "Nearest to where you last opened the app" },
        near.orEmpty().map { row(it, at!!.first, at.second) }, hfText(solar, hour), solarAt?.let { "HF from N0NBH, saved ${ageText(now - it)}" }.orEmpty())
}

/** Home screen widget: the nearest FM repeaters and the HF band ratings. It doesn't follow the phone, which would need location all the time. */
class HamWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { withTimeoutOrNull(MAX_MS) { draw(ctx, refresh = true) } } finally { done?.finish() } }
    }

    companion object {
        private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx)?.getAppWidgetIds(ComponentName(ctx, HamWidget::class.java)) ?: IntArray(0)

        /** Asks the home screen to add the widget; false when it can't be asked. */
        fun offer(ctx: Context): Boolean = AppWidgetManager.getInstance(ctx).let { it != null && it.isRequestPinAppWidgetSupported && it.requestPinAppWidget(ComponentName(ctx, HamWidget::class.java), null, null) }

        /** Called while the app is open, when it may know where the phone is. Does nothing without a widget. */
        suspend fun moved(ctx: Context) {
            if (ids(ctx).isEmpty()) return
            locate(ctx)
            draw(ctx, refresh = false)
        }

        private suspend fun locate(ctx: Context) { phoneLocation(ctx)?.let { (la, lo) -> ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("at", "$la,$lo") } } }

        private suspend fun draw(ctx: Context, refresh: Boolean) {
            val ids = ids(ctx); if (ids.isEmpty()) return
            val store = HfConditionsStore(File(ctx.filesDir, "hf")); val m = AppWidgetManager.getInstance(ctx)
            suspend fun show() {
                val at = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("at", null)?.split(',')?.mapNotNull(String::toDoubleOrNull)?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
                val saved = store.cached("solar.xml")
                val t = widgetText(StationDb.get(ctx).stations(), at, saved?.let { runCatching { parseSolar(it.text) }.getOrNull() }, saved?.savedAt, System.currentTimeMillis(), LocalTime.now().hour)
                m.updateAppWidget(ids, views(ctx, t))
            }
            show() // what is on the phone first: the internet may be slow or missing
            // Just added from the app, which is still open and so may know the place.
            if (refresh && !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("at")) { withTimeoutOrNull(MAX_MS / 2) { locate(ctx) }; show() }
            val age = System.currentTimeMillis() - (store.cached("solar.xml")?.savedAt ?: 0)
            if (refresh && age > HF_OLD_MS) { store.refresh(); show() }
        }

        /** As many repeaters as each height has room for. */
        internal fun views(ctx: Context, t: WidgetText): RemoteViews =
            RemoteViews(listOf(60f to 0, 130f to 1, 170f to 2, 210f to 3, 250f to 4, 330f to MOST_ROWS).associate { (h, n) -> SizeF(180f, h) to one(ctx, t, n) })

        internal fun one(ctx: Context, t: WidgetText, rows: Int) = RemoteViews(ctx.packageName, R.layout.ham_widget).apply {
            setTextViewText(R.id.widget_where, t.where); setTextViewText(R.id.widget_hf, t.hf); setTextViewText(R.id.widget_note, t.note)
            removeAllViews(R.id.widget_rows)
            t.rows.take(rows).forEach { r ->
                addView(R.id.widget_rows, RemoteViews(ctx.packageName, R.layout.ham_widget_row).apply {
                    setTextViewText(R.id.widget_row_title, r.title); setTextViewText(R.id.widget_row_sub, r.sub); setTextViewText(R.id.widget_row_far, r.far)
                })
            }
            setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        }
    }
}
