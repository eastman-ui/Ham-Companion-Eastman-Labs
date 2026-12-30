package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.sdr.BalloonFix
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.Locale
import java.util.UUID

// Weather balloons heard by volunteers around the world, from SondeHub (CC BY-SA 2.0), no key.
// They ask apps to load the list once and then follow their live feed instead of asking again and again.
private const val HUB = "https://api.v2.sondehub.org"
private const val METERS_PER_MILE = 1609.344
/** The most that is asked for around the middle of the map, and the least, so that small moves don't ask again. */
private const val MOST_MILES = 500.0; private const val LEAST_MILES = 150.0
/** Balloons not heard for longer than this aren't asked for, or followed. */
private const val RECENT_S = 3 * 3600; internal const val FLYING_MS = 20 * 60_000L
private const val GAP_MS = 10_000L; private const val RETRY_HUB_MS = 30_000L; private const val REFUSED_MS = 10 * 60_000L
/** After the map was closed this long, the list is loaded again: the feed doesn't tell what was missed. */
private const val AWAY_MS = 5 * 60_000L
private const val MOST_FOLLOWED = 100

/** SondeHub said no: too many requests from here. */
class HubRefused : IOException("SondeHub refused")

private fun JSONObject.num(k: String) = optDouble(k).takeUnless { it.isNaN() || it.isInfinite() }
private fun JSONObject.text(k: String) = if (isNull(k)) null else optString(k).trim().ifEmpty { null }
/** What a serial number may hold; it becomes part of a topic's name. */
private val PLAIN = Regex("[A-Za-z0-9._-]{1,40}")
private fun time(s: String?): Long? = runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()

/** Null for a place that doesn't exist, which the map can't show. Longitudes may run on to 360. */
private fun place(lat: Double?, lon: Double?): Pair<Double, Double>? =
    if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..360.0) null else lat to if (lon > 180) lon - 360 else lon

/** One balloon's message. A balloon's clock runs a few seconds ahead, so it is never taken as later than [now]. */
internal fun parseSonde(o: JSONObject, now: Long): Balloon? {
    val serial = o.text("serial")?.takeIf(PLAIN::matches) ?: return null; val (lat, lon) = place(o.num("lat"), o.num("lon")) ?: return null; val alt = o.num("alt") ?: return null
    val type = o.text("subtype") ?: o.text("type") ?: ""; val maker = o.text("manufacturer")?.takeUnless { type.startsWith(it, true) }
    val fix = BalloonFix(listOfNotNull(maker, type).joinToString(" ").trim().ifEmpty { "Weather balloon" }, serial, lat, lon, alt, o.num("vel_v"), o.num("vel_h"), o.num("heading"))
    val at = minOf(time(o.text("datetime")) ?: return null, now)
    val air = AirReading(o.num("temp")?.takeIf { it > -200 }, o.num("humidity")?.takeIf { it in 0.0..100.0 }, o.num("pressure")?.takeIf { it > 0 }).takeUnless { it.celsius == null && it.humidity == null && it.hpa == null }
    return Balloon(0, fix, ((o.num("tx_frequency") ?: o.num("frequency") ?: 0.0) * 1e6).toLong(), at, 1, listOf(lat to lon), alt, air)
}

/** SondeHub's list, by serial number. One it can't make sense of is left out. */
internal fun parseSondes(json: String, now: Long): List<Balloon> {
    // An empty answer comes as a list.
    if (json.trimStart().startsWith("[")) return emptyList()
    val o = JSONObject(json); return o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.let { parseSonde(it, now) } }.toList()
}

/** Where a balloon is and will go, sent about once a minute. */
internal class HubPrediction(val serial: String, val lat: Double, val lon: Double, val meters: Double, val climb: Double?, val at: Long, val landing: Landing?)

internal fun parsePrediction(json: String, now: Long): HubPrediction? {
    val o = JSONObject(json); val p = o.optJSONArray("position") ?: return null; val a = o.optJSONArray("data") ?: o.text("data")?.let { runCatching { JSONArray(it) }.getOrNull() } ?: JSONArray()
    val ahead = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { q -> place(q.num("lat"), q.num("lon"))?.let { (la, lo) -> Triple(la, lo, q.optLong("time") * 1000) } }
    val (lat, lon) = place(p.optDouble(1), p.optDouble(0)) ?: return null
    val down = o.optBoolean("descending")
    return HubPrediction(o.text("serial") ?: return null, lat, lon, o.num("altitude") ?: return null, if (down) o.num("descent_rate")?.let { -Math.abs(it) } else o.num("ascent_rate"), minOf(time(o.text("datetime")) ?: now, now),
        ahead.lastOrNull()?.takeIf { ahead.size > 1 && !o.optBoolean("landed") }?.let { Landing(it.first, it.second, it.third, ahead.map { q -> q.first to q.second }) })
}

/** The few messages of MQTT 3.1.1 that listening needs. */
internal object Mqtt {
    val PING = byteArrayOf(0xC0.toByte(), 0)
    private fun text(s: String) = s.toByteArray().let { byteArrayOf((it.size shr 8).toByte(), it.size.toByte()) + it }
    private fun packet(kind: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(); out.write(kind); var n = body.size
        do { val b = n and 127; n = n shr 7; out.write(if (n > 0) b or 128 else b) } while (n > 0)
        out.write(body); return out.toByteArray()
    }
    fun connect(id: String) = packet(0x10, text("MQTT") + byteArrayOf(4, 2, 0, 60) + text(id))
    fun subscribe(topics: Collection<String>) = packet(0x82, topics.fold(byteArrayOf(0, 1)) { a, t -> a + text(t) + 0 })
    fun unsubscribe(topics: Collection<String>) = packet(0xA2, topics.fold(byteArrayOf(0, 1)) { a, t -> a + text(t) })

    /** Puts packets back together: one may be split over several pieces, or share one. */
    class Reader(private val onReady: (Boolean) -> Unit, private val onMessage: (String, ByteArray) -> Unit) {
        private var have = ByteArray(0)
        fun add(piece: ByteArray) {
            have += piece; var from = 0
            while (true) {
                var i = from + 1; var size = 0; var shift = 0
                while (true) { if (i >= have.size) return keep(from); val b = have[i++].toInt(); size = size or ((b and 127) shl shift); shift += 7; if (b >= 0) break; if (shift > 21) throw IOException("Not MQTT") }
                if (size > 4_000_000) throw IOException("Too long"); if (i + size > have.size) return keep(from)
                when ((have[from].toInt() and 255) shr 4) {
                    2 -> onReady(size >= 2 && have[i + 1].toInt() == 0)
                    3 -> if (size >= 2) {
                        val n = ((have[i].toInt() and 255) shl 8) or (have[i + 1].toInt() and 255); val body = 2 + n + if (have[from].toInt() and 6 != 0) 2 else 0
                        if (body <= size) onMessage(String(have, i + 2, n), have.copyOfRange(i + body, i + size))
                    }
                }
                from = i + size
            }
        }
        private fun keep(from: Int) { have = have.copyOfRange(from, have.size) }
    }
}

/** What sends live messages about the topics asked for. */
interface BalloonFeed {
    val live: Boolean
    fun want(topics: Set<String>)
    /** Stays connected until cancelled, and calls [onMessage] from another thread. */
    suspend fun run(onMessage: (String, ByteArray) -> Unit)
}

class HubFeed : BalloonFeed {
    @Volatile override var live = false; private set
    private var topics = emptySet<String>(); private var socket: WebSocket? = null
    private val client by lazy { OkHttpClient() }

    @Synchronized override fun want(topics: Set<String>) {
        val new = topics - this.topics; val old = this.topics - topics; this.topics = topics
        if (live) socket?.let { s -> if (new.isNotEmpty()) s.send(Mqtt.subscribe(new).toByteString()); if (old.isNotEmpty()) s.send(Mqtt.unsubscribe(old).toByteString()) }
    }
    @Synchronized private fun ready(s: WebSocket) { socket = s; live = true; if (topics.isNotEmpty()) s.send(Mqtt.subscribe(topics).toByteString()) }
    @Synchronized private fun gone() { socket = null; live = false }

    override suspend fun run(onMessage: (String, ByteArray) -> Unit) {
        var wait = 5_000L
        while (true) {
            val began = System.currentTimeMillis()
            try { connect(onMessage) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            wait = if (System.currentTimeMillis() - began > 120_000) 5_000L else minOf(wait * 2, 300_000L)
            delay(wait)
        }
    }

    private suspend fun connect(onMessage: (String, ByteArray) -> Unit) {
        val at = withContext(Dispatchers.IO) { get("$HUB/sondes/websocket") }.trim(); if (!at.startsWith("wss://")) throw IOException("No feed")
        val over = CompletableDeferred<Unit>(); var heard = System.currentTimeMillis()
        val s = client.newWebSocket(Request.Builder().url(at).header("Sec-WebSocket-Protocol", "mqtt").header("User-Agent", USER_AGENT).build(), object : WebSocketListener() {
            private lateinit var reader: Mqtt.Reader
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reader = Mqtt.Reader({ if (it) ready(webSocket) else over.complete(Unit) }, onMessage)
                // A new name each time, so it says nothing about who is listening.
                webSocket.send(Mqtt.connect("hamcompanion-${UUID.randomUUID()}").toByteString())
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { heard = System.currentTimeMillis(); try { reader.add(bytes.toByteArray()) } catch (_: IOException) { over.complete(Unit) } }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { over.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { over.complete(Unit) }
        })
        try { while (withTimeoutOrNull(25_000) { over.await() } == null && System.currentTimeMillis() - heard < 80_000) s.send(Mqtt.PING.toByteString()) } finally { gone(); s.cancel() }
    }
}

private fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection; c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 15_000; c.readTimeout = 20_000
    try { when (val code = c.responseCode) { 200 -> return c.inputStream.bufferedReader().use { it.readText() }; 403, 429 -> throw HubRefused(); else -> throw IOException("HTTP $code") } } finally { c.disconnect() }
}

/** Balloons near what the map shows: loaded once, then kept current by [feed]. */
class SondeHub(private val clock: () -> Long = System::currentTimeMillis, val feed: BalloonFeed = HubFeed(), private val fetch: (Double, Double, Double) -> String = { lat, lon, miles ->
    get(String.format(Locale.US, "$HUB/sondes?lat=%.1f&lon=%.1f&distance=%.0f&last=%d", lat, lon, miles * METERS_PER_MILE, RECENT_S))
}) {
    private val all = LinkedHashMap<String, Balloon>(); private var next = 1
    private var have: AirView? = null; private var askedAt = 0L; private var steppedAt = 0L
    @Volatile var loaded = false; private set
    @Volatile var failed = false; private set
    /** SondeHub turned the app down; it asks again then. */
    @Volatile var refusedUntil = 0L; private set

    private fun covers(v: AirView) = have?.let { distanceMiles(it.lat, it.lon, v.lat, v.lon) + minOf(v.miles, MOST_MILES * 0.6) <= it.miles } ?: false
    internal fun due(v: AirView): Boolean { val t = clock(); return t >= refusedUntil && t - askedAt >= (if (failed) RETRY_HUB_MS else GAP_MS) && (failed || !covers(v)) }

    /** Called about every second while the map is open: loads the list when the map has moved out of it, and tells the feed what to follow. */
    suspend fun step(v: AirView?, selected: Int?) {
        val t = clock(); if (t - steppedAt > AWAY_MS) have = null; steppedAt = t
        if (v != null && due(v)) {
            askedAt = t; val miles = (v.miles * 1.5).coerceIn(LEAST_MILES, MOST_MILES)
            try {
                val l = withContext(Dispatchers.IO) { parseSondes(fetch(v.lat, v.lon, miles), clock()) }
                synchronized(this) { have = v.copy(miles = miles); l.forEach(::merge); all.values.removeAll { !near(it) } }; loaded = true; failed = false
            } catch (e: CancellationException) { throw e } catch (e: HubRefused) { refusedUntil = clock() + REFUSED_MS; failed = true } catch (e: Exception) { failed = true }
        }
        feed.want(topics(selected))
    }

    /** A short message a minute for each balloon in the air, and every message only for the one being looked at: there can be many a second. */
    @Synchronized internal fun topics(selected: Int?): Set<String> {
        if (have == null) return emptySet(); val t = clock()
        return all.values.filter { t - it.heardAt < FLYING_MS }.sortedByDescending { it.heardAt }.take(MOST_FOLLOWED).flatMap { listOfNotNull("prediction/${it.title}", "sondes/${it.title}".takeIf { _ -> it.id == selected }) }.toSet() + "sondes-new/#"
    }

    private fun near(b: Balloon) = have?.let { distanceMiles(it.lat, it.lon, b.fix.lat, b.fix.lon) <= it.miles * 1.2 } ?: false

    fun message(topic: String, body: ByteArray) {
        val now = clock()
        runCatching {
            if (topic.startsWith("prediction/")) parsePrediction(String(body), now)?.let(::predicted)
            else parseSonde(JSONObject(String(body)), now)?.let { synchronized(this) { if (near(it)) merge(it) } }
        }
    }

    @Synchronized private fun merge(b: Balloon) {
        val old = all[b.title]
        if (old == null) { all[b.title] = b.copy(id = next++); return }
        // Several stations pass on the same message, not always in order.
        if (b.heardAt <= old.heardAt) return
        all[b.title] = old.copy(fix = b.fix, hz = if (b.hz > 0) b.hz else old.hz, heardAt = b.heardAt, messages = old.messages + 1, path = along(old, b.fix.lat, b.fix.lon), highest = maxOf(old.highest, b.fix.meters), air = b.air ?: old.air)
    }

    @Synchronized private fun predicted(p: HubPrediction) {
        val old = all[p.serial] ?: return; val b = old.copy(landing = p.landing ?: old.landing)
        all[p.serial] = if (p.at <= old.heardAt) b else b.copy(fix = old.fix.copy(lat = p.lat, lon = p.lon, meters = p.meters, climb = p.climb ?: old.fix.climb), heardAt = p.at, path = along(old, p.lat, p.lon), highest = maxOf(old.highest, p.meters),
            // The temperature belongs to where it was measured.
            air = old.air?.takeIf { Math.abs(old.fix.meters - p.meters) < 300 })
    }

    private fun along(b: Balloon, lat: Double, lon: Double) = b.path.last().let { if (distanceMiles(it.first, it.second, lat, lon) > 0.1) b.path + (lat to lon) else b.path }

    @Synchronized fun list(): List<Balloon> { val t = clock(); all.values.removeAll { t - it.heardAt > 2 * RECENT_S * 1000L }; return all.values.toList() }
}
