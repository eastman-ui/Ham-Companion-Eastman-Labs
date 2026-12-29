package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.ByteStream

/** A byte pipe to a Winlink gateway or the CMS that B2fSession runs over. */
interface Transport {
    /** Connects; returns the inbound stream. Throws IOException with a short reason ("NO ANSWER", "BUSY", ...). */
    suspend fun connect(myCall: String, gateway: String): ByteStream
    fun write(bytes: ByteArray)
    suspend fun close()
}
