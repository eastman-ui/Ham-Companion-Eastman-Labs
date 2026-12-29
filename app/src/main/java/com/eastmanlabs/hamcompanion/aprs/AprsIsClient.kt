package com.eastmanlabs.hamcompanion.aprs

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.radio.LinkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.io.Writer
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/** Receive-only login: passcode -1 means APRS-IS will never accept a packet from this connection. */
fun loginLine(call: String, filter: String) = "user $call pass -1 vers HamCompanion 0.2 filter $filter"

fun rangeFilter(lat: Double, lon: Double, km: Int, call: String) =
    String.format(Locale.US, "r/%.2f/%.2f/%d g/%s*", lat, lon, km, call)

/** Before the first location fix: only packets about [call], no area. */
fun callFilter(call: String) = "g/$call*"

fun needsRefilter(oldLat: Double, oldLon: Double, lat: Double, lon: Double, km: Int): Boolean =
    distanceMiles(oldLat, oldLon, lat, lon) * 1.609344 > km / 4.0

/** Reads APRS-IS. Writes only the login and "#filter" lines, never a packet. */
class AprsIsClient(
    private val host: String = "rotate.aprs2.net",
    private val port: Int = 14580,
    private val backoffMs: List<Long> = listOf(2_000, 5_000, 15_000, 60_000),
) {
    private val _state = MutableStateFlow(LinkState.Off)
    val state: StateFlow<LinkState> = _state
    private val lock = Mutex()
    private var writer: Writer? = null

    /** The newest lines() session; older ones still winding down must not touch state or writer. */
    @Volatile private var owner: Any? = null

    /** Emits packet lines (server comments dropped), reconnecting with backoff until collection stops. */
    fun lines(call: String, filter: () -> String): Flow<String> = flow {
        val me = Any()
        owner = me
        fun mine() = owner === me
        var attempt = 0
        try {
            while (true) {
                if (mine()) _state.value = LinkState.Connecting
                var connectedAt = 0L
                try {
                    Socket().use { s ->
                        coroutineScope {
                            // Cancelling must close the socket, or a blocked readLine() keeps the old session alive.
                            // Undispatched: started normally, a cancel before its first turn would mean it never runs.
                            val closer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { runCatching { s.close() } } }
                            try {
                                s.connect(InetSocketAddress(host, port), 15_000)
                                s.soTimeout = 90_000 // servers send a # keepalive every ~20 s; silence means a dead link
                                val w = s.getOutputStream().bufferedWriter()
                                lock.withLock { w.write(loginLine(call, filter()) + "\r\n"); w.flush(); if (mine()) writer = w }
                                if (mine()) _state.value = LinkState.Connected
                                connectedAt = System.currentTimeMillis()
                                val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                                while (true) {
                                    val line = r.readLine() ?: break
                                    if (line.isNotEmpty() && !line.startsWith("#")) emit(line)
                                }
                            } finally { closer.cancel() }
                        }
                    }
                } catch (e: IOException) { /* reconnect below */ }
                lock.withLock { if (mine()) writer = null }
                if (connectedAt > 0 && System.currentTimeMillis() - connectedAt > 5 * 60_000) attempt = 0
                if (mine()) _state.value = LinkState.Connecting
                delay(backoffMs[minOf(attempt, backoffMs.lastIndex)])
                attempt++
            }
        } finally {
            withContext(NonCancellable) {
                lock.withLock { if (mine()) { writer = null; owner = null; _state.value = LinkState.Off } }
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Changes the server-side filter on the open connection (no-op when disconnected; the next login uses the new filter). */
    suspend fun setFilter(f: String) = lock.withLock {
        runCatching { writer?.apply { write("#filter $f\r\n"); flush() } }
        Unit
    }
}
