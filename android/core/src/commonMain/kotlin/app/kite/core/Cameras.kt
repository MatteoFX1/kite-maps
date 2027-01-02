package app.kite.core

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.math.*

/** A mapped camera from OpenStreetMap: a fixed speed camera, or a license plate reader (DeFlock). */
data class RoadCamera(
    val id: Long,
    val kind: Kind,
    val location: LatLng,
    /** Who runs a plate reader ("Flock Safety"), when mapped. */
    val operatorName: String? = null,
    /** The limit a speed camera checks, when mapped on it. */
    val maxspeedKmh: Double? = null,
    /** One of a pair or chain timing average speed (how Britain usually maps them). */
    val average: Boolean = false,
    /** The way traffic is going when this camera checks it, as compass bearings; null = both ways. */
    val directions: List<Double>? = null,
    /** Along a route: likely the other side's camera, shown without a chime or voice. */
    val quiet: Boolean = false,
    /** Waze's kind 3: a camera its editors call a dummy, or one of its railway crossing markers ([WazeRail]). */
    val dummy: Boolean = false,
) {
    /** RED_LIGHT: a camera at traffic lights (from Waze's map); shown and warned about more quietly than a speed camera. */
    enum class Kind { SPEED, PLATE, RED_LIGHT }

    /** Whether the map says this camera checks traffic going [heading]: false only for one mapped clearly the other way. */
    fun checks(heading: Double): Boolean {
        val d = directions
        if (d.isNullOrEmpty()) return true
        return d.any { Geo.diff(it, heading) <= 100 }
    }

    companion object {
        /** OSM `direction` as compass bearings: "90", "NE", "45;225", "0-90" (its middle). Null for "both", "forward" and the like. */
        fun bearings(raw: String?): List<Double>? {
            raw ?: return null
            val points = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
            val out = mutableListOf<Double>()
            for (part in raw.split(';', ',')) {
                val p = part.trim().uppercase()
                if (p.isEmpty()) continue
                val i = points.indexOf(p)
                if (i >= 0) { out.add(i * 22.5); continue }
                val n = p.toDoubleOrNull()
                if (n != null) { out.add(n % 360); continue }
                // A range, "315-45": its middle.
                val ends = p.split("-").mapNotNull { it.trim().toDoubleOrNull() }
                if (ends.size != 2) return null
                val span = (ends[1] - ends[0] + 360) % 360
                out.add((ends[0] + span / 2) % 360)
            }
            return if (out.isEmpty()) null else out.map { if (it < 0) it + 360 else it }
        }
    }
}

/** A stretch of road where average speed is checked between cameras (common in Britain). */
data class AverageSpeedZone(val startMeters: Double, val endMeters: Double, val kmh: Double?)

/**
 * Speed and plate cameras from Overpass, the way Vela gets them: keyless, failing over across the
 * public mirrors. Fixed installations only; coverage is OSM's.
 */
object Overpass {
    val endpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        // (overpass.private.coffee is this same server under another name: not asked twice.)
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )

    private val client = Http.client(45)
    private val rest = ServerRest()
    private const val UA = "Kite-Maps-Android (https://github.com/matteofx1/kite-maps)"

    /** A mapped road with a posted limit (OSM `maxspeed`), in km/h, and its shape. */
    data class LimitWay(val id: Long = 0, val kmh: Double?, val line: List<LatLng>)

    data class SignalNode(val id: Long, val at: LatLng)

    data class AlongRoute(val cameras: List<RoadCamera>, val ways: List<LimitWay>, val zones: List<AverageSpeedZone>, val signals: List<LatLng>,
        /** Where the route crosses a railway on the level. */
        val crossings: List<LatLng> = emptyList(),
        /** Stretches no map server answered for (no limits or cameras known there yet): see [fillIn]. */
        val missing: List<List<LatLng>> = emptyList()) {
        val missed: Int get() = missing.size
    }

    /** Cameras in a box. Null when every mirror failed, so the caller can retry later. */
    suspend fun cameras(south: Double, west: Double, north: Double, east: Double, speed: Boolean, plate: Boolean): List<RoadCamera>? {
        val box = fmt("(%.5f,%.5f,%.5f,%.5f)", south, west, north, east)
        return camerasFilter(box, speed, plate)
    }

    /**
     * Cameras, posted speed limits and traffic lights along a route in one query. [limits] false leaves
     * the roads' limits out: the question is then far lighter. Null when every mirror failed.
     */
    suspend fun alongRoute(line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean = true): AlongRoute? = coroutineScope {
        // Waze's map is asked at the same time: it holds cameras OpenStreetMap doesn't.
        val waze = async { if (speed) WazeCameras.along(line) else null }
        val mapped = alongRouteMapped(line, speed, plate, limits)
        val extra = waze.await() ?: emptyList()
        mapped?.copy(cameras = WazeCameras.merge(mapped.cameras, extra))
    }

    /**
     * [had], with the stretches it was [AlongRoute.missing] asked for again (only those). Unchanged
     * when the map servers are still busy; what it already held always stays. The stretch nearest [car]
     * is asked first, a later one on each [turn]: one the servers choke on never holds up the others.
     */
    suspend fun fillIn(had: AlongRoute, line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean = true,
        car: LatLng? = null, turn: Int = 0): AlongRoute {
        val stretches = mutableListOf<Pair<List<LatLng>, ByteArray>>()
        for (piece in askOrder(had.missing, car, turn)) alongQuery(piece, speed, plate, limits)?.let { stretches.add(piece to it) }
        if (stretches.isEmpty()) return had
        val done = stretches.map { it.first }
        val failed = had.missing.filter { m -> done.none { it === m } }
        val more = gather(stretches, line, speed, plate)
        val (waze, mapped) = had.cameras.partition { WazeCameras.isWaze(it) }
        return AlongRoute(
            WazeCameras.merge((mapped + more.cameras).distinctBy { it.id }, waze), had.ways + more.ways,
            CameraAlerts.merge(had.zones, more.zones), signalsOnRoute(had.signals + more.signals, line),
            crossingsOnRoute(had.crossings + more.crossings, line), failed)
    }

    internal fun askOrder(missing: List<List<LatLng>>, car: LatLng?, turn: Int): List<List<LatLng>> {
        if (missing.size < 2) return missing
        val near = if (car == null) 0 else missing.indices.minBy { i -> missing[i].minOf { it.distanceTo(car) } }
        val from = (near + turn) % missing.size
        return missing.drop(from) + missing.take(from)
    }

    private suspend fun alongRouteMapped(line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean): AlongRoute? {
        if (line.size < 2) return AlongRoute(emptyList(), emptyList(), emptyList(), emptyList())
        // A 40 km stretch a busy server gives up on ("timed out") is asked again as two halves.
        val stretches = mutableListOf<Pair<List<LatLng>, ByteArray>>()
        val failed = mutableListOf<List<LatLng>>()
        for (big in pieces(line, 40_000.0)) {
            val whole = alongQuery(big, speed, plate, limits)
            if (whole != null) { stretches.add(big to whole); continue }
            if (Geo.cumulative(big).last() < 15_000) { failed += big; continue }
            for (half in pieces(big, 20_000.0)) alongQuery(half, speed, plate, limits)?.let { stretches.add(half to it) } ?: failed.add(half)
        }
        // A busy server (504s) often answers a moment later: the stretches it missed are asked once more,
        // so a stretch of motorway isn't left with no speed limit at all.
        if (failed.isNotEmpty() && stretches.isNotEmpty()) {
            // Resting servers are waited for (not for ever: the rest of the answer is ready to be shown).
            delay(rest.soonest(endpoints).coerceIn(10_000, 45_000) + 50)
            val still = failed.toList(); failed.clear()
            for (piece in still) alongQuery(piece, speed, plate, limits)?.let { stretches.add(piece to it) } ?: failed.add(piece)
        }
        if (stretches.isEmpty()) return null
        return gather(stretches, line, speed, plate).copy(missing = failed.toList())
    }

    /** What the answers for these stretches of [line] hold, all together. */
    private fun gather(stretches: List<Pair<List<LatLng>, ByteArray>>, line: List<LatLng>, speed: Boolean, plate: Boolean): AlongRoute {
        val cams = LinkedHashMap<Long, RoadCamera>()
        val ways = mutableListOf<LimitWay>()
        val zones = mutableListOf<AverageSpeedZone>()
        val signals = mutableListOf<LatLng>()
        val crossings = mutableListOf<LatLng>()
        for ((piece, data) in stretches) {
            val found = parse(data) ?: emptyList()
            val w = parseWays(data)
            val lights = parseSignalNodes(data)
            for (c in found) cams[c.id] = c
            ways += w
            zones += averageZones(data, line)
            signals += lights.map { it.at }
            crossings += parseLevelCrossings(data)
            RoadCache.shared.add(w, found, lights)
            // This stretch's answer is the whole truth about its cameras: one the map has dropped goes.
            // Not from an answer with nothing in it: that can be a server missing its data.
            if (w.isNotEmpty() || found.isNotEmpty() || lights.isNotEmpty())
                RoadCache.shared.forgetCameras(piece, found.map { it.id }.toSet(), speed, plate)
        }
        return AlongRoute(cams.values.toList(), ways, CameraAlerts.merge(zones, emptyList()), signalsOnRoute(signals, line), crossingsOnRoute(crossings, line))
    }

    /** [line] cut into runs of about [meters], each sharing its first point with the last run's end. */
    fun pieces(line: List<LatLng>, meters: Double): List<List<LatLng>> {
        val out = mutableListOf<List<LatLng>>()
        var cur = mutableListOf(line[0])
        var len = 0.0
        for (p in line.drop(1)) {
            len += cur.last().distanceTo(p)
            cur.add(p)
            if (len >= meters) {
                out.add(cur)
                cur = mutableListOf(p)
                len = 0.0
            }
        }
        if (cur.size >= 2) out.add(cur)
        return out
    }

    /** At most [maxPts] points spread evenly along [line], first and last kept. */
    fun thinTo(line: List<LatLng>, maxPts: Int): List<LatLng> =
        if (line.size <= maxPts) line
        else (0 until maxPts).map { line[min(line.size - 1, ((it.toDouble() * (line.size - 1) / (maxPts - 1))).roundToInt())] }

    private fun coords(pts: List<LatLng>) = pts.joinToString(",") { fmt("%.5f,%.5f", it.lat, it.lng) }

    private suspend fun alongQuery(line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean): ByteArray? {
        val c = coords(thinTo(line, 400))
        val parts = mutableListOf<String>()
        if (speed) parts.add("node[\"highway\"=\"speed_camera\"](around:150,$c);")
        if (plate) parts.add("node[\"surveillance:type\"=\"ALPR\"](around:150,$c);")
        if (limits) {
            parts.add("way[\"highway\"][\"maxspeed\"](around:12,$c);")
            // Roads with only the kind of road on them ("DE:urban"): the law gives their limit.
            parts.add("way[\"highway\"][!\"maxspeed\"][~\"^(maxspeed:type|zone:maxspeed|source:maxspeed)$\"~\":\"](around:12,$c);")
        }
        if (speed) parts.add("relation[\"enforcement\"=\"average_speed\"](around:200,$c);")
        parts.add("node[\"highway\"=\"traffic_signals\"](around:50,$c);")
        parts.add("node[\"railway\"=\"level_crossing\"](around:15,$c);")
        val q = "[out:json][timeout:40];(" + parts.joinToString("") + ");out body geom 8000;"
        // Some of a few kilometres of road always has a limit mapped. A server that says there's none is missing
        // its data: every test drive of 1 and 2 January 2027 was told "0 roads", believed it, and had no limits.
        val sure = limits && Geo.cumulative(line).last() > 3_000
        return believed(sure) { valid -> firstAnswer(q) { parse(it) != null && valid(it) } }
    }

    /**
     * What [ask] gives. When [sure] there must be roads in it, an answer without any is passed over for another
     * server's, and only taken when a second one agrees. One with something else in it (cameras, lights) is still
     * better than none; one with nothing at all counts as no answer (null), to be asked for again later.
     */
    internal suspend fun believed(sure: Boolean, ask: suspend (valid: (ByteArray) -> Boolean) -> ByteArray?): ByteArray? {
        if (!sure) return ask { true }
        var without = 0
        var partly: ByteArray? = null
        return ask { d ->
            val kinds = Json.obj(d)?.get("elements").asMaps().orEmpty().map { it["type"] }
            when {
                "way" in kinds -> true
                else -> { if (kinds.isNotEmpty()) partly = d; ++without >= 2 }
            }
        } ?: partly
    }

    /**
     * Asks the mirrors one after another, but without waiting out a slow one: each next mirror is
     * asked [stagger] seconds after the last, and the first good answer wins. One that lately said
     * "busy" or "too many requests" is left out at first; when the others don't answer either, the first
     * to be free again is waited for (not for long: past that it's a failure, and the caller tries
     * again later). Each is asked once.
     */
    suspend fun firstAnswer(q: String, stagger: Double = 8.0, valid: (ByteArray) -> Boolean): ByteArray? {
        var left = endpoints
        while (left.isNotEmpty()) {
            val open = left.filter { !rest.resting(it) }
            if (open.isEmpty()) {
                val soonest = rest.soonest(left)
                if (soonest > 20_000) return null
                delay(soonest + 50)
                continue
            }
            firstOf(open, q, stagger, valid)?.let { return it }
            left = left - open.toSet()
        }
        return null
    }

    private suspend fun firstOf(open: List<String>, q: String, stagger: Double, valid: (ByteArray) -> Boolean): ByteArray? = coroutineScope {
        val results = Channel<ByteArray?>(maxOf(open.size, 1))
        val jobs = open.mapIndexed { i, ep ->
            launch {
                if (i > 0) delay((i * stagger * 1000).toLong())
                val r = fetch(ep, q)
                results.send(if (r != null && r.second == 200 && !timedOut(r.first) && valid(r.first)) r.first else null)
            }
        }
        var answer: ByteArray? = null
        repeat(open.size) {
            val r = results.receive()
            if (r != null && answer == null) {
                answer = r
                jobs.forEach { it.cancel() }
                return@coroutineScope r
            }
        }
        answer
    }

    /** Average speed check zones along [line] from enforcement relations whose points lie on the route. */
    fun averageZones(data: ByteArray, line: List<LatLng>): List<AverageSpeedZone> {
        if (line.size < 2) return emptyList()
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        val cum = Geo.cumulative(line)
        val out = mutableListOf<AverageSpeedZone>()
        for (e in elements) {
            if (e["type"] != "relation") continue
            val tags = e.tags()
            if (tags["enforcement"] != "average_speed") continue
            // Its camera points (where it starts and ends), and the roads it covers, whichever are mapped.
            val ends = mutableListOf<LatLng>()
            val roads = mutableListOf<List<LatLng>>()
            for (m in e["members"].asMaps() ?: emptyList()) {
                val lat = m["lat"].num()
                val lon = m["lon"].num()
                if (lat != null && lon != null) ends.add(LatLng(lat, lon))
                val road = (m["geometry"].asMaps() ?: emptyList()).mapNotNull { g ->
                    val a = g["lat"].num()
                    val b = g["lon"].num()
                    if (a != null && b != null) LatLng(a, b) else null
                }
                if (road.size >= 2) roads.add(road) else ends.addAll(road)
            }
            fun onRoute(pts: List<LatLng>) = pts.map { Geo.project(it, line, cum) }.filter { it.offset < 60 }.map { it.along }
            val limit = maxspeedKmh(tags["maxspeed"])
            val found = mutableListOf<AverageSpeedZone>()
            val marks = onRoute(ends)
            val a = marks.minOrNull()
            val b = marks.maxOrNull()
            // From its first camera to its last. With its roads mapped as well, not when the route wanders
            // off a long way in between (its roads below say which part is really driven).
            if (a != null && b != null && b - a > 300 &&
                (roads.isEmpty() || b - a < 1.5 * Geo.point(line, a, cum).distanceTo(Geo.point(line, b, cum)))) found.add(AverageSpeedZone(a, b, limit))
            if (roads.isNotEmpty()) for ((s, t) in alongRoads(line, cum, roads)) found.add(AverageSpeedZone(s, t, limit))
            out += CameraAlerts.merge(found, emptyList())
        }
        return out.sortedBy { it.startMeters }
    }

    /**
     * The stretches of [line] (from, to) that run along [roads]: within 60 m of one, gaps under 500 m
     * joined, at least 300 m long. Only passing under or over the road at a bridge is far too short to count.
     */
    private fun alongRoads(line: List<LatLng>, cum: DoubleArray, roads: List<List<LatLng>>): List<Pair<Double, Double>> {
        val marks = roads.flatten().map { Geo.project(it, line, cum) }.filter { it.offset < 60 }.map { it.along }
        val from = marks.minOrNull() ?: return emptyList()
        val to = marks.maxOrNull() ?: return emptyList()
        val boxed = roads.map { r -> Pair(r, doubleArrayOf(r.minOf { it.lat } - 0.001, r.maxOf { it.lat } + 0.001, r.minOf { it.lng } - 0.002, r.maxOf { it.lng } + 0.002)) }
        val steps = max(1, ceil((to - from) / 100).toInt())
        val runs = mutableListOf<Pair<Double, Double>>()
        for (i in 0..steps) {
            val m = from + (to - from) * i / steps
            val p = Geo.point(line, m, cum)
            if (boxed.none { (r, b) -> p.lat in b[0]..b[1] && p.lng in b[2]..b[3] && Geo.project(p, r).offset < 60 }) continue
            val last = runs.lastOrNull()
            if (last != null && m - last.second <= 500) runs[runs.size - 1] = last.first to m else runs.add(m to m)
        }
        return runs.filter { it.second - it.first > 300 }
    }

    fun parseSignalNodes(data: ByteArray): List<SignalNode> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return elements.mapNotNull { e ->
            if (e.tags()["highway"] != "traffic_signals") return@mapNotNull null
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lon = e["lon"].num() ?: return@mapNotNull null
            SignalNode(e["id"].long() ?: 0, LatLng(lat, lon))
        }
    }

    /**
     * The traffic lights for your own way through each junction, one per junction. A junction's
     * lights are mapped once per road into it (yours, the side roads', the oncoming side's), and all
     * of them lie near the route. Within 60 m along the route they're one junction, and the first one
     * you reach is the one at your stop line. It's drawn on the route itself, on your road, rather
     * than where it was mapped, which could be across the junction or up a side road.
     */
    fun signalsOnRoute(signals: List<LatLng>, line: List<LatLng>): List<LatLng> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val on = signals.map { Geo.project(it, line, cum) }.filter { it.offset < 20 }.map { it.along }.sorted()
        val out = mutableListOf<Double>()
        for (at in on) if (out.lastOrNull()?.let { at - it >= 60 } != false) out.add(at)
        return out.map { Geo.point(line, it, cum) }
    }

    /** Railway level crossings (a road over a railway on the level; not footpath crossings). */
    fun parseLevelCrossings(data: ByteArray): List<LatLng> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return elements.mapNotNull { e ->
            if (e.tags()["railway"] != "level_crossing") return@mapNotNull null
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lon = e["lon"].num() ?: return@mapNotNull null
            LatLng(lat, lon)
        }
    }

    /**
     * The level crossings the route itself goes over, one per crossing: they're mapped on the road,
     * so only those within 12 m of the route count (not one on a side road), and a double track
     * mapped twice within 40 m is one crossing.
     */
    fun crossingsOnRoute(crossings: List<LatLng>, line: List<LatLng>): List<LatLng> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val on = crossings.map { Geo.project(it, line, cum) }.filter { it.offset < 12 }.map { it.along }.sorted()
        val out = mutableListOf<Double>()
        for (at in on) if (out.lastOrNull()?.let { at - it >= 40 } != false) out.add(at)
        return out.map { Geo.point(line, it, cum) }
    }

    fun parseWays(data: ByteArray): List<LimitWay> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return elements.mapNotNull { e ->
            if (e["type"] != "way") return@mapNotNull null
            val geom = e["geometry"].asMaps() ?: return@mapNotNull null
            val tags = e.tags()
            val line = geom.mapNotNull { g ->
                val lat = g["lat"].num()
                val lon = g["lon"].num()
                if (lat != null && lon != null) LatLng(lat, lon) else null
            }
            if (line.size >= 2) LimitWay(e["id"].long() ?: 0, britishLimit(wayLimitKmh(tags), line[0]), line) else null
        }
    }

    /**
     * In Great Britain limits are signed in mph, but some roads are mapped "maxspeed=30" with no unit
     * (which by the map's rules is km/h). No British limit is a round 10 to 70 km/h, so there those
     * are read as the mph the sign says.
     */
    fun britishLimit(kmh: Double?, p: LatLng): Double? {
        if (kmh == null || !inGreatBritain(p)) return kmh
        val n = kotlin.math.round(kmh)
        return if (abs(kmh - n) < 0.01 && n.toInt() % 10 == 0 && n in 10.0..70.0) n * 1.609344 else kmh
    }

    /**
     * Where limits are signed in mph: Great Britain, Northern Ireland, the Isle of Man and the Channel
     * Islands. A quick box first; near France's coast and in the west (Cornwall, Northern Ireland, not
     * the Republic) the country's outline decides, so Calais's unitless "50" stays 50 km/h.
     * At sea or on islands with no outline (Jersey, Guernsey, Scilly) it counts as British.
     */
    fun inGreatBritain(p: LatLng): Boolean {
        if (p.lat !in 49.1..61.0 || p.lng !in -8.3..2.0) return false
        val nearFrance = p.lat < 51.3 && p.lng > -2.8
        val west = p.lat < 55.4 && p.lng < -5.4
        if (!nearFrance && !west) return true
        val c = Countries.at(p)
        return c == null || c == "GB"
    }

    /** Limits set by law for a kind of road, in km/h (OSM's implicit maxspeed values, checked against each country's highway code). */
    private val lawLimits = mapOf(
        "de:urban" to 50.0, "de:rural" to 100.0, "de:living_street" to 7.0, "de:bicycle_road" to 30.0, "de:motorway" to NO_LIMIT,
        "at:urban" to 50.0, "at:rural" to 100.0, "at:motorway" to 130.0, "at:trunk" to 100.0,
        "ch:urban" to 50.0, "ch:rural" to 80.0, "ch:trunk" to 100.0, "ch:motorway" to 120.0,
        "fr:urban" to 50.0, "fr:motorway" to 130.0, "fr:living_street" to 20.0,
        "it:urban" to 50.0, "it:rural" to 90.0, "it:trunk" to 110.0, "it:motorway" to 130.0,
        "es:rural" to 90.0, "es:trunk" to 100.0, "es:motorway" to 120.0, "es:living_street" to 20.0,
        "pt:urban" to 50.0, "pt:rural" to 90.0, "pt:trunk" to 100.0, "pt:motorway" to 120.0,
        "nl:urban" to 50.0, "nl:rural" to 80.0, "nl:trunk" to 100.0,
        "be-vlg:urban" to 50.0, "be-vlg:rural" to 70.0, "be-bru:urban" to 30.0, "be-wal:rural" to 90.0, "be:urban" to 50.0, "be:motorway" to 120.0,
        "pl:urban" to 50.0, "pl:rural" to 90.0, "pl:expressway" to 120.0, "pl:motorway" to 140.0,
        "cz:urban" to 50.0, "cz:rural" to 90.0, "cz:motorway" to 130.0, "sk:urban" to 50.0, "sk:rural" to 90.0, "sk:motorway" to 130.0,
        "hu:urban" to 50.0, "hu:rural" to 90.0, "hu:trunk" to 110.0, "hu:motorway" to 130.0, "si:urban" to 50.0, "si:rural" to 90.0, "si:motorway" to 130.0,
        "dk:urban" to 50.0, "dk:rural" to 80.0, "dk:motorway" to 130.0, "ie:urban" to 50.0, "ie:rural" to 80.0, "ie:national" to 100.0, "ie:motorway" to 120.0,
        "lu:urban" to 50.0, "lu:rural" to 90.0, "lu:motorway" to 130.0, "gr:urban" to 50.0, "gr:rural" to 90.0, "gr:motorway" to 130.0,
        "ro:urban" to 50.0, "ro:rural" to 90.0, "ro:motorway" to 130.0, "hr:urban" to 50.0, "hr:rural" to 90.0, "hr:motorway" to 130.0,
    )

    /**
     * A way's limit from its tags: `maxspeed`, else the law for its kind of road from `maxspeed:type`,
     * `zone:maxspeed` or `source:maxspeed` ("DE:urban"). Null when none of them gives a number.
     */
    fun wayLimitKmh(tags: Map<String, Any?>): Double? {
        // A road with its own maxspeed ("signals", "variable" too) keeps it: the law's default for its
        // kind of road only stands in when nothing is posted at all (an Autobahn with gantries isn't "no limit").
        if (tags["maxspeed"] != null) return maxspeedKmh(tags["maxspeed"] as? String)
        return sequenceOf("maxspeed:type", "zone:maxspeed", "source:maxspeed").firstNotNullOfOrNull { maxspeedKmh(tags[it] as? String) }
    }

    /**
     * "No limit" (a German Autobahn's "maxspeed=none"): shown as the white sign with grey stripes,
     * never spoken and never "over". Any limit at or above [NO_LIMIT_FROM] means this.
     */
    const val NO_LIMIT = 999.0
    const val NO_LIMIT_FROM = 900.0

    /**
     * OSM `maxspeed` to km/h: "50", "30 mph", "50 km/h", Britain's "national", "none" ([NO_LIMIT]), and a
     * country's limit by law for a kind of road ("DE:urban" is 50 in any German town, like Britain's
     * national limit). Null where the law has no single number (France's rural roads are 80 or 90 by
     * department, Spain's town streets 30 or 50 by lanes): never a guess.
     */
    fun maxspeedKmh(raw: String?): Double? {
        val s = raw?.trim()?.lowercase() ?: return null
        if (s.isEmpty()) return null
        if (s == "walk") return 7.0
        if (s == "none") return NO_LIMIT
        when (s) {
            "national", "gb:nsl_single", "uk:nsl_single" -> return 60 * 1.609344
            "gb:nsl_dual", "uk:nsl_dual", "gb:motorway", "uk:motorway" -> return 70 * 1.609344
            "gb:nsl_restricted", "uk:nsl_restricted", "gb:urban" -> return 30 * 1.609344
        }
        lawLimits[s]?.let { return it }
        // "DE:zone30", "FR:zone:30", "IT:zone30": the number on the zone's sign.
        Regex("^[a-z]{2}(-[a-z]+)?:zone:?(\\d{1,3})$").find(s)?.let { return it.groupValues[2].toDouble() }
        if (s.contains(':')) return null
        val m = Regex("^\\d+(\\.\\d+)?").find(s) ?: return null
        val n = m.value.toDoubleOrNull() ?: return null
        val kmh = if (s.contains("mph")) n * 1.609344 else n
        return if (kmh in 1.0..200.0) kmh else null
    }

    /** Turn the roads into limit changes along [line]; a crossing street touching at one point is skipped. */
    fun speedLimits(ways: List<LimitWay>, line: List<LatLng>): List<SpeedLimit> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        data class Span(val from: Double, val to: Double, val kmh: Double?)
        val spans = mutableListOf<Span>()
        for (w in ways) {
            val hits = w.line.map { Geo.project(it, line, cum) }.filter { it.offset < 12 }.map { it.along }
            val lo = hits.minOrNull() ?: continue
            val hi = hits.maxOrNull() ?: continue
            if (hi - lo <= 20) continue
            spans.add(Span(lo, hi, britishLimit(w.kmh, w.line[0])))
        }
        if (spans.isEmpty()) return emptyList()
        val out = mutableListOf<SpeedLimit>()
        val total = cum.last()
        var m = 0.0
        while (m <= total) {
            val here = spans.filter { it.from - 15 <= m && m <= it.to + 15 }.minByOrNull { it.to - it.from }
            val kmh = here?.kmh
            if (out.lastOrNull()?.let { it.kmh != kmh } != false) out.add(SpeedLimit(m, kmh))
            m += 25
        }
        return out
    }

    fun query(filter: String, speed: Boolean, plate: Boolean): String {
        val parts = mutableListOf<String>()
        if (speed) parts.add("node[\"highway\"=\"speed_camera\"]$filter;")
        if (plate) parts.add("node[\"surveillance:type\"=\"ALPR\"]$filter;")
        return "[out:json][timeout:25];(" + parts.joinToString("") + ");out body 4000;"
    }

    private suspend fun camerasFilter(filter: String, speed: Boolean, plate: Boolean): List<RoadCamera>? {
        if (!speed && !plate) return emptyList()
        return firstAnswer(query(filter, speed, plate)) { parse(it) != null }?.let { parse(it) }
    }

    /** One request to one mirror. A POST, since a route's query is too long for a URL. Null on a network error. */
    suspend fun fetch(endpoint: String, query: String): Pair<ByteArray, Int>? = if (rest.resting(endpoint)) null else try {
        val r = Http.post(endpoint, ("data=" + urlEnc(query)).encodeToByteArray(), "application/x-www-form-urlencoded",
            mapOf("User-Agent" to UA), client)
        rest.answered(endpoint, r.code, r.headers["Retry-After"])
        r.body to r.code
    } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /** Any query, failing over across the mirrors; null when none answered with data. */
    suspend fun query(q: String): ByteArray? = firstAnswer(q) { Json.parse(it) != null }

    /** A busy server can answer 200 with a "remark" that the query ran out of time, and no data. */
    fun timedOut(data: ByteArray): Boolean {
        val remark = Json.obj(data)?.get("remark") as? String ?: return false
        return remark.contains("runtime error") || remark.contains("timed out") || remark.contains("out of memory")
    }

    /**
     * A speed camera the map itself says isn't working: `active=no`, `disused=yes` and the like
     * (five on the M27 around Southampton were still warned about).
     */
    fun notWorking(tags: Map<String, String>): Boolean {
        fun no(k: String) = tags[k]?.lowercase() in setOf("no", "false")
        fun yes(k: String) = tags[k]?.lowercase() in setOf("yes", "true")
        if (no("active") || no("operational") || no("working")) return true
        if (yes("disused") || yes("abandoned") || yes("removed") || yes("demolished") || yes("dummy")) return true
        return tags["operational_status"]?.lowercase() in
            setOf("closed", "disused", "abandoned", "decommissioned", "removed", "inactive", "non-operational")
    }

    fun parse(data: ByteArray): List<RoadCamera>? {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return null
        return elements.mapNotNull { e ->
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lon = e["lon"].num() ?: return@mapNotNull null
            val tags = e.tags()
            if (tags["highway"] == "traffic_signals" || tags["railway"] != null) return@mapNotNull null
            val id = e["id"].long() ?: 0
            val plate = tags["surveillance:type"] == "ALPR"
            // The map marks a camera that's switched off or taken away without deleting it.
            if (!plate && notWorking(tags)) return@mapNotNull null
            val at = LatLng(lat, lon)
            RoadCamera(
                id = id, kind = if (plate) RoadCamera.Kind.PLATE else RoadCamera.Kind.SPEED, location = at,
                operatorName = if (plate) (tags["operator"] ?: tags["manufacturer"]) else null,
                maxspeedKmh = if (plate) null else britishLimit(maxspeedKmh(tags["maxspeed"]), at),
                average = !plate && tags["enforcement"] == "average_speed",
                directions = if (plate) null else RoadCamera.bearings(tags["direction"]),
            )
        }
    }
}

/** A camera placed along a route. */
data class PlacedCamera(val camera: RoadCamera, val along: Double)

/**
 * When to warn about a camera ahead (ported from Vela's CameraAlerts): about twelve seconds out,
 * once per camera, never for one already passed and never while stopped.
 */
object CameraAlerts {
    /**
     * The cameras a trip can warn about that the map's own list lacks (not the same id, and none of
     * the same kind within 30 m): the map draws these too, so every warning has its icon.
     */
    fun notOnMap(onMap: List<RoadCamera>, warned: List<RoadCamera>): List<RoadCamera> {
        if (warned.isEmpty()) return emptyList()
        val cell = 0.0005
        fun key(y: Long, x: Long) = y * 4_000_000L + x
        val grid = HashMap<Long, MutableList<RoadCamera>>()
        for (c in onMap) grid.getOrPut(key(floor(c.location.lat / cell).toLong(), floor(c.location.lng / cell).toLong())) { mutableListOf() }.add(c)
        val ids = onMap.mapTo(HashSet()) { it.id }
        return warned.filter { w ->
            if (w.id in ids) return@filter false
            val y = floor(w.location.lat / cell).toLong(); val x = floor(w.location.lng / cell).toLong()
            (-1L..1L).none { dy -> (-1L..1L).any { dx -> grid[key(y + dy, x + dx)]?.any { it.kind == w.kind && it.location.distanceTo(w.location) < 30 } == true } }
        }.distinctBy { it.id }
    }

    const val leadSeconds = 12.0
    const val minLead = 150.0
    const val maxLead = 600.0
    const val movingFloor = 2.0

    fun leadDistance(speedMps: Double): Double = min(max(speedMps * leadSeconds, minLead), maxLead)

    /** The index of the camera to announce now, or null. [cameraMeters] are along the route. */
    fun due(cameraMeters: List<Double>, traveled: Double, speedMps: Double, spoken: Set<Int>): Int? {
        if (speedMps < movingFloor) return null
        val lead = leadDistance(speedMps)
        var best: Int? = null
        var bestAhead = Double.MAX_VALUE
        for ((i, m) in cameraMeters.withIndex()) {
            if (i in spoken) continue
            val ahead = m - traveled
            if (ahead <= 0 || ahead > lead) continue
            if (ahead < bestAhead) { bestAhead = ahead; best = i }
        }
        return best
    }

    /** Average speed checks from the cameras themselves: a run of average cameras within [maxGap] of each other. */
    fun averageZones(cams: List<PlacedCamera>, maxGap: Double = 15_000.0): List<AverageSpeedZone> {
        val out = mutableListOf<AverageSpeedZone>()
        var run = mutableListOf<PlacedCamera>()
        fun close() {
            val a = run.firstOrNull()
            val b = run.lastOrNull()
            if (a != null && b != null && b.along - a.along > 300) {
                out.add(AverageSpeedZone(a.along, b.along, run.mapNotNull { it.camera.maxspeedKmh }.firstOrNull()))
            }
            run = mutableListOf()
        }
        for (c in cams) {
            if (!c.camera.average || c.camera.quiet) continue
            val last = run.lastOrNull()
            if (last != null && c.along - last.along > maxGap) close()
            run.add(c)
        }
        close()
        return out
    }

    /** Zones from both sources, merging any that overlap. */
    fun merge(a: List<AverageSpeedZone>, b: List<AverageSpeedZone>): List<AverageSpeedZone> {
        val out = mutableListOf<AverageSpeedZone>()
        for (z in (a + b).sortedBy { it.startMeters }) {
            val last = out.lastOrNull()
            if (last != null && z.startMeters <= last.endMeters) {
                out[out.size - 1] = last.copy(endMeters = max(last.endMeters, z.endMeters), kmh = last.kmh ?: z.kmh)
            } else out.add(z)
        }
        return out
    }

    /** Where each camera sits along [line], dropping any farther than [maxOffset] from it. */
    fun project(cams: List<RoadCamera>, line: List<LatLng>, maxOffset: Double = 35.0): List<PlacedCamera> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val corridor = if (cams.size > 8) Geo.Corridor(line, maxOffset) else null
        val out = mutableListOf<PlacedCamera>()
        for (c in cams) {
            if (corridor != null && !corridor.mayHold(c.location)) continue
            val p = Geo.project(c.location, line, cum)
            if (p.offset > maxOffset) continue
            out.add(PlacedCamera(c.copy(quiet = otherWay(c, p.along, p.offset, line, cum)), p.along))
        }
        return out.sortedBy { it.along }
    }

    /**
     * Likely a camera for the traffic coming the other way: the map says it checks the other way AND
     * it stands on the far side of the road. Such a camera is shown quietly rather than left out.
     */
    fun otherWay(c: RoadCamera, along: Double, offset: Double, line: List<LatLng>, cum: DoubleArray): Boolean {
        val h = heading(line, along, cum)
        if (c.checks(h) || offset < farSideMeters) return false
        val at = Geo.point(line, along, cum)
        val rel = ((Geo.bearing(at, c.location) - h + 540) % 360) - 180
        val onLeft = rel < 0
        return if (Geo.drivesOnLeft(at)) !onLeft else onLeft
    }

    const val farSideMeters = 5.0

    /** Which way the route is going [meters] along it, from the stretch 20 m either side. */
    fun heading(line: List<LatLng>, meters: Double, cum: DoubleArray): Double {
        val total = cum.last()
        val a = Geo.point(line, max(min(meters - 20, total - 40), 0.0), cum)
        val b = Geo.point(line, min(max(meters + 20, 40.0), total), cum)
        return Geo.bearing(a, b)
    }
}

/**
 * Speed cameras while driving with no route ("just driving"): with no line to follow, a camera is
 * "ahead" when it's roughly straight in front of you, close to the road you're on, and checks your
 * way of travel. Kept narrow, so a camera on a parallel road or round a corner stays quiet.
 */
object CruiseCameras {
    /** How far ahead to warn: about 15 seconds at your speed, between 250 and 700 m. */
    fun lead(speedMps: Double): Double = kotlin.math.min(700.0, kotlin.math.max(250.0, speedMps * 15))

    /** The nearest camera ahead within [lead], and how far it is; null when none. */
    fun ahead(cameras: List<RoadCamera>, at: LatLng, heading: Double, speedMps: Double): Pair<RoadCamera, Double>? {
        val reach = lead(speedMps)
        var best: Pair<RoadCamera, Double>? = null
        for (c in cameras) {
            if (c.kind != RoadCamera.Kind.SPEED || !c.checks(heading)) continue
            val d = distanceAhead(c.location, at, heading, reach) ?: continue
            if (best == null || d < best.second) best = c to d
        }
        return best
    }

    /**
     * How far [q] is in front of you, or null when it's behind, beside the road or beyond [reach].
     * Straight ahead, give or take the bend of the road: within 25°, and never more than about 40 m
     * to the side of your line.
     */
    fun distanceAhead(q: LatLng, at: LatLng, heading: Double, reach: Double): Double? {
        val d = at.distanceTo(q)
        if (d <= 15 || d > reach) return null
        val off = Geo.diff(Geo.bearing(at, q), heading)
        if (off > 25 || d * kotlin.math.sin(((off) * kotlin.math.PI / 180)) > 40) return null
        return d
    }
}
