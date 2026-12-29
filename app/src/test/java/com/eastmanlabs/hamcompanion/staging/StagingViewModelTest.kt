package com.eastmanlabs.hamcompanion.staging

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.export.ExportResult
import com.eastmanlabs.hamcompanion.station.StationDb
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StagingViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher().also { Dispatchers.setMain(it) }
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java)
        .allowMainThreadQueries().setQueryCoroutineContext(dispatcher).build()
    private fun vm() = StagingViewModel(db.staging())
    private val k8rpt = listOf(442.65, 442.825, 444.55).map { rpt("K8RPT", it, tone = Tone.Ctcss(103.5)) }
    private val n8lpq = rpt("N8LPQ", 146.94, input = 146.34, tone = Tone.Ctcss(103.5))

    @After fun tearDown() { db.close(); Dispatchers.resetMain() }

    @Test fun addUsesDefaultName() { val v = vm(); v.add(n8lpq); assertEquals("N8LPQ", v.items.value.single().channel.name) }
    @Test fun threeSameCallAllClash() {
        val v = vm(); k8rpt.forEach(v::add)
        assertEquals(listOf(true, true, true), v.items.value.map { it.clash })
    }
    @Test fun renameClearsClash() {
        val v = vm(); k8rpt.forEach(v::add); v.rename(2, "K8RPT70A")
        assertEquals(listOf(true, true, false), v.items.value.map { it.clash })
    }
    @Test fun dmrProblem() {
        val v = vm(); v.add(rpt("N8LPQ", 444.85, mode = "DMR"))
        assertEquals(listOf("Digital mode (DMR)"), v.items.value.single().problems)
    }
    @Test fun survivesRecreate() {
        vm().apply { add(n8lpq); k8rpt.forEach(::add); rename(1, "K8RPT70A") }
        val names = vm().items.value.map { it.channel.name }
        assertEquals(listOf("N8LPQ", "K8RPT70A", "K8RPT", "K8RPT"), names)
        assertEquals(Tone.Ctcss(103.5), vm().items.value[0].channel.station.txTone)
    }
    @Test fun moveReorders() {
        val v = vm(); v.add(n8lpq); k8rpt.forEach(v::add); v.move(0, 3)
        assertEquals("N8LPQ", v.items.value[3].channel.name)
        assertEquals("N8LPQ", vm().items.value[3].channel.name)
    }
    @Test fun removeDrops() { val v = vm(); v.add(n8lpq); v.remove(0); assertTrue(vm().items.value.isEmpty()) }
    @Test fun clearPersistsEmptyList() {
        val v = vm(); v.add(n8lpq); k8rpt.forEach(v::add); v.clear()
        assertTrue(v.items.value.isEmpty())
        assertTrue(vm().items.value.isEmpty())
    }
    @Test fun exportRefusedWhileClash() { val v = vm(); k8rpt.forEach(v::add); assertTrue(v.exportUvPro() is ExportResult.Refused) }
    @Test fun exportOk() { val v = vm(); v.add(n8lpq); assertTrue(v.exportUvPro() is ExportResult.Ok); assertTrue(v.exportDm32() is ExportResult.Ok) }
}
