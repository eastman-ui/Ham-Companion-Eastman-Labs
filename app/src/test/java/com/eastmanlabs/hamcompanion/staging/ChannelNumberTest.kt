package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.radio.RadioModel
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelNumberTest {
    @Test fun miniCountsOnAcrossGroupsAndOthersStartAgain() {
        assertEquals(201, channelNumber(RadioModel.Uv5rMini, 2, 0)); assertEquals("Channel 201", where(RadioModel.Uv5rMini, 2, 0))
        assertEquals(1, channelNumber(RadioModel.UvPro, 2, 0)); assertEquals("Group 3 ch 1", where(RadioModel.UvPro, 2, 0))
    }

    @Test fun oneChangeIsNotPlural() {
        assertEquals("1 change", counted(1, "change")); assertEquals("83 changes", counted(83, "change"))
    }
}
