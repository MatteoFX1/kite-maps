package app.kite.core

import kotlin.concurrent.Volatile
import kotlin.math.roundToLong

/**
 * GitHub #109 ("level crossings are marked as speed cameras"). Waze's camera table has one kind (3)
 * that Kite took for "dummy" speed cameras. A check of 15 areas (December 2026: France, Belgium, the
 * Netherlands, Germany, the UK, Switzerland, Italy, Canada) found most of them on a railway: about
 * 9 in 10 in France, Britain and Canada sat on a level crossing or tram crossing, so they are Waze's
 * railway crossing markers. The rest stand away from any railway (half of Belgium's, most of Italy's,
 * and six real camera sites in Wales), and those are still shown as cameras, as before.
 * Nothing in the row itself tells the two apart (no limit, the same other bytes), so where it stands
 * does: within [crossingMeters] of a mapped level crossing or tram crossing, or [railMeters] of a
 * railway line, in OpenStreetMap. What OpenStreetMap said is kept on the phone (railways don't move),
 * so each spot is asked about once. Until it has been asked (no signal, say), it shows as before.
 */
object WazeRail {
    const val crossingMeters = 30.0
    const val railMeters = 25.0
    /** Spots asked about in one question to OpenStreetMap. */
    const val batch = 150

    /** Set by the app at launch, beside Waze's own camera file. */
    @Volatile var file: String? = null
    private val lock = KLock()
    /** Spot key to "on a railway". */
    private var marks: HashMap<Long, Boolean>? = null
    private var saving = false
    /** After a failed question, the next waits a while (Overpass is busy, or there's no signal). */
    @Volatile private var quietUntil = 0L
    /** Asks OpenStreetMap; swapped in tests. Null when no server answered. */
    var ask: suspend (String) -> ByteArray? = { q -> Overpass.query(q) }
    /** Goes up when spots are newly found on a railway, so the map draws again. */
    @Volatile var version = 0; private set

    fun key(p: LatLng): Long = (p.lat * 100_000).roundToLong() * 40_000_000L + (p.lng * 100_000).roundToLong()

    private fun loaded(): HashMap<Long, Boolean> {
        marks?.let { return it }
        val m = HashMap<Long, Boolean>()
        try {
            val root = file?.let { Disk.read(it) }?.let { Json.obj(it) }
            if (root != null && root["v"].int() == 1) {
                for (k in root["rail"].asList() ?: emptyList()) k.long()?.let { m[it] = true }
                for (k in root["road"].asList() ?: emptyList()) k.long()?.let { m[it] = false }
            }
        } catch (e: Exception) {
            // A damaged file starts over.
        }
        marks = m
        return m
    }

    /** True: a railway crossing marker, not a camera. False: a real one. Null: not asked yet. */
    fun onRail(c: RoadCamera): Boolean? = if (!c.dummy) false else lock.locked { loaded()[key(c.location)] }

    /** [cams] without Waze's railway crossing markers. */
    fun cameras(cams: List<RoadCamera>): List<RoadCamera> {
        if (cams.none { it.dummy }) return cams
        return lock.locked {
            val m = loaded()
            cams.filter { !it.dummy || m[key(it.location)] != true }
        }
    }

    /** Remembers what OpenStreetMap said about some spots (tests use it too). */
    fun note(rail: Collection<Long>, road: Collection<Long>) {
        if (rail.isEmpty() && road.isEmpty()) return
        val start: Boolean
        lock.locked {
            val m = loaded()
            for (k in rail) m[k] = true
            for (k in road) m[k] = false
            if (rail.isNotEmpty()) version++
            start = !saving && file != null
            if (start) saving = true
        }
        if (start) background(3000) { save() }
    }

    fun forget() = lock.locked { marks = HashMap(); quietUntil = 0; version++ }

    private fun save() {
        val text = lock.locked {
            saving = false
            val m = marks ?: return
            Json.write(mapOf("v" to 1, "rail" to m.filterValues { it }.keys.toList(), "road" to m.filterValues { !it }.keys.toList()))
        }
        file?.let { Disk.write(it, text.encodeToByteArray()) }
    }

    /**
     * Asks OpenStreetMap about the Waze kind 3 spots in [cams] not yet known, [batch] at a time.
     * True when any turned out to be on a railway (what's shown changes).
     */
    suspend fun check(cams: List<RoadCamera>): Boolean {
        val todo = lock.locked {
            val m = loaded()
            cams.filter { it.dummy }.map { it.location }.distinctBy { key(it) }.filter { m[key(it)] == null }
        }
        if (todo.isEmpty() || nowMillis() < quietUntil) return false
        var found = false
        for (part in todo.chunked(batch)) {
            val data = ask(query(part))
            if (data == null) { quietUntil = nowMillis() + 5 * 60_000L; break }
            val (rail, road) = classify(part, data) ?: run { quietUntil = nowMillis() + 5 * 60_000L; return found }
            note(rail.map { key(it) }, road.map { key(it) })
            if (rail.isNotEmpty()) found = true
        }
        return found
    }

    fun query(points: List<LatLng>): String {
        val c = points.joinToString(",") { fmt("%.6f,%.6f", it.lat, it.lng) }
        return "[out:json][timeout:40];(" +
            "node[\"railway\"~\"^(level_crossing|tram_level_crossing)$\"](around:${crossingMeters.toInt()},$c);" +
            // Railway lines, not those underground: a road over a tunnel isn't a crossing.
            "way[\"railway\"~\"^(rail|light_rail|tram|narrow_gauge|preserved|miniature|monorail|funicular|disused|construction)$\"][!\"tunnel\"](around:${railMeters.toInt()},$c);" +
            ");out geom 6000;"
    }

    /** Which of [points] are on a railway, by OpenStreetMap's answer [data]; null when it isn't one. */
    fun classify(points: List<LatLng>, data: ByteArray): Pair<List<LatLng>, List<LatLng>>? {
        val root = Json.obj(data) ?: return null
        val elements = root["elements"].asMaps() ?: return null
        val nodes = mutableListOf<LatLng>()
        val lines = mutableListOf<List<LatLng>>()
        for (e in elements) {
            if (e["type"] == "node") {
                nodes.add(LatLng(e["lat"].num() ?: continue, e["lon"].num() ?: continue))
            } else if (e["type"] == "way") {
                val g = (e["geometry"].asMaps() ?: continue).mapNotNull { p -> LatLng(p["lat"].num() ?: return@mapNotNull null, p["lon"].num() ?: return@mapNotNull null) }
                if (g.size >= 2) lines.add(g)
            }
        }
        val rail = mutableListOf<LatLng>(); val road = mutableListOf<LatLng>()
        for (p in points) {
            val near = nodes.any { it.distanceTo(p) <= crossingMeters } ||
                lines.any { Geo.project(p, it).offset <= railMeters }
            if (near) rail.add(p) else road.add(p)
        }
        return rail to road
    }
}
