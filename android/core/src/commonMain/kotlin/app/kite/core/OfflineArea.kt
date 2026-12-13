package app.kite.core

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/** One area of map kept on the phone for when there's no signal. Stored with its download as a little JSON. */
data class OfflineArea(
    val id: String,
    val name: String,
    val south: Double, val west: Double, val north: Double, val east: Double,
    val madeAt: Long,
    /** Which issue of the map's tiles it holds (OpenFreeMap puts out a new one about weekly). */
    val tiles: String? = null,
    /** Set on the pieces of a bigger download fetched in parts ("uk" for the whole UK), so they show as one. */
    val group: String? = null,
) {
    fun contains(p: LatLng) = p.lat in south..north && p.lng in west..east
    val center get() = LatLng((south + north) / 2, (west + east) / 2)

    fun encode(): ByteArray = Json.write(mapOf("kite" to 1, "id" to id, "name" to name, "s" to south, "w" to west, "n" to north, "e" to east,
        "at" to madeAt, "tiles" to tiles, "group" to group)).encodeToByteArray()

    companion object {
        fun decode(bytes: ByteArray?): OfflineArea? {
            val m = bytes?.let { Json.obj(it) } ?: return null
            return OfflineArea(m["id"].text() ?: return null, m["name"].text() ?: "Offline area",
                m["s"].num() ?: return null, m["w"].num() ?: return null, m["n"].num() ?: return null, m["e"].num() ?: return null,
                m["at"].long() ?: 0, m["tiles"].text(), m["group"].text())
        }
    }
}

object OfflineMath {
    /** The deepest zoom the map's tiles go to; the map draws closer views from these. */
    const val maxZoom = 14
    /** About 150 km across at the UK's latitude: bigger than that and the download is asked to be zoomed in. */
    const val mostTiles = 12_000L
    /** Measured on OpenFreeMap around the UK: town tiles are heavier, country ones far lighter. */
    private const val bytesPerDeepTile = 38_000L
    /** Every download also carries the map's lettering and signs: measured at about 60 MB on a real one. */
    private const val fixedBytes = 60_000_000L

    private fun x(lng: Double, z: Int) = floor((lng + 180) / 360 * (1 shl z)).toLong().coerceIn(0, (1L shl z) - 1)
    private fun y(lat: Double, z: Int): Long {
        val r = lat.coerceIn(-85.0, 85.0) * PI / 180
        return floor((1 - asinh(tan(r)) / PI) / 2 * (1 shl z)).toLong().coerceIn(0, (1L shl z) - 1)
    }

    /** How many map tiles cover the box at zoom [z]. */
    fun tilesAt(south: Double, west: Double, north: Double, east: Double, z: Int): Long =
        (x(east, z) - x(west, z) + 1) * (y(south, z) - y(north, z) + 1)

    /** Every tile from the whole world down to street level. */
    fun tiles(south: Double, west: Double, north: Double, east: Double): Long =
        (0..maxZoom).sumOf { tilesAt(south, west, north, east, it) }

    fun tooBig(south: Double, west: Double, north: Double, east: Double) = tiles(south, west, north, east) > mostTiles

    /** A rough size for the download, to show before it starts. */
    fun bytes(south: Double, west: Double, north: Double, east: Double): Long {
        val deep = (12..maxZoom).sumOf { tilesAt(south, west, north, east, it) }
        return fixedBytes + deep * bytesPerDeepTile
    }

    private val issue = Regex("""/planet/([^/]+)/\{z\}""")

    /** The issue named in OpenFreeMap's tile list ("20261122_124456_pt"), or null. */
    fun issue(tileJson: Map<String, Any?>?): String? =
        (tileJson?.get("tiles").asList()?.firstOrNull() as? String)?.let { issue.find(it)?.groupValues?.get(1) }

    /** How many days old an issue is, going by the date its name starts with; null when it has none. */
    fun ageDays(issue: String, nowMillis: Long): Long? {
        val d = issue.take(8)
        if (d.length != 8 || !d.all { it.isDigit() }) return null
        val y = d.take(4).toInt(); val m = d.substring(4, 6).toInt(); val day = d.substring(6, 8).toInt()
        if (m !in 1..12 || day !in 1..31) return null
        // Days since 1970 for a calendar date (the usual civil-date sum).
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era * 146097L + doe - 719468
        return nowMillis / 86_400_000L - days
    }

    /**
     * The whole UK, cut into land-hugging pieces (south, west, north, east) so no piece is huge
     * and little sea is fetched. Together they cover Great Britain, its islands and Northern Ireland.
     */
    val ukPieces: List<Pair<String, DoubleArray>> = listOf(
        "Cornwall and Devon" to doubleArrayOf(49.85, -6.45, 51.30, -2.90),
        "Wessex and the South" to doubleArrayOf(50.50, -2.90, 51.70, -0.60),
        "London and the South East" to doubleArrayOf(50.70, -0.60, 51.70, 1.80),
        "South and Mid Wales" to doubleArrayOf(51.30, -5.40, 52.60, -2.90),
        "North Wales" to doubleArrayOf(52.60, -4.85, 53.45, -2.90),
        "West Midlands" to doubleArrayOf(51.70, -2.90, 53.00, -1.20),
        "East Midlands and East Anglia" to doubleArrayOf(51.70, -1.20, 53.00, 1.80),
        "North West" to doubleArrayOf(53.00, -3.70, 55.00, -2.00),
        "Yorkshire and the North East" to doubleArrayOf(53.00, -2.00, 55.00, 0.40),
        "South of Scotland" to doubleArrayOf(54.60, -5.20, 56.10, -1.40),
        "Central and East Scotland" to doubleArrayOf(56.10, -4.40, 58.00, -1.70),
        "West Highlands and Islands" to doubleArrayOf(55.20, -7.70, 58.70, -4.00),
        "Far North of Scotland" to doubleArrayOf(57.60, -4.40, 58.70, -2.90),
        "Orkney and Shetland" to doubleArrayOf(58.70, -3.50, 60.90, -0.70),
        "Northern Ireland" to doubleArrayOf(54.00, -8.20, 55.35, -5.40),
    )
    /** About how much the whole UK takes on the phone (OpenFreeMap tiles down to street level; sea tiles are tiny). */
    const val ukBytes = 3_000_000_000L
    /** Room to leave free on top of the download, so the phone isn't left full. */
    const val spareBytes = 500_000_000L

    const val planet = "https://tiles.openfreemap.org/planet"
    fun tileUrl(issue: String) = "$planet/$issue/{z}/{x}/{y}.pbf"
    /** One small tile of [issue], to see whether the server still has it. */
    fun probeUrl(issue: String) = "$planet/$issue/0/0/0.pbf"

    /**
     * [style] with its map tiles tied to one [issue] instead of "whatever is newest", so the tiles
     * asked for are exactly the ones a download holds. Null when the style has no such source.
     */
    fun pinned(style: Map<String, Any?>, issue: String): Map<String, Any?>? {
        val sources = style["sources"].asMap() ?: return null
        val id = sources.entries.firstOrNull { (it.value.asMap()?.get("url") as? String)?.trimEnd('/') == planet }?.key ?: return null
        val src = mapOf("type" to "vector", "tiles" to listOf(tileUrl(issue)), "minzoom" to 0, "maxzoom" to maxZoom,
            "attribution" to "<a href=\"https://openfreemap.org\" target=\"_blank\">OpenFreeMap</a> <a href=\"https://www.openmaptiles.org/\" target=\"_blank\">&copy; OpenMapTiles</a> Data from <a href=\"https://www.openstreetmap.org/copyright\" target=\"_blank\">OpenStreetMap</a>")
        return style + ("sources" to (sources + (id to src)))
    }

    /** "84 MB", "1.2 GB". */
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> fmt("%.1f GB", bytes / 1e9)
        bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
        else -> "${maxOf(1, bytes / 1000)} KB"
    }
}
