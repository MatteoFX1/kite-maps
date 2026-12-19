package app.kite

import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.compose.resources.decodeToImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*
import kotlinx.coroutines.*
import kotlinx.datetime.format.DateTimeComponents

/**
 * The free Windy Webcams API key (api.windy.com/keys, "Webcams API", Free plan). Empty means no
 * scenic webcams: Kite then shows only the road cameras, which need no key. Same as the iPhone's.
 */
object WindyKey {
    const val VALUE = "oCX0gC54CF52fMI1VoXtP9BBNxKW94mn"
    val present: Boolean get() = VALUE.isNotEmpty()
}

/**
 * Live camera photos (GitHub issue #15): every UK road camera, listed once a day from OpenHighways
 * (TfL's own list if that doesn't answer) and kept on the phone, plus Windy's scenic webcams around
 * what's on screen. Photos are only fetched when someone opens a camera. Same as the iPhone's.
 */
object LiveCamStore {
    private const val TAG = "KiteLiveCams"
    const val USER_AGENT = "Kite-Maps (https://github.com/matteofx1/kite-maps)"
    private val scope = MainScope()
    private val client by lazy { Http.client(25) }

    /** Every road camera Kite knows of; [version] goes up when it changes. */
    var road: List<LiveCam> = emptyList(); private set
    /** Britain's list, and the US one (loaded only once you look at or drive in the US). */
    private var uk: List<LiveCam> = emptyList()
    private var us: List<LiveCam> = emptyList()
    private fun join() { road = uk + us }
    private val windy = HashMap<String, Pair<LiveCam, Long>>()
    /** The circles already asked Windy about, and when: a view inside one asks nothing. */
    /** What Windy was asked about: [minReach] > 0 when its answer hit the 50-camera limit, so only views as wide as that count as covered. */
    private class Asked(val center: LatLng, val km: Double, val at: Long, val minReach: Double)
    private val windyAsked = ArrayList<Asked>()
    /** The latest view asked for while another ask was still out: asked as soon as that one ends. */
    private var windyPending: Pair<LatLng, Double>? = null
    private var windyFetch: Job? = null
    private var windyFailedAt = 0L
    var version by mutableIntStateOf(0); private set
    /** How the last list update went, for Settings. */
    var status by mutableStateOf<String?>(null); private set
    /** Called when cameras arrive, so the map can draw them. */
    var onChange: (() -> Unit)? = null
    private var loading: Job? = null
    private var listedAt: Long? = null
    /** After a failed list, not again before this, even with no list at all yet. */
    private var roadRetryAt = 0L

    private val cacheFile get() = cacheDir() + "/livecams.json"
    private var ukDiskRead = false
    private var usDiskRead = false

    /** A saved list: when it was listed, and its cameras (none: null). */
    private fun readSaved(file: String): Pair<Long?, List<LiveCam>>? = runCatching {
        val saved = Json.obj(Disk.read(file) ?: return null)
        val cams = saved?.get("cams").asMaps()?.mapNotNull { LiveCam.fromMap(it) }
        if (cams.isNullOrEmpty()) null else saved?.get("at").long() to cams
    }.getOrNull()

    private fun bump() { version++; onChange?.invoke() }

    /** Read the saved list, then ask for a new one if it's a day old (or missing). */
    fun ensureLoaded() {
        if (loading != null) return
        // The saved list (over a megabyte) is read away from the screen's thread: read there, it held
        // up the map's first drawing at every launch.
        if (uk.isEmpty() && !ukDiskRead) {
            ukDiskRead = true
            loading = scope.launch {
                val saved = withContext(Dispatchers.Default) { readSaved(cacheFile) }
                loading = null
                if (saved != null && uk.isEmpty()) { uk = saved.second; join(); listedAt = saved.first; bump() }
                ensureLoaded()
            }
            return
        }
        val now = nowMillis()
        val at = listedAt
        if (at != null && now - at < 86_400_000L && uk.isNotEmpty()) return
        if (now < roadRetryAt) return
        loading = scope.launch {
            val fresh = withContext(Dispatchers.IO) { fetchRoadList() }
            loading = null
            if (!fresh.isNullOrEmpty()) {
                uk = fresh
                join()
                listedAt = nowMillis()
                status = "${fresh.size} road cameras"
                bump()
                withContext(Dispatchers.IO) {
                    runCatching { Disk.write(cacheFile, Json.write(mapOf("at" to listedAt, "cams" to fresh.map { it.toMap() })).encodeToByteArray()) }
                }
            } else {
                status = if (uk.isEmpty()) "Couldn't load the camera list" else "${uk.size} road cameras (saved list)"
                // Try again in ten minutes rather than on every pan.
                listedAt = nowMillis() - 86_400_000L + 600_000L
                roadRetryAt = nowMillis() + 600_000L
            }
        }
    }

    private val usFile get() = cacheDir() + "/livecams-us.json"
    private var usLoading: Job? = null
    private var usAt: Long? = null
    private var usRetryAt = 0L

    /**
     * The US traffic cameras (California's Caltrans and New York City's DOT, both open and keyless),
     * once a day, but only when [near] is in the US: nobody in Britain downloads them.
     */
    fun ensureUs(near: LatLng?) {
        if (near == null || usLoading != null) return
        if (us.isEmpty() && usAt == null && !usDiskRead) {
            usDiskRead = true
            usLoading = scope.launch {
                val saved = withContext(Dispatchers.Default) { readSaved(usFile) }
                usLoading = null
                if (saved != null && us.isEmpty()) { us = saved.second; usAt = saved.first; join(); bump() }
                ensureUs(near)
            }
            return
        }
        val now = nowMillis()
        if (usAt?.let { now - it < 86_400_000L } == true || now < usRetryAt) return
        // The country outlines are read in the background at launch: until then, asked again on the next move.
        if (!Countries.ready) return
        if (Countries.at(near) != "US") return
        usLoading = scope.launch {
            val fresh = withContext(Dispatchers.IO) {
                coroutineScope {
                    val ca = LiveCams.CALTRANS_URLS.map { u -> async { get(u)?.let { LiveCams.parseCaltrans(it) } } }
                    val ny = async { get(LiveCams.NYC_URL)?.let { LiveCams.parseNyc(it) } }
                    ca.mapNotNull { it.await() }.flatten() + (ny.await() ?: emptyList())
                }
            }
            usLoading = null
            klog(TAG, "us ${fresh.size}")
            if (fresh.isNotEmpty()) {
                us = fresh; usAt = nowMillis(); join(); bump()
                withContext(Dispatchers.IO) {
                    runCatching { Disk.write(usFile, Json.write(mapOf("at" to usAt, "cams" to fresh.map { it.toMap() })).encodeToByteArray()) }
                }
            } else usRetryAt = nowMillis() + 600_000L
        }
    }

    private suspend fun fetchRoadList(): List<LiveCam>? {
        get(LiveCams.OPEN_HIGHWAYS_URL)?.let { LiveCams.parseOpenHighways(it) }?.takeIf { it.size > 100 }?.let {
            klog(TAG, "openhighways ${it.size}"); return it
        }
        get(LiveCams.TFL_URL)?.let { LiveCams.parseTfL(it) }?.takeIf { it.isNotEmpty() }?.let {
            klog(TAG, "tfl ${it.size}"); return it
        }
        return null
    }

    private suspend fun get(url: String, headers: Map<String, String> = emptyMap()): ByteArray? =
        Http.getOrNull(url, mapOf("User-Agent" to USER_AGENT) + headers, client)?.takeIf { it.code == 200 }?.body

    /**
     * Ask Windy about the webcams around [center] (a view [spanKm] corner to corner), unless an ask in
     * the last 10 minutes already covered all of it. A view asked for while another ask is out is
     * kept and asked next, so a quick pan never leaves the new place empty.
     */
    fun loadWindy(center: LatLng, spanKm: Double) {
        val now = nowMillis()
        if (!WindyKey.present) return
        // In the minute's pause after a failure: remember the newest view and ask once the pause is over.
        if (now - windyFailedAt < 60_000) { windyPending = center to spanKm; retryWindyLater(); return }
        windyAsked.removeAll { now - it.at >= 600_000 }
        // Windy answers at most 250 km out; a wider view only needs its middle covered.
        val reach = minOf(spanKm / 2, 250.0)
        if (windyAsked.any { it.center.distanceTo(center) / 1000 + reach <= it.km && reach >= it.minReach }) return
        if (windyFetch != null) { windyPending = center to spanKm; return }
        // A margin around the view, so small pans ask nothing.
        val radius = (reach * 1.4).coerceIn(15.0, 250.0).toInt()
        windyFetch = scope.launch {
            val data = withContext(Dispatchers.IO) { get(LiveCams.windyNearbyUrl(center, radius), mapOf("x-windy-api-key" to WindyKey.VALUE)) }
            windyFetch = null
            val cams = data?.let { LiveCams.parseWindy(it) }
            if (cams != null) {
                val t = nowMillis()
                // A full answer (the 50 limit) may have left cameras out: zooming in asks again.
                windyAsked += Asked(center, radius.toDouble(), t, if (data != null && LiveCams.windyListed(data) >= 50) reach * 0.8 else 0.0)
                cams.forEach { windy[it.id] = it to t }
                bump()
            } else {
                windyFailedAt = nowMillis()
                // The view asked for meanwhile is tried again after the minute's pause, not dropped.
                if (windyPending != null) retryWindyLater()
                return@launch
            }
            windyPending?.let { (c, sp) -> windyPending = null; loadWindy(c, sp) }
        }
    }

    private var windyRetry: Job? = null

    /** One retry at the end of the pause, with the newest view asked for in it. */
    private fun retryWindyLater() {
        if (windyRetry != null) return
        val wait = (61_000 - (nowMillis() - windyFailedAt)).coerceAtLeast(1_000)
        windyRetry = scope.launch {
            delay(wait)
            windyRetry = null
            windyPending?.let { (c, sp) -> windyPending = null; loadWindy(c, sp) }
        }
    }

    /** The route last asked about, so reopening the same route asks Windy nothing new. */
    private var windyRouteKey: String? = null
    private var windyRouteFetch: Job? = null

    /** Every Windy webcam seen in the last while (their photo links are renewed when opened). */
    val webcams: List<LiveCam> get() = windy.values.map { it.first }

    /**
     * Before you go: ask Windy about the webcams along a route, a few circles spread along it,
     * once per route. Stretches already asked about in the last 10 minutes are skipped.
     */
    fun loadWindyRoute(key: String, line: List<LatLng>) {
        if (!WindyKey.present || line.size < 2 || key == windyRouteKey) return
        if (nowMillis() - windyFailedAt < 60_000) return
        windyRouteKey = key
        windyRouteFetch?.cancel()
        windyRouteFetch = scope.launch {
            val cum = Geo.cumulative(line)
            val queue = ArrayDeque(LiveCams.windyRouteAsks(line))
            // A full answer (Windy's 50 limit) is split into halves and asked again, up to this many asks in all.
            var budget = 16
            while (queue.isNotEmpty() && budget > 0) {
                val ask = queue.removeFirst()
                val radius = ask.radiusKm.toDouble()
                val now = nowMillis()
                windyAsked.removeAll { now - it.at >= 600_000 }
                when (val plan = LiveCams.windyPlan(ask, windyAsked.map { LiveCams.WindyAsked(it.center, it.km, it.minReach) }, line, cum)) {
                    LiveCams.WindyPlan.Skip -> continue
                    is LiveCams.WindyPlan.Closer -> { queue.addAll(plan.asks); continue }
                    LiveCams.WindyPlan.Fetch -> {}
                }
                budget--
                val data = withContext(Dispatchers.IO) { get(LiveCams.windyNearbyUrl(ask.center, ask.radiusKm), mapOf("x-windy-api-key" to WindyKey.VALUE)) }
                val cams = data?.let { LiveCams.parseWindy(it) }
                if (data == null || cams == null) {
                    // Asked again next time the route is shown, after the minute's pause.
                    windyFailedAt = nowMillis()
                    windyRouteKey = null
                    return@launch
                }
                val t = nowMillis()
                val full = LiveCams.windyListed(data) >= 50
                windyAsked += Asked(ask.center, radius, t, if (full) radius * 0.8 else 0.0)
                cams.forEach { windy[it.id] = it to t }
                if (full) LiveCams.windySplit(ask, line, cum)?.let { queue.addAll(it) }
                // Shown as each stretch arrives.
                bump()
            }
            // Out of asks with stretches still to look at: carry on the next time this route is shown.
            if (queue.isNotEmpty() && isActive) windyRouteKey = null
        }
    }

    /** The cameras to draw in a box, as the settings want them. */
    fun cams(south: Double, west: Double, north: Double, east: Double, road: Boolean, webcams: Boolean): List<LiveCam> {
        fun inside(p: LatLng) = p.lat in south..north && p.lng in west..east
        val out = ArrayList<LiveCam>()
        if (road) this.road.filterTo(out) { inside(it.location) }
        if (webcams) windy.values.map { it.first }.filterTo(out) { inside(it.location) }
        return out
    }

    fun cam(id: String): LiveCam? = road.firstOrNull { it.id == id } ?: windy[id]?.first

    /** A Windy webcam with a photo link that still works (they last about 15 minutes); road cameras as they are. */
    suspend fun current(cam: LiveCam): LiveCam {
        if (cam.source != LiveCam.Source.WINDY) return cam
        windy[cam.id]?.let { if (nowMillis() - it.second < 600_000) return it.first }
        val url = LiveCams.windyOneUrl(cam.id) ?: return cam
        val fresh = withContext(Dispatchers.IO) { get(url, mapOf("x-windy-api-key" to WindyKey.VALUE)) }
            ?.let { LiveCams.parseWindy(it)?.firstOrNull() } ?: return cam
        windy[cam.id] = fresh to nowMillis()
        return fresh
    }

    /** The photo, and when the camera took it (from the server's Last-Modified, when it says). */
    /** Cameras found switched off at their source, and when: left out of "Cameras on your route" for half an hour. */
    val off = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    fun isOff(id: String): Boolean = off[id]?.let { nowMillis() - it < 30 * 60_000 } ?: false

    suspend fun photo(cam: LiveCam): Pair<ImageBitmap, Long?>? = withContext(Dispatchers.IO) {
        val r = Http.getOrNull(cam.imageUrl, mapOf("User-Agent" to USER_AGENT, "Cache-Control" to "no-cache"), client)
            ?.takeIf { it.code == 200 } ?: return@withContext null
        val bmp = runCatching { r.body.decodeToImageBitmap() }.getOrNull()?.takeIf { it.width > 8 } ?: return@withContext null
        // The camera answered, but with its "unavailable" card or a black frame: it is switched off.
        if (isPlaceholder(bmp)) { off[cam.id] = nowMillis(); return@withContext null }
        off.remove(cam.id)
        val taken = r.headers["Last-Modified"]?.let { lm ->
            runCatching {
                DateTimeComponents.Formats.RFC_1123.parse(lm).toInstantUsingOffset().toEpochMilliseconds()
            }.getOrNull()
        } ?: cam.updatedAtMillis
        bmp to taken
    }

    /**
     * National Highways sends a "CAMERA UNAVAILABLE" card (white, with a red cross) instead of a
     * photo when a camera is off. That card is mostly pale with a red cross over a black camera; treat it as no photo.
     */
    private fun isPlaceholder(bmp: ImageBitmap): Boolean {
        // A 32 by 18 grid of single pixels across the photo.
        val one = IntArray(1)
        val px = IntArray(32 * 18) { i ->
            bmp.readPixels(one, ((i % 32) + 0.5f).times(bmp.width / 32f).toInt().coerceIn(0, bmp.width - 1),
                ((i / 32) + 0.5f).times(bmp.height / 18f).toInt().coerceIn(0, bmp.height - 1), 1, 1)
            one[0]
        }
        var light = 0; var red = 0; var black = 0
        for (c in px) {
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val lo = minOf(r, g, b); val hi = maxOf(r, g, b)
            if (lo > 195 && hi - lo < 45) light++
            if (r > 140 && g < 70 && b < 100) red++
            if (hi < 45) black++
        }
        // A pale card, a red cross and a black camera all at once: not a real road photo.
        val n = px.size
        // Or nothing but black: a camera that is on but sending no picture.
        return (light * 10 > n * 3 && red * 40 > n && black * 12 > n) || black * 100 >= n * 98
    }
}
