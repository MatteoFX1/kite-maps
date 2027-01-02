package app.kite.core

/** A car park near where you're going, from the open map. */
data class CarPark(
    val id: String, val name: String?, val location: LatLng,
    /** Metres from where you're going. */
    val meters: Double,
    /** True when the map says you pay, false when it says free; null when it doesn't say. */
    val fee: Boolean?, val spaces: Int?,
    /** Underground, multi-storey or open air. */
    val kind: String?,
)

/**
 * Help at the other end (GitHub #63): car parks near the destination, and a big place's main entrance
 * so the drive ends at the door rather than wherever the map's pin sits in a huge building.
 * The same as the iPhone's ArrivalHelp.
 */
object ArrivalHelp {
    /** Places big enough for the pin to be far from the way in. */
    fun isBigPlace(category: String?): Boolean {
        val c = (category ?: "").lowercase()
        return listOf("hospital", "shopping", "mall", "station", "airport", "terminal", "university", "college", "stadium", "arena",
            "retail park", "outlet", "museum", "zoo", "theme park", "leisure centre", "exhibition", "conference", "campus").any { c.contains(it) }
    }

    fun parkingQuery(near: LatLng, radius: Int = 500) =
        "[out:json][timeout:25];nwr[\"amenity\"=\"parking\"](around:$radius,${near.lat.plain()},${near.lng.plain()});out center tags 60;"

    fun entranceQuery(near: LatLng, radius: Int = 350) =
        "[out:json][timeout:25];node[\"entrance\"=\"main\"](around:$radius,${near.lat.plain()},${near.lng.plain()})->.d;.d out 30;" +
            // The buildings the doors are in, to tell this place's own door from a neighbour's.
            "way(bn.d)[\"building\"];out body geom 60;"

    /**
     * A name to show: the one in Kite's language if the map has it, else the plain name, unless that's in
     * another alphabet (a Venice car park once came back as "Венеция"), then the English one, else none.
     */
    fun localName(tags: Map<String, String?>): String? {
        tags["name:${I18n.lang}"]?.let { return it }
        val name = tags["name"] ?: return tags["name:en"]
        if (name.all { !it.isLetter() || it.code < 0x250 || it.code in 0x1E00..0x1EFF }) return name
        return tags["name:en"]
    }

    /** The car parks anyone can use, nearest first: not private, not just a few spaces along a street. */
    fun parseParking(data: ByteArray, near: LatLng, limit: Int = 8): List<CarPark>? {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return null
        val out = mutableListOf<CarPark>()
        for (e in elements) {
            @Suppress("UNCHECKED_CAST") val tags = (e["tags"] as? Map<String, Any?>)?.mapValues { it.value as? String } ?: emptyMap()
            val access = tags["access"]?.lowercase() ?: "yes"
            if (access in setOf("private", "no", "permit", "residents", "delivery")) continue
            val kind = tags["parking"]?.lowercase()
            if (kind != null && kind in setOf("street_side", "lane", "on_kerb", "half_on_kerb", "layby", "garage_boxes", "carports")) continue
            val center = e["center"].asMap()
            val lat = (e["lat"] ?: center?.get("lat")).num() ?: continue
            val lng = (e["lon"] ?: center?.get("lon")).num() ?: continue
            val at = LatLng(lat, lng)
            val fee = when (tags["fee"]?.lowercase()) { "yes", "true" -> true; "no", "false" -> false; else -> null }
            val id = "${e["type"] ?: "x"}${e["id"].num()?.toLong() ?: 0}"
            out.add(CarPark(id, localName(tags), at, at.distanceTo(near), fee, tags["capacity"]?.toIntOrNull(),
                when (kind) { "underground" -> "Underground"; "multi-storey" -> "Multi-storey"; else -> null }))
        }
        // Small unnamed ones (a few spaces behind a shop) last: a named or big car park is the useful answer.
        return out.sortedBy { it.meters + if (it.name == null && (it.spaces ?: 0) < 20) 250.0 else 0.0 }.take(limit)
    }

    private class Building(val nodes: Set<Long>, val outline: List<LatLng>, val names: List<String>, val home: Boolean)

    /** How far a door may be when nothing says whose it is: closer than one in the place's own building. */
    private const val UNSURE = 150.0

    /** Words that say what a place is, not which one: "Main Building" could be anyone's. */
    private val plainWords = setOf("the", "main", "building", "block", "wing", "hospital", "station", "railway", "university", "college", "school",
        "centre", "center", "shopping", "mall", "museum", "airport", "terminal", "stadium", "arena", "north", "south", "east", "west", "of", "and",
        "entrance", "reception", "department", "st", "saint")

    /** What sort of place a name says it is: two different sorts are two different places. */
    private val placeKinds = setOf("hospital", "station", "university", "college", "school", "museum", "airport", "stadium", "arena",
        "church", "hotel", "house", "court", "theatre", "library")

    /** A name's own words: "St Thomas' Hospital" is "thomas". */
    private fun ownWords(s: String) = s.lowercase().replace(Regex("['\u2018\u2019]s?(?=\\P{L}|$)"), "").split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length > 1 && it !in plainWords }.toSet()
    private fun kinds(s: String) = s.lowercase().split(Regex("[^\\p{L}]+")).filter { it in placeKinds }.toSet()

    /** Whether a building called [building] is (part of) the place called [place]: true, false, or null when its name doesn't say. */
    internal fun sameName(place: String, building: String): Boolean? {
        fun flat(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.joinToString(" ", " ", " ")
        // The whole name, perhaps with a wing's after it.
        if (flat(place).trim().count { it == ' ' } >= 1 && flat(place) in flat(building)) return true
        val p = ownWords(place); val b = ownWords(building)
        if (b.isEmpty()) return null
        // "London Bridge Hospital" isn't London Bridge Station.
        val pk = kinds(place); val bk = kinds(building)
        if (pk.isNotEmpty() && bk.isNotEmpty() && pk.none { it in bk }) return false
        if (p.isEmpty()) return false
        if (b.containsAll(p)) return true
        // Only part of the place's name: a shop or a church can carry that much of it too.
        return if (p.containsAll(b)) null else false
    }

    private fun inside(r: List<LatLng>, p: LatLng): Boolean {
        var inside = false
        var j = r.size - 1
        for (i in r.indices) {
            val a = r[i]; val b = r[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng) inside = !inside
            j = i
        }
        return inside
    }

    /**
     * The main entrance of the place called [name] at [near], if it's at least 40 m from the pin (any closer
     * and the pin is fine). A door in the building the pin is in, or one with the place's name, comes first;
     * one in a neighbour's building never counts, however near; one nobody has tied to a building only close by.
     */
    fun parseEntrance(data: ByteArray, near: LatLng, name: String = ""): LatLng? {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return null
        val buildings = elements.filter { it["type"] == "way" }.map { e ->
            val tags = e["tags"].asMap() ?: emptyMap()
            Building(e["nodes"].asList().orEmpty().mapNotNull { it.long() }.toSet(),
                e["geometry"].asMaps().orEmpty().mapNotNull { g -> LatLng(g["lat"].num() ?: return@mapNotNull null, g["lon"].num() ?: return@mapNotNull null) },
                listOf("name", "name:en", "alt_name", "official_name").mapNotNull { tags[it] as? String },
                (tags["building"] as? String) in setOf("house", "apartments", "residential", "terrace", "detached", "hotel", "garage"))
        }
        // 3: in the building the pin is in, 2: this place's own by name, 1: can't tell, 0: another building's.
        fun whose(id: Long?): Int {
            val own = buildings.filter { id != null && id in it.nodes }
            if (own.isEmpty()) return 1
            val said = own.flatMap { it.names }.mapNotNull { sameName(name, it) }
            return when {
                own.any { inside(it.outline, near) } -> 3
                true in said -> 2
                false in said || own.all { it.home } -> 0
                else -> 1
            }
        }
        val doors = elements.filter { it["type"] != "way" }.mapNotNull { e ->
            @Suppress("UNCHECKED_CAST") val tags = e["tags"] as? Map<String, Any?> ?: emptyMap()
            if ((tags["access"] as? String)?.lowercase() in setOf("private", "no")) return@mapNotNull null
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lng = e["lon"].num() ?: return@mapNotNull null
            val at = LatLng(lat, lng)
            val whose = whose(e["id"].long())
            if (whose == 0 || (whose == 1 && at.distanceTo(near) > UNSURE)) null else whose to at
        }
        val best = doors.maxOfOrNull { it.first } ?: return null
        val door = doors.filter { it.first == best }.map { it.second }.minBy { it.distanceTo(near) }
        return if (door.distanceTo(near) >= 40) door else null
    }

    suspend fun parking(near: LatLng): List<CarPark>? = Overpass.query(parkingQuery(near))?.let { parseParking(it, near) }

    suspend fun mainEntrance(near: LatLng, name: String): LatLng? = Overpass.query(entranceQuery(near))?.let { parseEntrance(it, near, name) }
}
