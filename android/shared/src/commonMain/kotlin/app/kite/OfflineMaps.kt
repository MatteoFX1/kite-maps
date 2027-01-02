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
import org.maplibre.compose.resource.MapResourceError
import org.maplibre.compose.resource.MapResourceLoad
import org.maplibre.compose.resource.MapResourceProvider
import org.maplibre.spatialk.geojson.BoundingBox

/** Keeps the map's own store of tiles in the app's lasting folder, where the phone won't clear it when short of space. */
internal expect fun keepMapStore(options: MapRuntimeOptions.Builder, path: String, cacheBytes: Long? = null)

/**
 * Leaves the file at [path] out of the phone's own backup: downloaded maps are big and can be
 * fetched again. (Android says the same in the app's backup rules, so this does nothing there.)
 */
internal expect fun leaveOutOfBackup(path: String)

/** Room left on the phone for Kite's files, in bytes, or null when the phone won't say. */
internal expect fun freeBytes(): Long?

/** The size of the file at [path] in bytes, or null when there's none. */
internal expect fun fileBytes(path: String): Long?

/**
 * Runs [sql] (statements split by ';') on the SQLite file at [path], before the map engine has opened
 * it. False when it couldn't. [check] is a query: when it returns a row, nothing is run.
 */
internal expect fun runOnStore(path: String, check: String, sql: List<String>): Boolean

/** The first column of each row [sql] returns from the SQLite file at [path], or null when it couldn't. */
internal expect fun queryStore(path: String, sql: String): List<String>?

/**
 * The map engine adds up its spare cache at every launch, with a sum over every row of the store
 * (MapLibre's initAmbientCacheSize). With the whole UK downloaded that read about 2 GB before the map
 * could draw: about 5 s with the phone's cache cold. An index holding each row's size answers the same
 * sum from a few MB (1.1 s measured, 2026-12-20). The expressions are MapLibre's own, word for word,
 * so SQLite can use the index for its query. Made once, and only for a big store: it makes saving
 * tiles a little slower (about 5 s more over a whole-UK download).
 */
object MapStoreIndex {
    private const val TILE_SIZE = "IFNULL(LENGTH(data), 0) + IFNULL(LENGTH(id), 0) + IFNULL(LENGTH(url_template), 0) + IFNULL(LENGTH(pixel_ratio), 0) + " +
        "IFNULL(LENGTH(x), 0) + IFNULL(LENGTH(y), 0) + IFNULL(LENGTH(z), 0) + IFNULL(LENGTH(expires), 0) + IFNULL(LENGTH(modified), 0) + " +
        "IFNULL(LENGTH(etag), 0) + IFNULL(LENGTH(compressed), 0) + IFNULL(LENGTH(accessed), 0) + IFNULL(LENGTH(must_revalidate), 0)"
    private const val RESOURCE_SIZE = "IFNULL(LENGTH(data), 0) + IFNULL(LENGTH(id), 0) + IFNULL(LENGTH(url), 0) + IFNULL(LENGTH(kind), 0) + " +
        "IFNULL(LENGTH(expires), 0) + IFNULL(LENGTH(modified), 0) + IFNULL(LENGTH(etag), 0) + IFNULL(LENGTH(compressed), 0) + " +
        "IFNULL(LENGTH(accessed), 0) + IFNULL(LENGTH(must_revalidate), 0)"

    /**
     * False while the index is being made (a minute's work at most, once): the map waits behind its
     * cover meanwhile, as the map engine mustn't open the store until it's done. Made on the main
     * thread it froze the screen white for 6 s (11 s on Android).
     */
    var ready by mutableStateOf(true); private set

    /** Whether [prepare] has anything to look at: a big store, or downloads to check. Cheap. */
    fun worthChecking(path: String, issue: String): Boolean {
        val size = fileBytes(path) ?: return false
        return size >= 300L * 1024 * 1024 || issue.isNotEmpty()
    }

    /**
     * Set by [prepare] when the issue the downloads are labelled with isn't what they hold: the label,
     * and the issues they really hold. Read once by [OfflineMaps] (see [applyHeld]).
     */
    private var held: Pair<String, List<String>>? = null
    fun takeHeld(): Pair<String, List<String>>? = held.also { held = null }

    /**
     * On the main thread, before the map is shown: points the map at the issue the downloads really
     * hold, so the streets show with no signal on this very launch (the style is built from it).
     */
    fun applyHeld() {
        val real = held?.second?.maxOrNull() ?: return
        AppSettings.offlineIssue = real
        AppSettings.offlineRelabelled = true
    }

    fun holdMap() { ready = false }
    fun releaseMap() { ready = true }

    /** Before the map engine starts, off the main thread. Quick when the index is already there. */
    fun prepare(path: String, issue: String) {
        val size = fileBytes(path) ?: return
        runCatching { checkHeld(path, issue) }
        if (size < 300L * 1024 * 1024) return
        val ok = runCatching {
            // Checks for the newest index, so a store made by an earlier build gets it too.
            runOnStore(path, "SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = 'kite_len'",
                listOf(
                    // Only on MapLibre's own layout: a store from some other version is left alone.
                    "CREATE INDEX IF NOT EXISTS kite_tiles_size ON tiles(($TILE_SIZE))",
                    "CREATE INDEX IF NOT EXISTS kite_resources_size ON resources(($RESOURCE_SIZE))",
                    // Each downloaded area's size is summed tile by tile when the map opens (7-8 s
                    // before streets show with the whole UK); with this the sum reads the index only
                    // (1.8-2.0 s, Mac 2026-12-20). ANALYZE so SQLite picks it.
                    "CREATE INDEX IF NOT EXISTS kite_len ON tiles(id, LENGTH(data))",
                    "ANALYZE kite_len",
                ))
        }.getOrDefault(false)
        klog("KiteTrace", "offline: store index ${if (ok) "ready" else "not made"} (store ${OfflineMath.size(size)})")
    }

    /**
     * Whether the store really holds the issue the downloads say they hold. An update used to fetch
     * the OLD issue again while labelling it new (the map engine reused its saved copy of the "which
     * issue is newest" file), so with no signal the map asked for tiles that weren't there: blank.
     * Read before the map engine opens the store (it keeps it to itself after). Index lookups: quick.
     */
    private fun checkHeld(path: String, issue: String) {
        if (issue.isEmpty() || !OfflineMaps.safeIssue(issue)) return
        // Only tiles that belong to a download count: looking at the map online keeps a few of any issue as cache.
        fun inDownloads(template: String) = queryStore(path,
            "SELECT 1 FROM tiles t JOIN region_tiles r ON r.tile_id = t.id WHERE t.url_template = '$template' LIMIT 1")?.isNotEmpty()
        val has = inDownloads(OfflineMath.tileUrl(issue)) ?: return
        if (has) return
        val templates = queryStore(path, "SELECT DISTINCT url_template FROM tiles WHERE url_template LIKE '${OfflineMath.planet}/%'") ?: return
        val real = templates.filter { OfflineMaps.issueOfTemplate(it) != null && inDownloads(it) == true }.mapNotNull { OfflineMaps.issueOfTemplate(it) }.distinct()
        held = issue to real
        klog("KiteTrace", "offline: downloads say $issue but hold ${real.joinToString().ifEmpty { "no map tiles" }}")
    }
}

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
        internal val known: Boolean = true,
        /** How many files it needs, so a big piece counts for more than a sliver of coast in the overall percent. */
        val need: Long = 0,
        /** Of [bytes], the map tiles alone. The rest (lettering, signs) is kept once however many pieces share it. */
        val tileBytes: Long = bytes)

    /**
     * Rows as the person sees them: while an area is being updated its old copy stays (so the map keeps
     * working offline) until the new one is done, and only the newest copy of each area is shown.
     */
    fun newest(list: List<Row>): List<Row> = list.groupBy { it.area.id }.map { (_, copies) -> copies.maxBy { it.area.madeAt } }

    /**
     * What [list] really takes on the phone: every piece's tiles, plus the lettering and signs once.
     * Adding up each piece's own total counted those once per piece (the UK showed 4.9 GB for 2 GB).
     */
    fun bytesOf(list: List<Row>): Long = list.sumOf { it.tileBytes } + (list.maxOfOrNull { it.bytes - it.tileBytes } ?: 0L).coerceAtLeast(0)

    /** The overall percent of [list], each piece weighted by its size. */
    fun percentOf(list: List<Row>): Int {
        if (list.isEmpty()) return 100
        if (list.all { it.state == State.DONE }) return 100
        val weight = list.sumOf { it.need.coerceAtLeast(1) }
        return (list.sumOf { it.percent * it.need.coerceAtLeast(1) } / weight).toInt().coerceIn(0, 99)
    }

    /** The downloads, oldest first. */
    var rows by mutableStateOf<List<Row>>(emptyList()); private set
    /** Set when the phone's map store couldn't be opened. */
    var broken by mutableStateOf(false); private set
    /** The issue the downloads hold has been taken off the server, or is getting old. */
    var needsUpdate: Boolean
        get() = due || AppSettings.offlineRelabelled
        private set(v) { due = v; if (!v) AppSettings.offlineRelabelled = false }
    private var due by mutableStateOf(false)
    /** The "choose an area" frame is over the map. */
    var picking by mutableStateOf(false)
    /** Goes up when the kept cameras change, so the map draws them. */
    var cameraVersion by mutableStateOf(0); private set

    val storePath get() = filesDir() + "/kite-map.db"
    private val styleCopy get() = filesDir() + "/offline-style.json"
    /** The base style the latest download was made from (see [styleProvider]). */
    private val servedStyle get() = filesDir() + "/offline-style-served.json"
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
    /**
     * Null until [MapStoreIndex] is done with the store: opening it while the index is being made
     * (two SQLite users on one file) made the map engine judge it broken and delete it, every
     * download with it (Android, Mac test 2026-12-20).
     */
    private val storage: OfflineStorage? get() =
        if (!MapStoreIndex.ready) null else runCatching { DefaultMapRuntime.instance.offlineStorage }.getOrNull()
    /** A message while the downloads on the phone aren't all listed yet ([rows] would miss the older ones), else null. */
    private fun listed(): String? {
        val state = storage?.state?.value ?: return notReady()
        if (state is OfflineStorageState.Failed) return "Offline maps couldn't start on this phone."
        // Still opening the store (a few seconds after the index): not a failure, just not yet.
        val packs = (state as? OfflineStorageState.Ready)?.packs ?: return "Kite is still getting the map ready. Try again in a moment."
        return if (packs.any { it !in live && runCatching { OfflineArea.decode(it.metadata.value) }.getOrNull() != null }) "Kite is still getting the map ready. Try again in a moment." else null
    }
    private fun notReady(): String =
        if (!MapStoreIndex.ready) "Kite is still getting the map ready. Try again in a moment." else "Offline maps couldn't start on this phone."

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
                        this@OfflineMaps.scope?.launch { runCatching { settle(st) }; runCatching { finishCutShort(st) } }
                        // Once per launch, after the map is up: give back space left over in the map's store.
                        if (!tidyChecked) { tidyChecked = true; tidySoon(st, force = budgetRaised) }
                        for (pack in s.packs) launch {
                            combine(pack.metadata, pack.downloadProgress) { m, p -> m to p }.collect { (meta, progress) ->
                                val area = OfflineArea.decode(meta) ?: return@collect
                                val row = rowOf(area, pack, progress) {
                                    // An update's new copy: an older copy of the same area is still there.
                                    s.packs.any { o -> o !== pack && runCatching { OfflineArea.decode(o.metadata.value) }.getOrNull()
                                        ?.let { it.id == area.id && it.madeAt < area.madeAt } == true }
                                }
                                val was = live[pack]?.state
                                live[pack] = row
                                publish()
                                // Cut short last time (Kite closed or stopped mid-way): carry on. A finished
                                // download is never started again: that makes MapLibre check every tile
                                // of it once more, which held up the map and showed a download at launch.
                                if (row.state == State.PAUSED && row.known && pack !in resumed) { resumed.add(pack); runCatching { st.resume(pack) } }
                                // Not told yet how far it got: give the phone a moment to say before deciding.
                                // On Kite's own scope: a change to the list restarts this watch, which mustn't cancel the timers.
                                if (row.state == State.PAUSED && !row.known && pack !in resumed) this@OfflineMaps.scope?.launch {
                                    delay(8_000)
                                    val now = live[pack]
                                    if (now != null && now.state == State.PAUSED && pack !in resumed) { resumed.add(pack); runCatching { st.resume(pack) }; publish() }
                                }
                                // A dropped connection stops a download: try again by itself a minute later.
                                if (row.state == State.ERROR && was != State.ERROR) this@OfflineMaps.scope?.launch { delay(60_000); if (live[pack]?.state == State.ERROR) { resumed.add(pack); runCatching { st.resume(pack) } } }
                                if (row.state == State.DONE && was != null && was != State.DONE) { keepStyle(); this@OfflineMaps.scope?.launch { runCatching { settle(st) } } }
                                // Seen done for the first time this launch: once every pack has said how it is,
                                // tidy again. The tidy-up at Ready runs before any pack has said, so an update
                                // whose old copies were being removed when Kite closed was never finished.
                                if (row.state == State.DONE && was == null) settleSoon(st)
                            }
                        }
                    }
                    is OfflineStorageState.Failed -> broken = true
                    else -> {}
                }
            }
        }
        scope.launch { loadCameras() }
        // The phone's "downloading" / "waiting for signal" line follows the signal.
        scope.launch { androidx.compose.runtime.snapshotFlow { Connectivity.online }.collect { publish() } }
    }

    /**
     * The spare-cache limit to start the map engine with. While a clean-up is still owed (Kite was
     * closed during one), the engine's usual 50 MB limit made it clear GBs of leftovers in small steps
     * before it drew anything: a minute of logo. Starting it with room for them avoids that; [tidy]
     * clears them in the background and puts the limit back. Null: the engine's own default.
     */
    fun cacheBudget(): Long? {
        val file = fileBytes(storePath) ?: return null
        val spare = file - AppSettings.offlineKeptMb * 1024L * 1024
        return if (spare >= 300L * 1024 * 1024) file + 200L * 1024 * 1024 else null
    }
    private var budgetRaised = false
    fun budgetRaised() { budgetRaised = true }

    private fun publish() {
        rows = live.values.sortedBy { it.area.madeAt }
        // Remembered for the next launch's [cacheBudget], before the downloads are listed again.
        AppSettings.offlineKeptMb = (bytesOf(newest(rows)) / (1024 * 1024)).toInt()
        // Only downloads really under way count: a finished one, or one not yet looked at, mustn't
        // ask the phone to keep Kite running (on iPhone that showed a download's progress at launch).
        // A download stopped by lost signal counts too: it tries again by itself, and Kite must stay running for that.
        val going = rows.filter { it.state == State.DOWNLOADING || it.state == State.ERROR || ((it.state == State.WAITING || it.state == State.PAUSED) && it.pack in resumed) }
        // With no signal the engine keeps retrying (rows flip back to "downloading"), so the phone's own
        // signal decides too.
        val waiting = going.isNotEmpty() && (going.all { it.state == State.ERROR } || !Connectivity.online)
        val active = going.isNotEmpty()
        val names = going.map { it.area.group ?: it.area.id }.distinct()
        // The pieces of the downloads still going, done ones included, so the bar doesn't jump back.
        val all = newest(rows.filter { (it.area.group ?: it.area.id) in names })
        val percent = percentOf(all)
        going.firstOrNull()?.area?.name?.let { shownName = it }
        val detail = if (active) "$shownName · $percent%" else shownName
        if (active != shownActive || percent != shownPercent || waiting != shownWaiting) {
            shownActive = active; shownPercent = percent; shownWaiting = waiting
            runCatching { keepDownloading(active, percent, tr(if (!active) "Offline map ready" else if (waiting) "Waiting for signal" else "Downloading offline map"), detail) }
        }
    }
    private var shownActive = false
    private var shownWaiting = false
    private var shownPercent = -1
    private var shownName = ""

    /** [AppSettings.offlineDone], read once: copy key → (bytes, tile bytes). */
    private val doneCopies: MutableMap<String, Pair<Long, Long>> by lazy {
        AppSettings.offlineDone.mapNotNull { e ->
            val (k, v) = e.split("=", limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            val b = v.split("/").mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            k to (b[0] to b[1])
        }.toMap(LinkedHashMap())
    }
    private fun copyKey(a: OfflineArea) = "${a.id}@${a.madeAt}"

    /**
     * Once the engine has said a copy is complete it stays complete: after a relaunch Android's first
     * report can be a part count, which showed a finished area as "Updating 0%", and resuming it made
     * the engine go over every tile again.
     */
    private fun rowOf(area: OfflineArea, pack: OfflinePack, p: DownloadProgress, updateCopy: () -> Boolean): Row {
        val row = reportedRow(area, pack, p, updateCopy)
        val key = copyKey(area)
        val seen = doneCopies[key]
        if (row.state == State.DONE) {
            if (seen == null || seen.first < row.bytes) {
                doneCopies.remove(key); doneCopies[key] = row.bytes to row.tileBytes
                // The newest few hundred are plenty (the whole UK is 46 pieces, an update briefly twice that).
                AppSettings.offlineDone = doneCopies.entries.toList().takeLast(400).map { (k, v) -> "$k=${v.first}/${v.second}" }
            }
            return row
        }
        if (seen == null || row.state == State.DOWNLOADING || row.state == State.ERROR) return row
        return Row(area, pack, State.DONE, 100, maxOf(seen.first, row.bytes), known = true, need = row.need,
            tileBytes = maxOf(seen.second, row.tileBytes))
    }

    private fun reportedRow(area: OfflineArea, pack: OfflinePack, p: DownloadProgress, updateCopy: () -> Boolean): Row = when (p) {
        is DownloadProgress.Healthy -> {
            val percent = if (p.requiredResourceCount > 0) (p.completedResourceCount * 100 / p.requiredResourceCount).toInt().coerceIn(0, 100) else 0
            // Only once the engine knows the full count: until then "all of them" is all it has found so far.
            val full = p.isRequiredResourceCountPrecise && p.requiredResourceCount > 0 && p.completedResourceCount >= p.requiredResourceCount
            val state = when {
                p.status == DownloadStatus.Complete -> State.DONE
                p.status == DownloadStatus.Downloading -> State.DOWNLOADING
                // Not downloading and everything it needs is on the phone: it's done. Not for an update's
                // new copy, though: after a relaunch Android counts what such a copy needs from what's on
                // the phone so far, so a copy cut short at 26% read as complete (Mac 2026-12-21), and the
                // old copies would then have been cleared away. Only the engine's own "complete" (or
                // [doneCopies], which records it) counts for those; otherwise it's carried on with.
                full && !updateCopy() -> State.DONE
                else -> State.PAUSED
            }
            // The count of what's needed grows as the download finds out, so it never shows 100% before it's done.
            Row(area, pack, state, if (state == State.DONE) 100 else percent.coerceAtMost(99), p.completedResourceBytes,
                known = p.requiredResourceCount > 0 || p.completedResourceCount > 0, need = p.requiredResourceCount,
                tileBytes = p.completedTileBytes.coerceIn(0, p.completedResourceBytes))
        }
        is DownloadProgress.Error, is DownloadProgress.TileLimitExceeded -> Row(area, pack, State.ERROR, live[pack]?.percent ?: 0, live[pack]?.bytes ?: 0, need = live[pack]?.need ?: 0, tileBytes = live[pack]?.tileBytes ?: 0)
        else -> Row(area, pack, State.WAITING, 0, 0)
    }

    /**
     * A download is told its style as "kitestyle://<issue>", which [styleProvider] answers with the
     * map style tied to that issue's tiles. Downloads used to start from the style's "newest issue"
     * file instead, and the map engine reused its saved copy of that file however old it was: an
     * update then fetched the old tiles again under the new name.
     */
    private fun definition(a: OfflineArea) = OfflinePackDefinition.TilePyramid(
        a.tiles?.takeIf { safeIssue(it) }?.let { "$STYLE_SCHEME://$it" } ?: KiteMap.STYLE_URL,
        BoundingBox(a.west, a.south, a.east, a.north), 2f, 0.0, OfflineMath.maxZoom.toDouble())

    const val STYLE_SCHEME = "kitestyle"
    private val templateIssue = Regex("""/planet/([^/]+)/\{z\}""")
    /** An issue name as the server gives them ("20261214_001001_pt"): nothing that could break a URL or a query. */
    fun safeIssue(issue: String) = issue.isNotEmpty() && issue.length <= 64 && issue.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
    fun issueOfTemplate(template: String): String? = templateIssue.find(template)?.groupValues?.get(1)?.takeIf { safeIssue(it) }

    /** Serves "kitestyle://<issue>" (see [definition]): the base style, its map tiles tied to that issue. */
    val styleProvider = MapResourceProvider(
        accepts = { it.url.startsWith("$STYLE_SCHEME://") },
        load = { req ->
            val issue = req.url.removePrefix("$STYLE_SCHEME://").trimEnd('/')
            val style = if (!safeIssue(issue)) null else withContext(Dispatchers.Default) {
                val bytes = Disk.read(cacheDir() + "/liberty-style.json") ?: keptStyle()
                    ?: runCatching { Http.get(KiteMap.STYLE_URL).takeIf { it.code == 200 }?.body }.getOrNull()
                val base = bytes?.let { Json.obj(it) }
                // The base this download is made from is the one kept for no signal ([keepStyle]): a newer
                // copy fetched meanwhile may name lettering and icons the download never saved.
                if (base != null && bytes != null) Disk.write(servedStyle, bytes)
                base?.let { OfflineMath.pinned(it, issue) }
            }
            if (style == null) MapResourceLoad.Failed(MapResourceError.Connection, "no style for $issue")
            else MapResourceLoad.Bytes(Json.write(style).encodeToByteArray())
        })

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
        if (boxes.isEmpty()) return "There's only sea here. Move the map over some land."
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
        val st = storage ?: return notReady()
        listed()?.let { return it }
        val issue = issueNow() ?: return Connectivity.explain("The map server didn't answer. Try again in a moment.")
        // Older downloads in an earlier issue are fetched again alongside (the whole map stays on one issue),
        // and their old copy stays until the new one is done: there must be room for both.
        val old = toRenew(issue)
        if (old.isNotEmpty()) roomProblem(OfflineMath.bytes(whole.south, whole.west, whole.north, whole.east) + bytesOf(old))?.let {
            return "Your other offline maps need updating at the same time. " + it
        }
        val areas = make(issue)
        val key = areas.firstOrNull()?.group
        if (key != null) making.add(key)
        renewing = true
        try {
            // Every piece is listed first and only then started, so a hiccup part way leaves as little half-made as can be.
            val packs = areas.map { st.create(definition(it), it.encode()) }
            resumed.addAll(packs)
            for (pack in packs) runCatching { st.resume(pack) }
            // The new area is under way now: an older one that won't renew is left for "Update my areas"
            // ([settle] offers it), not reported as the download failing (that made it download twice).
            for (row in old) runCatching { renew(st, row, issue) }.onFailure { if (it is CancellationException) throw it }
            for (w in wholes(old)) scope?.launch { fetchCameras(w) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "The download couldn't start. Try again in a moment."
        } finally {
            renewing = false
            if (key != null) making.remove(key)
        }
        // The map keeps asking for the issue already on the phone until every older copy has been
        // replaced ([settle]); a first download sets it straight away.
        if (AppSettings.offlineIssue.isEmpty() || rows.none { it.area.tiles != issue }) AppSettings.offlineIssue = issue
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
            // One being removed is never filled back in (that brought a removed map back).
            if (g in making || g in healed || g in AppSettings.offlineRemoving) continue
            healed.add(g)
            // The most any piece says: an update adds land the first download left out ([updateAll]).
            val first = list.filter { it.parts > 0 && it.whole != null }.maxByOrNull { it.parts } ?: continue
            // Counted by piece: an update under way holds two copies of some.
            if (list.map { it.id }.distinct().size >= first.parts) continue
            val w = first.whole!!
            // One from before 0.9.3 has fewer: the same pieces, without the neighbours' land after them.
            val boxes = OfflineMath.pieces(w[0], w[1], w[2], w[3]).take(first.parts)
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

    /**
     * A new copy of [row] in [issue]. The old copy stays until the new one is done ([settle]): deleting
     * it first left no map offline for the hours a big update takes, or for good if it failed.
     */
    private suspend fun renew(st: OfflineStorage, row: Row, issue: String) = renew(st, row.area, issue)
    private suspend fun renew(st: OfflineStorage, area: OfflineArea, issue: String) {
        val a = area.copy(tiles = issue, madeAt = nowMillis(), firstAt = area.since)
        val pack = st.create(definition(a), a.encode())
        resumed.add(pack)
        st.resume(pack)
    }

    /** The newest copy of each area that isn't in [issue] yet (and isn't already being fetched in it). */
    private fun toRenew(issue: String): List<Row> = newest(rows).filter { it.area.tiles != issue }

    /** A row removed since the list was read (its copy deleted, or its whole area being removed). */
    private fun gone(row: Row) = live[row.pack] == null || removalKey(row.area) in AppSettings.offlineRemoving

    /** What [AppSettings.offlineRemoving] holds for an area: its group for a big one in pieces, else its own id. */
    private fun removalKey(a: OfflineArea) = a.group ?: a.id

    private val settling = Mutex()
    /** Set while [updateAll] is making the new copies, one after another. */
    private var renewing = false
    private var carriedOn = false

    /**
     * An update cut short while it was still making its new copies (Kite closed in the first seconds of
     * a whole-UK update): the pieces it hadn't reached never got one, so the update never finished and
     * the page sat at "Updating 91%" (Android, Mac 2026-12-21). Their copies are made now, in the same
     * issue as the rest. Downloads all hold one issue otherwise, so mixed issues only come from this.
     */
    private suspend fun carryOnUpdate(st: OfflineStorage, newest: Collection<Pair<OfflinePack, OfflineArea>>): Boolean {
        if (renewing || carriedOn || !Connectivity.online) return false
        val target = newest.mapNotNull { it.second.tiles }.maxOrNull() ?: return false
        val behind = newest.filter { it.second.tiles != target && removalKey(it.second) !in AppSettings.offlineRemoving }
        if (behind.isEmpty()) return false
        carriedOn = true
        var made = 0
        for ((_, a) in behind) runCatching { renew(st, a, target); made++ }.onFailure { if (it is CancellationException) throw it }
        klog("KiteTrace", "offline: update cut short, $made of ${behind.size} missing copies made in $target")
        return made > 0
    }

    private var settleJob: kotlinx.coroutines.Job? = null

    /** [settle] once the packs have stopped reporting in (a launch reports them all at once). */
    private fun settleSoon(st: OfflineStorage) {
        settleJob?.cancel()
        settleJob = scope?.launch { delay(3_000); runCatching { settle(st) } }
    }

    /**
     * Tidies the list after a change: finishes a removal cut short, lets a finished update replace the
     * old copy of its area, and once only one issue is left, the map asks for that one.
     */
    private suspend fun settle(st: OfflineStorage) = settling.withLock {
        val packs = (st.state.value as? OfflineStorageState.Ready)?.packs ?: return@withLock
        val areas = packs.mapNotNull { p -> runCatching { OfflineArea.decode(p.metadata.value) }.getOrNull()?.let { p to it } }
        val removing = AppSettings.offlineRemoving
        if (removing.isNotEmpty()) {
            val left = areas.filter { removalKey(it.second) in removing }
            val stuck = left.filter { (p, _) -> runCatching { st.delete(p) }.isFailure }.map { removalKey(it.second) }.distinct()
            // A piece that wouldn't go keeps its group on the list, so it isn't filled back in next launch.
            AppSettings.offlineRemoving = stuck
            if (left.isNotEmpty()) { klog("KiteTrace", "offline: finished removing ${left.size} pieces"); tidySoon(st, force = true); return@withLock }
        }
        if (areas.isEmpty()) return@withLock
        MapStoreIndex.takeHeld()?.let { (said, held) -> if (relabel(areas, said, held)) return@withLock }
        if (!redoChecked) { redoChecked = true; if (redoOldWay(st, areas)) return@withLock }
        val byArea = areas.groupBy { it.second.id }
        val newest = byArea.mapValues { (_, c) -> c.maxBy { it.second.madeAt } }
        if (carryOnUpdate(st, newest.values)) return@withLock
        // The map keeps asking for the old issue until EVERY area's new copy is done, so no old copy goes
        // before then: deleting each as its own update finished left streets missing offline mid-update.
        val allDone = newest.values.all { live[it.first]?.state == State.DONE }
        val only = newest.values.map { it.second.tiles }.distinct().singleOrNull()
        // Every copy done but not all in one issue: an update cut short (Kite closed part way). Offer it again.
        if (allDone && only == null) { AppSettings.offlineRelabelled = true; needsUpdate = true }
        if (!allDone || only == null) return@withLock
        // The map moves to the new issue first, then the old copies go: the other way round, Kite closed
        // part way through the deletes left the map asking for an issue some of whose pieces were gone.
        if (only != AppSettings.offlineIssue) {
            AppSettings.offlineIssue = only
            needsUpdate = false
            keepStyle()
            // The map on screen still asks for the old issue, whose copies go now: tie it to the new one.
            runCatching { onIssueChanged?.invoke(only) }
        }
        // A big area from before 0.9.3 without its neighbours' land: an update is offered, which adds it.
        if (newest.values.map { it.second }.filter { it.group != null }.groupBy { it.group }.values.any { missingLand(it) != null }) needsUpdate = true
        var replaced = 0
        for ((id, copies) in byArea) for (c in copies) if (c !== newest[id]) { runCatching { st.delete(c.first) }; replaced++ }
        if (replaced > 0) {
            klog("KiteTrace", "offline: $replaced old copies replaced by their update")
            // Their room is given back now, not left as spare cache the map adds up at every launch.
            tidySoon(st, force = true)
        }
    }

    /**
     * Downloads made the old way ([definition]) that say they hold an issue the store doesn't have:
     * they're labelled with what the store really holds, the map asks for that, and the page offers
     * an update (which now really fetches the new issue). True when anything changed.
     */
    private suspend fun relabel(areas: List<Pair<OfflinePack, OfflineArea>>, said: String, held: List<String>): Boolean {
        val wrong = areas.filter { (p, a) -> a.tiles == said && !p.definition.styleUrl.startsWith("$STYLE_SCHEME://") }
        if (wrong.isEmpty()) return false
        // Issue names start with their date, so the biggest is the newest.
        val real = held.maxOrNull().orEmpty()
        for ((p, a) in wrong) runCatching { p.setMetadata(a.copy(tiles = real.ifEmpty { null }).encode()) }
        if (real.isNotEmpty()) AppSettings.offlineIssue = real
        AppSettings.offlineRelabelled = true
        needsUpdate = true
        klog("KiteTrace", "offline: ${wrong.size} pieces said $said but hold ${real.ifEmpty { "nothing" }}: relabelled, update offered")
        return true
    }

    private var redoChecked = false
    /** Set by the map: the downloads' issue changed while it's on screen (see KiteMap.pinTiles). */
    var onIssueChanged: ((String) -> Unit)? = null

    /**
     * Update copies made the old way ([definition]) while an older copy is still there: they may hold
     * the old tiles under the new name, so they're fetched again the new way. The older copy stays
     * meanwhile, and tiles already on the phone aren't downloaded twice.
     */
    private suspend fun redoOldWay(st: OfflineStorage, areas: List<Pair<OfflinePack, OfflineArea>>): Boolean {
        val shown = AppSettings.offlineIssue
        if (shown.isEmpty()) return false
        val byArea = areas.groupBy { it.second.id }
        val suspect = areas.filter { (p, a) ->
            !p.definition.styleUrl.startsWith("$STYLE_SCHEME://") && a.tiles != shown && (byArea[a.id]?.size ?: 0) > 1
        }
        if (suspect.isEmpty()) return false
        for ((p, a) in suspect) runCatching {
            // The new copy first: if it can't be made, the old one stays.
            val fresh = a.copy(madeAt = nowMillis(), firstAt = a.since)
            val pack = st.create(definition(fresh), fresh.encode())
            resumed.add(pack)
            st.resume(pack)
            st.delete(p)
        }
        klog("KiteTrace", "offline: ${suspect.size} update copies fetched again from their own issue")
        return true
    }

    private var tidyChecked = false

    /** Set by the app: true while a trip is on or the car is moving (no clean-up then, see [tidySoon]). */
    var busy: () -> Boolean = { false }
    private var tidyWait: Job? = null
    private var tidyForce = false

    /**
     * [tidy] once it's safe: with signal and not driving, for a minute straight. While the clean-up
     * runs (minutes for GBs) the map can't read its downloads, so with no signal it was blank all that
     * time (Mac test 2026-12-21). The leftovers meanwhile only take room: the store index keeps the
     * launch quick and the engine starts with room for them ([cacheBudget]).
     */
    private fun tidySoon(st: OfflineStorage, force: Boolean) {
        tidyForce = tidyForce || force
        // iPhone: the map engine also reads the ONLINE map through the same store, so a clean-up while
        // Kite is on screen blanked the map for its whole run (27 s after a UK update, Mac 2026-12-21).
        // There it waits until Kite goes into the background, where nobody sees the map (onHidden).
        if (isIos) { tidyPending = st; if (hidden) onHidden(); return }
        if (tidyWait?.isActive == true) return
        tidyWait = scope?.launch {
            var calm = 0
            while (calm < 6) {
                delay(10_000)
                calm = if (Connectivity.online && !runCatching { busy() }.getOrDefault(true)) calm + 1 else 0
            }
            val f = tidyForce; tidyForce = false
            runCatching { tidy(st, f) }
        }
    }

    /**
     * Gives back the room the map's store keeps after downloads are removed or updated. MapLibre keeps
     * a removed area's files as spare cache, and adds all of that up at every launch before the map
     * draws: 3 GB of it held the logo screen for seconds. [force] after a removal; else at most weekly.
     */
    private suspend fun tidy(st: OfflineStorage, force: Boolean) {
        val file = fileBytes(storePath) ?: return
        val kept = bytesOf(newest(rows))
        val spare = file - kept
        val today = (nowMillis() / 86_400_000L).toInt()
        if (spare < 300L * 1024 * 1024) return
        if (!force && today - AppSettings.offlineTidied < 7) return
        if (tidying) return
        tidying = true
        try {
            klog("KiteTrace", "offline: giving back ${OfflineMath.size(spare)} (store ${OfflineMath.size(file)}, downloads ${OfflineMath.size(kept)})")
            val ok = withContext(Dispatchers.Default) { runCatching { st.clearAmbientCache() }.isSuccess }
            // Marked done only once it has finished: Kite closed part way (it can take minutes) tries again next launch.
            if (ok) AppSettings.offlineTidied = today
            // The engine was started with room for the leftovers: back to its usual limit now they're gone.
            if (ok && budgetRaised) { budgetRaised = false; runCatching { st.setMaximumAmbientCacheSize(50L * 1024 * 1024) } }
            klog("KiteTrace", "offline: store now ${fileBytes(storePath)?.let { OfflineMath.size(it) }}")
        } finally { tidying = false }
    }
    private var tidying = false

    private var tidyPending: OfflineStorage? = null

    /** Set by the app: false while Kite is on screen. */
    var hidden = false
        set(v) { field = v; if (v) onHidden() }

    /** iPhone: Kite just left the screen. A waiting clean-up runs now, with the extra time iOS gives an app that asks. */
    private fun onHidden() {
        if (tidyPending == null || tidying || runCatching { busy() }.getOrDefault(true)) return
        val done = backgroundWork()
        val job = scope?.launch {
            try {
                // A quick look at another app and straight back: not long enough to start.
                delay(3_000)
                val st = tidyPending
                if (!hidden || st == null || tidying) return@launch
                tidyPending = null
                val f = tidyForce; tidyForce = false
                runCatching { tidy(st, f) }
            } finally { done() }
        }
        if (job == null) done()
    }

    /** One area per download: a single box as it is, the pieces of a big one as their whole (named by the group). */
    private fun wholes(list: List<Row>): List<OfflineArea> = list.groupBy { it.area.group ?: it.area.id }.map { (key, part) ->
        val a = part.map { it.area }
        if (a.size == 1 && a[0].group == null) a[0]
        else a[0].copy(id = key, south = a.minOf { it.south }, west = a.minOf { it.west }, north = a.maxOf { it.north }, east = a.maxOf { it.east })
    }

    /**
     * A big area downloaded before 0.9.3 left out Dublin, the Isle of Man and the French coast: an update
     * fetches them with the rest, as more pieces of the same area.
     */
    private suspend fun addNeighbours(st: OfflineStorage, updated: List<Row>, issue: String): Int {
        var made = 0
        for ((g, list) in updated.filter { it.area.group != null }.groupBy { it.area.group!! }) {
            if (g in AppSettings.offlineRemoving || list.all { gone(it) }) continue
            val (a, boxes) = missingLand(list.map { it.area }) ?: continue
            for (i in a.parts until boxes.size) {
                val b = boxes[i]
                val more = a.copy(id = "$g-$i", south = b[0], west = b[1], north = b[2], east = b[3], tiles = issue, madeAt = nowMillis(),
                    parts = boxes.size, firstAt = a.since)
                runCatching { val pack = st.create(definition(more), more.encode()); resumed.add(pack); st.resume(pack); made++ }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
        return made
    }

    /** For a big download's pieces: one of them, and every box it should have, when it has fewer. Null when none is missing. */
    private fun missingLand(pieces: List<OfflineArea>): Pair<OfflineArea, List<DoubleArray>>? {
        val a = pieces.filter { it.parts > 0 && it.whole != null }.maxByOrNull { it.parts } ?: return null
        val w = a.whole!!
        return OfflineMath.pieces(w[0], w[1], w[2], w[3]).takeIf { it.size > a.parts }?.let { a to it }
    }

    /** Fetches every download again in the newest issue. Null when it began, else what went wrong. */
    suspend fun updateAll(): String? {
        val st = storage ?: return notReady()
        listed()?.let { return it }
        val issue = issueNow() ?: return Connectivity.explain("The map server didn't answer. Try again in a moment.")
        val all = toRenew(issue)
        val now = newest(rows)
        if (all.isEmpty() && now.groupBy { it.area.group }.none { (g, list) -> g != null && missingLand(list.map { it.area }) != null }) { needsUpdate = false; return null }
        // The old copies stay until the new ones are done, so both must fit.
        roomProblem(bytesOf(all))?.let { return it }
        try {
            var made = 0
            renewing = true
            try {
                for (row in all) {
                    // Removed while the update was starting (it takes seconds for a big area): not fetched again.
                    if (gone(row)) continue
                    runCatching { renew(st, row, issue); made++ }.onFailure { if (it is CancellationException) throw it }
                }
                made += addNeighbours(st, now, issue)
            } finally { renewing = false }
            val kept = all.filter { !gone(it) }
            if (made == 0) return if (kept.isEmpty()) null else "The update couldn't start. Try again in a moment."
            for (w in wholes(kept)) scope?.launch { fetchCameras(w) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "The update couldn't start. Try again in a moment."
        }
        needsUpdate = false
        return null
    }

    fun retry(row: Row) { resumed.add(row.pack); runCatching { storage?.resume(row.pack) } }

    /** Returns false when a copy couldn't be deleted (or the map's store isn't open yet), so a group removal is finished later. */
    suspend fun remove(row: Row): Boolean {
        val st = storage
        var gone = st != null
        // Every copy of the area: an update under way holds a second one.
        for (r in rows.filter { it.area.id == row.area.id && it.pack != row.pack }) {
            if (st == null || runCatching { st.delete(r.pack) }.isFailure) gone = false
            live.remove(r.pack)
        }
        if (st == null || runCatching { st.delete(row.pack) }.isFailure) gone = false
        Disk.delete(cameraFile(row.area.id))
        AppSettings.offlineAreas = AppSettings.offlineAreas - row.area.id
        live.remove(row.pack)
        publish()
        if (live.isEmpty()) { AppSettings.offlineIssue = ""; needsUpdate = false }
        loadCameras()
        return gone
    }

    /** Removes a download, every piece of it if it was fetched in parts. */
    suspend fun remove(rows: List<Row>) {
        val groups = rows.mapNotNull { it.area.group }.distinct()
        healed.addAll(groups)
        // Kept until every piece is gone, so a removal cut short (Kite closed part way) is finished next time.
        // A small area (one piece, no group) by its own id: closing Kite while it was being deleted
        // brought it back as Ready next launch.
        val keys = rows.map { removalKey(it.area) }.distinct()
        AppSettings.offlineRemoving = (AppSettings.offlineRemoving + keys).distinct()
        groups.forEach { g -> Disk.delete(cameraFile(g)); AppSettings.offlineAreas = AppSettings.offlineAreas - g }
        // A group with a piece that wouldn't go stays on the list: settle() deletes the rest next launch,
        // instead of finishCutShort() fetching the removed area again.
        val stuck = rows.filterNot { remove(it) }.map { removalKey(it.area) }.toSet()
        AppSettings.offlineRemoving = AppSettings.offlineRemoving - (keys.toSet() - stuck)
        // The room it took is given back now, not left as spare cache the map adds up at every launch.
        storage?.let { st -> tidySoon(st, force = true) }
    }

    /** A copy of the base style in the lasting folder: with no signal, the map is built from it. */
    private fun keepStyle() {
        (Disk.read(servedStyle) ?: Disk.read(cacheDir() + "/liberty-style.json"))?.let { Disk.write(styleCopy, it) }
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
        // With no signal the downloads are all there is: always ask for their issue then, even once the
        // server has dropped it (the map was blank offline a few weeks after downloading).
        if (AppSettings.offlineIssueGone == issue) { needsUpdate = true; if (online) return base }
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
            "kmh" to c.maxspeedKmh, "avg" to c.average, "dirs" to c.directions, "d" to if (c.dummy) 1 else null)
    }).encodeToByteArray()

    private fun decodeCameras(bytes: ByteArray): List<RoadCamera> = (Json.parse(bytes).asMaps() ?: emptyList()).mapNotNull { c ->
        RoadCamera(c["id"].long() ?: return@mapNotNull null,
            RoadCamera.Kind.entries.firstOrNull { it.name == c["kind"] } ?: RoadCamera.Kind.SPEED,
            LatLng(c["lat"].num() ?: return@mapNotNull null, c["lng"].num() ?: return@mapNotNull null),
            c["op"].text(), c["kmh"].num(), c["avg"] == true, c["dirs"].asList()?.mapNotNull { it.num() }, dummy = c["d"].int() == 1)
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
        // Waze's kind 3 markers in the area: which are railway crossings is asked first, so they aren't kept as cameras.
        runCatching { WazeRail.check(WazeCameras.shared.inTiles(ids)) }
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
