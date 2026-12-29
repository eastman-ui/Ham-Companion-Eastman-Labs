package com.eastmanlabs.hamcompanion.geo

import org.junit.Assert.assertEquals
import org.junit.Test

class GridTest {
    @Test fun toledo() = assertEquals("EN81cq", maidenhead(41.70, -83.80))
    // Moved from PocketPacket's WinlinkTest (see THIRD-PARTY-NOTICES.md).
    @Test fun losAngeles() = assertEquals("DM04vb", maidenhead(34.0522, -118.2437))
    @Test fun oslo() = assertEquals("JO59jv", maidenhead(59.913, 10.752))
}
