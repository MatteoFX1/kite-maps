package app.kite.core

import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.IO
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Fixed speed cameras, and red light cameras, from Waze's own map. OpenStreetMap, where Kite's cameras came from until
 * now, is thin and old in places (Southampton's Thomas Lewis Way had none mapped), while Waze's
 * map is kept up by its drivers. The map comes in small pieces (a hundredth of a degree square,
 * a few kilobytes), each with a short table of cameras: where, which way, and the limit.
 * Read the way SABRE Plus reads the same pieces for their roads (MIT, see licenses).
 *
 * Only alongside OpenStreetMap's cameras, never instead: a camera both maps hold shows once.
 */
object WazeCameras {
    /** Set by the app: Waze's cameras are only asked for while Waze is switched on in Settings. */
    @Volatile var enabled = false
    /** The app's own say, asked before every request: "Use Kite without Google" switched on mid-download stops it. */
    @Volatile var allowed: () -> Boolean = { true }
    private val on: Boolean get() = enabled && allowed()

    private var store: WazeCameraStore? = null
    private val storeLock = KLock()
    /** The cameras read so far, kept on the phone. Swapped for an empty one in tests. */
    var shared: WazeCameraStore
        get() = storeLock.locked { store ?: WazeCameraStore().also { store = it } }
        set(v) = storeLock.locked { store = v }

    const val rows = 18_000
    /** A drive's pieces, nearest first: about 300 km of road. */
    const val maxRouteTiles = 700
    /** The most pieces one look at the map may ask for: a town, not a county. */
    const val maxBoxTiles = 80

    /** Waze's number for the piece of map holding [p]. */
    fun tileId(p: LatLng): Int =
        (((p.lng * 1_000_000).toInt() + 180_000_000) / 10_000) * rows + ((p.lat * 1_000_000).toInt() + 90_000_000) / 10_000

    /** The pieces within about 150 m of [line], from its start on, each once. */
    fun tileIds(line: List<LatLng>): List<Int> {
        val out = LinkedHashSet<Int>()
        val dLat = 0.0014; val dLng = 0.0022
        fun note(p: LatLng) {
            out.add(tileId(p))
            for (dy in listOf(dLat, -dLat)) for (dx in listOf(dLng, -dLng)) out.add(tileId(LatLng(p.lat + dy, p.lng + dx)))
        }
        var last = line.firstOrNull() ?: return emptyList()
        note(last)
        for (p in line.drop(1)) {
            val n = maxOf(1, ceil(last.distanceTo(p) / 250).toInt())
            for (i in 1..n) {
                val t = i.toDouble() / n
                note(LatLng(last.lat + (p.lat - last.lat) * t, last.lng + (p.lng - last.lng) * t))
            }
            last = p
        }
        return out.toList()
    }

    /** The pieces covering a box; empty when it would take more than [most]. */
    fun tileIds(south: Double, west: Double, north: Double, east: Double, most: Int = maxBoxTiles): List<Int> {
        val a = tileId(LatLng(south, west)); val b = tileId(LatLng(north, east))
        val x0 = a / rows; val x1 = b / rows; val y0 = a % rows; val y1 = b % rows
        if (x1 < x0 || y1 < y0 || (x1 - x0 + 1) * (y1 - y0 + 1) > most) return emptyList()
        val out = mutableListOf<Int>()
        for (x in x0..x1) for (y in y0..y1) out.add(x * rows + y)
        return out
    }

    // Reading a piece

    private fun u32(b: ByteArray, o: Int): Int =
        if (o >= 0 && o + 4 <= b.size) (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24) else 0

    /** The speed cameras in one piece as Waze's server sends it; null when [data] isn't a map piece. */
    fun parse(data: ByteArray): List<RoadCamera>? {
        // "WZDF", then the packed and unpacked sizes, then the tables, zlib-packed.
        var at = 0
        while (at + 20 <= data.size && !(data[at].toInt() == 87 && data[at + 1].toInt() == 90 && data[at + 2].toInt() == 68 && data[at + 3].toInt() == 70)) at++
        if (at + 20 > data.size) return null
        val packed = u32(data, at + 12); val full = u32(data, at + 16)
        if (packed <= 6 || at + 20 + packed > data.size || full <= 0 || full > 8_000_000) return null
        val out = zlibInflate(data, at + 20, packed, full) ?: return null
        return cameras(out)
    }

    /**
     * The speed cameras in a piece's unpacked tables. The tables sit one after another behind a
     * list of where each ends; table 26 opens with the piece's number, and table 25 holds the
     * cameras, 16 bytes each: longitude and latitude in millionths of a degree, the way it faces,
     * its kind (2 is a speed camera, 4 a red light camera, 3 one Waze's editors call a dummy), its
     * limit in km/h, and Waze's number for it. Checked against the official lists for London, Wales
     * and Kent (December 2026): kind 4 sits on their red light sites, kind 3 on almost nothing,
     * though 6 of the 30 Welsh speed cameras Kite lacked were among them. Kind 3 counts as a speed
     * camera all the same (Matteo's call, 2026-12-12): better warned at an empty box than not at a live one.
     * It carries no limit. The real ones come first in the list, so a dummy beside one is seen as its double.
     * Most kind 3 rows turned out to be Waze's railway crossing markers, not cameras (GitHub #109): those on a
     * railway are left out where the cameras are read from the phone's store ([WazeCameraStore.known], [WazeRail]).
     */
    fun cameras(s: ByteArray): List<RoadCamera>? {
        val n = u32(s, 0); val bits = u32(s, 4)
        if (n <= 26 || n >= 200 || bits !in 0..15 || 8 + n * 4 > s.size) return null
        val base = 8 + n * 4; val mask = (1 shl bits) - 1
        fun table(i: Int): ByteArray {
            val start = if (i == 0) 0 else (u32(s, 8 + (i - 1) * 4) + mask) and mask.inv()
            val end = u32(s, 8 + i * 4)
            if (end <= start || start < 0 || base + end > s.size) return ByteArray(0)
            return s.copyOfRange(base + start, base + end)
        }
        val head = table(26)
        if (head.size < 4) return null
        val tile = u32(head, 0)
        val west = (tile / rows * 10_000 - 180_000_000) / 1e6; val south = (tile % rows * 10_000 - 90_000_000) / 1e6
        val b = table(25)
        val out = mutableListOf<RoadCamera>()
        val dummies = HashSet<Long>()
        var o = 0
        while (o + 16 <= b.size) {
            val lng = u32(b, o) / 1e6; val lat = u32(b, o + 4) / 1e6
            val kind = b[o + 10].toInt() and 0xFF; val kmh = b[o + 11].toInt() and 0xFF
            val number = (b[o + 12].toInt() and 0xFF) or ((b[o + 13].toInt() and 0xFF) shl 8)
            o += 16
            // Only a speed, dummy or red light camera, and only where the piece itself is: anything else isn't one.
            if (kind !in 2..4 || lat < south - 0.001 || lat > south + 0.011 || lng < west - 0.001 || lng > west + 0.011) continue
            out.add(RoadCamera(-(tile.toLong() * 100_000 + number + 1), if (kind == 4) RoadCamera.Kind.RED_LIGHT else RoadCamera.Kind.SPEED,
                LatLng(lat, lng), maxspeedKmh = if (kind == 2 && kmh > 0) kmh.toDouble() else null, dummy = kind == 3))
            if (kind == 3) dummies.add(out.last().id)
        }
        return out.sortedBy { it.id in dummies }
    }

    // Mixing with OpenStreetMap's

    /** The piece of Waze's map a camera of Waze's was read from (its number says), or null for another's. */
    fun tileOf(c: RoadCamera): Int? = if (c.id < 0 && -c.id <= Int.MAX_VALUE.toLong() * 100_000) ((-c.id - 1) / 100_000).toInt() else null

    /** Whether a camera came from Waze's map (OpenStreetMap's numbers are all above zero). */
    fun isWaze(c: RoadCamera) = c.id < 0

    /**
     * [base] plus the cameras only Waze has: one within 60 m of a speed camera already there is the
     * same camera (the two maps place it a few metres apart), and Waze's own doubles go too.
     * A red light camera beside a speed camera is left out as well: the speed camera's warning covers it.
     */
    fun merge(base: List<RoadCamera>, waze: List<RoadCamera>): List<RoadCamera> {
        if (waze.isEmpty()) return base
        val out = base.toMutableList()
        val have = base.mapTo(HashSet()) { it.id }
        val mapped = base.filter { it.kind == RoadCamera.Kind.SPEED && !isWaze(it) }.toMutableList()
        val added = base.filter { isWaze(it) }.toMutableList()
        // One end of an average speed check (Spain's official list) dropped as another camera's double:
        // the one kept becomes that end, or the check would lose an end and no longer be found.
        fun takeAverage(list: MutableList<RoadCamera>, kept: RoadCamera) {
            if (kept.average) return
            val now = kept.copy(average = true)
            list[list.indexOf(kept)] = now
            out.indexOf(kept).takeIf { it >= 0 }?.let { out[it] = now }
        }
        // Speed cameras first, so a red light camera standing by one of Waze's own speed cameras is seen as its double.
        for (c in waze.sortedBy { if (it.kind != RoadCamera.Kind.SPEED) 2 else if (it.maxspeedKmh == null) 1 else 0 }) {
            if (c.id in have) continue
            mapped.firstOrNull { abs(it.location.lat - c.location.lat) < 0.001 && it.location.distanceTo(c.location) < 60 && !acrossFrom(it, c) }?.let {
                if (c.average) takeAverage(mapped, it)
                continue
            }
            val red = c.kind == RoadCamera.Kind.RED_LIGHT
            // One with no limit (a dummy, or a red light camera) gives way to a speed camera within 60 m.
            val lesser = red || c.maxspeedKmh == null
            added.firstOrNull { abs(it.location.lat - c.location.lat) < 0.001 &&
                    it.location.distanceTo(c.location) < (if (lesser && it.kind == RoadCamera.Kind.SPEED && (red || it.maxspeedKmh != null)) 60 else if (red == (it.kind == RoadCamera.Kind.RED_LIGHT)) 12 else 0) }?.let {
                if (c.average && it.kind == RoadCamera.Kind.SPEED) takeAverage(added, it)
                continue
            }
            // Kept beside OpenStreetMap's one-way camera because it stands across the road: it checks the other way.
            val facing = mapped.firstOrNull { abs(it.location.lat - c.location.lat) < 0.001 && it.location.distanceTo(c.location) < 60 && acrossFrom(it, c) }
            val kept = if (facing != null) c.copy(directions = listOf((facing.directions!!.first() + 180) % 360)) else c
            added.add(kept)
            out.add(kept)
        }
        return out
    }

    /**
     * Whether Waze's [c] stands on the other carriageway from OpenStreetMap's one-way [m]: on the side
     * the oncoming traffic uses, well clear of [m]'s own road. Then it is that side's camera, not [m]'s
     * double, and is kept (else a dual carriageway mapped on one side only loses your side's warning).
     */
    fun acrossFrom(m: RoadCamera, c: RoadCamera): Boolean {
        val d = m.directions?.takeIf { it.size == 1 }?.first() ?: return false
        val dist = m.location.distanceTo(c.location)
        val rel = ((Geo.bearing(m.location, c.location) - d + 540) % 360) - 180
        val side = dist * kotlin.math.sin(rel * kotlin.math.PI / 180)
        // Right of the way traffic goes is the oncoming side where cars keep left, left of it where they keep right.
        val oncoming = if (Geo.drivesOnLeft(m.location)) side else -side
        // Past a wide central reservation too, so Waze's copy of the same camera put on the verge isn't kept.
        return oncoming > 22
    }

    // Asking Waze

    /**
     * Waze's cameras within 150 m of a route, asking for the pieces not yet on the phone: the first
     * [maxRouteTiles] of them here, the rest of a long drive through [loadRest].
     * Null when Waze couldn't be asked and nothing is known; empty when it's switched off.
     */
    suspend fun along(line: List<LatLng>): List<RoadCamera>? {
        if (!on || line.size < 2) return emptyList()
        return withContext(Dispatchers.IO) {
            // Spain's own camera list joins Waze's (see OfficialCameras): read it first when the route is there.
            runCatching { OfficialCameras.ensure(line) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            val ok = load(tileIds(line).take(maxRouteTiles), line[0])
            railCheckNear(line)
            val found = shared.known(line)
            if (ok || found.isNotEmpty()) found else null
        }
    }

    /**
     * The pieces of a long route past the first [maxRouteTiles], asked for [step] at a time; [each]
     * runs after every lot that came, so the drive's later cameras can be placed. A lot Waze
     * wouldn't give (no signal, say) is asked for again after the others, a few times over, so a
     * stretch of the drive isn't left without its cameras.
     * Stops when [going] says the route is no longer the one being driven.
     */
    suspend fun loadRest(line: List<LatLng>, step: Int = 300, going: () -> Boolean = { true }, each: suspend () -> Unit) {
        if (!on || line.size < 2) return
        var lots = withContext(Dispatchers.Default) { tileIds(line) }.drop(maxRouteTiles).chunked(step)
        var round = 0
        while (lots.isNotEmpty() && round < 5) {
            val missed = mutableListOf<List<Int>>()
            for (lot in lots) {
                var ok = false
                var tries = 0
                while (going() && on) {
                    ok = withContext(Dispatchers.IO) { load(lot, line[0]) }
                    if (ok || ++tries > (if (round == 0) 3 else 0)) break
                    kotlinx.coroutines.delay(30_000)
                }
                if (!going() || !on) return
                if (ok) each() else missed.add(lot)
            }
            lots = missed
            round++
            if (lots.isNotEmpty()) kotlinx.coroutines.delay(60_000)
            if (!going() || !on) return
        }
    }

    /** Asks for the pieces covering what the map shows, when zoomed in enough. True when new ones came. */
    suspend fun load(south: Double, west: Double, north: Double, east: Double): Boolean {
        if (!on) return false
        return withContext(Dispatchers.IO) {
            val before = OfficialCameras.known().size
            runCatching { OfficialCameras.ensure(south, west, north, east) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            if (OfficialCameras.known().size != before) shared.bump()
            val all = tileIds(south, west, north, east)
            val ids = shared.stale(all)
            val fresh = ids.isNotEmpty() && load(ids, LatLng((south + north) / 2, (west + east) / 2))
            // The pieces already on the phone too: a spot not yet asked about (no signal last time) is asked now.
            railCheck(all)
            fresh
        }
    }

    /** True when every piece asked for is now known (or already was). */
    suspend fun load(ids: List<Int>, near: LatLng): Boolean {
        if (!on) return false
        val ok = loadTiles(ids, near)
        // Waze's kind 3 markers in these pieces: which are railway crossings (asked once per spot, see WazeRail).
        railCheck(ids)
        return ok
    }

    /** Off in tests that count requests to Waze alone. */
    @Volatile var railCheck = true

    /**
     * Which of the kind 3 markers in pieces [ids] are railway crossings: asked of OpenStreetMap in the
     * background for the spots not yet known, so cameras and limits never wait for it. What it finds
     * shows as soon as it comes ([WazeRail.version] redraws the map; warnings check [WazeRail.onRail]).
     */
    fun railCheck(ids: List<Int>) {
        if (railCheck) WazeRail.checkLater(shared.inTiles(ids))
    }

    /** For a route: its own few markers are asked about first, waiting at most [railWaitMillis], so it starts right. */
    private suspend fun railCheckNear(line: List<LatLng>) {
        if (!railCheck) return
        val near = shared.knownAll(line).filter { it.dummy }
        if (near.isEmpty()) return
        try {
            kotlinx.coroutines.withTimeoutOrNull(railWaitMillis) { WazeRail.check(near) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }
    const val railWaitMillis = 6_000L

    private suspend fun loadTiles(ids: List<Int>, near: LatLng): Boolean {
        val want = shared.stale(ids)
        if (want.isEmpty()) return true
        val got = try {
            WazeLive.shared.mapTiles(want, near)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return false
        val fresh = LinkedHashMap<Int, List<RoadCamera>>()
        val blank = mutableListOf<Int>()
        for ((id, data) in got) {
            val cams = parse(data)
            if (cams != null) fresh[id] = cams else blank.add(id)
        }
        shared.put(fresh, blank)
        return got.size == want.size
    }
}

/** Waze's cameras by map piece, kept on the phone: a piece is asked for again after a week. */
class WazeCameraStore(private val file: String? = defaultFile) {
    private class Tile(val at: Long, val cameras: List<RoadCamera>)

    private val lock = KLock()
    private var tiles: LinkedHashMap<Int, Tile>? = null
    private var saving = false
    private var changes = 0

    companion object {
        /** Set by the app at launch to its cache folder. */
        @Volatile var defaultFile: String? = null
        const val keep = 7 * 86_400_000L
        const val maxTiles = 8_000
    }

    /** Goes up whenever new pieces come in (or some turn out to be railway crossings), so the map knows to draw again. */
    val version: Int get() = lock.locked { changes } + WazeRail.version

    /** Whether piece [id] is on the phone (fresh or not). */
    fun has(id: Int): Boolean = lock.locked { loaded()[id] != null }

    /** Every camera in pieces [ids] that are on the phone, railway crossing markers too. */
    fun inTiles(ids: List<Int>): List<RoadCamera> = lock.locked { val t = loaded(); ids.flatMap { t[it]?.cameras ?: emptyList() } }

    private fun loaded(): LinkedHashMap<Int, Tile> {
        tiles?.let { return it }
        val t = LinkedHashMap<Int, Tile>()
        try {
            val f = file
            val bytes = f?.let { Disk.read(it) }
            // A file from before every kind of camera was kept (an older "v", or none) is read again from Waze.
            // One from before Waze's kind 3 was marked as such (v3) is kept, but as due to be read again: its cameras
            // still show (with no signal too) until each piece is fresh and its railway crossings can be found.
            val root = bytes?.let { Json.obj(it) }
            val v = root?.get("v").int()
            if (root != null && (v == 4 || v == 3)) {
                for (m in root["tiles"].asMaps() ?: emptyList()) {
                    val id = m["id"].int() ?: continue
                    val cams = (m["cams"].asMaps() ?: emptyList()).mapNotNull { c ->
                        RoadCamera(c["id"].long() ?: return@mapNotNull null, if (c["red"].int() == 1) RoadCamera.Kind.RED_LIGHT else RoadCamera.Kind.SPEED,
                            LatLng(c["lat"].num() ?: return@mapNotNull null, c["lng"].num() ?: return@mapNotNull null), maxspeedKmh = c["kmh"].num(),
                            dummy = c["d"].int() == 1)
                    }
                    t[id] = Tile(if (v == 3) 0 else m["at"].long() ?: 0, cams)
                }
            }
        } catch (e: Exception) {
            // A damaged file starts over.
        }
        tiles = t
        return t
    }

    /** Which of [ids] aren't on the phone, or were read more than a week ago. */
    fun stale(ids: List<Int>, now: Long = nowMillis()): List<Int> = lock.locked {
        val t = loaded()
        ids.filter { id -> t[id]?.let { now - it.at > keep } ?: true }
    }

    /** Remembers pieces just read. A [blank] one (no map came back) is only trusted for a day. */
    fun put(fresh: Map<Int, List<RoadCamera>>, blank: List<Int> = emptyList(), now: Long = nowMillis()) {
        if (fresh.isEmpty() && blank.isEmpty()) return
        var start: Boolean
        lock.locked {
            val t = loaded()
            for ((id, cams) in fresh) t[id] = Tile(now, cams)
            for (id in blank) if (t[id] == null) t[id] = Tile(now - keep + 86_400_000L, emptyList())
            if (t.size > maxTiles) {
                for (id in t.entries.sortedBy { it.value.at }.take(t.size - maxTiles / 2).map { it.key }) t.remove(id)
            }
            changes++
            start = !saving && file != null
            if (start) saving = true
        }
        if (start) background(3000) { save() }
    }

    private fun save() {
        val text: String
        lock.locked {
            saving = false
            val t = tiles ?: return
            text = Json.write(mapOf("v" to 4, "tiles" to t.map { (id, tile) ->
                mapOf("id" to id, "at" to tile.at, "cams" to tile.cameras.map {
                    mapOf("id" to it.id, "lat" to it.location.lat, "lng" to it.location.lng, "kmh" to it.maxspeedKmh,
                        "red" to if (it.kind == RoadCamera.Kind.RED_LIGHT) 1 else 0, "d" to if (it.dummy) 1 else 0)
                })
            }))
        }
        val f = file ?: return
        Disk.write(f, text.encodeToByteArray())
    }

    /** Every Waze camera on the phone, with the official lists' (Spain's) for the phone's own store. */
    fun known(): List<RoadCamera> = WazeRail.cameras(lock.locked { loaded().values.flatMap { it.cameras } }) +
        (if (file != null && file == defaultFile) OfficialCameras.known() else emptyList())

    /** The map draws again (an official list just came in). */
    fun bump() { lock.locked { changes++ } }

    /** Those within [meters] of a route. */
    fun known(line: List<LatLng>, meters: Double = 150.0): List<RoadCamera> = WazeRail.cameras(knownAll(line, meters))

    /** Those within [meters] of a route, Waze's railway crossing markers too. */
    fun knownAll(line: List<LatLng>, meters: Double = 150.0): List<RoadCamera> {
        if (line.size < 2) return emptyList()
        val all = lock.locked { loaded().values.flatMap { it.cameras } } + (if (file != null && file == defaultFile) OfficialCameras.known() else emptyList())
        if (all.isEmpty()) return emptyList()
        val pad = 0.004
        val s0 = line.minOf { it.lat } - pad; val n0 = line.maxOf { it.lat } + pad
        val w0 = line.minOf { it.lng } - pad; val e0 = line.maxOf { it.lng } + pad
        val close = all.filter { it.location.lat in s0..n0 && it.location.lng in w0..e0 }
        if (close.isEmpty()) return emptyList()
        val cum = Geo.cumulative(line)
        // Only cameras that could be near the line are measured against it (all of them, on a long drive, took seconds).
        val corridor = Geo.Corridor(line, meters)
        return close.filter { corridor.mayHold(it.location) && Geo.project(it.location, line, cum).offset <= meters }
    }
}
