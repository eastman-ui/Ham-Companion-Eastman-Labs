package com.eastmanlabs.hamcompanion.station

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.util.Properties
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.zip.GZIPInputStream

const val HEARHAM_URL = "https://hearham.com/api/repeaters/v1"
// Pat (MIT) ships a Winlink gateway snapshot; no key needed. shortcut: only as fresh as Pat's last commit, switch to api.winlink.org with our own WDT key when issued.
const val WINLINK_SNAPSHOT_URL = "https://raw.githubusercontent.com/la5nta/pat/master/internal/cmsapi/gateway_status.json.gz"

/** Kinds with an offline data source. APRS digis/iGates have none (no static list exists) — they come with live APRS in part 2. */
val AVAILABLE_KINDS = setOf(StationKind.Repeater, StationKind.Gmrs, StationKind.Dmr, StationKind.WinlinkGateway, StationKind.PacketBbs, StationKind.Airport) + APRS_KINDS

/** Winlink's whole gateway list as last downloaded, kept for its HF gateways. */
const val HF_GATEWAY_FILE = "winlink-gateways.json.gz"
const val USER_AGENT = "HamCompanion/${com.eastmanlabs.hamcompanion.BuildConfig.VERSION_NAME} (Android ham radio app)"

const val RADIOID_REPEATERS_URL = "https://radioid.net/static/rptrs.json"

/** [filesDir] holds the refreshed talkgroup list (dmr-talkgroups.json); null = bundled list only. */
class StationRepository(private val dao: StationDao, private val filesDir: java.io.File? = null) {
    /** Repeaters the user added or imported. */
    suspend fun mine() = dao.mine()
    suspend fun saveMine(stations: List<Station>, replaces: String? = null) = dao.saveMine(stations, replaces)
    suspend fun deleteMine(id: String) = dao.deleteMine(id)

    private val dmrFile get() = filesDir?.let { java.io.File(it, "dmr-talkgroups.json") }

    /**
     * Assets are stored as plain .json: the build unpacks .gz assets, so a .gz name would not exist in the APK.
     * First-launch data: loads the snapshots shipped in assets/seed for any source that has no rows yet,
     * so the map works before the first online refresh. Never touches a source that already has data.
     */
    suspend fun seedIfEmpty(open: (String) -> InputStream) = withContext(Dispatchers.IO) {
        val stored = dao.asOfBySource()["hearham"]
        val asOf = LocalDate.parse(Properties().apply { open("seed/seed.properties").use { load(it) } }.getProperty("hearham_as_of"))
        // Rows from before digital modes were kept are read again, unless a refresh made them newer than the bundled list.
        if (stored == null || dao.oldDmrRows() > 0 || !stored.isAfter(asOf) && dao.digitalRows() == 0) {
            dao.replaceSource("hearham", open("seed/hearham.json").use { parseHearHam(it, asOf) })
        } else dao.repairPlaceholderSpots()
        // Bundled list (refreshed from MacWinlink's cache each release) replaces a missing, pre-1200-filter or older stored list.
        val bundled = open("seed/winlink.json").use { parseWinlinkGateways(it) }
        val storedWl = dao.asOfBySource()["winlink"]
        if (bundled.isNotEmpty() && (storedWl == null || dao.oldWinlinkRows() > 0 || bundled.first().asOf.isAfter(storedWl)))
            dao.replaceSource("winlink", bundled)
        // Airports have no online refresh either: a newer bundled list replaces the stored one.
        // 0.9.43–0.9.45 shipped OurAirports; the FAA list replaces those rows, whatever their date.
        runCatching { open("seed/airports.json").use { parseAirports(it) } }.getOrNull()?.let { (asOf, stations) ->
            val source = stations.firstOrNull()?.source ?: return@let
            val bySource = dao.asOfBySource()
            if (source != "ourairports" && "ourairports" in bySource) dao.replaceSource("ourairports", emptyList())
            val stored = bySource[source]
            if (stored == null || asOf.isAfter(stored)) dao.replaceSource(source, stations)
        }
        runCatching { open("seed/tprfn.json").use { parseTprfn(it) } }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { bbs ->
            val stored = dao.asOfBySource()["tprfn"]
            if (stored == null || bbs.first().asOf.isAfter(stored)) dao.replaceSource("tprfn", bbs)
        }
        if ("ww2bsa" !in dao.asOfBySource()) runCatching {
            val asOf = LocalDate.parse(Properties().apply { open("seed/seed.properties").use { load(it) } }.getProperty("packetDirectoryAsOf"))
            open("seed/packet-directory.kml").use { parsePacketDirectory(it, asOf) }
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { dao.replaceSource("ww2bsa", it) }
        // DMR talkgroups: the refreshed file if it's newer than the bundled one.
        val bundledTg = runCatching { open("seed/dmr-talkgroups.json").use { parseDmrIndex(it) } }.getOrNull()
        val savedTg = dmrFile?.takeIf { it.exists() }?.let { f -> runCatching { f.inputStream().use { parseDmrIndex(it) } }.getOrNull() }
        listOfNotNull(bundledTg, savedTg).maxByOrNull { it.first }?.let { (asOf, reps) -> DmrIndex.repeaters = reps; DmrIndex.asOf = asOf }
        dao.correctOffsets(DmrIndex.repeaters, bundledTg?.second.orEmpty()) // a list saved by an older version has no offsets
        // APRS infrastructure has no online refresh, so a newer bundled list (app update) replaces the stored one.
        runCatching { open("seed/aprs-infra.json").use { parseAprsInfra(it) } }.getOrNull()?.let { (asOf, stations) ->
            val stored = dao.asOfBySource()["aprs-is"]
            if (stations.isNotEmpty() && (stored == null || asOf.isAfter(stored))) dao.replaceSource("aprs-is", stations)
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        setRequestProperty("User-Agent", USER_AGENT)
        connectTimeout = 15_000
        readTimeout = 60_000
    }

    /** Stores [stations] only if newer than the stored list (Pat's online snapshot can be older than the MacWinlink bundle). Null = kept. */
    suspend fun storeWinlinkIfNewer(stations: List<Station>): Int? {
        val stored = dao.asOfBySource()["winlink"]
        if (stored != null && !stations.first().asOf.isAfter(stored)) return null
        dao.replaceSource("winlink", stations)
        return stations.size
    }

    /** One request, no retry loop. Returns gateways stored, or null if the stored list is already newer; throws IOException on failure (old data kept). */
    suspend fun refreshWinlink(): Int? = withContext(Dispatchers.IO) {
        val conn = open(WINLINK_SNAPSHOT_URL)
        try {
            if (conn.responseCode != 200) throw IOException("Winlink list returned HTTP ${conn.responseCode}")
            val list = conn.inputStream.use { it.readBytes() }
            val stations = GZIPInputStream(list.inputStream()).use { parseWinlinkGateways(it) }
            if (stations.isEmpty()) throw IOException("Winlink list was empty")
            filesDir?.let { dir ->
                val new = java.io.File(dir, "$HF_GATEWAY_FILE.new").apply { writeBytes(list) }
                if (!new.renameTo(java.io.File(dir, HF_GATEWAY_FILE))) throw IOException("the gateway list couldn't be saved")
            }
            storeWinlinkIfNewer(stations)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads the FAA NASR cycle in effect today (FRQ ~1.4 MB, then APT ~8.5 MB streamed) and replaces the airport list.
     * Returns stations stored, or null if the stored list is already this cycle. Throws IOException on failure (old data kept).
     */
    suspend fun refreshAirports(today: LocalDate = LocalDate.now()): Int? = withContext(Dispatchers.IO) {
        val cycle = faaCycle(today)
        val stored = dao.asOfBySource()[FAA_SOURCE]
        if (stored != null && !stored.isBefore(cycle)) return@withContext null
        val frq = zipEntry(faaCsvUrl(cycle, "FRQ"), "FRQ.csv") { it.readBytes() }
        val (asOf, stations) = zipEntry(faaCsvUrl(cycle, "APT"), "APT_BASE.csv") { parseFaaAirports(it, frq.inputStream()) }
        if (stations.size < 1000) throw IOException("FAA airport list looked incomplete (${stations.size} frequencies)")
        if (dao.asOfBySource().containsKey("ourairports")) dao.replaceSource("ourairports", emptyList())
        dao.replaceSource(FAA_SOURCE, stations.map { it.copy(asOf = asOf) })
        stations.size
    }

    private fun <T> zipEntry(url: String, name: String, read: (InputStream) -> T): T {
        val conn = open(url)
        try {
            if (conn.responseCode != 200) throw IOException("FAA returned HTTP ${conn.responseCode} for ${url.substringAfterLast('/')}")
            java.util.zip.ZipInputStream(conn.inputStream.buffered()).use { z ->
                while (true) { val e = z.nextEntry ?: break; if (e.name.substringAfterLast('/') == name) return read(z) }
            }
            throw IOException("$name not found in ${url.substringAfterLast('/')}")
        } finally { conn.disconnect() }
    }

    /**
     * Downloads RadioID's repeater list (~6 MB), keeps only color code, network, talkgroups, frequency and offset (same rules as
     * tools/dmr/build.py: no trustees, no map text), saves it and loads it. Returns repeaters with talkgroups.
     */
    suspend fun refreshDmrTalkgroups(): Int = withContext(Dispatchers.IO) {
        val conn = open(RADIOID_REPEATERS_URL)
        val json = try {
            if (conn.responseCode != 200) throw IOException("RadioID returned HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().readText()
        } finally { conn.disconnect() }
        val slim = slimRadioId(json)
        val (asOf, reps) = parseDmrIndex(slim.byteInputStream())
        if (reps.size < 1000) throw IOException("RadioID list looked incomplete (${reps.size} repeaters)")
        dmrFile?.let { f -> java.io.File(f.path + ".tmp").also { it.writeText(slim) }.renameTo(f) }
        DmrIndex.repeaters = reps; DmrIndex.asOf = asOf
        dao.correctOffsets(reps)
        reps.values.count { it.talkgroups.isNotEmpty() }
    }

    /** BrandMeister's connected repeaters (~1.2 MB): stores the ones HearHam's list lacks. Run after [refreshHearHam]. Returns how many. */
    suspend fun refreshBrandMeister(): Int = withContext(Dispatchers.IO) {
        val c = open("$BRANDMEISTER_API/device")
        val found = try {
            if (c.responseCode != 200) throw IOException("BrandMeister returned HTTP ${c.responseCode}")
            c.inputStream.buffered().use { parseBrandMeister(it, LocalDate.now()) }
        } finally { c.disconnect() }
        if (found.size < 500) throw IOException("BrandMeister's list looked incomplete (${found.size} repeaters)")
        missingFrom(dao.hearHam(), found).also { dao.replaceSource(BRANDMEISTER, it) }.size
    }

    /** WW2BSA's packet directory map as KML (~2 MB). Returns nodes stored. */
    suspend fun refreshPacketDirectory(today: LocalDate = LocalDate.now()): Int = withContext(Dispatchers.IO) {
        val c = open(PACKET_DIRECTORY_KML)
        val nodes = try {
            if (c.responseCode != 200) throw IOException("Packet directory returned HTTP ${c.responseCode}")
            c.inputStream.buffered().use { parsePacketDirectory(it, today) }
        } finally { c.disconnect() }
        if (nodes.size < 100) throw IOException("Packet directory looked incomplete (${nodes.size} nodes)")
        dao.replaceSource("ww2bsa", nodes)
        nodes.size
    }

    /** TPRFN hubs: the list, then each hub's info (about 20 small requests). Returns hubs stored. */
    suspend fun refreshTprfn(): Int = withContext(Dispatchers.IO) {
        fun get(url: String): String { val c = open(url)
            try { if (c.responseCode != 200) throw IOException("TPRFN returned HTTP ${c.responseCode}"); return c.inputStream.bufferedReader().readText() }
            finally { c.disconnect() } }
        val list = get("$TPRFN_API?action=hubs")
        val slim = slimTprfn(list, { id -> runCatching { get("$TPRFN_API?action=hub_info&id=${java.net.URLEncoder.encode(id, "UTF-8")}") }.getOrNull() })
        val stations = parseTprfn(slim.byteInputStream())
        if (stations.isEmpty()) throw IOException("TPRFN hub list was empty")
        dao.replaceSource("tprfn", stations)
        stations.size
    }

    /** One request, no retry loop. Returns the number of stations stored; throws IOException on failure (old data kept). */
    suspend fun refreshHearHam(): Int = withContext(Dispatchers.IO) {
        val conn = open(HEARHAM_URL)
        try {
            if (conn.responseCode != 200) throw IOException("HearHam returned HTTP ${conn.responseCode}")
            val stations = conn.inputStream.buffered().use { parseHearHam(it, LocalDate.now()) }
            if (stations.isEmpty()) throw IOException("HearHam returned no stations")
            dao.replaceSource("hearham", stations)
            dao.correctOffsets(DmrIndex.repeaters)
            stations.size
        } finally {
            conn.disconnect()
        }
    }
}
