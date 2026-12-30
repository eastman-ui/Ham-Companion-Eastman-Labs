// From XARA (https://github.com/NR5P/xara), MIT License, copyright (c) 2026 x0rro. See THIRD-PARTY-NOTICES.md.
// Trimmed to what Ham Companion uses. The package and names must match the native library's.
package io.github.x0rro.xara

internal object Native {
    /** Starts the modem with command-line options; returns a handle, or 0 if one is already running. */
    external fun start(args: Array<String>): Long
    external fun running(handle: Long): Boolean
    /** Stops the modem, releasing the transmitter first, and frees the handle. Returns the exit status. */
    external fun stop(handle: Long): Int
    external fun nextLog(): String?
    external fun serialIn(data: ByteArray, n: Int)
    external fun serialOut(buf: ByteArray, waitMs: Int): Int
    external fun serialFailed(why: String)
    /** 0 tuned, 1 no radio open, 2 not confirmed, 3 the radio reported another frequency. */
    external fun trusdxTune(hz: Long): Int
}
