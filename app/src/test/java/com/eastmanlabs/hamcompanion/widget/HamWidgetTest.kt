package com.eastmanlabs.hamcompanion.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.R
import com.eastmanlabs.hamcompanion.hf.BandCondition
import com.eastmanlabs.hamcompanion.hf.Solar
import com.eastmanlabs.hamcompanion.station.RepeaterDraft
import com.eastmanlabs.hamcompanion.station.StationDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HamWidgetTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val solar = Solar(null, 150, 2, 5, null, null, null, listOf(BandCondition("80m-40m", "Fair", "Good"), BandCondition("30m-20m", "Good", "Poor")))
    private fun draft(call: String, mhz: String, lat: String) = RepeaterDraft(call, mhz, "-0.6", "103.5", city = "Denver", lat = lat, lon = "-105.0").toStation().getOrThrow()

    @Test fun nearestFirst() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, StationDb::class.java).build()
        listOf(draft("W0AAA", "146.94", "39.9"), draft("W0BBB", "145.46", "39.75"), draft("W0CCC", "146.64", "45.0")).forEach { db.stations().saveMine(listOf(it)) }
        val t = widgetText(db.stations(), 39.74 to -105.0, solar, 0, 7_300_000, 12)
        assertEquals(listOf("W0BBB  145.460 MHz", "W0AAA  146.940 MHz"), t.rows.map { it.title }); assertEquals("−600 kHz · tone 103.5 Hz · Denver", t.rows[0].sub); assertEquals("0.7 mi N", t.rows[0].far)
        assertEquals("HF by day: 80m-40m Fair · 30m-20m Good", t.hf); assertEquals("HF from N0NBH, saved 2 h ago", t.note); assertEquals("Nearest to where you last opened the app", t.where)
        assertEquals("No repeaters within 60 miles", widgetText(db.stations(), 10.0 to 10.0, null, null, 0, 0).where)
        val none = widgetText(db.stations(), null, null, null, 0, 0); assertEquals("Open the app to find repeaters near you", none.where); assertEquals("HF: open the app once with internet", none.hf); assertEquals("", none.note)
        db.close()
    }

    @Test fun night() { assertEquals("HF by night: 80m-40m Good · 30m-20m Poor", hfText(solar, 22)); assertEquals("3 days ago", ageText(80 * 3_600_000L)) }

    @Test fun drawsOnlyWhatFits() {
        val t = WidgetText("Here", List(6) { WidgetText.Row("R$it", "s", "1 mi") }, "HF", "note")
        val v: View = HamWidget.one(ctx, t, 2).apply(ctx, FrameLayout(ctx))
        val rows = v.findViewById<ViewGroup>(R.id.widget_rows); assertEquals(2, rows.childCount)
        assertEquals("R1", rows.getChildAt(1).findViewById<TextView>(R.id.widget_row_title).text); assertEquals("Here", v.findViewById<TextView>(R.id.widget_where).text)
        HamWidget.views(ctx, t)
    }
}
