package app.kite.core

import kotlin.math.*

data class LatLng(val lat: Double, val lng: Double) {
    /** Great-circle distance in meters. */
    fun distanceTo(o: LatLng): Double {
        val r = 6_371_000.0
        val p1 = lat * PI / 180
        val p2 = o.lat * PI / 180
        val dp = (o.lat - lat) * PI / 180
        val dl = (o.lng - lng) * PI / 180
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}

/** Where a point falls on a line: meters along it, and how far off it. */
data class Projection(val along: Double, val offset: Double)

/** Swift's truncatingRemainder: keeps the sign of the dividend, like Kotlin's %. */
fun Double.rem360(): Double = this % 360.0

object Geo {
    /** Left-hand islands in the Caribbean and the Atlantic, some inside other countries' outlines. */
    private val islands = arrayOf(
        doubleArrayOf(49.15, -2.27, 49.27, -2.00),   // Jersey (no outline of its own, and France is 20 km off)
        doubleArrayOf(49.40, -2.70, 49.75, -2.15),   // Guernsey, Sark and Alderney
        doubleArrayOf(17.6, -78.5, 18.6, -76.1),     // Jamaica
        // The Channel Islands keep left, but have no outline of their own and lie south of the Britain box.
        doubleArrayOf(49.16, -2.26, 49.27, -2.0),    // Jersey
        doubleArrayOf(49.40, -2.70, 49.52, -2.33),   // Guernsey, Herm, Sark
        doubleArrayOf(49.69, -2.25, 49.75, -2.14),   // Alderney
        // Northern Cyprus keeps left too; the CY outline covers only the south.
        doubleArrayOf(35.0, 32.7, 35.7, 34.6),       // Cyprus, north
        doubleArrayOf(13.0, -59.7, 13.4, -59.4),     // Barbados
        doubleArrayOf(10.0, -62.0, 11.4, -60.5),     // Trinidad and Tobago
        doubleArrayOf(23.3, -79.6, 27.3, -74.0),     // the Bahamas
        doubleArrayOf(20.9, -75.0, 23.3, -72.7),     // the Bahamas' south (Inagua)
        doubleArrayOf(21.2, -72.5, 22.0, -71.0),     // Turks and Caicos
        doubleArrayOf(17.6, -65.1, 18.8, -64.2),     // US and British Virgin Islands
        doubleArrayOf(18.15, -63.2, 18.3, -62.9),    // Anguilla
        doubleArrayOf(17.0, -62.9, 17.45, -62.5),    // St Kitts and Nevis
        doubleArrayOf(16.9, -62.0, 17.8, -61.6),     // Antigua and Barbuda
        doubleArrayOf(16.65, -62.25, 16.85, -62.1),  // Montserrat
        doubleArrayOf(15.2, -61.5, 15.65, -61.2),    // Dominica
        doubleArrayOf(13.7, -61.1, 14.12, -60.85),   // St Lucia
        doubleArrayOf(12.55, -61.5, 13.4, -61.1),    // St Vincent and the Grenadines
        doubleArrayOf(11.95, -61.85, 12.55, -61.35), // Grenada
        doubleArrayOf(19.2, -81.45, 19.8, -79.7),    // Cayman Islands
        doubleArrayOf(32.2, -64.9, 32.45, -64.6),    // Bermuda
    )

    /** Countries that keep left among the outlines [Countries] knows (Europe, North America, the Caribbean). */
    private val leftCodes = setOf("GB", "IE", "IM", "JE", "GG", "MT", "CY",
        "JM", "BS", "BB", "TT", "AG", "DM", "GD", "KN", "LC", "VC", "VG", "VI", "AI", "KY", "BM", "MS", "TC", "GY", "SR", "FK")

    /**
     * Whether traffic keeps left here (Britain, Ireland, Japan, Australia and the like). In Europe and
     * North America the country outlines decide (so Boulogne and Dieppe, inside the old Britain box, keep
     * right, and Malta and Cyprus keep left); elsewhere rough areas, with their right-hand neighbours cut
     * out (Korea, Russia's Far East, Afghanistan, Tibet, Myanmar, Laos, Cambodia, the Philippines).
     */
    fun drivesOnLeft(p: LatLng): Boolean {
        val (lat, lng) = p.lat to p.lng
        fun inBox(b: DoubleArray) = lat >= b[0] && lat <= b[2] && lng >= b[1] && lng <= b[3]
        // Small left-hand islands first: the US outline takes in the US Virgin Islands.
        if (islands.any(::inBox)) return true
        Countries.at(p)?.let { return it in leftCodes }
        val boxes = arrayOf(
            doubleArrayOf(49.8, -11.0, 61.0, 1.8),     // Britain and Ireland (their seas: the outlines decide on land)
            doubleArrayOf(24.0, 122.9, 45.6, 146.0),   // Japan
            doubleArrayOf(-44.0, 112.0, -10.0, 154.0), // Australia
            doubleArrayOf(-47.5, 166.0, -34.0, 179.0), // New Zealand
            doubleArrayOf(6.5, 68.0, 35.5, 97.5),      // India, Pakistan, Sri Lanka, Bangladesh, Nepal, Bhutan
            doubleArrayOf(24.0, 61.6, 29.8, 68.0),     // Pakistan's west (Balochistan, Karachi)
            doubleArrayOf(29.8, 66.3, 31.0, 68.0),     // Quetta
            doubleArrayOf(-35.0, 16.0, -22.0, 33.0),   // South Africa and neighbors
            doubleArrayOf(-11.0, 95.0, 7.5, 141.0),    // Indonesia, Malaysia, Singapore, Brunei, Timor-Leste
            doubleArrayOf(-11.7, 141.0, -1.0, 156.0),  // Papua New Guinea
            doubleArrayOf(5.5, 97.3, 20.5, 105.7),     // Thailand
            doubleArrayOf(22.1, 113.8, 22.51, 114.4),  // Hong Kong (Shenzhen, just north, keeps right)
            doubleArrayOf(22.1, 113.53, 22.215, 113.62), // Macau (not Zhuhai)
            doubleArrayOf(-5.0, 33.9, 5.0, 41.9),      // Kenya
            doubleArrayOf(-1.05, 29.6, 4.2, 35.0),     // Uganda
            doubleArrayOf(-4.5, 30.85, -1.0, 40.5),    // Tanzania's north (not Rwanda or Burundi)
            doubleArrayOf(-11.75, 29.3, -4.5, 40.5),   // Tanzania's south
            doubleArrayOf(-18.1, 21.9, -12.0, 33.7),   // Zambia
            doubleArrayOf(-12.0, 28.4, -8.2, 33.7),    // Zambia's northeast
            doubleArrayOf(-22.5, 25.2, -15.6, 33.1),   // Zimbabwe
            doubleArrayOf(-27.0, 30.2, -9.4, 41.0),    // Malawi, Mozambique
            doubleArrayOf(-29.0, 11.7, -17.5, 29.4),   // Namibia, Botswana
            doubleArrayOf(-20.6, 57.2, -19.9, 57.9),   // Mauritius
            doubleArrayOf(-4.8, 55.3, -4.5, 55.6),     // Seychelles
            doubleArrayOf(-19.3, 176.8, -15.6, 180.0), // Fiji
            doubleArrayOf(-19.3, -180.0, -15.6, -178.0), // Fiji, east of the 180° line
            doubleArrayOf(-14.1, -172.9, -13.4, -171.3), // Samoa
            doubleArrayOf(-22.0, -176.3, -15.5, -173.7), // Tonga
            doubleArrayOf(1.2, -61.4, 8.6, -53.97),    // Guyana, Suriname
            doubleArrayOf(-52.5, -61.5, -51.0, -57.6), // Falklands
        )
        if (boxes.none(::inBox)) return false
        // Right-hand neighbours inside those areas.
        if (lat in 33.0..43.0 && lng in 124.0..129.65 && !(lat < 34.8 && lng > 129.1)) return false // Korea (Tsushima stays Japan)
        if ((lat in 39.5..43.0 && lng in 129.65..130.8) || (lat in 37.4..37.6 && lng in 130.7..131.0)) return false // North Korea's east, Ulleungdo
        if (lat in 42.3..45.6 && lng in 130.0..139.2) return false            // Russia's Far East
        if (lat > 31.0 && lng < 70.8) return false                            // Afghanistan
        if (lat >= 30.5 && lng in 80.3..100.0) return false                   // Tibet, Xinjiang (China)
        if (lat in 28.3..30.5 && lng in 85.0..91.5) return false              // southern Tibet, north of Nepal and Bhutan
        if ((lng >= 94.2 && lat <= 26.0 && lat >= 9.5 && lng <= 101.2 && !(lng > 97.4 && lat < 20.5)) ||
            (lng >= 92.6 && lng < 94.2 && lat in 15.5..21.2)) return false     // Myanmar
        if (lat in 10.0..14.7 && lng >= 102.9) return false                    // Cambodia
        if (lat < 10.9 && lng > 104.4 && lng <= 106.0 && lat > 8.0) return false // Vietnam's Mekong delta
        if (lat in 14.2..20.5 && lng > 100.1 && (lng > 105.55 || lat > laoBorder(lng))) return false // Laos
        if ((lat > 5.0 && lng > 121.8 && lng < 127.0) || (lat > 4.9 && lng in 119.6..121.8)) return false // Philippines
        return true
    }

    /** The Thai-Lao border, roughly (west to east): north of it is Laos. */
    private fun laoBorder(lng: Double): Double {
        val pts = doubleArrayOf(100.1, 20.4, 101.0, 19.6, 101.2, 17.6, 102.1, 18.2, 102.7, 17.9, 103.5, 18.4, 104.0, 17.9, 104.8, 16.9, 105.55, 15.4)
        if (lng <= pts[0]) return pts[1]
        for (i in 0 until pts.size / 2 - 1) {
            val x0 = pts[i * 2]; val y0 = pts[i * 2 + 1]; val x1 = pts[i * 2 + 2]; val y1 = pts[i * 2 + 3]
            if (lng <= x1) return y0 + (y1 - y0) * (lng - x0) / (x1 - x0)
        }
        return pts[pts.size - 1]
    }

    /** [a] minus [b] in longitude, the short way round: -180..180. */
    fun dLng(a: Double, b: Double): Double {
        var d = a - b
        if (d > 180) d -= 360 else if (d < -180) d += 360
        return d
    }

    internal fun wrapLng(l: Double): Double = if (l > 180) l - 360 else if (l < -180) l + 360 else l

    /** Cumulative distance at each vertex. */
    fun cumulative(line: List<LatLng>): DoubleArray {
        val out = DoubleArray(max(line.size, 1))
        for (i in 1 until line.size) out[i] = out[i - 1] + line[i - 1].distanceTo(line[i])
        return out
    }

    fun length(line: List<LatLng>): Double = cumulative(line).last()

    /** The point [meters] along [line]. */
    fun point(line: List<LatLng>, meters: Double, cum: DoubleArray? = null): LatLng {
        if (line.size < 2) return line.firstOrNull() ?: LatLng(0.0, 0.0)
        val c = cum ?: cumulative(line)
        if (meters <= 0) return line[0]
        if (meters >= c[line.size - 1]) return line[line.size - 1]
        // The first point at or past [meters], found by halving (a long drive's line has thousands of points).
        var lo = 1
        var hi = line.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (c[mid] >= meters) hi = mid else lo = mid + 1
        }
        val i = lo
        val seg = c[i] - c[i - 1]
        val f = if (seg > 0) (meters - c[i - 1]) / seg else 0.0
        val a = line[i - 1]
        val b = line[i]
        return LatLng(a.lat + (b.lat - a.lat) * f, wrapLng(a.lng + dLng(b.lng, a.lng) * f))
    }

    /** The part of [line] between two along-distances. */
    fun slice(line: List<LatLng>, from: Double, to: Double, cum: DoubleArray? = null): List<LatLng> {
        if (line.size < 2 || to <= from) return emptyList()
        val c = cum ?: cumulative(line)
        val out = mutableListOf(point(line, from, c))
        // The first vertex past [from], found by halving, then only the vertices up to [to]: the map
        // cuts the route line many times a second, and a long drive's line has tens of thousands of points.
        var lo = 0
        var hi = line.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (c[mid] > from) hi = mid else lo = mid + 1
        }
        var i = lo
        while (i < line.size && c[i] < to) { out.add(line[i]); i++ }
        out.add(point(line, to, c))
        return out
    }

    /**
     * A quick first answer to "could this point be within [reachMeters] of [line]?", for sorting
     * thousands of points (every camera on the phone) against one long line (a drive across the
     * country). The line is laid over a coarse grid once; a point whose square and the eight
     * around it hold none of the line can't be near it, and is never measured exactly. It may
     * say yes to a point that turns out a little too far (measure those), never no to a near one.
     */
    class Corridor(line: List<LatLng>, reachMeters: Double) {
        private val cellLat = max(0.004, reachMeters / 100_000.0)
        private val cellLng = cellLat / max(0.1, cos((line.maxOfOrNull { abs(it.lat) } ?: 0.0) * PI / 180))
        private val cells = HashSet<Long>()

        private fun key(x: Long, y: Long): Long = (x shl 32) xor (y and 0xffffffffL)
        private fun mark(lat: Double, lng: Double) { cells.add(key(floor(lng / cellLng).toLong(), floor(lat / cellLat).toLong())) }

        init {
            for (i in line.indices) {
                val a = line[i]
                mark(a.lat, a.lng)
                if (i + 1 < line.size) {
                    val b = line[i + 1]
                    // Long stretches between two points are stepped along, half a square at a time.
                    // Across the 180° line (Fiji, the Aleutians) the short way round, not round the world.
                    val db = dLng(b.lng, a.lng)
                    val steps = ceil(max(abs(b.lat - a.lat) / cellLat, abs(db) / cellLng) * 2).toInt()
                    for (s in 1 until steps) {
                        val f = s.toDouble() / steps
                        mark(a.lat + (b.lat - a.lat) * f, wrapLng(a.lng + db * f))
                    }
                }
            }
        }

        fun mayHold(p: LatLng): Boolean {
            val x = floor(p.lng / cellLng).toLong()
            val y = floor(p.lat / cellLat).toLong()
            for (dx in -1L..1L) for (dy in -1L..1L) if (key(x + dx, y + dy) in cells) return true
            // Right by the 180° line, the squares on the other side carry the other sign.
            if (abs(p.lng) > 179.0) {
                val xo = floor((p.lng - 360.0 * sign(p.lng)) / cellLng).toLong()
                for (dx in -1L..1L) for (dy in -1L..1L) if (key(xo + dx, y + dy) in cells) return true
            }
            return false
        }
    }

    /** Where [p] falls on [line]: meters along it, and how far off it. */
    fun project(p: LatLng, line: List<LatLng>, cum: DoubleArray? = null): Projection = project(p, line, cum, 0, line.size - 1)

    /** The same, looking only at the points from index [from] to index [to] of [line]. */
    fun project(p: LatLng, line: List<LatLng>, cum: DoubleArray?, from: Int, to: Int): Projection {
        if (line.size < 2) return Projection(0.0, line.firstOrNull()?.let { p.distanceTo(it) } ?: Double.MAX_VALUE)
        val c = cum ?: cumulative(line)
        val k = cos(p.lat * PI / 180) * 111_320.0
        var bestAlong = 0.0
        var bestOff = Double.MAX_VALUE
        for (i in max(from, 0) until min(to, line.size - 1)) {
            val a = line[i]
            val b = line[i + 1]
            val ax = dLng(a.lng, p.lng) * k
            val ay = (a.lat - p.lat) * 110_540
            val bx = dLng(b.lng, p.lng) * k
            val by = (b.lat - p.lat) * 110_540
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) min(max(-(ax * dx + ay * dy) / len2, 0.0), 1.0) else 0.0
            val x = ax + t * dx
            val y = ay + t * dy
            val d = sqrt(x * x + y * y)
            if (d < bestOff) {
                bestOff = d
                bestAlong = c[i] + t * (c[i + 1] - c[i])
            }
        }
        return Projection(bestAlong, bestOff)
    }

    /**
     * Which side of the road [p] is on at the end of [line] ("your destination is on the left"):
     * null when it's on the line itself or behind/past its end.
     */
    fun sideAtEnd(p: LatLng, line: List<LatLng>): String? {
        val cum = cumulative(line)
        val total = cum.last()
        if (line.size < 2 || total <= 20) return null
        val a = point(line, max(0.0, total - 30), cum)
        val b = line[line.size - 1]
        val k = cos(b.lat * PI / 180) * 111_320.0
        val dx = dLng(b.lng, a.lng) * k
        val dy = (b.lat - a.lat) * 110_540
        val px = dLng(p.lng, a.lng) * k
        val py = (p.lat - a.lat) * 110_540
        val len = sqrt(dx * dx + dy * dy)
        if (len <= 5) return null
        val across = (dx * py - dy * px) / len
        val ahead = (dx * px + dy * py) / len
        if (!(abs(across) > 8 && ahead > -20 && ahead < len + 60)) return null
        return if (across > 0) "left" else "right"
    }

    /** Compass bearing from a to b, degrees. */
    /** The point [meters] from [p] towards [bearing] (degrees from north); fine for a few km. */
    fun destination(p: LatLng, bearing: Double, meters: Double): LatLng {
        val b = bearing * PI / 180
        val dLat = meters * cos(b) / 110_540
        val dLng = meters * sin(b) / (111_320 * kotlin.math.max(cos(p.lat * PI / 180), 0.01))
        return LatLng(p.lat + dLat, p.lng + dLng)
    }

    fun bearing(a: LatLng, b: LatLng): Double {
        val p1 = a.lat * PI / 180
        val p2 = b.lat * PI / 180
        val dl = dLng(b.lng, a.lng) * PI / 180
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) * 180 / PI + 360) % 360
    }

    /** Decode an encoded polyline (precision 5 or 6). */
    fun decodePolyline(s: String, precision: Double = 1e6): List<LatLng> {
        val out = mutableListOf<LatLng>()
        val bytes = s.encodeToByteArray()
        var i = 0
        var lat = 0L
        var lng = 0L
        fun next(): Long? {
            var result = 0L
            var shift = 0
            while (i < bytes.size) {
                val b = (bytes[i].toInt() and 0xff) - 63
                i++
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) return if ((result and 1L) != 0L) (result shr 1).inv() else (result shr 1)
            }
            return null
        }
        while (i < bytes.size) {
            val dlat = next() ?: break
            val dlng = next() ?: break
            lat += dlat
            lng += dlng
            out.add(LatLng(lat / precision, lng / precision))
        }
        return out
    }

    /** Degrees in 0..<360. */
    fun norm(a: Double): Double = ((a % 360) + 360) % 360

    /** From a to b the short way round, -180 to 180. */
    fun signedGap(a: Double, b: Double): Double {
        var d = norm(b - a)
        if (d > 180) d -= 360
        return d
    }

    fun angleGap(a: Double, b: Double): Double = abs(signedGap(a, b))

    /** How far apart two bearings are, 0 to 180, the way the Swift code writes it. */
    fun diff(a: Double, b: Double): Double = abs(((a - b + 540) % 360) - 180)
}

/**
 * A coordinate written out in plain digits for a web address. Kotlin writes very small numbers
 * like 0.0001 as "1.0E-4" (right by the Greenwich line, in London), which servers turn away.
 */
fun Double.plain(): String {
    // Like BigDecimal.valueOf(this).stripTrailingZeros().toPlainString(): the shortest digits,
    // never written with an exponent ("1.0E-4" -> "0.0001").
    val raw = this.toString()
    val neg = raw.startsWith("-")
    val body = raw.removePrefix("-")
    val eAt = body.indexOfFirst { it == 'E' || it == 'e' }
    val mant = if (eAt >= 0) body.substring(0, eAt) else body
    val exp = if (eAt >= 0) body.substring(eAt + 1).toInt() else 0
    val intPart = mant.substringBefore('.')
    val fracPart = mant.substringAfter('.', "")
    var digits = (intPart + fracPart).trimStart('0')
    var point = intPart.length + exp - ((intPart + fracPart).length - (intPart + fracPart).trimStart('0').length)
    if (digits.isEmpty()) return "0"
    digits = digits.trimEnd('0').ifEmpty { "0" }
    val out = when {
        point <= 0 -> "0." + "0".repeat(-point) + digits
        point >= digits.length -> digits + "0".repeat(point - digits.length)
        else -> digits.substring(0, point) + "." + digits.substring(point)
    }
    return if (neg) "-$out" else out
}
