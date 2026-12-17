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
        CountryShapes.all.map { (code, s) -> Shape(code, s.split('|').map(::decode).filter { it.size >= 6 }) }
    }

    /** "GB", "FR", "US"…; null at sea or outside Europe and North America. */
    fun at(p: LatLng): String? = shapes.firstOrNull { it.contains(p.lat, p.lng) }?.code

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
