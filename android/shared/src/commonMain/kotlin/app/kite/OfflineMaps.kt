package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.maplibre.compose.map.DefaultMapRuntime
import org.maplibre.compose.map.MapRuntimeOptions
import org.maplibre.compose.offline.DownloadProgress
import org.maplibre.compose.offline.DownloadStatus
import org.maplibre.compose.offline.OfflinePack
import org.maplibre.compose.offline.OfflinePackDefinition
import org.maplibre.compose.offline.OfflineStorage
import org.maplibre.compose.offline.OfflineStorageState
import org.maplibre.compose.offline.offlineStorage
import org.maplibre.spatialk.geojson.BoundingBox

/** Keeps the map's own store of tiles in the app's lasting folder, where the phone won't clear it when short of space. */
internal expect fun keepMapStore(options: MapRuntimeOptions.Builder, path: String)

/**
 * Leaves the file at [path] out of the phone's own backup: downloaded maps are big and can be
 * fetched again. (Android says the same in the app's backup rules, so this does nothing there.)
 */
internal expect fun leaveOutOfBackup(path: String)

/** Room left on the phone for Kite's files, in bytes, or null when the phone won't say. */
internal expect fun freeBytes(): Long?

/**
 * Tells the phone a download is going (or has stopped), so it keeps running with the screen
 * locked or another app open: a progress line on Android, iOS's own progress on iPhone.
 */
internal expect fun keepDownloading(active: Boolean, percent: Int, title: String, detail: String)

/**
 * Offline maps: areas of the map kept on the phone, so the map and its cameras still show with
 * no signal. MapLibre does the downloading and the keeping; this names the areas, shows how far
 * each has got, and keeps the cameras for them.
 *
 * The map's tiles come out in dated issues (a new one about weekly) and a download holds one
 * issue. So while there are downloads, Kite's style asks for that same issue everywhere
 * ([styleFor]), and the tiles the map wants are exactly the ones on the phone.
 */
object OfflineMaps {
    enum class State { WAITING, DOWNLOADING, PAUSED, DONE, ERROR }

    class Row(val area: OfflineArea, internal val pack: OfflinePack, val state: State, val percent: Int, val bytes: Long,
        /** The phone has said how much of it is on the phone (false until it has). */
        internal val known: Boolean = true)

    /** The downloads, oldest first. */
    var rows by mutableStateOf<List<Row>>(emptyList()); private set
    /** Set when the phone's map store couldn't be opened. */
    var broken by mutableStateOf(false); private set
    /** The issue the downloads hold has been taken off the server, or is getting old. */
    var needsUpdate by mutableStateOf(false); private set
    /** The "choose an area" frame is over the map. */
    var picking by mutableStateOf(false)
    /** Goes up when the kept cameras change, so the map draws them. */
    var cameraVersion by mutableStateOf(0); private set

    val storePath get() = filesDir() + "/kite-map.db"
    private val styleCopy get() = filesDir() + "/offline-style.json"
    private fun cameraFile(id: String) = filesDir() + "/offline-cameras-$id.json"
    private const val UA = "KiteMaps/0.8 (+https://github.com/matteofx1/kite-maps)"

    private var scope: CoroutineScope? = null
    private var watching: Job? = null
    private val live = LinkedHashMap<OfflinePack, Row>()
    private val resumed = HashSet<OfflinePack>()
    /** Big downloads whose pieces are being listed right now (they look unfinished until it's done). */
    private val making = HashSet<String>()
    /** Big downloads already checked for missing pieces this launch (or being removed). */
    private val healed = HashSet<String>()
    /** Camera lookups for new downloads go one at a time, so a big download's pieces don't crowd the servers. */
    private val cameraTurn = Mutex()
    private val storage: OfflineStorage? get() = runCatching { DefaultMapRuntime.instance.offlineStorage }.getOrNull()

    /** Starts following the downloads (once per launch). Ones cut short by closing Kite carry on. */
    fun start(scope: CoroutineScope) {
        if (watching != null) return
        this.scope = scope
        watching = scope.launch {
            val st = storage ?: run { broken = true; return@launch }
            st.state.collectLatest { s ->
                when (s) {
                    is OfflineStorageState.Ready -> coroutineScope {
                        runCatching { leaveOutOfBackup(storePath) }
                        live.keys.retainAll(s.packs)
                        publish()
                        // On Kite's own scope, so a change to the list part way doesn't cut it short again.
                        this@OfflineMaps.scope?.launch { runCatching { finishCutShort(st) } }
                        for (pack in s.packs) launch {
                            combine(pack.metadata, pack.downloadProgress) { m, p -> m to p }.collect { (meta, progress) ->
                                val area = OfflineArea.decode(meta) ?: return@collect
                                val row = rowOf(area, pack, progress)
                                val was = live[pack]?.state
                                live[pack] = row
                                publish()
                                // Cut short last time (Kite closed or stopped mid-way): carry on. A finished
                                // download is never started again: that makes MapLibre check every tile
                                // of it once more, which held up the map and showed a download at launch.
                                if (row.state == State.PAUSED && row.known && pack !in resumed) { resumed.add(pack); runCatching { st.resume(pack) } }
                                // Not told yet how far it got: give the phone a moment to say before deciding.
                                if (row.state == State.PAUSED && !row.known && pack !in resumed) launch {
                                    delay(8_000)
                                    val now = live[pack]
                                    if (now != null && now.state == State.PAUSED && pack !in resumed) { resumed.add(pack); runCatching { st.resume(pack) }; publish() }
                                }
                                // A dropped connection stops a download: try again by itself a minute later.
                                if (row.state == State.ERROR && was != State.ERROR) launch { delay(60_000); if (live[pack]?.state == State.ERROR) { resumed.add(pack); runCatching { st.resume(pack) } } }
                                if (row.state == State.DONE && was != null && was != State.DONE) keepStyle()
                            }
                        }
                    }
                    is OfflineStorageState.Failed -> broken = true
                    else -> {}
                }
            }
        }
        scope.launch { loadCameras() }
    }

    private fun publish() {
        rows = live.values.sortedBy { it.area.madeAt }
        // Only downloads really under way count: a finished one, or one not yet looked at, mustn't
        // ask the phone to keep Kite running (on iPhone that showed a download's progress at launch).
        val going = rows.filter { it.state == State.DOWNLOADING || ((it.state == State.WAITING || it.state == State.PAUSED) && it.pack in resumed) }
        val active = going.isNotEmpty()
        val names = going.map { it.area.group ?: it.area.id }.distinct()
        // The pieces of the downloads still going, done ones included, so the bar doesn't jump back.
        val all = rows.filter { (it.area.group ?: it.area.id) in names }
        val percent = if (all.isEmpty()) 100 else all.sumOf { it.percent } / all.size
        going.firstOrNull()?.area?.name?.let { shownName = it }
        val detail = if (active) "$shownName · $percent%" else shownName
        if (active != shownActive || percent != shownPercent) {
            shownActive = active; shownPercent = percent
            runCatching { keepDownloading(active, percent, if (active) "Downloading offline map" else "Offline map ready", detail) }
        }
    }
    private var shownActive = false
    private var shownPercent = -1
    private var shownName = ""

    private fun rowOf(area: OfflineArea, pack: OfflinePack, p: DownloadProgress): Row = when (p) {
        is DownloadProgress.Healthy -> {
            val percent = if (p.requiredResourceCount > 0) (p.completedResourceCount * 100 / p.requiredResourceCount).toInt().coerceIn(0, 100) else 0
            val full = p.requiredResourceCount > 0 && p.completedResourceCount >= p.requiredResourceCount
            val state = when {
                p.status == DownloadStatus.Complete -> State.DONE
                p.status == DownloadStatus.Downloading -> State.DOWNLOADING
                // Not downloading and everything it needs is on the phone: it's done.
                full -> State.DONE
                else -> State.PAUSED
            }
            // The count of what's needed grows as the download finds out, so it never shows 100% before it's done.
            Row(area, pack, state, if (state == State.DONE) 100 else percent.coerceAtMost(99), p.completedResourceBytes,
                known = p.requiredResourceCount > 0 || p.completedResourceCount > 0)
        }
        is DownloadProgress.Error, is DownloadProgress.TileLimitExceeded -> Row(area, pack, State.ERROR, live[pack]?.percent ?: 0, live[pack]?.bytes ?: 0)
        else -> Row(area, pack, State.WAITING, 0, 0)
    }

    private fun definition(a: OfflineArea) = OfflinePackDefinition.TilePyramid(
        KiteMap.STYLE_URL, BoundingBox(a.west, a.south, a.east, a.north), 2f, 0.0, OfflineMath.maxZoom.toDouble())

    /** The issue of tiles the server is giving out now, or null with no answer. */
    private suspend fun issueNow(): String? = withContext(Dispatchers.Default) {
        OfflineMath.issue(Http.getOrNull(OfflineMath.planet, client = Http.client(15))?.takeIf { it.ok }?.let { Json.obj(it.body) })
    }

    /** Not enough room for a download of about [bytes]: what to tell the person, or null when it fits (or the phone won't say). */
    fun roomProblem(bytes: Long): String? {
        val free = runCatching { freeBytes() }.getOrNull() ?: return null
        val need = bytes + OfflineMath.spareBytes
        return if (free >= need) null else "This needs about ${OfflineMath.size(need)} free and the phone has ${OfflineMath.size(free)}. Free up some space, or choose a smaller area."
    }

    /**
     * Starts downloading the box. Null when it began, else what to tell the person. A big box (a
     * county, a country) is fetched in pieces behind the scenes, shown as one line.
     */
    suspend fun download(name: String, south: Double, west: Double, north: Double, east: Double): String? {
        roomProblem(OfflineMath.bytes(south, west, north, east))?.let { return it }
        val boxes = OfflineMath.pieces(south, west, north, east)
        val at = nowMillis()
        val group = if (boxes.size > 1) "g$at" else null
        val whole = listOf(south, west, north, east)
        return start(OfflineArea(group ?: "a$at", name, south, west, north, east, at)) { issue ->
            boxes.mapIndexed { i, b ->
                if (group == null) OfflineArea("a$at", name, b[0], b[1], b[2], b[3], at, issue)
                else OfflineArea("$group-$i", name, b[0], b[1], b[2], b[3], at, issue, group, boxes.size, whole)
            }
        }
    }

    /** [whole] is the full box, for its cameras; [make] gives the pieces to fetch for a map issue. */
    private suspend fun start(whole: OfflineArea, make: (String) -> List<OfflineArea>): String? {
        val st = storage ?: return "Offline maps couldn't start on this phone."
        val issue = issueNow() ?: return Connectivity.explain("The map server didn't answer. Try again in a moment.")
        val areas = make(issue)
        val key = areas.firstOrNull()?.group
        if (key != null) making.add(key)
        try {
            // Every piece is listed first and only then started, so a hiccup part way leaves as little half-made as can be.
            val packs = areas.map { st.create(definition(it), it.encode()) }
            resumed.addAll(packs)
            for (pack in packs) runCatching { st.resume(pack) }
            // Older downloads holding an earlier issue come along, so the whole map stays on one.
            val old = rows.filter { it.area.tiles != issue }
            for (row in old) renew(st, row, issue)
            for (w in wholes(old)) scope?.launch { fetchCameras(w) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "The download couldn't start. Try again in a moment."
        } finally {
            if (key != null) making.remove(key)
        }
        AppSettings.offlineIssue = issue
        needsUpdate = false
        keepStyle()
        scope?.launch { fetchCameras(whole) }
        return null
    }

    /**
     * A big download whose pieces weren't all listed (Kite was closed or stopped while starting
     * it): the missing pieces are added, so the whole area really ends up on the phone.
     */
    private suspend fun finishCutShort(st: OfflineStorage) {
        // The list as it is now, not as it was when this was asked for.
        val packs = (st.state.value as? OfflineStorageState.Ready)?.packs ?: return
        val areas = packs.mapNotNull { runCatching { OfflineArea.decode(it.metadata.value) }.getOrNull() }
        for ((g, list) in areas.filter { it.group != null }.groupBy { it.group!! }) {
            if (g in making || g in healed) continue
            healed.add(g)
            val first = list.firstOrNull { it.parts > 0 && it.whole != null } ?: continue
            if (list.size >= first.parts) continue
            val w = first.whole!!
            val boxes = OfflineMath.pieces(w[0], w[1], w[2], w[3])
            if (boxes.size != first.parts) continue
            val have = list.map { it.id }.toSet()
            boxes.forEachIndexed { i, b ->
                val id = "$g-$i"
                if (id !in have) {
                    val a = first.copy(id = id, south = b[0], west = b[1], north = b[2], east = b[3])
                    runCatching { val pack = st.create(definition(a), a.encode()); resumed.add(pack); st.resume(pack) }
                }
            }
        }
    }

    private suspend fun renew(st: OfflineStorage, row: Row, issue: String) {
        val a = row.area.copy(tiles = issue, madeAt = nowMillis())
        val pack = st.create(definition(a), a.encode())
        resumed.add(pack)
        st.resume(pack)
        st.delete(row.pack)
    }

    /** One area per download: a single box as it is, the pieces of a big one as their whole (named by the group). */
    private fun wholes(list: List<Row>): List<OfflineArea> = list.groupBy { it.area.group ?: it.area.id }.map { (key, part) ->
        val a = part.map { it.area }
        if (a.size == 1 && a[0].group == null) a[0]
        else a[0].copy(id = key, south = a.minOf { it.south }, west = a.minOf { it.west }, north = a.maxOf { it.north }, east = a.maxOf { it.east })
    }

    /** Fetches every download again in the newest issue. Null when it began, else what went wrong. */
    suspend fun updateAll(): String? {
        val st = storage ?: return "Offline maps couldn't start on this phone."
        val issue = issueNow() ?: return Connectivity.explain("The map server didn't answer. Try again in a moment.")
        try {
            val all = rows
            for (row in all) renew(st, row, issue)
            for (w in wholes(all)) scope?.launch { fetchCameras(w) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "The update couldn't start. Try again in a moment."
        }
        AppSettings.offlineIssue = issue
        needsUpdate = false
        return null
    }

    fun retry(row: Row) { resumed.add(row.pack); runCatching { storage?.resume(row.pack) } }

    suspend fun remove(row: Row) {
        runCatching { storage?.delete(row.pack) }
        Disk.delete(cameraFile(row.area.id))
        AppSettings.offlineAreas = AppSettings.offlineAreas - row.area.id
        live.remove(row.pack)
        publish()
        if (live.isEmpty()) { AppSettings.offlineIssue = ""; needsUpdate = false }
        loadCameras()
    }

    /** Removes a download, every piece of it if it was fetched in parts. */
    suspend fun remove(rows: List<Row>) {
        healed.addAll(rows.mapNotNull { it.area.group })
        rows.mapNotNull { it.area.group }.distinct().forEach { g -> Disk.delete(cameraFile(g)); AppSettings.offlineAreas = AppSettings.offlineAreas - g }
        for (r in rows) remove(r)
    }

    /** A copy of the base style in the lasting folder: with no signal, the map is built from it. */
    private fun keepStyle() {
        Disk.read(cacheDir() + "/liberty-style.json")?.let { Disk.write(styleCopy, it) }
    }
    fun keptStyle(): ByteArray? = Disk.read(styleCopy)

    /**
     * The style to build the map from. With downloads on the phone it asks for their issue of the
     * tiles, as long as the server still has that issue (or can't be asked: no signal). Once the
     * server has dropped it, the newest is used while there's signal and the page offers an update.
     */
    suspend fun styleFor(base: Map<String, Any?>, online: Boolean): Map<String, Any?> {
        val issue = AppSettings.offlineIssue
        if (issue.isEmpty()) return base
        if (OfflineMath.ageDays(issue, nowMillis())?.let { it > 45 } == true) needsUpdate = true
        // Whether the server still has the issue is checked alongside, not waited for (waiting kept
        // the map black at launch). What it finds counts from the next time the map is built.
        if (AppSettings.offlineIssueGone == issue) { needsUpdate = true; return base }
        if (online) scope?.launch {
            val code = withContext(Dispatchers.Default) { deadline(6.0) { Http.getOrNull(OfflineMath.probeUrl(issue), client = Http.client(6))?.code } }
            if (code != null && code in 400..499 && AppSettings.offlineIssue == issue) { AppSettings.offlineIssueGone = issue; needsUpdate = true }
        }
        return OfflineMath.pinned(base, issue) ?: base
    }

    // Cameras

    private var kept: List<RoadCamera> = emptyList()
    /** Every camera kept with the downloads (OpenStreetMap's, and Waze's where that's on). */
    val cameras: List<RoadCamera> get() = kept

    private suspend fun loadCameras() {
        val ids = AppSettings.offlineAreas
        val all = withContext(Dispatchers.Default) {
            val out = LinkedHashMap<Long, RoadCamera>()
            for (id in ids) for (c in Disk.read(cameraFile(id))?.let { decodeCameras(it) } ?: emptyList()) out[c.id] = c
            out.values.toList()
        }
        kept = all
        cameraVersion++
    }

    private fun encodeCameras(list: List<RoadCamera>): ByteArray = Json.write(list.map { c ->
        mapOf("id" to c.id, "kind" to c.kind.name, "lat" to c.location.lat, "lng" to c.location.lng, "op" to c.operatorName,
            "kmh" to c.maxspeedKmh, "avg" to c.average, "dirs" to c.directions)
    }).encodeToByteArray()

    private fun decodeCameras(bytes: ByteArray): List<RoadCamera> = (Json.parse(bytes).asMaps() ?: emptyList()).mapNotNull { c ->
        RoadCamera(c["id"].long() ?: return@mapNotNull null,
            RoadCamera.Kind.entries.firstOrNull { it.name == c["kind"] } ?: RoadCamera.Kind.SPEED,
            LatLng(c["lat"].num() ?: return@mapNotNull null, c["lng"].num() ?: return@mapNotNull null),
            c["op"].text(), c["kmh"].num(), c["avg"] == true, c["dirs"].asList()?.mapNotNull { it.num() })
    }

    /** Reads the cameras inside a new download and keeps them with it. Quiet: a miss is tried again next launch. */
    private suspend fun fetchCameras(a: OfflineArea) {
        AppSettings.offlineAreas = (AppSettings.offlineAreas + a.id).distinct().takeLast(60)
        cameraTurn.withLock { if (a.id in AppSettings.offlineAreas) fetchCamerasNow(a) }
    }

    private suspend fun fetchCamerasNow(a: OfflineArea) {
        var mapped: List<RoadCamera>? = null
        for (attempt in 0 until 3) {
            mapped = runCatching { Overpass.cameras(a.south, a.west, a.north, a.east, true, true) }.getOrNull()
            if (mapped != null) break
            delay(20_000)
        }
        val found = LinkedHashMap<Long, RoadCamera>()
        mapped?.forEach { found[it.id] = it }
        if (found.isNotEmpty()) { withContext(Dispatchers.Default) { Disk.write(cameraFile(a.id), encodeCameras(found.values.toList())) }; loadCameras() }
        if (!AppSettings.wazeCamerasOn) return
        WazeCameras.enabled = true
        WazeCameras.allowed = { AppSettings.wazeCamerasOn }
        val ids = WazeCameras.tileIds(a.south, a.west, a.north, a.east, most = 3_000)
        for (part in ids.chunked(300)) {
            // "Use Kite without Google" switched on during the download: Waze (Google's) isn't asked again.
            if (!AppSettings.wazeCamerasOn) break
            val want = WazeCameras.shared.stale(part)
            if (want.isEmpty()) continue
            runCatching { withContext(Dispatchers.Default) { WazeCameras.load(part, a.center) } }
            // Waze's map is asked for gently, a batch a minute, like a long route's cameras.
            delay(60_000)
        }
        val waze = withContext(Dispatchers.Default) { WazeCameras.shared.known().filter { a.contains(it.location) } }
        waze.forEach { found[it.id] = it }
        if (found.isNotEmpty()) { withContext(Dispatchers.Default) { Disk.write(cameraFile(a.id), encodeCameras(found.values.toList())) }; loadCameras() }
    }

    /** A name for the area around [center]: the town, the county, the nation (England...) or the country, by its width. */
    suspend fun nameFor(center: LatLng, widthMeters: Double): String {
        val r = withContext(Dispatchers.Default) {
            Http.getOrNull("https://photon.komoot.io/reverse?lat=${center.lat.plain()}&lon=${center.lng.plain()}&limit=1", mapOf("User-Agent" to UA), Http.client(8))
        }
        val p = r?.takeIf { it.ok }?.let { Json.obj(it.body) }?.get("features").asMaps()?.firstOrNull()?.get("properties").asMap()
        fun s(k: String) = p?.get(k) as? String
        val town = s("city") ?: s("town") ?: s("village") ?: s("district")
        val county = s("county") ?: s("state")
        return when {
            widthMeters > 450_000 -> s("country")
            widthMeters > 150_000 -> s("state") ?: county
            widthMeters > 45_000 -> county ?: town
            else -> town ?: county
        } ?: town ?: county ?: "Offline area"
    }
}
