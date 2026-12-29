package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GattWriteTest {
    @Test fun busyWriteIsRetriedThenSucceeds() = runTest {
        // code 201 = ERROR_GATT_WRITE_REQUEST_BUSY: the previous write hasn't completed yet (seen uploading channels)
        val codes = ArrayDeque(listOf(201, 201, 0))
        var tries = 0; var awaited = 0
        gattWrite(write = { tries++; codes.removeFirst() }, awaitDone = { awaited++ })
        assertEquals(3, tries); assertEquals(1, awaited)
    }

    @Test fun otherErrorsFailAtOnce() = runTest {
        var tries = 0
        try { gattWrite(write = { tries++; 6 }, awaitDone = {}); fail() } catch (e: RadioError) { assertTrue(e.message!!.contains("code 6")) }
        assertEquals(1, tries)
    }

    @Test fun staysBusyGivesUp() = runTest {
        try { gattWrite(write = { 201 }, awaitDone = {}); fail() } catch (e: RadioError) { assertTrue(e.message!!.contains("busy")) }
    }
}
