package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.geo.distanceMiles

private const val DEDUP_MS = 30_000L
private const val MIN_MOVE_M = 30.0
private val GENERIC_HOP = Regex("^(WIDE|RELAY|TRACE|TCPIP|TCPXX|NOGATE|RFONLY)")

/** Turns packets from either source into stored stations, tracks and inbox messages. */
class AprsRepository(
    private val dao: AprsDao,
    private val myCall: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
    /** The call the app sends as, SSID included. */
    private val aprsCall: () -> String,
) {
    companion object {
        @Volatile private var only: AprsRepository? = null
        /** The app's own. Shared, so a packet that arrives two ways is noticed. */
        fun of(ctx: android.content.Context): AprsRepository = only ?: synchronized(this) {
            only ?: ListenPrefs(ctx).let { p -> AprsRepository(AprsDb.get(ctx.applicationContext).aprs(), { p.callsign }, aprsCall = { p.aprsCall }) }.also { only = it }
        }
    }

    private val seen = LinkedHashMap<String, Long>()

    private val _toMe = kotlinx.coroutines.flow.MutableSharedFlow<Aprs.MessageTo>(extraBufferCapacity = 64)
    /** Every message to the operator as it's heard, repeats included: a repeat means its sender didn't get the confirmation. */
    val toMe: kotlinx.coroutines.flow.SharedFlow<Aprs.MessageTo> get() = _toMe

    /** False when the packet repeats one seen in the last 30 s (an RF copy then only marks the station as heard on RF). */
    suspend fun ingest(p: RawPacket): Boolean {
        val t = now()
        val parsed = parseAprs(p)
        val call = parsed.station
        val key = p.source + "\u0000" + p.info.trimEnd()
        synchronized(seen) {
            seen.entries.removeAll { t - it.value > DEDUP_MS }
            if (key in seen) null else { seen[key] = t; Unit }
        } ?: run {
            if (p.via == Via.RF) dao.markRf(call)
            return false
        }

        dao.insertRaw(RawLog(call = call, tnc2 = p.tnc2(), via = p.via, at = t))
        val old = dao.station(call)
        val position = parsed as? Aprs.Position
        val wx = position?.weather ?: (parsed as? Aprs.WeatherOnly)?.weather
        val symbol = position?.let { "${it.symTable}${it.symCode}" } ?: old?.symbol
        dao.upsert(HeardStation(
            call = call,
            symbol = symbol,
            lat = position?.lat ?: old?.lat,
            lon = position?.lon ?: old?.lon,
            comment = when (parsed) {
                is Aprs.Position -> parsed.comment.ifEmpty { null }
                is Aprs.Status -> parsed.text.ifEmpty { null }
                is Aprs.WeatherOnly -> parsed.comment.ifEmpty { null }
                else -> null
            } ?: old?.comment,
            weather = wx?.let { weatherText(it).ifEmpty { null } } ?: old?.weather,
            rfEver = (old?.rfEver ?: false) || p.via == Via.RF,
            isEver = (old?.isEver ?: false) || p.via == Via.IS,
            isDigi = (old?.isDigi ?: false) || symbol?.getOrNull(1) == '#',
            isIgate = (old?.isIgate ?: false) || symbol?.getOrNull(1) == '&',
            lastHeard = t,
            lastPacket = when (parsed) {
                is Aprs.MessageTo -> "→ ${parsed.addressee.trim()}: ${parsed.text.trim()}"
                is Aprs.Position, is Aprs.Status, is Aprs.WeatherOnly -> null
                else -> old?.lastPacket
            },
        ))
        if (position != null) {
            val last = dao.lastFix(call)
            if (last == null || distanceMiles(last.lat, last.lon, position.lat, position.lon) * 1609.344 > MIN_MOVE_M)
                dao.insertFix(PositionFix(call = call, lat = position.lat, lon = position.lon, at = t))
        }
        p.path.filter { it.used && !GENERIC_HOP.containsMatchIn(it.call) }.forEach { mark(it.call, t, p.via, digi = true) }
        p.gatedBy?.let { mark(it, t, p.via, igate = true) }
        // A retry repeats its message id. Without an id (WXBOT) the same text is a copy only for a few seconds, such as an
        // iGate's rebroadcast of an internet reply; later it is a new answer, because the forecast didn't change.
        if (parsed is Aprs.MessageTo && isForMe(parsed.addressee) &&
            dao.sameMessageCount(parsed.station, parsed.text, parsed.id, since = if (parsed.id == null) t - DEDUP_MS else 0L) == 0) {
            dao.insertInbox(InboxMessage(from = parsed.station, to = parsed.addressee.uppercase(), text = parsed.text, msgId = parsed.id, at = t))
        }
        if (parsed is Aprs.MessageTo && isForMe(parsed.addressee)) _toMe.tryEmit(parsed)
        if (parsed is Aprs.Ack && isAppCall(parsed.addressee)) dao.insertAck(AprsAck(parsed.station.uppercase(), parsed.id, t))
        if (parsed is Aprs.Rej && isAppCall(parsed.addressee)) dao.insertAck(AprsAck(parsed.station.uppercase(), parsed.id, t, rejected = true))
        return true
    }

    /** An ack answers the exact call that sent: another of the operator's radios may have used the same message id. */
    private fun isAppCall(addressee: String) = aprsCall().isNotBlank() && addressee.trim().equals(aprsCall().trim(), ignoreCase = true)

    private fun isForMe(addressee: String): Boolean {
        val base = myCall().trim().uppercase().substringBefore('-')
        if (base.isEmpty()) return false
        val a = addressee.trim().uppercase()
        return a == base || a.startsWith("$base-")
    }

    private suspend fun mark(call: String, t: Long, via: Via, digi: Boolean = false, igate: Boolean = false) {
        val old = dao.station(call)
        val rf = via == Via.RF; val net = via == Via.IS
        dao.upsert(
            old?.copy(isDigi = old.isDigi || digi, isIgate = old.isIgate || igate, lastHeard = maxOf(old.lastHeard, t),
                rfEver = old.rfEver || rf, isEver = old.isEver || net)
                ?: HeardStation(call, null, null, null, null, null, rf, digi, igate, t, isEver = net),
        )
    }

    suspend fun prune(retentionHours: Int) = dao.prune(now() - retentionHours * 3_600_000L)
}
