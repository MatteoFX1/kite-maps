package app.kite.probe

import app.kite.core.*
import kotlinx.coroutines.delay
import java.io.File

/**
 * A count of every camera Waze's map holds for a list of map pieces (one piece number a line):
 * `probe camcensus tiles.txt outdir`. Asks the way the app does, six at a time, and can be stopped and
 * started again: pieces already answered (done.txt) aren't asked for twice. CENSUS_MINUTES caps a run.
 * Used for the December 2026 check of every UK camera (the whole country is about 236,000 pieces, 4 hours).
 * Every row of the camera table is kept, whatever its kind, so what Kite leaves out can be looked at too.
 */
suspend fun camCensus(tilesFile: String, outDir: String) {
    val rows = WazeCameras.rows
    val all = File(tilesFile).readLines().mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
    val doneFile = File(outDir, "done.txt"); val camFile = File(outDir, "waze_rows.csv")
    val done = if (doneFile.exists()) doneFile.readLines().mapNotNull { it.substringBefore(',').toIntOrNull() }.toHashSet() else HashSet()
    val want = all.filter { it !in done }
    val minutes = System.getenv("CENSUS_MINUTES")?.toDoubleOrNull() ?: 5.0
    val until = System.currentTimeMillis() + (minutes * 60_000).toLong()
    println("CENSUS ${all.size} pieces, ${done.size} already answered, ${want.size} to ask, up to $minutes min")
    fun centre(id: Int) = LatLng(((id % rows) * 10_000 - 90_000_000) / 1e6 + 0.005, ((id / rows) * 10_000 - 180_000_000) / 1e6 + 0.005)
    var asked = 0; var answered = 0; var camRows = 0; var bytes = 0L; var fails = 0
    val start = System.currentTimeMillis()
    val doneOut = java.io.FileWriter(doneFile, true).buffered(); val camOut = java.io.FileWriter(camFile, true).buffered()
    for (batch in want.chunked(90)) {
        if (System.currentTimeMillis() > until) { println("CENSUS time is up"); break }
        var got: Map<Int, ByteArray>? = null
        for (attempt in 1..4) {
            got = runCatching { WazeLive.shared.mapTiles(batch, centre(batch[batch.size / 2])) }.getOrNull()
            if (got != null) break
            delay(attempt * 20_000L)
        }
        asked += batch.size
        if (got == null) {
            fails++
            println("CENSUS batch failed (status ${WazeLive.lastStatus?.code}); $fails so far")
            if (fails >= 12) { println("CENSUS giving up: Waze isn't answering"); break }
            delay(60_000)
            continue
        }
        for ((id, data) in got) {
            bytes += data.size
            val table = censusRows(data)
            // state: number of rows, or -1 when what came back wasn't a map piece
            doneOut.write("$id,${table?.size ?: -1}\n")
            answered++
            for (r in table ?: emptyList()) { camOut.write("$id,$r\n"); camRows++ }
        }
        doneOut.flush(); camOut.flush()
        if ((asked / 90) % 50 == 0) {
            val s = (System.currentTimeMillis() - start) / 1000.0
            println("CENSUS asked $asked answered $answered rows $camRows ${bytes / 1_000_000} MB in ${s.toInt()} s (${(answered / s).toInt()}/s)")
        }
    }
    doneOut.close(); camOut.close()
    val s = (System.currentTimeMillis() - start) / 1000.0
    println("CENSUS END asked $asked answered $answered rows $camRows ${bytes / 1_000_000} MB in ${s.toInt()} s; left ${want.size - answered}")
}

private fun u32(b: ByteArray, o: Int): Int =
    if (o >= 0 && o + 4 <= b.size) (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24) else 0

/** Every row of a piece's camera table as "lat,lng,kind,kmh,number,hex of the 16 bytes"; null when it isn't a map piece. */
internal fun censusRows(data: ByteArray): List<String>? {
    var at = 0
    while (at + 20 <= data.size && !(data[at].toInt() == 87 && data[at + 1].toInt() == 90 && data[at + 2].toInt() == 68 && data[at + 3].toInt() == 70)) at++
    if (at + 20 > data.size) return null
    val packed = u32(data, at + 12); val full = u32(data, at + 16)
    if (packed <= 6 || at + 20 + packed > data.size || full <= 0 || full > 8_000_000) return null
    val s = zlibInflate(data, at + 20, packed, full) ?: return null
    val n = u32(s, 0); val bits = u32(s, 4)
    if (n <= 26 || n >= 200 || bits !in 0..15 || 8 + n * 4 > s.size) return null
    val base = 8 + n * 4; val mask = (1 shl bits) - 1
    val start = (u32(s, 8 + 24 * 4) + mask) and mask.inv(); val end = u32(s, 8 + 25 * 4)
    if (end <= start || base + end > s.size) return emptyList()
    val b = s.copyOfRange(base + start, base + end)
    val out = mutableListOf<String>()
    var o = 0
    while (o + 16 <= b.size) {
        val lng = u32(b, o) / 1e6; val lat = u32(b, o + 4) / 1e6
        val kind = b[o + 10].toInt() and 0xFF; val kmh = b[o + 11].toInt() and 0xFF
        val number = (b[o + 12].toInt() and 0xFF) or ((b[o + 13].toInt() and 0xFF) shl 8)
        val hex = (0 until 16).joinToString("") { "%02x".format(b[o + it]) }
        out.add("%.6f,%.6f,$kind,$kmh,$number,$hex".format(lat, lng))
        o += 16
    }
    return out
}

/**
 * Drives past cameras the way the app would: `probe camdrive points.csv` (id,lat,lng,bearing or blank).
 * For each one a short real route is planned along its road, both ways, and Kite's own camera
 * search and placing run on it. Prints, per camera, whether a driver would have been warned.
 */
suspend fun camDrive(pointsFile: String) {
    WazeCameras.enabled = true
    WazeCameras.shared = WazeCameraStore(null)
    fun move(p: LatLng, bearing: Double, m: Double): LatLng {
        val b = Math.toRadians(bearing)
        return LatLng(p.lat + m * Math.cos(b) / 110_574, p.lng + m * Math.sin(b) / (111_320 * Math.cos(Math.toRadians(p.lat))))
    }
    var n = 0
    for (row in File(pointsFile).readLines()) {
        val f = row.split(","); if (f.size < 3) continue
        val id = f[0]; val cam = LatLng(f[1].toDoubleOrNull() ?: continue, f[2].toDoubleOrNull() ?: continue)
        val given = f.getOrNull(3)?.toDoubleOrNull()
        // A short drive along the camera's road: tried along its own bearing first, then round the compass.
        var best: List<LatLng>? = null
        for (b in listOfNotNull(given) + listOf(0.0, 90.0, 45.0, 135.0)) {
            val line = runCatching { GoogleClient.shared.directions(move(cam, b + 180, 700.0), move(cam, b, 700.0), TravelMode.DRIVE) }.getOrNull()?.firstOrNull()?.polyline
            delay(400)
            if (line == null || line.size < 2) continue
            val cum = Geo.cumulative(line)
            if (cum.last() > 4000) continue
            if (Geo.project(cam, line, cum).offset <= 25) { best = line; break }
        }
        if (best == null) { println("DRIVE $id NOROUTE"); continue }
        val out = StringBuilder("DRIVE $id")
        for (line in listOf(best, best.reversed())) {
            val cum = Geo.cumulative(line)
            var found: Overpass.AlongRoute? = null
            for (attempt in 1..3) { found = runCatching { Overpass.alongRoute(line, true, false, false) }.getOrNull(); if (found != null) break; delay(8000) }
            if (found == null) { out.append(" NOANSWER"); continue }
            val near = found.cameras.filter { it.location.distanceTo(cam) <= 60 }
            val placed = CameraAlerts.project(found.cameras, line).filter { it.camera.location.distanceTo(cam) <= 60 }
            val loud = placed.filter { !it.camera.quiet }
            val state = when { loud.isNotEmpty() -> "WARN"; placed.isNotEmpty() -> "QUIET"; near.isNotEmpty() -> "DROPPED"; else -> "MISSING" }
            val off = (placed.firstOrNull()?.camera ?: near.firstOrNull())?.let { Geo.project(it.location, line, cum).offset }
            out.append(" $state(${found.cameras.size} on route, off ${off?.toInt() ?: "-"} m, ${if ((placed.firstOrNull()?.camera ?: near.firstOrNull())?.let { WazeCameras.isWaze(it) } == true) "waze" else "osm"})")
            delay(1200)
        }
        println(out)
        n++
    }
    println("DRIVE END $n driven")
}
