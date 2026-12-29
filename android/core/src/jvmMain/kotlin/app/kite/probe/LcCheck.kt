package app.kite.probe
// Re-run 2026-12-29: the per-spot railway query.

import app.kite.core.*
import kotlinx.coroutines.delay

/**
 * GitHub #109 ("level crossings are marked as speed cameras"): what sits at railway level crossings
 * in Waze's camera table and in OpenStreetMap, region by region. `probe lccheck [region]`.
 * For each box: every Waze camera row (whatever its kind) and its distance to the nearest mapped
 * level crossing, what Kite itself makes of those rows, and OpenStreetMap's speed cameras by the crossings.
 */
private val lcRegions = linkedMapOf(
    "FR-Lille" to doubleArrayOf(50.50, 2.90, 50.75, 3.25),
    "FR-Rouen" to doubleArrayOf(49.30, 0.95, 49.55, 1.30),
    "FR-Rennes" to doubleArrayOf(48.00, -1.85, 48.25, -1.50),
    "FR-Alsace" to doubleArrayOf(48.45, 7.55, 48.70, 7.90),
    "FR-Lyon" to doubleArrayOf(45.65, 4.75, 45.90, 5.10),
    "FR-Toulouse" to doubleArrayOf(43.50, 1.30, 43.75, 1.65),
    "BE-Flanders" to doubleArrayOf(50.85, 4.25, 51.10, 4.60),
    "BE-Wallonia" to doubleArrayOf(50.40, 4.30, 50.65, 4.65),
    "NL-Utrecht" to doubleArrayOf(52.00, 5.00, 52.25, 5.35),
    "DE-Ruhr" to doubleArrayOf(51.35, 7.00, 51.60, 7.35),
    "UK-Hampshire" to doubleArrayOf(50.85, -1.50, 51.10, -1.15),
    "UK-Lincs" to doubleArrayOf(52.95, -0.60, 53.20, -0.25),
    "CH-Bern" to doubleArrayOf(46.85, 7.30, 47.10, 7.65),
    "IT-Milan" to doubleArrayOf(45.40, 9.05, 45.65, 9.40),
    "CA-Montreal" to doubleArrayOf(45.40, -73.80, 45.65, -73.45),
    // Round six Welsh speed camera sites (GoSafe) that Waze has as kind 3, in the December camera check.
    "W-Cardiff" to doubleArrayOf(51.49, -3.27, 51.53, -3.13),
    "W-Swansea" to doubleArrayOf(51.61, -3.98, 51.65, -3.94),
    "W-Llanelli" to doubleArrayOf(51.66, -4.16, 51.69, -4.12),
)

suspend fun lcCheck(only: String?) {
    WazeCameras.enabled = true
    WazeCameras.shared = WazeCameraStore(null)
    for ((name, b) in lcRegions) {
        if (only != null && !name.startsWith(only)) continue
        val (s, w, n, e) = listOf(b[0], b[1], b[2], b[3])
        val box = "(%.4f,%.4f,%.4f,%.4f)".format(s, w, n, e)
        var data: ByteArray? = null
        for (attempt in 1..3) {
            data = Overpass.query("[out:json][timeout:90];(node[\"railway\"=\"level_crossing\"]$box;node[\"highway\"=\"speed_camera\"]$box;" +
                "relation[\"enforcement\"]$box;node[\"railway\"=\"tram_level_crossing\"]$box;" +
                "way[\"railway\"~\"^(rail|tram|light_rail|narrow_gauge|preserved|subway|disused|abandoned|construction)$\"]$box;);out body geom 40000;")
            if (data != null) break
            delay(15_000)
        }
        if (data == null) { println("LC $name: Overpass didn't answer"); continue }
        val elements = Json.obj(data)?.get("elements").asMaps() ?: emptyList()
        val crossings = Overpass.parseLevelCrossings(data)
        val tramCrossings = elements.filter { it.tags()["railway"] == "tram_level_crossing" }.mapNotNull { e -> LatLng(e["lat"].num() ?: return@mapNotNull null, e["lon"].num() ?: return@mapNotNull null) }
        val rails = elements.filter { it["type"] == "way" && it.tags()["railway"] != null }.mapNotNull { w ->
            val g = (w["geometry"].asMaps() ?: return@mapNotNull null).mapNotNull { LatLng(it["lat"].num() ?: return@mapNotNull null, it["lon"].num() ?: return@mapNotNull null) }
            if (g.size >= 2) (w.tags()["railway"] ?: "") to g else null
        }
        fun nearestRail(p: LatLng): Pair<String, Double> = rails.map { it.first to Geo.project(p, it.second).offset }.minByOrNull { it.second } ?: ("-" to 1e9)
        fun nearestTram(p: LatLng): Double = tramCrossings.minOfOrNull { it.distanceTo(p) } ?: 1e9
        val osmCams = elements.filter { it.tags()["highway"] == "speed_camera" }
        val enforcement = elements.filter { it["type"] == "relation" }.groupBy { it.tags()["enforcement"] ?: "?" }.mapValues { it.value.size }
        fun nearestCrossing(p: LatLng): Double = crossings.minOfOrNull { it.distanceTo(p) } ?: 1e9
        // Waze's pieces for the whole box.
        val ids = WazeCameras.tileIds(s, w, n, e, most = 2000)
        val rows = mutableListOf<List<String>>()
        val kiteCams = mutableListOf<RoadCamera>()
        var answered = 0
        for (lot in ids.chunked(90)) {
            var got: Map<Int, ByteArray>? = null
            for (attempt in 1..4) {
                got = runCatching { WazeLive.shared.mapTiles(lot, LatLng((s + n) / 2, (w + e) / 2)) }.getOrNull()
                if (got != null) break
                delay(attempt * 15_000L)
            }
            for ((_, d) in got ?: emptyMap()) {
                answered++
                censusRows(d)?.forEach { rows.add(it.split(",")) }
                WazeCameras.parse(d)?.let { kiteCams += it }
            }
        }
        println("LC $name: ${crossings.size} level crossings, ${osmCams.size} OSM speed cameras, enforcement relations $enforcement, Waze pieces $answered/${ids.size}, Waze rows ${rows.size}")
        val byKind = rows.groupBy { it[2] }
        for ((kind, list) in byKind.toSortedMap()) {
            val d = list.map { nearestCrossing(LatLng(it[0].toDouble(), it[1].toDouble())) }
            println("LC $name kind $kind: ${list.size} rows, ${d.count { it < 25 }} within 25 m of a crossing, ${d.count { it < 50 }} within 50 m")
        }
        for (r in rows) {
            val p = LatLng(r[0].toDouble(), r[1].toDouble())
            val d = nearestCrossing(p)
            if (r[2] != "2" && r[2] != "4" || d < 50) {
                val (rk, rd) = nearestRail(p)
                println("LC $name ROW at ${r[0]},${r[1]} kind ${r[2]} kmh ${r[3]} hex ${r[5]} crossing ${d.toInt()} m tramcrossing ${nearestTram(p).toInt()} m rail $rk ${rd.toInt()} m")
            } else if (System.getenv("LC_ALL_ROWS") != null) println("LC $name ROW at ${r[0]},${r[1]} kind ${r[2]} kmh ${r[3]} hex ${r[5]} crossing ${d.toInt()} m")
        }
        // What Kite shows there: its own reading of the same rows.
        val merged = WazeCameras.merge(Overpass.parse(data) ?: emptyList(), kiteCams)
        val atCrossings = merged.filter { nearestCrossing(it.location) < 50 }
        println("LC $name KITE ${merged.size} cameras shown, ${atCrossings.size} within 50 m of a crossing: " +
            atCrossings.groupBy { "${if (WazeCameras.isWaze(it)) "waze" else "osm"}-${it.kind}${if (it.maxspeedKmh == null) "-nolimit" else ""}" }.mapValues { it.value.size })
        // After the fix (GitHub #109): the kind 3 markers on a railway are no longer cameras.
        val rail0 = System.currentTimeMillis()
        val dummies = kiteCams.filter { it.dummy }
        val asked = WazeRail.check(kiteCams)
        val kept = WazeRail.cameras(kiteCams)
        val gone = kiteCams.filter { it !in kept }
        val fixed = WazeCameras.merge(Overpass.parse(data) ?: emptyList(), kept)
        val fixedAt = fixed.filter { nearestCrossing(it.location) < 50 }
        println("LC $name FIXED kind3 ${dummies.size}: ${gone.size} dropped as railway crossings, ${dummies.size - gone.size} kept as cameras " +
            "(unknown ${dummies.count { WazeRail.onRail(it) == null }}), non-kind3 dropped ${gone.count { !it.dummy }}, asked $asked in ${System.currentTimeMillis() - rail0} ms; " +
            "shown ${merged.size} -> ${fixed.size}, within 50 m of a crossing ${atCrossings.size} -> ${fixedAt.size}: " +
            fixedAt.groupBy { "${if (WazeCameras.isWaze(it)) "waze" else "osm"}-${it.kind}${if (it.dummy) "-kind3" else ""}" }.mapValues { it.value.size })
        for (c in dummies.filter { it in kept }) println("LC $name KEPT kind3 at ${c.location.lat},${c.location.lng} crossing ${nearestCrossing(c.location).toInt()} m rail ${nearestRail(c.location).second.toInt()} m")
        for (c in osmCams) {
            val p = LatLng(c["lat"].num() ?: continue, c["lon"].num() ?: continue)
            val d = nearestCrossing(p)
            if (d < 50) println("LC $name OSM camera ${c["id"]} at ${p.lat},${p.lng} crossing ${d.toInt()} m tags ${c.tags()}")
        }
        // A sample of crossings with their own tags, to see how they're mapped there.
        val tagKeys = elements.filter { it.tags()["railway"] == "level_crossing" }.flatMap { it.tags().keys }.groupingBy { it }.eachCount()
        println("LC $name crossing tags: ${tagKeys.entries.sortedByDescending { it.value }.take(15).joinToString { "${it.key}=${it.value}" }}")
        delay(3000)
    }
    println("LC END")
}
