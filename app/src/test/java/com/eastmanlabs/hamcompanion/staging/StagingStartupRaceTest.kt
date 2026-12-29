package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** DAO whose first read is held until [gate] opens, like a slow cold start. */
private class SlowDao(var rows: List<StagedEntity>) : StagingDao() {
    val gate = CompletableDeferred<Unit>()
    override suspend fun all(): List<StagedEntity> { gate.await(); return rows }
    public override suspend fun clear() { rows = emptyList() }
    public override suspend fun insert(rows: List<StagedEntity>) { this.rows = this.rows + rows }
}

@OptIn(ExperimentalCoroutinesApi::class)
class StagingStartupRaceTest {
    init { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun reset() = Dispatchers.resetMain()

    @Test fun addDuringLoadKeepsSavedList() {
        val old = rpt("NI6BB", 146.88)
        val dao = SlowDao(listOf(StagedEntity(0, "NI6BB", old)))
        val vm = StagingViewModel(dao)
        vm.add(rpt("N8LPQ", 146.94))   // tapped before the saved list finished loading
        dao.gate.complete(Unit)
        assertEquals(listOf("NI6BB", "N8LPQ"), vm.items.value.map { it.channel.name })
        assertEquals(listOf("NI6BB", "N8LPQ"), dao.rows.map { it.name })
    }
}
