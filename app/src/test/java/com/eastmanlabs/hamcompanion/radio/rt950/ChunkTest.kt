package com.eastmanlabs.hamcompanion.radio.rt950

import org.junit.Assert.assertEquals
import org.junit.Test

class ChunkTest {
    @Test fun chunksOf20() = assertEquals(listOf(20, 20, 5), chunks(ByteArray(45)).map { it.size })
}
