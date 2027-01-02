package app.kite.core

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Clean air zones and Italy's limited traffic zones (ZTL) outside Britain (0.9.0), from the road
 * map (OpenStreetMap `boundary=low_emission_zone` / `boundary=limited_traffic_zone`). Britain keeps
 * its own fixed list ([CleanAirZones]), which knows the charges.
 *
 * [load] asks Overpass once for a route's corridor and keeps every zone it hears about, so a
 * reroute mid-drive can be checked against them without asking again ([on]).
 */
object EuroZones {
    class Zone(val id: Long, val name: String, val country: String?, val ztl: Boolean, val rings: List<List<LatLng>>, val charged: Boolean = false,
        /** Its names by language ("name", "name:de", "name:en"), so the note can use the phone's language. */
        val names: Map<String, String> = emptyMap(),
        /** Parts cut out of the middle, where the zone doesn't apply. */
        val holes: List<List<LatLng>> = emptyList()) {
        /** "Umweltzone Berlin" on a German phone, "Berlin Environmental Zone" on an English one. */
        fun localName(): String = names["name:${I18n.lang}"]
            ?: (if (I18n.lang == "en") names["name:en"] else names["name"]) ?: name
        private val all = rings.flatten()
        private val minLat = all.minOfOrNull { it.lat } ?: 0.0
        private val maxLat = all.maxOfOrNull { it.lat } ?: 0.0
        private val minLng = all.minOfOrNull { it.lng } ?: 0.0
        private val maxLng = all.maxOfOrNull { it.lng } ?: 0.0

        /** Inside, and more than [depth] metres in from the edge (the road along the edge is usually outside). */
        fun contains(p: LatLng, depth: Double = 40.0): Boolean {
            if (p.lat <= minLat || p.lat >= maxLat || p.lng <= minLng || p.lng >= maxLng) return false
            val ring = rings.firstOrNull { inRing(it, p) } ?: return false
            return Geo.project(p, ring).offset > depth && holes.none { inRing(it, p) || Geo.project(p, it).offset <= depth }
        }
    }

    // Swapped whole, never changed in place: [on] runs on other threads while [load] adds.
    private var known: Map<Long, Zone> = emptyMap()

    /** Stretches of road already answered for, so asking again (or about a route sharing them) only asks for the rest. */
    private var checked: Set<String> = emptySet()
    /** One for all checks: two routes looked at together mustn't lose each other's zones. */
    private val lock = Mutex()

    /** Zones the route goes into, from those already heard about. */
    fun on(line: List<LatLng>): List<RoadCharge> {
        if (line.size < 2) return emptyList()
        val zones = known.values.toList()
        if (zones.isEmpty()) return emptyList()
        val hit = LinkedHashMap<Long, Zone>()
        // Every point of a long line is too many: a point about every 100 m is plenty for a city zone.
        var since = 0.0
        var prev = line[0]
        for (p in line) {
            since += prev.distanceTo(p); prev = p
            if (since < 100 && p !== line.last() && p !== line.first()) continue
            since = 0.0
            for (z in zones) if (z.id !in hit && z.contains(p)) hit[z.id] = z
        }
        return hit.values.map { charge(it) }
    }

    /**
     * Asks the road map for zones along [line] (skipping Britain), then answers like [on]. Null when
     * the map server didn't answer at all within [deadlineMillis]; past the deadline, what was heard so far.
     */
    suspend fun load(line: List<LatLng>, countries: List<String>, deadlineMillis: Long = DEADLINE,
        /** Told false when the deadline or a busy server left some of the route unchecked. */
        complete: ((Boolean) -> Unit)? = null,
        ask: suspend (String) -> ByteArray? = { q -> Overpass.firstAnswer(q) { Json.obj(it) != null } }): List<RoadCharge>? {
        if (line.size < 2) return emptyList()
        if (countries.none { it != "GB" }) return emptyList()
        // Only the stretches abroad.
        val all = Overpass.pieces(line, 40_000.0)
        val abroad = all.withIndex().filterNot { (_, piece) ->
            val mid = piece[piece.size / 2]
            Countries.at(piece.first()) == "GB" && Countries.at(mid) == "GB" && Countries.at(piece.last()) == "GB"
        }
        if (abroad.isEmpty()) return on(line)
        // The two ends first (a trip usually starts or ends in a city, where the zones are), then the
        // rest; a few at once; and a deadline, so a long trip (London to Rome is 47 pieces, about a
        // minute each when the map servers are busy) still says something within a minute or two.
        val n = all.size
        // What the deadline leaves out is asked for by the next try, which skips the stretches already answered.
        fun key(piece: List<LatLng>) = fmt("%.5f,%.5f,%d,", piece.first().lat, piece.first().lng, piece.size) +
            piece.fold(0L) { h, p -> h * 31 + (p.lat * 1e5).toLong() * 1_000_003 + (p.lng * 1e5).toLong() }
        val had = checked
        val order = abroad.sortedBy { (i, _) -> minOf(i, n - 1 - i) }.map { it.value }.filter { key(it) !in had }
        var answered = order.size < abroad.size
        var done = 0
        val gate = Semaphore(AT_ONCE)
        withTimeoutOrNull(deadlineMillis) {
            coroutineScope {
                for (piece in order) launch {
                    val data = gate.withPermit {
                        ask(query(Overpass.thinTo(piece, 200), piece.first(), piece.last()))
                    } ?: return@launch
                    val found = parse(data)
                    lock.withLock {
                        answered = true
                        done++
                        val zones = known + found.associateBy { it.id }
                        // Too many to keep: the oldest go, and with them what was answered, so they can be asked for again.
                        checked = (if (zones.size > 1_000) emptySet() else checked) + key(piece)
                        known = if (zones.size > 1_000) zones.entries.drop(zones.size - 1_000).associate { it.toPair() } else zones
                    }
                }
            }
        }
        complete?.invoke(done == order.size)
        return if (answered) on(line) else null
    }

    /** How long a route's zone check may take before it says what it found (or that it couldn't check). */
    const val DEADLINE = 90_000L
    /** Pieces asked at the same time: the map servers are shared, so only a few. */
    const val AT_ONCE = 3

    internal fun query(pts: List<LatLng>, a: LatLng, b: LatLng): String {
        val c = pts.joinToString(",") { fmt("%.5f,%.5f", it.lat, it.lng) }
        val f = "[\"boundary\"~\"^(low_emission_zone|limited_traffic_zone)$\"]"
        // Zones whose edge the route crosses, plus any the start or the end sits inside.
        return "[out:json][timeout:60];" + fmt("is_in(%.5f,%.5f)->.ia;is_in(%.5f,%.5f)->.ib;", a.lat, a.lng, b.lat, b.lng) +
            "(relation$f(around:30,$c);way$f(around:30,$c);area.ia$f;area.ib$f;)->.z;" +
            "(rel.z;way.z;rel(pivot.z);way(pivot.z););out body geom;"
    }

    fun parse(data: ByteArray): List<Zone> {
        val els = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return els.mapNotNull { e ->
            val type = e["type"] as? String ?: return@mapNotNull null
            if (type == "area") return@mapNotNull null
            val tags = (e["tags"] as? Map<*, *>) ?: return@mapNotNull null
            val kind = tags["boundary"] as? String ?: return@mapNotNull null
            if (kind != "low_emission_zone" && kind != "limited_traffic_zone") return@mapNotNull null
            val id = (e["id"].long() ?: return@mapNotNull null) * 2 + if (type == "way") 1 else 0
            val rings = when (type) {
                "way" -> listOfNotNull(geom(e["geometry"]).takeIf { it.size >= 4 })
                "relation" -> joinRings(e["members"].asMaps().orEmpty()
                    .filter { it["type"] == "way" && (it["role"] as? String).let { r -> r == null || r == "" || r == "outer" } }
                    .map { geom(it["geometry"]) }.filter { it.size >= 2 })
                else -> emptyList()
            }
            if (rings.isEmpty()) return@mapNotNull null
            val holes = if (type != "relation") emptyList() else joinRings(e["members"].asMaps().orEmpty()
                .filter { it["type"] == "way" && it["role"] == "inner" }.map { geom(it["geometry"]) }.filter { it.size >= 2 })
            val name = (tags["name:en"] as? String) ?: (tags["name"] as? String)
                ?: if (kind == "limited_traffic_zone") "Limited traffic zone (ZTL)" else "Low emission zone"
            // Milan's Area C is mapped as a low emission zone, but it's a ZTL by name (alt_name:en
            // "Limited Traffic Zone Milan - Area C"), and it charges cars on set days and hours.
            val words = listOf("name", "name:en", "alt_name", "alt_name:en", "official_name", "description")
                .mapNotNull { tags[it] as? String }.joinToString(" ").lowercase()
            val charged = tags.keys.any { (it as? String)?.let { k -> k.startsWith("toll") || k.startsWith("charge") } == true }
            // A low emission zone named "ZTL" with no charge (Milan's Area B) works like any low emission
            // zone: older cars are banned, other cars drive in freely. Only the charged one is a ZTL to warn about.
            val ztl = kind == "limited_traffic_zone" || (charged && ("ztl" in words || "traffico limitato" in words || "limited traffic" in words))
            val names = tags.entries.mapNotNull { (k, v) -> (k as? String)?.takeIf { it == "name" || it.startsWith("name:") }?.let { kk -> (v as? String)?.let { kk to it } } }.toMap()
            Zone(id, name, Countries.at(rings[0][0]), ztl, rings, charged, names, holes)
        }
    }

    private fun geom(g: Any?): List<LatLng> = g.asMaps()?.mapNotNull { p ->
        val lat = p["lat"].num() ?: return@mapNotNull null
        val lon = p["lon"].num() ?: return@mapNotNull null
        LatLng(lat, lon)
    } ?: emptyList()

    /** Outer ways chained end to end into closed rings (OSM splits a zone's edge into many ways). */
    fun joinRings(ways: List<List<LatLng>>): List<List<LatLng>> {
        val left = ways.toMutableList()
        val out = mutableListOf<List<LatLng>>()
        fun same(a: LatLng, b: LatLng) = a.distanceTo(b) < 1.0
        while (left.isNotEmpty()) {
            val ring = left.removeAt(0).toMutableList()
            var grew = true
            while (!same(ring.first(), ring.last()) && grew) {
                grew = false
                val i = left.indexOfFirst { same(it.first(), ring.last()) || same(it.last(), ring.last()) }
                if (i >= 0) {
                    val w = left.removeAt(i)
                    ring += (if (same(w.first(), ring.last())) w else w.reversed()).drop(1)
                    grew = true
                }
            }
            if (ring.size >= 4) out += ring
        }
        return out
    }

    private fun inRing(r: List<LatLng>, p: LatLng): Boolean {
        var inside = false
        var j = r.size - 1
        for (i in r.indices) {
            val a = r[i]; val b = r[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng) inside = !inside
            j = i
        }
        return inside
    }

    internal fun charge(z: Zone): RoadCharge {
        val note = when {
            z.ztl && z.charged -> "Limited traffic zone with a charge on set days and hours: pay online before you drive in, or cameras fine you."
            z.ztl && z.country == "FR" -> "Limited traffic zone: driving through is not allowed. You may drive in to reach a place inside it (a hotel, a car park, a shop)."
            z.ztl -> "Limited traffic zone: cameras fine cars without a permit at set hours. Don't drive in unless your hotel or the council has registered your number plate."
            z.country == "DE" -> "Low emission zone: cars need the green environmental sticker (Umweltplakette) on the windscreen, bought before you go."
            z.country == "FR" -> "Low emission zone: cars may need a Crit'Air sticker, ordered online before you go (certificat-air.gouv.fr). Older cars can be banned."
            z.country == "BE" || z.country == "NL" -> "Low emission zone: older cars are banned, and in Belgium cars from abroad must be registered online before driving in."
            z.country == "ES" -> "Low emission zone: older cars can be banned. Some cities ask cars from abroad to register first."
            z.country == "AT" -> "Low emission zone: check the rules for your car before you drive in."
            else -> "Low emission zone: older cars can be banned or charged. Check the rules for your car before you drive in."
        }
        return RoadCharge(z.localName(), note, zone = true, ztl = z.ztl)
    }

    /** Forgets every zone (Settings > clear data). */
    fun reset() { known = emptyMap(); checked = emptySet() }
}
