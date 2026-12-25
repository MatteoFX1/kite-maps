package app.kite.probe

import app.kite.core.*
import kotlinx.coroutines.delay

/** Scratch: every roundabout on a set of UK drives, what Kite shows and where each piece came from. */
suspend fun rbAudit(filter: String?) {
    val drives = (Junctions.set1 + Junctions.set2).filter { it.first.contains("oundabout") || it.first.contains("Redbridge") } + listOf(
        Triple("M271 into Redbridge, 1st exit A33", LatLng(50.9890, -1.4970), LatLng(50.9077, -1.4136)),
        Triple("Park Gate to Southampton Uni", LatLng(50.8705, -1.2690), LatLng(50.9346, -1.3966)),
        Triple("Fareham to Winchester", LatLng(50.8527, -1.1773), LatLng(51.0632, -1.3080)),
        Triple("Cardiff centre to Penarth", LatLng(51.4816, -3.1791), LatLng(51.4386, -3.1737)),
        Triple("Milton Keynes grid", LatLng(52.0400, -0.7600), LatLng(52.0200, -0.7100)),
        Triple("Telford town", LatLng(52.6800, -2.4500), LatLng(52.6900, -2.4900)),
        Triple("Northampton ring", LatLng(52.2350, -0.9000), LatLng(52.2100, -0.8600)),
        Triple("Swindon to Wroughton", LatLng(51.5560, -1.7800), LatLng(51.5230, -1.7960)),
    )
    for ((name, from, to) in drives) {
        if (filter != null && !name.contains(filter)) continue
        val res = Directions.routes(from, to, TravelMode.DRIVE)
        var r = res.routes.firstOrNull() ?: run { println("##### $name: NO ROUTE"); null } ?: continue
        val sketches = r.maneuvers.map { it.roundabout }
        Roundabouts.addMinis(r)?.let { r.maneuvers = it.maneuvers }
        val spots = r.maneuvers.filter { it.type == ManeuverType.ROUNDABOUT && !it.leavesRoundabout }.map { it.location }
        val data = if (spots.isEmpty()) null else Roundabouts.fetch(spots)
        val ways = data?.let { Roundabouts.parse(it) } ?: emptyList()
        val before = r.deep()
        Roundabouts.applyWays(r, ways, null)?.let { r = it }
        val vh = runCatching { Valhalla.speedLimits(r.polyline) }.getOrNull()
        vh?.entries?.let { e -> Roundabouts.withEntryLanes(r.maneuvers, e)?.let { r = r.copy(maneuvers = it) } }
        println("##### $name  (${r.source}, ${(r.distanceMeters / 1000).toInt()} km)")
        val cum = Geo.cumulative(r.polyline)
        for ((i, m) in r.maneuvers.withIndex()) {
            if (m.type != ManeuverType.ROUNDABOUT || m.leavesRoundabout) continue
            val left = Geo.drivesOnLeft(m.location)
            val s = m.roundabout
            val raw = Roundabouts.shape(ways, m.location, r.polyline, cum, m.alongMeters, left, m.exit)
            val leave = Roundabouts.leaving(ways, m.location, r.polyline, cum, m.alongMeters) ?: Roundabouts.wayOff(r.maneuvers, i)
            val out = Roundabouts.exitAngle(r.polyline, cum, m.alongMeters, leave)
            val src = when {
                s == null -> "none"
                s.mini -> "mini"
                s.complete -> "OSM"
                else -> "sketch"
            }
            val lanesShown = app.kite.probe.rbLanes(m)
            val vEntry = vh?.entries?.minByOrNull { it.at.distanceTo(m.location) }?.takeIf { it.at.distanceTo(m.location) < 40 }?.lanes
            val el = Roundabouts.entryLanes(ways, r.polyline, cum, m.alongMeters)
            println("  RB exit=${m.exit} '${m.instruction}' @%.5f,%.5f".format(m.location.lat, m.location.lng))
            println("     picture=$src taken=${s?.let { it.taken + 1 }}/${s?.exits?.size}  drawnTurn=${s?.let { it.turn(it.taken).toInt() }}  osmRealTurn=${raw?.let { it.turn(it.taken).toInt() }} (osm exits ${raw?.exits?.size}, taken ${raw?.let { it.taken + 1 }})  lineOut=${out?.toInt()}")
            println("     routerLanes=${if (m.lanes.isEmpty()) "-" else m.lanes.joinToString("|") { (if (it.valid) "*" else "") + it.indications.joinToString("/") }}  hint=${m.laneHint ?: "-"}  osmEntry=${el?.first ?: "-"} arrows=${el?.second?.joinToString("|") ?: "-"}  valhallaLanes=${vEntry ?: "-"}  picLanes=${s?.entryLanes ?: "-"}")
            println("     SHOWN: ${lanesShown ?: "no lanes"}")
        }
        delay(1500)
    }
}

fun rbLanes(m: Maneuver): String? {
    val l = RoundaboutShape.lanesFor(m, Geo.drivesOnLeft(m.location)) ?: (if (m.lanes.size > 1) m.lanes else null) ?: return null
    val from = if (m.roundabout == null && m.lanes.size > 1) "router" else if (m.roundabout?.entryArrows == null && m.lanes.size > 1) "router-arrows" else if (m.roundabout?.entryArrows != null) "osm-arrows" else if (m.laneHint != null) "google-hint" else "rule"
    return "[$from] " + l.joinToString(" ") { if (it.valid) "[*${it.indications.joinToString("/")}]" else "[${it.indications.joinToString("/")}]" }
}
