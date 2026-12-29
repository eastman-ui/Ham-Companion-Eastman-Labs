package com.eastmanlabs.hamcompanion.radio

import java.io.ByteArrayOutputStream

private const val MAX_FRAME = 1024

/** Joins DATA_RXD fragments (ids 0, 1, 2…) into one AX.25 frame. Any gap or overflow drops the partial frame. */
class FragmentAssembler {
    private val buf = ByteArrayOutputStream()
    private var next = 0

    fun add(f: TncFragment): ByteArray? {
        if (f.fragmentId == 0) { buf.reset(); next = 0 }
        if (f.fragmentId != next) { buf.reset(); next = 0; return null }
        buf.write(f.data); next++
        if (buf.size() > MAX_FRAME) { buf.reset(); next = 0; return null }
        if (!f.isFinal) return null
        return buf.toByteArray().also { buf.reset(); next = 0 }
    }
}
