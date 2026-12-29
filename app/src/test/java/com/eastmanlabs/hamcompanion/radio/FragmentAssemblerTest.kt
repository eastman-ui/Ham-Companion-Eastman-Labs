package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FragmentAssemblerTest {
    private fun f(id: Int, final: Boolean, vararg d: Int) = TncFragment(final, id, ByteArray(d.size) { d[it].toByte() }, null)

    @Test fun singleFinalFragment() = assertArrayEquals(byteArrayOf(1, 2, 3), FragmentAssembler().add(f(0, true, 1, 2, 3)))

    @Test fun threeFragmentsJoin() {
        val a = FragmentAssembler()
        assertNull(a.add(f(0, false, 1)))
        assertNull(a.add(f(1, false, 2)))
        assertArrayEquals(byteArrayOf(1, 2, 3), a.add(f(2, true, 3)))
    }

    @Test fun newIdZeroResetsPartial() {
        val a = FragmentAssembler()
        assertNull(a.add(f(0, false, 9)))
        assertArrayEquals(byteArrayOf(0xB), a.add(f(0, true, 0xB)))
    }

    @Test fun gapDropsFrame() {
        val a = FragmentAssembler()
        assertNull(a.add(f(0, false, 1)))
        assertNull(a.add(f(2, true, 3)))
        assertArrayEquals(byteArrayOf(4), a.add(f(0, true, 4)))
    }

    @Test fun oversizeDropped() {
        val a = FragmentAssembler()
        val big = IntArray(600) { 1 }
        assertNull(a.add(f(0, false, *big)))
        assertNull(a.add(f(1, true, *big)))
        assertArrayEquals(byteArrayOf(5), a.add(f(0, true, 5)))
    }

    @Test fun channelIdStripped() {
        val t = decodeTncFragment(byteArrayOf(0xC0.toByte(), 0x41, 0x42, 0x05))
        assertEquals(true, t.isFinal); assertEquals(0, t.fragmentId); assertEquals(5, t.channelId)
        assertArrayEquals(byteArrayOf(0x41, 0x42), t.data)
        val u = decodeTncFragment(byteArrayOf(0x83.toByte(), 0x41))
        assertEquals(3, u.fragmentId); assertNull(u.channelId); assertArrayEquals(byteArrayOf(0x41), u.data)
    }

    /** Review finding: a header-only body with the channel flag used to throw and kill the app. */
    @Test fun headerOnlyBodyDoesNotThrow() {
        listOf(byteArrayOf(0x40), byteArrayOf(0xC0.toByte()), byteArrayOf()).forEach { b ->
            assertEquals(0, decodeTncFragment(b).data.size)
        }
    }
}
