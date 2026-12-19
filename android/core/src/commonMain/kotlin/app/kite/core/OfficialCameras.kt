package app.kite.core

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Speed cameras a government publishes itself, added to Waze's and OpenStreetMap's. For now Spain:
 * the traffic authority (DGT) lists its fixed cameras and average speed sections as open data
 * (CC BY, nap.dgt.es), about 740 of them, everywhere except Catalonia and the Basque Country, which
 * run their own. The list holds no speed limits, so the road's own limit is used, as for Waze's dummies.
 *
 * Read once a week, only when Kite is looking at Spain; about 60 KB over the network (it comes zipped).
 * They join Waze's cameras (see [WazeCameraStore.known]), so they show and warn the same way, and a
 * camera both lists hold shows once.
 */
object OfficialCameras {
    const val DGT_URL = "https://nap.dgt.es/datex2/dgt/PredefinedLocationsPublication/radares/content.xml"
    /** Spain's mainland, the Balearics and the Canaries, roughly. */
    private val spain = doubleArrayOf(27.4, -18.4, 44.0, 4.4)
    private const val KEEP = 7 * 86_400_000L
    private const val RETRY = 3_600_000L
    /** Ids well clear of Waze's (also negative, see [WazeCameras.isWaze]) and of OpenStreetMap's. */
    private const val ID_BASE = -8_000_000_000_000L

    /** Set by the app at launch to a file in its cache folder. */
    @Volatile var file: String? = null

    private class Held(val at: Long, val cameras: List<RoadCamera>)
    @Volatile private var held: Held? = null
    @Volatile private var triedAt = 0L
    @Volatile private var diskRead = false
    private val loadLock = Mutex()

    /** Every official camera on the phone. */
    fun known(): List<RoadCamera> = (held ?: fromDisk())?.cameras ?: emptyList()

    fun touchesSpain(south: Double, west: Double, north: Double, east: Double) =
        north >= spain[0] && south <= spain[2] && east >= spain[1] && west <= spain[3]

    fun touchesSpain(line: List<LatLng>): Boolean =
        line.isNotEmpty() && touchesSpain(line.minOf { it.lat }, line.minOf { it.lng }, line.maxOf { it.lat }, line.maxOf { it.lng })

    /** Reads the list if a box in Spain is in view and the phone's copy is missing or over a week old. */
    suspend fun ensure(south: Double, west: Double, north: Double, east: Double) {
        if (!touchesSpain(south, west, north, east)) return
        val now = nowMillis()
        val h = held ?: fromDisk()
        if (h != null && now - h.at < KEEP) return
        if (now - triedAt < RETRY) return
        loadLock.withLock {
            val again = held
            if (again != null && nowMillis() - again.at < KEEP) return
            if (nowMillis() - triedAt < RETRY) return
            triedAt = nowMillis()
            val body = try {
                Http.getOrNull(DGT_URL, client = client)?.takeIf { it.ok }?.body
            } catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: return
            val cams = parseDgt(body.decodeToString())
            if (cams.size < 100) return // not the list (an error page, a cut-off answer): keep what we had
            held = Held(nowMillis(), cams)
            save()
        }
    }

    suspend fun ensure(line: List<LatLng>) {
        if (line.isEmpty()) return
        ensure(line.minOf { it.lat }, line.minOf { it.lng }, line.maxOf { it.lat }, line.maxOf { it.lng })
    }

    /**
     * Spain's official cameras within [meters] of a route, read first if needed. These come with or
     * without Waze: they're the government's own list (Waze off left Spain with OpenStreetMap's only).
     */
    suspend fun along(line: List<LatLng>, meters: Double = 150.0): List<RoadCamera> {
        if (line.size < 2 || !touchesSpain(line)) return emptyList()
        runCatching { ensure(line) }.onFailure { if (it is CancellationException) throw it }
        val all = known()
        if (all.isEmpty()) return emptyList()
        val pad = 0.004
        val s0 = line.minOf { it.lat } - pad; val n0 = line.maxOf { it.lat } + pad
        val w0 = line.minOf { it.lng } - pad; val e0 = line.maxOf { it.lng } + pad
        val close = all.filter { it.location.lat in s0..n0 && it.location.lng in w0..e0 }
        if (close.isEmpty()) return emptyList()
        val cum = Geo.cumulative(line)
        val corridor = Geo.Corridor(line, meters)
        return close.filter { corridor.mayHold(it.location) && Geo.project(it.location, line, cum).offset <= meters }
    }

    private val client by lazy { Http.client(30) }

    private val entry = Regex("<(?:\\w+:)?predefinedLocation id=\"([^\"]+)\">")

    /**
     * Where each "<predefinedLocation id=…>" tag sits in the DGT's file. Found by plain text search,
     * one tag at a time: walking a multi-megabyte file with Regex.findAll made Android copy the whole
     * file into native memory once per match (about 4 MB × hundreds), which is what took Kite to
     * gigabytes and got it killed as soon as Spain's cameras loaded.
     */
    internal fun entries(xml: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        var from = 0
        while (true) {
            val at = xml.indexOf("predefinedLocation id=\"", from)
            if (at < 0) break
            from = at + 1
            val lt = xml.lastIndexOf('<', at)
            if (lt < 0 || lt < at - 40) continue
            val tag = xml.indexOf('>', at)
            if (tag < 0) break
            if (entry.matchEntire(xml.substring(lt, tag + 1)) != null) out.add(lt..tag)
            from = tag + 1
        }
        return out
    }
    private val coord = Regex("<(?:\\w+:)?latitude>(-?[0-9.]+)</(?:\\w+:)?latitude>\\s*<(?:\\w+:)?longitude>(-?[0-9.]+)</(?:\\w+:)?longitude>")

    /**
     * The DGT's DATEX II list: "CabinasCinemometro" entries are single fixed cameras (one point);
     * "CinemometrosVelocidadMedia" are average speed sections (a from and a to point), which become
     * a pair of average speed cameras like Britain's are mapped, so Kite shows the section between.
     */
    fun parseDgt(xml: String): List<RoadCamera> {
        val starts = entries(xml)
        val out = mutableListOf<RoadCamera>()
        var n = 0L
        for ((i, m) in starts.withIndex()) {
            val end = starts.getOrNull(i + 1)?.first ?: xml.length
            val block = xml.substring(m.last + 1, end)
            val pts = coord.findAll(block).mapNotNull { c ->
                val lat = c.groupValues[1].toDoubleOrNull(); val lng = c.groupValues[2].toDoubleOrNull()
                if (lat != null && lng != null && lat in 27.0..44.5 && lng in -19.0..5.0) LatLng(lat, lng) else null
            }.toList()
            if (pts.isEmpty()) continue
            val average = block.contains("Linear") && pts.size >= 2
            if (average) {
                // DATEX lists "to" before "from"; the order doesn't matter for a pair.
                out.add(RoadCamera(ID_BASE - n++, RoadCamera.Kind.SPEED, pts[0], average = true))
                out.add(RoadCamera(ID_BASE - n++, RoadCamera.Kind.SPEED, pts[1], average = true))
            } else if (out.none { !it.average && it.location.distanceTo(pts[0]) < 5 }) {
                // One camera per lane or direction can share a point (three on the A-2 at km 15): show it once.
                out.add(RoadCamera(ID_BASE - n++, RoadCamera.Kind.SPEED, pts[0]))
            }
        }
        return out
    }

    private fun fromDisk(): Held? {
        if (diskRead) return held
        val f = file ?: return null
        diskRead = true
        val root = try { Disk.read(f)?.let { Json.obj(it) } } catch (e: Exception) { null } ?: return null
        if (root["v"].int() != 1) return null
        val cams = (root["cams"].asMaps() ?: emptyList()).mapNotNull { c ->
            RoadCamera(c["id"].long() ?: return@mapNotNull null, RoadCamera.Kind.SPEED,
                LatLng(c["lat"].num() ?: return@mapNotNull null, c["lng"].num() ?: return@mapNotNull null), average = c["avg"].int() == 1)
        }
        return Held(root["at"].long() ?: 0, cams).also { held = it }
    }

    private fun save() {
        val f = file ?: return
        val h = held ?: return
        val text = Json.write(mapOf("v" to 1, "at" to h.at, "cams" to h.cameras.map {
            mapOf("id" to it.id, "lat" to it.location.lat, "lng" to it.location.lng, "avg" to if (it.average) 1 else 0)
        }))
        background { Disk.write(f, text.encodeToByteArray()) }
    }

    /** For tests: forget everything held. */
    internal fun reset() { held = null; triedAt = 0L; diskRead = false }
}
