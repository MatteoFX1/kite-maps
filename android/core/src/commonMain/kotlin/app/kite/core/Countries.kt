package app.kite.core

/**
 * Which country a spot is in, for Europe and North America (see [CountryShapes]): so Google is asked
 * as a local there, and so a route can tell which countries it drives through (vignettes, tolls).
 * Outlines are simplified to about a kilometre, so a spot right on a border can come out either side.
 */
object Countries {
    private class Shape(val code: String, val rings: List<DoubleArray>) {
        val minLat = rings.minOf { r -> (0 until r.size / 2).minOf { r[it * 2] } }
        val maxLat = rings.maxOf { r -> (0 until r.size / 2).maxOf { r[it * 2] } }
        val minLng = rings.minOf { r -> (0 until r.size / 2).minOf { r[it * 2 + 1] } }
        val maxLng = rings.maxOf { r -> (0 until r.size / 2).maxOf { r[it * 2 + 1] } }

        fun contains(lat: Double, lng: Double): Boolean {
            if (lat < minLat || lat > maxLat || lng < minLng || lng > maxLng) return false
            return rings.any { inRing(it, lat, lng) }
        }
    }

    private val shapes: List<Shape> by lazy {
        CountryShapes.all.map { (code, s) -> Shape(code, s.split(' ').map(::decode).filter { it.size >= 6 }) }
            // The small countries first: Italy's simplified outline takes in San Marino, and the first match wins.
            .sortedBy { if (it.code in small) 0 else 1 }
            .also { ready = true }
    }

    private val small = setOf("SM", "MC", "LI", "AD", "LU", "MT")

    /** True once the outlines are read (a fifth of a second on a phone): [warm] does it in the background. */
    @kotlin.concurrent.Volatile var ready = false; private set

    /** Reads the outlines now: called at launch away from the screen's thread, so the first map isn't held up. */
    fun warm() { shapes.size }

    /**
     * "GB", "FR", "US"…; null at sea or outside Europe and North America. The outlines are simplified,
     * so city centres right on the water (Midtown Manhattan, Lisbon's Baixa, Venice, Monaco) can fall
     * just outside them: a spot within [NEAR_KM] of a coast counts as that country.
     */
    fun at(p: LatLng): String? = shapes.firstOrNull { it.contains(p.lat, p.lng) }?.code ?: nearest(p.lat, p.lng)

    const val NEAR_KM = 8.0

    /** The country whose outline passes closest to a spot, if within [NEAR_KM]. */
    private fun nearest(lat: Double, lng: Double): String? {
        val kx = 111.32 * kotlin.math.cos(lat * kotlin.math.PI / 180)   // km per degree of longitude here
        val ky = 110.57
        val padLat = NEAR_KM / ky; val padLng = NEAR_KM / kx.coerceAtLeast(1.0)
        var best: String? = null
        var bestKm = NEAR_KM
        for (sh in shapes) {
            if (lat < sh.minLat - padLat || lat > sh.maxLat + padLat || lng < sh.minLng - padLng || lng > sh.maxLng + padLng) continue
            for (r in sh.rings) {
                val n = r.size / 2
                for (i in 0 until n) {
                    val j = if (i == 0) n - 1 else i - 1
                    // Distance to the edge, on a flat map around the spot (fine over a few km).
                    val ax = (r[j * 2 + 1] - lng) * kx; val ay = (r[j * 2] - lat) * ky
                    val bx = (r[i * 2 + 1] - lng) * kx; val by = (r[i * 2] - lat) * ky
                    val dx = bx - ax; val dy = by - ay
                    val len = dx * dx + dy * dy
                    val t = if (len == 0.0) 0.0 else (-(ax * dx + ay * dy) / len).coerceIn(0.0, 1.0)
                    val cx = ax + t * dx; val cy = ay + t * dy
                    val d = kotlin.math.sqrt(cx * cx + cy * cy)
                    if (d < bestKm) { bestKm = d; best = sh.code }
                }
            }
        }
        return best
    }

    /** The countries a line passes through, in the order it reaches them (checked about every [stepMeters]). */
    fun along(line: List<LatLng>, stepMeters: Double = 2_000.0): List<String> {
        if (line.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var last: LatLng? = null
        var since = 0.0
        fun check(p: LatLng) { at(p)?.let { if (out.lastOrNull() != it && it !in out) out.add(it) } }
        for (p in line) {
            val prev = last
            if (prev == null) { check(p); last = p; continue }
            since += prev.distanceTo(p)
            if (since >= stepMeters) { check(p); since = 0.0 }
            last = p
        }
        check(line.last())
        return out
    }

    private fun inRing(r: DoubleArray, lat: Double, lng: Double): Boolean {
        var inside = false
        val n = r.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val aLat = r[i * 2]; val aLng = r[i * 2 + 1]
            val bLat = r[j * 2]; val bLng = r[j * 2 + 1]
            if ((aLat > lat) != (bLat > lat) && lng < (bLng - aLng) * (lat - aLat) / (bLat - aLat) + aLng) inside = !inside
            j = i
        }
        return inside
    }

    /** An encoded polyline (1e-4 degrees) to lat, lng pairs. */
    internal fun decode(s: String): DoubleArray {
        val out = ArrayList<Double>(s.length / 2)
        var i = 0; var lat = 0; var lng = 0
        fun next(): Int {
            var result = 0; var shift = 0; var b: Int
            do { b = s[i++].code - 63; result = result or ((b and 0x1f) shl shift); shift += 5 } while (b >= 0x20 && i < s.length)
            return if (result and 1 != 0) (result shr 1).inv() else result shr 1
        }
        while (i < s.length) {
            lat += next(); if (i >= s.length) break
            lng += next()
            out.add(lat / 1e4); out.add(lng / 1e4)
        }
        return out.toDoubleArray()
    }
}

/**
 * The time zone a place keeps, for comparing its opening hours (which are in its own local time) with
 * now: from its country where the whole country keeps one zone. Elsewhere (the US, Canada, Mexico,
 * Portugal's islands, the sea), the phone's own zone.
 */
object PlaceZone {
    private val byCountry = mapOf(
        "GB" to "Europe/London", "IE" to "Europe/Dublin", "IS" to "Atlantic/Reykjavik",
        "FR" to "Europe/Paris", "DE" to "Europe/Berlin", "IT" to "Europe/Rome", "ES" to "Europe/Madrid", "NL" to "Europe/Amsterdam",
        "BE" to "Europe/Brussels", "LU" to "Europe/Luxembourg", "CH" to "Europe/Zurich", "AT" to "Europe/Vienna", "LI" to "Europe/Vaduz",
        "MC" to "Europe/Monaco", "AD" to "Europe/Andorra", "SM" to "Europe/San_Marino", "MT" to "Europe/Malta",
        "DK" to "Europe/Copenhagen", "NO" to "Europe/Oslo", "SE" to "Europe/Stockholm", "PL" to "Europe/Warsaw", "CZ" to "Europe/Prague",
        "SK" to "Europe/Bratislava", "HU" to "Europe/Budapest", "SI" to "Europe/Ljubljana", "HR" to "Europe/Zagreb", "BA" to "Europe/Sarajevo",
        "RS" to "Europe/Belgrade", "ME" to "Europe/Podgorica", "MK" to "Europe/Skopje", "AL" to "Europe/Tirane", "XK" to "Europe/Belgrade",
        "FI" to "Europe/Helsinki", "EE" to "Europe/Tallinn", "LV" to "Europe/Riga", "LT" to "Europe/Vilnius", "RO" to "Europe/Bucharest",
        "BG" to "Europe/Sofia", "GR" to "Europe/Athens", "CY" to "Asia/Nicosia", "MD" to "Europe/Chisinau", "UA" to "Europe/Kyiv",
        "BY" to "Europe/Minsk", "TR" to "Europe/Istanbul", "PT" to "Europe/Lisbon",
    )

    private fun box(p: LatLng, s: Double, w: Double, n: Double, e: Double) = p.lat in s..n && p.lng in w..e

    /**
     * The place's own time zone, or null where Kite doesn't know it (outside Europe, or a country
     * with several zones). Islands with their own hour first: the Canaries, Madeira and the Azores.
     */
    fun known(p: LatLng): kotlinx.datetime.TimeZone? {
        val id = when {
            box(p, 27.5, -18.3, 29.5, -13.3) -> "Atlantic/Canary"
            box(p, 32.3, -17.4, 33.2, -16.2) -> "Atlantic/Madeira"
            box(p, 36.8, -31.5, 39.8, -24.8) -> "Atlantic/Azores"
            else -> byCountry[if (Countries.ready) Countries.at(p) else null] ?: return null
        }
        return runCatching { kotlinx.datetime.TimeZone.of(id) }.getOrNull()
    }

    fun of(p: LatLng): kotlinx.datetime.TimeZone = known(p) ?: kotlinx.datetime.TimeZone.currentSystemDefault()
}
