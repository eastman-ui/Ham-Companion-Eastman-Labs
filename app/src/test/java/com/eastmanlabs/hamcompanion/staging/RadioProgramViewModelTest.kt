package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.radio.ferrite.FE_ZONE_MAX
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.radio.FakeRadio
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.ferrite.WaitingChoice
import com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessage
import com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessages
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.station.StationDb
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RadioProgramViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher().also { Dispatchers.setMain(it) }
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java)
        .allowMainThreadQueries().setQueryCoroutineContext(dispatcher).build()
    private val radio = FakeRadio(listOf(listOf(ch(0, "OLDCH"), emptyCh(1), emptyCh(2))))

    @After fun tearDown() { db.close(); Dispatchers.resetMain() }

    private fun TestScope.setup(): Pair<StagingViewModel, RadioProgramViewModel> {
        val staging = StagingViewModel(db.staging())
        staging.add(rpt("NI6BB", 146.88, input = 146.28)); staging.add(rpt("W6CX", 147.06))
        advanceUntilIdle()
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher)
        vm.read("AA:BB"); advanceUntilIdle()
        return staging to vm
    }

    @Test fun readPlaceWriteRemovesFromList() = runTest(dispatcher) {
        val (staging, vm) = setup()
        assertNotNull(vm.snapshot.value)
        vm.selectStaged(0); vm.tapSlot(0, 1)
        assertEquals(1, vm.changes.value.size)
        vm.writeAll("AA:BB"); advanceUntilIdle()
        assertTrue(vm.result.value!!.allOk)
        assertEquals("NI6BB", radio.channel(0, 1).nameText)
        assertEquals(listOf("W6CX"), staging.items.value.map { it.channel.name })
        assertTrue(vm.changes.value.isEmpty())
        assertEquals("NI6BB", vm.snapshot.value!!.groups[0].channels[1].nameText)
        assertEquals(2, vm.backups.value.size) // one from the read, one before the write
    }

    private class FakeWaiting(var list: List<WaitingMessage>, val fail: Boolean = false) : WaitingMessages {
        var stopped = 0; var stopFails = false
        override suspend fun waitingMessages() = if (fail) throw RadioError("no answer") else list
        override suspend fun stopMessages(list: List<WaitingMessage>) { if (stopFails) throw RadioError("didn't stop"); stopped++; this.list = emptyList() }
    }
    private fun waitingVm(w: WaitingMessages, busy: MutableStateFlow<String?> = MutableStateFlow(null)) =
        RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), busy, keepLinkOpen = { true }, io = dispatcher, waitingMessages = w)

    @Test fun waitingMessageAsksBeforeTouchingTheRadio() = runTest(dispatcher) {
        val w = FakeWaiting(listOf(WaitingMessage("W6CX", "TEST"))); val vm = waitingVm(w)
        vm.read("AA:BB"); advanceUntilIdle()
        assertEquals(w.list, vm.waitingRequest.value); assertTrue(radio.sent.isEmpty()); assertTrue(radio.connects.isEmpty())
        vm.answerWaiting(WaitingChoice.Cancel); advanceUntilIdle()
        assertNull(vm.waitingRequest.value); assertTrue(radio.sent.isEmpty()); assertNull(vm.snapshot.value); assertFalse(vm.working.value); assertEquals(0, w.stopped)
        vm.read("AA:BB"); advanceUntilIdle(); vm.answerWaiting(WaitingChoice.Continue); advanceUntilIdle()
        assertNotNull(vm.snapshot.value); assertEquals("only stopped when asked", 0, w.stopped)
        vm.read("AA:BB"); advanceUntilIdle(); vm.answerWaiting(WaitingChoice.Stop); advanceUntilIdle()
        assertEquals(1, w.stopped)
        vm.read("AA:BB"); advanceUntilIdle(); assertNull("nothing waits now", vm.waitingRequest.value)
    }

    @Test fun nothingIsReadIfTheMessageDoesntStopOrTheRadioIsTaken() = runTest(dispatcher) {
        val w = FakeWaiting(listOf(WaitingMessage("W6CX", "TEST"))).also { it.stopFails = true }; val busy = MutableStateFlow<String?>(null); val vm = waitingVm(w, busy)
        vm.read("AA:BB"); advanceUntilIdle(); vm.answerWaiting(WaitingChoice.Stop); advanceUntilIdle()
        assertEquals("didn't stop", vm.message.value); assertTrue(radio.sent.isEmpty())
        vm.read("AA:BB"); advanceUntilIdle(); busy.value = "winlink"; vm.answerWaiting(WaitingChoice.Continue); advanceUntilIdle()
        assertTrue(vm.message.value!!.contains("busy")); assertTrue(radio.sent.isEmpty()); assertFalse(vm.working.value)
    }

    @Test fun failedCheckAsksToo() = runTest(dispatcher) {
        val vm = waitingVm(FakeWaiting(emptyList(), fail = true))
        vm.read("AA:BB"); advanceUntilIdle()
        assertEquals(emptyList<WaitingMessage>(), vm.waitingRequest.value)
        vm.answerWaiting(WaitingChoice.Continue); advanceUntilIdle(); assertNotNull(vm.snapshot.value)
    }

    @Test fun secondOperationRefusedWhileFirstRuns() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.selectStaged(0); vm.tapSlot(0, 1)
        val before = radio.sent.size
        vm.writeAll("AA:BB"); vm.read("AA:BB")
        assertTrue(vm.working.value)
        advanceUntilIdle()
        assertTrue(vm.result.value!!.allOk)
        assertEquals("The radio is busy — wait for the current read or write to finish.", vm.message.value)
        val devInfoAfter = radio.sent.drop(before).count { it[3].toInt() == 4 }
        assertEquals(1, devInfoAfter) // only the write's own fresh read, no second read
        assertTrue(!vm.working.value)
    }

    @Test fun otherRadioReconnects() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.read("CC:DD"); advanceUntilIdle()
        assertEquals("CC:DD", radio.connects.last())
        assertEquals("CC:DD", vm.snapshot.value!!.address)
    }

    @Test fun tapOccupiedMovesOldToFreeSlot() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.selectStaged(0); vm.tapSlot(0, 0)
        assertNull(vm.pendingOld.value)
        assertEquals(listOf(0, 1), vm.changes.value.map { it.slot })
        assertEquals("OLDCH", vm.changes.value[1].after.nameText)
    }

    @Test fun tapOccupiedAsksWhenGroupFull() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.fillGroup(0)
        vm.selectStaged(1); vm.tapSlot(0, 0)
        assertEquals(0 to 0, vm.pendingOld.value)
        vm.confirmOld(OldChannel.Delete)
        assertNull(vm.pendingOld.value)
        assertEquals(listOf(0, 1, 2), vm.changes.value.map { it.slot })
    }

    @Test fun clearStagedRemovesOnlyUnwrittenPlacements() = runTest(dispatcher) {
        val (staging, vm) = setup()
        vm.fillGroup(0)
        vm.clearSlots(0, setOf(0))
        vm.clearStaged()
        advanceUntilIdle()
        assertTrue(staging.items.value.isEmpty())
        assertEquals(listOf(0), vm.changes.value.map { it.slot })
        assertTrue(vm.placedAt.value.isEmpty())
        assertEquals("OLDCH", radio.channel(0, 0).nameText)
    }

    @Test fun fillGroupPlacesInListOrder() = runTest(dispatcher) {
        val (staging, vm) = setup()
        vm.fillGroup(0)
        assertEquals(listOf("NI6BB", "W6CX"), vm.changes.value.map { it.after.nameText })
        assertEquals(listOf(1, 2), vm.changes.value.map { it.slot })
        assertEquals(0 to 2, vm.placedAt.value[staging.items.value[1].channel])
    }

    @Test fun fillGroupSkipsPlacedAndSaysWhatDidntFit() = runTest(dispatcher) {
        val (staging, vm) = setup()
        vm.selectStaged(1); vm.tapSlot(0, 2)
        staging.add(rpt("K8RPT", 444.55)); advanceUntilIdle()
        vm.fillGroup(0)
        assertEquals(listOf("NI6BB", "W6CX"), vm.changes.value.map { it.after.nameText })
        assertEquals("1 station didn't fit — group 1 is full.", vm.message.value)
    }

    @Test fun fillGroupSaysWhatWasOutsideTheRadiosRange() = runTest(dispatcher) {
        val (staging, vm) = setup()
        staging.add(rpt("W6X", 224.5)); advanceUntilIdle()
        vm.fillGroup(0)
        assertEquals(listOf("NI6BB", "W6CX"), vm.changes.value.map { it.after.nameText })
        assertEquals("1 channel is outside this radio's range and was skipped.", vm.message.value)
    }

    @Test fun restoreQueuesBackupForReview() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.selectStaged(0); vm.tapSlot(0, 1); vm.writeAll("AA:BB"); advanceUntilIdle()
        vm.restore(vm.backups.value.first()); advanceUntilIdle()
        assertEquals(listOf(1), vm.changes.value.map { it.slot })
        vm.writeAll("AA:BB"); advanceUntilIdle()
        assertTrue(radio.channel(0, 1).isEmpty)
    }

    @Test fun clearSelectedSlotsWritesEmptyChannels() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.clearSlots(0, setOf(0, 1)) // slot 1 is already empty
        assertEquals(listOf(0), vm.changes.value.map { it.slot })
        vm.writeAll("AA:BB"); advanceUntilIdle()
        assertTrue(vm.result.value!!.allOk)
        assertTrue(radio.channel(0, 0).isEmpty)
    }

    @Test fun addSelectedPlacesOnlyThoseStations() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.fillGroup(0, only = setOf(1))
        assertEquals(listOf("W6CX"), vm.changes.value.map { it.after.nameText })
        assertEquals(listOf(1), vm.changes.value.map { it.slot })
    }

    private fun TestScope.rtSetup(): Pair<RadioProgramViewModel, MutableStateFlow<com.eastmanlabs.hamcompanion.radio.RadioModel>> {
        val staging = StagingViewModel(db.staging())
        staging.add(rpt("NI6BB", 146.88, input = 146.28)); advanceUntilIdle()
        val model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro)
        val fake = com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950()
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = model, rt950 = { a, _ -> com.eastmanlabs.hamcompanion.radio.rt950.Rt950Programmer(fake, a, MutableStateFlow(null)) })
        vm.read("AA:BB"); advanceUntilIdle()
        return vm to model
    }

    private fun TestScope.feSetup(fe: com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite): RadioProgramViewModel {
        val model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950)
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = model, rt950 = { a, ask -> com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(fe, a, MutableStateFlow(null), ask, quietMs = 300) })
        vm.read("50:F8"); advanceUntilIdle()
        return vm
    }

    @Test fun ferriteZoneRenameReadsBack() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val vm = feSetup(fe)
        assertEquals("Weather", vm.snapshot.value!!.groups[0].name)
        vm.renameGroup("50:F8", 0, "Trip"); advanceUntilIdle()
        assertNull(vm.message.value)
        assertEquals("Trip", com.eastmanlabs.hamcompanion.radio.ferrite.FerriteZone(0, fe.zones[0]!!).name)
        assertEquals("Trip", vm.snapshot.value!!.groups[0].name)
        assertEquals("Trip", RadioFiles(tmp.root).loadSnapshot(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950)!!.groups[0].name)
    }

    @Test fun addZoneAppearsAsGroup() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val vm = feSetup(fe)
        vm.addZone("50:F8", "Drive"); advanceUntilIdle()
        assertEquals(listOf(0, 1), vm.snapshot.value!!.groups.map { it.index })
        assertEquals("Drive", vm.snapshot.value!!.groups[1].name)
        assertEquals(setOf(0, 1), fe.zones.keys)
    }

    private fun threeZones(full: Boolean = false) = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite().apply {
        zones[1] = com.eastmanlabs.hamcompanion.radio.ferrite.newFerriteZone(1, "Local").bytes
        zones[2] = com.eastmanlabs.hamcompanion.radio.ferrite.newFerriteZone(2, "Trip").bytes
        channels.clear()
        val size = if (full) FE_ZONE_MAX else 3
        for (n in 0 until size * 3) channels[n] = com.eastmanlabs.hamcompanion.radio.ferrite.FE_CH990.copyOf().also {
            it[0] = n.toByte(); it[1] = (n shr 8).toByte(); it[2] = (n / size).toByte(); it[3] = 0 }
        zones[2]!![22] = 1; zones[2]!![23] = 0 // Trip's priority channel is number 1, in Weather
    }
    private fun zoneNames(vm: RadioProgramViewModel) = vm.snapshot.value!!.groups.map { g -> g.name to g.channels.count { !it.isEmpty } }
    /** What the app shows must be what a fresh read of the radio shows. */
    private fun TestScope.matchesRadio(vm: RadioProgramViewModel, fe: com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite) {
        val shown = vm.snapshot.value!!.groups
        assertEquals((0 until fe.zones.size).toSet(), fe.zones.keys)
        vm.read("50:F8"); advanceUntilIdle()
        assertEquals(vm.snapshot.value!!.groups, shown)
    }

    private fun fourGroups() = FakeRadio(listOf(
        listOf(ch(0, "A1"), emptyCh(1)), listOf(ch(0, "B1"), ch(1, "B2")), listOf(emptyCh(0), ch(1, "C2")), listOf(ch(0, "D1"), emptyCh(1))), current = 3)
    private fun TestScope.groupSetup(r: com.eastmanlabs.hamcompanion.radio.RadioLink, model: com.eastmanlabs.hamcompanion.radio.RadioModel = com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro,
            rt: com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950? = null, mini: com.eastmanlabs.hamcompanion.radio.uv5rmini.FakeMini? = null): RadioProgramViewModel {
        val vm = RadioProgramViewModel(r, RadioFiles(tmp.root), StagingViewModel(db.staging()), MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(model),
            rt950 = { a, _ -> com.eastmanlabs.hamcompanion.radio.rt950.Rt950Programmer(rt!!, a, MutableStateFlow(null)) },
            mini = { a -> com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniProgrammer(mini!!, a, MutableStateFlow(null)) })
        vm.read("AA:BB"); advanceUntilIdle()
        return vm
    }
    private fun names(vm: RadioProgramViewModel) = vm.snapshot.value!!.groups.map { g -> g.channels.map { it.nameText } }

    @Test fun deleteGroupMovesLaterGroupsUp() = runTest(dispatcher) {
        val r = fourGroups().apply { groupNames[0] = "HOME"; groupNames[1] = "TRIP"; groupNames[2] = "Group 3"; groupNames[3] = "APRS" }
        val vm = groupSetup(r); val backups = vm.backups.value.size
        vm.deleteGroup("AA:BB", 1); advanceUntilIdle()
        assertEquals("Deleted group 2 TRIP.", vm.message.value)
        assertEquals(listOf(listOf("A1", ""), listOf("", "C2"), listOf("D1", ""), listOf("", "")), names(vm))
        assertEquals(listOf("HOME", "GROUP 2", "APRS", "GROUP 4"), vm.snapshot.value!!.groups.map { it.name })
        assertEquals(1, vm.selectedGroup.value); assertEquals(3, r.current); assertNull(vm.result.value)
        assertEquals(backups + 1, vm.backups.value.size)
        assertTrue("unchanged group isn't written", r.writes.none { it.first == 0 })
        val shown = vm.snapshot.value!!.groups
        vm.read("AA:BB"); advanceUntilIdle()
        assertEquals(shown.map { it.name }, vm.snapshot.value!!.groups.map { it.name }); assertEquals(shown.map { g -> g.channels.map { it.nameText } }, names(vm))
    }

    @Test fun deleteLastGroupEmptiesIt() = runTest(dispatcher) {
        val r = fourGroups(); val vm = groupSetup(r)
        vm.deleteGroup("AA:BB", 3); advanceUntilIdle()
        assertEquals(listOf(3 to 0), r.writes); assertTrue(r.channel(3, 0).isEmpty)
        assertEquals("GROUP 4", vm.snapshot.value!!.groups[3].name)
    }

    @Test fun deleteGroupRefusals() = runTest(dispatcher) {
        val r = fourGroups(); val vm = groupSetup(r)
        vm.deleteGroup("XX", 1); advanceUntilIdle()
        assertEquals("Read this radio first.", vm.message.value)
        vm.renameSlot(0, 0, "X"); vm.deleteGroup("AA:BB", 1); advanceUntilIdle()
        assertTrue(vm.message.value!!, vm.message.value!!.startsWith("Write or undo your channel changes first"))
        assertTrue(r.writes.isEmpty())
    }

    /** Stopping halfway must never lose a kept channel, and must not invite a second delete. */
    @Test fun deleteGroupStoppedHalfwayKeepsEveryOtherChannel() = runTest(dispatcher) {
        for (n in 0..4) {
            val r = fourGroups(); val vm = groupSetup(r)
            r.dropAfterWrites = n
            vm.deleteGroup("AA:BB", 1); advanceUntilIdle()
            val left = (0..3).flatMap { g -> (0..1).map { r.channel(g, it).nameText } }
            assertTrue("$n: $left", left.containsAll(listOf("A1", "C2", "D1")))
            assertTrue(vm.needsRead.value); assertFalse(vm.result.value!!.allOk)
            assertTrue(vm.message.value!!, vm.message.value!!.contains("restore the backup"))
            assertEquals("names untouched", emptyMap<Int, String>(), r.groupNames)
            val before = r.writes.size
            vm.deleteGroup("AA:BB", 1); advanceUntilIdle()
            assertEquals(before, r.writes.size)
        }
    }

    @Test fun deleteGroupOnStockRt950() = runTest(dispatcher) {
        val rt = com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950()
        fun put(i: Int, n: String) = com.eastmanlabs.hamcompanion.radio.rt950.simRecord(146.52, 146.52, 0, 0, 0x06, n).copyInto(rt.mem, i * 32)
        put(99, "Z2"); put(98 + 99, "Z2END"); put(99 * 9, "Z10"); put(896, "PINNED")
        val vm = groupSetup(radio, com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950, rt = rt)
        val rest = rt.mem.copyOfRange(896 * 32, rt.mem.size)
        vm.deleteGroup("AA:BB", 0); advanceUntilIdle()
        assertEquals(vm.result.value?.error, "Deleted group 1 Zone 1.", vm.message.value)
        fun used() = vm.snapshot.value!!.groups.associate { g -> g.index to g.channels.filter { !it.isEmpty && !it.locked }.map { it.nameText } }.filterValues { it.isNotEmpty() }
        assertEquals(mapOf(0 to listOf("Z2", "Z2END"), 8 to listOf("Z10"), 9 to listOf("PINNED")), used())
        assertTrue("shared memory untouched", rest.contentEquals(rt.mem.copyOfRange(896 * 32, rt.mem.size)))
        val shown = used(); vm.read("AA:BB"); advanceUntilIdle(); assertEquals(shown, used())
        val writes = rt.writes.size
        vm.deleteGroup("AA:BB", 9); advanceUntilIdle()
        assertTrue(vm.message.value!!, vm.message.value!!.contains("on the radio itself")); assertEquals(writes, rt.writes.size)
    }

    @Test fun deleteGroupOnMini() = runTest(dispatcher) {
        val m = com.eastmanlabs.hamcompanion.radio.uv5rmini.FakeMini()
        fun put(i: Int, n: String) = com.eastmanlabs.hamcompanion.radio.uv5rmini.FakeMini.record(146.52, 146.52, 0, n).copyInto(m.image, i * 32)
        put(100, "G2"); put(899, "G9END"); put(998, "LAST")
        val vm = groupSetup(radio, com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini, mini = m)
        vm.deleteGroup("AA:BB", 0); advanceUntilIdle()
        assertEquals(vm.result.value?.error, "Deleted group 1–100.", vm.message.value)
        fun used() = vm.snapshot.value!!.groups.flatMap { g -> g.channels.mapIndexedNotNull { i, c -> if (c.isEmpty) null else (g.index * 100 + i) to c.nameText } }
        assertEquals(listOf(0 to "G2", 799 to "G9END", 898 to "LAST"), used())
        val shown = used(); vm.read("AA:BB"); advanceUntilIdle(); assertEquals(shown, used())
    }

    @Test fun deleteZoneMovesLaterZonesDown() = runTest(dispatcher) {
        val fe = threeZones().apply { zoneCounts = true }
        val vm = feSetup(fe); val backups = vm.backups.value.size
        vm.deleteZone("50:F8", 0, deleteChannels = true); advanceUntilIdle()
        assertEquals("Deleted zone Weather.", vm.message.value)
        assertEquals(listOf("Local" to 3, "Trip" to 3), zoneNames(vm))
        assertEquals((3..8).toSet(), fe.channels.keys)
        assertEquals("priority channel went with the zone", listOf<Byte>(-1, -1), fe.zones[1]!!.slice(22..23))
        assertEquals(backups + 1, vm.backups.value.size)
        matchesRadio(vm, fe)
    }

    @Test fun deleteZoneCanKeepItsChannels() = runTest(dispatcher) {
        val fe = threeZones()
        val vm = feSetup(fe)
        vm.selectedGroup.value = 2
        vm.deleteZone("50:F8", 2, deleteChannels = false); advanceUntilIdle()
        assertEquals(listOf("Weather" to 3, "Local" to 3, "No zone" to 3), zoneNames(vm))
        assertEquals(1, vm.selectedGroup.value); assertEquals(9, fe.channels.size)
        matchesRadio(vm, fe)
    }

    @Test fun oldBackupNotRestoredIntoRenumberedZones() = runTest(dispatcher) {
        val fe = threeZones()
        val vm = feSetup(fe)
        vm.deleteZone("50:F8", 0, deleteChannels = true); advanceUntilIdle()
        vm.restore(vm.backups.value.first()); advanceUntilIdle()
        assertFalse(vm.restoring.value); assertTrue(vm.changes.value.isEmpty())
        assertTrue(vm.message.value!!, vm.message.value!!.contains("zones"))
        vm.addZone("50:F8", "Weather"); advanceUntilIdle() // same names, other numbers
        vm.restore(vm.backups.value.first()); advanceUntilIdle()
        assertFalse(vm.restoring.value)
    }

    @Test fun backupStillRestoresAfterAZoneRename() = runTest(dispatcher) {
        val fe = threeZones()
        val vm = feSetup(fe)
        vm.renameSlot(0, 0, "X"); vm.writeAll("50:F8"); advanceUntilIdle()
        vm.renameGroup("50:F8", 0, "Wx"); advanceUntilIdle()
        vm.restore(vm.backups.value.first()); advanceUntilIdle()
        assertTrue(vm.message.value, vm.restoring.value)
    }

    @Test fun deleteZoneWithFullZones() = runTest(dispatcher) {
        val fe = threeZones(full = true)
        val vm = feSetup(fe)
        vm.deleteZone("50:F8", 0, deleteChannels = false); advanceUntilIdle()
        assertEquals(listOf("Local" to FE_ZONE_MAX, "Trip" to FE_ZONE_MAX, "No zone" to FE_ZONE_MAX), zoneNames(vm))
        matchesRadio(vm, fe)
    }

    @Test fun deleteZoneFinishesAfterALostLink() = runTest(dispatcher) {
        for (channelsToo in listOf(true, false)) for (writes in 0..4) {
            val fe = threeZones()
            val vm = feSetup(fe)
            fe.dieAfterWrites = writes
            vm.deleteZone("50:F8", 0, channelsToo); advanceUntilIdle()
            if (fe.dieAfterWrites == 0 && vm.snapshot.value!!.groups.first().name == "Weather") {
                assertTrue(vm.message.value!!, vm.message.value!!.contains("Tap Delete zone again"))
                fe.dieAfterWrites = -1
                vm.deleteZone("50:F8", 0, channelsToo); advanceUntilIdle()
            }
            assertEquals("Deleted zone Weather.", vm.message.value)
            assertEquals(listOf("Local" to 3, "Trip" to 3) + if (channelsToo) emptyList() else listOf("No zone" to 3), zoneNames(vm))
            matchesRadio(vm, fe)
        }
    }

    @Test fun deleteZoneRefusesWhenTheRadioOrPlanChanged() = runTest(dispatcher) {
        val fe = threeZones()
        val vm = feSetup(fe)
        vm.renameSlot(0, 0, "X"); vm.deleteZone("50:F8", 0, true); advanceUntilIdle()
        assertTrue(vm.message.value!!.contains("undo your channel changes")); vm.undo(0, 0)
        fe.channels[50] = fe.channels[4]!!.copyOf().also { it[0] = 50 } // added at the keypad
        vm.deleteZone("50:F8", 0, true); advanceUntilIdle()
        assertTrue(vm.message.value!!, vm.message.value!!.contains("Nothing was written"))
        assertEquals(3, fe.zones.size); assertEquals(10, fe.channels.size)
    }

    @Test fun zoneChangesNeedAFreshRead() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val vm = feSetup(fe)
        vm.renameSlot(0, 0, "X"); fe.ignoreWriteMany = true
        vm.writeAll("50:F8"); advanceUntilIdle()
        assertTrue(vm.needsRead.value)
        fe.ignoreWriteMany = false
        vm.addZone("50:F8", "Drive"); vm.renameGroup("50:F8", 0, "Trip"); advanceUntilIdle()
        assertEquals(setOf(0), fe.zones.keys); assertEquals("Weather", com.eastmanlabs.hamcompanion.radio.ferrite.FerriteZone(0, fe.zones[0]!!).name)
        assertTrue(vm.message.value!!.contains("Read the radio again"))
    }

    @Test fun ferriteBackupsLabelledAndNotRestoredAcrossFirmware() = runTest(dispatcher) {
        val vm = feSetup(com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite())
        val f = vm.backups.value.first()
        assertTrue(backupLabel(f), backupLabel(f).startsWith("RT-950 Pro (Ferrite) · "))
        val stock = com.eastmanlabs.hamcompanion.radio.rt950.Rt950Programmer(com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950(), "50:F8", MutableStateFlow(null)).readAll {}
        val sf = RadioFiles(tmp.root).saveBackup(stock)
        assertTrue(backupLabel(sf).startsWith("RT-950 Pro · "))
        vm.restore(sf); advanceUntilIdle()
        assertTrue(vm.message.value!!, vm.message.value!!.contains("can't be restored"))
        assertFalse(vm.restoring.value)
    }

    @Test fun pinAskedAndNeverStored() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite(pin = "2468")
        val vm = feSetup(fe)
        assertTrue(vm.pinRequest.value)
        vm.answerPin("2468"); advanceUntilIdle()
        assertFalse(vm.pinRequest.value)
        assertEquals("Weather", vm.snapshot.value?.groups?.get(0)?.name)
        assertEquals(1, fe.auths)
        assertTrue(tmp.root.walk().filter { it.isFile }.none { it.readText().contains("2468") })
    }

    @Test fun pinCancelledStopsRead() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite(pin = "2468")
        val vm = feSetup(fe)
        vm.answerPin(null); advanceUntilIdle()
        assertNull(vm.snapshot.value); assertEquals(0, fe.auths)
        assertTrue(vm.message.value!!.contains("PIN"))
    }

    @Test fun switchingRadioDropsPlan() = runTest(dispatcher) {
        val (vm, _) = rtSetup()
        vm.selectStaged(0); vm.tapSlot(0, 1); advanceUntilIdle()
        assertEquals(1, vm.changes.value.size)
        vm.selectModel(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950); advanceUntilIdle()
        assertTrue(vm.changes.value.isEmpty())
        assertEquals("Changes for UV-Pro were dropped.", vm.message.value)
        assertEquals(null, vm.snapshot.value)
    }

    @Test fun readsRt950ThroughItsProgrammer() = runTest(dispatcher) {
        val (vm, _) = rtSetup()
        vm.selectModel(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950)
        vm.read("CC:DD"); advanceUntilIdle()
        assertEquals(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950, vm.snapshot.value?.model)
        assertEquals(10, vm.snapshot.value?.groups?.size)
        assertEquals(2, vm.backups.value.size) // every read is kept as a backup (UV-Pro read in setup, then this one)
        assertEquals(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950, RadioFiles(tmp.root).loadBackup(vm.backups.value.first()).model)
        vm.selectModel(com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro); advanceUntilIdle()
        assertNull(vm.snapshot.value) // a list from another session or radio is never shown
    }

    @Test fun unconfirmedWriteKeepsPlanAndRequiresRead() = runTest(dispatcher) {
        val staging = StagingViewModel(db.staging())
        staging.add(rpt("NI6BB", 146.88, input = 146.28)); advanceUntilIdle()
        val model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950)
        val fake = com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950()
        val files = RadioFiles(tmp.root)
        val vm = RadioProgramViewModel(radio, files, staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = model, rt950 = { a, _ -> com.eastmanlabs.hamcompanion.radio.rt950.Rt950Programmer(fake, a, MutableStateFlow(null)) })
        vm.read("AA:BB"); advanceUntilIdle()
        vm.selectStaged(0); vm.tapSlot(0, 5)
        fake.resetAfterWrite = true; fake.reopenFailures = 10
        vm.writeAll("AA:BB"); advanceUntilIdle()
        assertTrue(vm.needsRead.value); assertTrue(files.needsRead(model.value))
        assertEquals("NI6BB", vm.changes.value.single().after.nameText)
        assertEquals(1, staging.items.value.size)
        vm.writeAll("AA:BB"); advanceUntilIdle()
        assertEquals(1, fake.writes.size)
    }

    @Test fun clearThenFillStartsAtFirstSlot() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.clearGroup(0)
        vm.fillGroup(0)
        assertEquals(listOf(0, 1), vm.changes.value.map { it.slot })
        assertEquals(listOf("NI6BB", "W6CX"), vm.changes.value.map { it.after.nameText })
    }

    @Test fun clearGroupPlansEveryUsedSlot() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.clearGroup(0)
        assertEquals(listOf(0), vm.changes.value.map { it.slot })
        assertTrue(vm.changes.value.single().after.isEmpty)
    }

    @Test fun savedChannelsNotShownAtStartup() = runTest(dispatcher) {
        setup() // reads and saves latest.json
        val again = RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher)
        advanceUntilIdle()
        assertNull(again.snapshot.value)
    }

    @Test fun renameChannelIsAPlannedChange() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.renameSlot(0, 0, "HOME")
        assertEquals("HOME", vm.changes.value.single().after.nameText)
        assertTrue(radio.writes.isEmpty()) // nothing written until Review → Write
    }

    @Test fun renameGroupWritesNowAndUpdatesList() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.renameGroup("AA:BB", 0, "trip"); advanceUntilIdle()
        assertEquals("TRIP", vm.snapshot.value!!.groups[0].name)
        assertEquals(null, vm.message.value)
    }

    @Test fun editSlotPlansChangeOrSaysWhy() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.editSlot(0, 0, "RPT", 146.94, -0.6, "100.0")
        assertEquals(146_340_000L, vm.changes.value.single().after.txHz)
        vm.editSlot(0, 0, "RPT", 146.94, 0.0, "zzz")
        assertTrue(vm.message.value!!.startsWith("Tone"))
    }

    @Test fun tuneUpdatesSlotsAndLastKnown() = runTest(dispatcher) {
        com.eastmanlabs.hamcompanion.radio.ferrite.FerriteSlots.last.value = emptyList()
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val vm = feSetup(fe)
        assertEquals(146.52, vm.lastKnownMhz.value!!, 1e-6)
        vm.tune("50:F8", 0, "147.000"); advanceUntilIdle()
        assertNull(vm.message.value)
        assertEquals(147_000_000L, vm.slots.value[0].hz)
        assertEquals(147.0, vm.lastKnownMhz.value!!, 1e-6)
    }

    @Test fun tuneRejectsBadInput() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val vm = feSetup(fe)
        for (bad in listOf("abc", "", "  ", "-5", "43095.48896", "5000")) {
            vm.tune("50:F8", 0, bad); advanceUntilIdle()
            assertEquals("Type a frequency in MHz.", vm.message.value)
        }
        assertTrue(fe.slotWrites.isEmpty())
    }

    @Test fun tuneNeedsFerrite() = runTest(dispatcher) {
        val (_, vm) = setup()
        vm.tune("AA:BB", 0, "146.52"); advanceUntilIdle()
        assertEquals("Tuning needs the RT-950 Pro on Ferrite.", vm.message.value)
    }

    @Test fun js8WatchOpensHubAndSendsAfterConfirmPath() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val busy = MutableStateFlow<String?>(null)
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), busy, keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950),
            rt950 = { a, ask -> com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(fe, a, busy, ask, quietMs = 300) })
        vm.js8Watch("50:F8")
        runCurrent(); advanceTimeBy(2_000); runCurrent()
        assertTrue(vm.js8Watching.value)
        assertEquals("JS8", busy.value)
        assertEquals("N0CALL HELLO", vm.js8.value!!.heard.single().text)
        assertTrue(fe.keys.contains(14))
        vm.read("50:F8")
        assertEquals("The radio is busy — wait for the current read or write to finish.", vm.message.value)
        vm.js8Send("hello there"); runCurrent()
        assertEquals("HELLO THERE", fe.js8Sent)
        vm.js8Answer(0); runCurrent()
        assertEquals(0, fe.js8Answered)
        vm.js8Cq(); runCurrent()
        assertTrue(fe.js8Cq)
        vm.js8Halt(); runCurrent()
        assertTrue(fe.js8Halted)
        vm.js8Stop(); advanceUntilIdle()
        assertFalse(vm.js8Watching.value)
        assertNull(busy.value)
        assertNull(vm.js8.value)
    }

    @Test fun js8WatchClaimsTheRadioAndReleasesAprsFirst() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val busy = MutableStateFlow<String?>(null)
        var released = false
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), busy, keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950),
            rt950 = { a, ask -> com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(fe, a, busy, ask, quietMs = 300) },
            beforeJs8 = { released = true; assertEquals("JS8", busy.value) })
        vm.js8Watch("50:F8")
        assertEquals("Opening JS8…", vm.progress.value)
        runCurrent()
        assertTrue(released)
        assertEquals("JS8", busy.value)
        vm.js8Stop(); advanceUntilIdle()
        assertNull(busy.value)
    }

    @Test fun js8LeavesStockFerriteKeysAlone() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        fe.uiText = "screen home \"Home\" title=\"Home\"\n"
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950),
            rt950 = { a, ask -> com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(fe, a, MutableStateFlow(null), ask, quietMs = 300) })
        vm.js8Watch("50:F8"); advanceUntilIdle()
        assertFalse(vm.js8Watching.value)
        assertTrue(fe.keys.isEmpty())
        assertTrue(vm.message.value!!, vm.message.value!!.contains("Hiram"))
    }

    @Test fun tunePausesAprs() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite()
        val busy = MutableStateFlow<String?>(null)
        val seen = mutableListOf<String?>()
        backgroundScope.launch { busy.collect { seen += it } }
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), StagingViewModel(db.staging()), MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950),
            rt950 = { a, ask -> com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(fe, a, busy, ask, quietMs = 300) })
        vm.read("50:F8"); advanceUntilIdle()
        seen.clear()
        vm.tune("50:F8", 1, "146.52"); advanceUntilIdle()
        assertTrue(seen.toString(), "tuning radio" in seen)
        assertNull(busy.value)
    }

    @Test fun savesGroupOrPickedChannelsAsPreset() = runTest(dispatcher) {
        val (staging, vm) = setup()
        vm.selectStaged(0); vm.tapSlot(0, 1) // planned channels count: you save what you see
        vm.savePreset("Home", 0); advanceUntilIdle()
        assertEquals(listOf("OLDCH", "NI6BB"), vm.presets.value.single().channels.map { it.name })
        assertEquals("Saved 2 channels as Home. Find it in + Add channels.", vm.message.value)
        vm.savePreset("One", 0, setOf(1, 2)); advanceUntilIdle()
        assertEquals(listOf("NI6BB"), vm.presets.value[1].channels.map { it.name })
        vm.savePreset("None", 0, setOf(2)); advanceUntilIdle()
        assertEquals(2, vm.presets.value.size); assertEquals("No channels to save.", vm.message.value)
        assertTrue(radio.writes.isEmpty())
        vm.importPreset("home", parsePresetFile("Name,RX Freq,TX Freq\nA,146.52,RX only")); advanceUntilIdle() // replaces "Home"
        assertEquals("Saved 1 channel, 1 receive-only as home.", vm.message.value); assertEquals(listOf("home", "One"), vm.presets.value.map { it.name })
        vm.savePreset("Home", 0); advanceUntilIdle()
        val again = RadioProgramViewModel(radio, RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher)
        advanceUntilIdle(); assertEquals(listOf("Home", "One"), again.presets.value.map { it.name })
        again.deletePreset("Home"); advanceUntilIdle(); assertEquals(listOf("One"), again.presets.value.map { it.name })
    }

    private fun twoGroups() = FakeRadio(listOf(listOf(ch(0, "ALPHA"), ch(1, "BRAVO"), emptyCh(2)), listOf(ch(0, "CHARLIE"), emptyCh(1), emptyCh(2)), listOf(emptyCh(0), emptyCh(1))))

    @Test fun onePresetKeepsSeveralGroupsApart() = runTest(dispatcher) {
        val staging = StagingViewModel(db.staging())
        val from = RadioProgramViewModel(twoGroups(), RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher)
        from.read("AA:BB"); advanceUntilIdle()
        assertEquals(listOf(0 to 2, 1 to 1), from.filledGroups().map { it.first to it.third })
        from.savePreset("Both", listOf(0, 1)); advanceUntilIdle()
        val preset = from.presets.value.single()
        assertEquals(listOf(listOf("ALPHA", "BRAVO"), listOf("CHARLIE")), preset.split.map { (_, c) -> c.map { it.name } })
        assertTrue(preset.about, preset.about.startsWith("2 groups: "))

        val empty = FakeRadio(List(3) { listOf(emptyCh(0), emptyCh(1)) })
        val to = RadioProgramViewModel(empty, RadioFiles(tmp.newFolder()), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher)
        to.read("CC:DD"); advanceUntilIdle()
        to.addPreset(preset, 1); advanceUntilIdle() // from the group on screen
        assertEquals(listOf(Triple(1, 0, "ALPHA"), Triple(1, 1, "BRAVO"), Triple(2, 0, "CHARLIE")), to.changes.value.map { Triple(it.group, it.slot, it.after.nameText) })
        assertTrue(to.message.value!!, to.message.value!!.startsWith("Ready to write: 2 in ") && "To add" !in to.message.value!!)
        assertTrue(empty.writes.isEmpty())
    }

    @Test fun groupsThatDontFitStayInTheList() = runTest(dispatcher) {
        val staging = StagingViewModel(db.staging())
        val vm = RadioProgramViewModel(twoGroups(), RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher)
        vm.read("AA:BB"); advanceUntilIdle()
        vm.savePreset("Both", listOf(0, 1)); advanceUntilIdle()
        vm.addPreset(vm.presets.value.single(), 2); advanceUntilIdle() // the last group: nowhere for the second part
        assertEquals(listOf(2 to 0, 2 to 1), vm.changes.value.map { it.group to it.slot })
        assertEquals(3, staging.items.value.size)
        assertTrue(vm.message.value!!, vm.message.value!!.endsWith("1 didn't fit or can't go on this radio, and is still in To add."))
    }

    @Test fun roomCountsWhatIsAlreadyWaiting() = runTest(dispatcher) {
        val (staging, vm) = setup() // 3 channels, 1 used, 2 stations waiting
        assertEquals(ZoneRoom("Group 1", 3, 0), vm.room(0))
        staging.remove(0); advanceUntilIdle()
        assertEquals(1, vm.room(0).free)
        vm.fillGroup(0)
        assertEquals(1, vm.room(0).free) // placed now, not waiting: still one left
    }

    @Test fun roomBeforeReadingIsWhatTheRadioHolds() {
        val R = com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950
        assertEquals(listOf(30, 99, 256, 100, 64), com.eastmanlabs.hamcompanion.radio.RadioModel.entries.map { zoneMax(it) })
        assertEquals(256, zoneMax(R, ferrite = true))
    }

    @Test fun lockedChannelsDontCountAsRoom() = runTest(dispatcher) {
        val vm = groupSetup(radio, com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950, rt = com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950())
        assertEquals(99, vm.room(0).holds)
        assertEquals(69, vm.room(9).holds) // 961-990 are never written
    }

    @Test fun fillsAFerriteZoneToItsMaximumAndWritesIt() = runTest(dispatcher) {
        val fe = com.eastmanlabs.hamcompanion.radio.ferrite.FakeFerrite().apply { channels.clear() }
        val staging = StagingViewModel(db.staging())
        staging.addAll((0 until 260).map { com.eastmanlabs.hamcompanion.export.Channel("CH$it", rpt("CH$it", 144.0 + it * 0.0125)) }); advanceUntilIdle()
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950),
            rt950 = { a, ask -> com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(fe, a, MutableStateFlow(null), ask, quietMs = 300) })
        vm.read("50:F8"); advanceUntilIdle()
        val zone = vm.snapshot.value!!.groups.first().index
        assertEquals(FE_ZONE_MAX, vm.room(zone).holds)
        vm.fillGroup(zone)
        assertEquals(FE_ZONE_MAX, vm.changes.value.size)
        assertEquals("4 stations didn't fit — group ${zone + 1} is full.", vm.message.value)
        vm.writeAll("50:F8"); advanceUntilIdle()
        assertTrue(vm.result.value!!.allOk)
        assertEquals(FE_ZONE_MAX, fe.channels.size); assertEquals(4, staging.items.value.size)
    }

    @Test fun refusedReadLeavesTheOthersLinkOpen() = runTest(dispatcher) {
        // Winlink claims the radio while the read is still connecting.
        val busy = MutableStateFlow<String?>(null)
        val slow = object : com.eastmanlabs.hamcompanion.radio.RadioLink by radio {
            override suspend fun connect(address: String) { radio.connect(address); busy.value = "winlink" }
        }
        radio.close()
        val vm = RadioProgramViewModel(slow, RadioFiles(tmp.root), StagingViewModel(db.staging()), busy, keepLinkOpen = { false }, io = dispatcher)
        vm.read("AA:BB"); advanceUntilIdle()
        assertTrue(vm.message.value!!.contains("busy")); assertNull(vm.snapshot.value)
        assertEquals("winlink", busy.value)
        assertEquals(com.eastmanlabs.hamcompanion.radio.LinkState.Connected, radio.connectionState.value)
    }

    @Test fun aRadioTheAppCanOnlyReadTakesNoChanges() = runTest(dispatcher) {
        val staging = StagingViewModel(db.staging()); staging.add(rpt("NI6BB", 146.88, input = 146.28)); advanceUntilIdle()
        val record = ByteArray(40).also { b -> "HOME".toByteArray().copyInto(b); b[14] = 0; b[15] = 0x5A; b[16] = 0xBB.toByte(); b[17] = 8 }
        val zone = ByteArray(22).also { b -> b[0] = 3; b[2] = 1; "Mine".toByteArray().copyInto(b, 4) }
        val image = com.eastmanlabs.hamcompanion.radio.dm32.Dm32Image(com.eastmanlabs.hamcompanion.radio.dm32.Dm32Firmware.WaveX, mapOf(0 to zone, 1 to record))
        val s = com.eastmanlabs.hamcompanion.radio.dm32.dm32Snapshot("cable", "WaveX 1.8", image, 1)
        val vm = RadioProgramViewModel(radio, RadioFiles(tmp.root), staging, MutableStateFlow(null), keepLinkOpen = { true }, io = dispatcher,
            model = MutableStateFlow(com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32), dm32 = { object : com.eastmanlabs.hamcompanion.radio.ChannelProgrammer {
                override suspend fun readAll(progress: (String) -> Unit) = s
                override suspend fun write(snapshot: com.eastmanlabs.hamcompanion.radio.RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit) = error("wrote")
            } })
        vm.read("cable"); advanceUntilIdle()
        assertEquals("Mine", vm.snapshot.value!!.groups.single().name); assertEquals(1, vm.backups.value.size)
        val tries = listOf<() -> Unit>({ vm.clearGroup(0) }, { vm.clearSlots(0, setOf(0)) }, { vm.selectStaged(0); vm.tapSlot(0, 0) }, { vm.fillGroup(0) },
            { vm.restore(vm.backups.value.single()) }, { vm.deleteGroup("cable", 0) }, { vm.renameSlot(0, 0, "NEW") })
        tries.forEachIndexed { i, t -> vm.message.value = null; t(); advanceUntilIdle(); assertNotNull("try $i", vm.message.value); assertTrue(vm.changes.value.isEmpty()) }
        assertNull(vm.room(0).free)
    }
}
