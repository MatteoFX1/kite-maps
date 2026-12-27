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
    val more = listOf(
        Triple("M27 J5 Eastleigh to Fair Oak", LatLng(50.9505, -1.3570), LatLng(50.9640, -1.2980)),
        Triple("M3 J9 Winnall to Alresford", LatLng(51.0640, -1.2960), LatLng(51.0880, -1.1630)),
        Triple("M25 J10 Cobham to Ripley", LatLng(51.3290, -0.4110), LatLng(51.2990, -0.4900)),
        Triple("M4 J11 Reading to Mortimer", LatLng(51.4220, -0.9900), LatLng(51.3750, -1.0650)),
        Triple("M1 J15 Northampton to Roade", LatLng(52.2080, -0.8950), LatLng(52.1600, -0.8930)),
        Triple("Leeds Armley gyratory to Kirkstall", LatLng(53.7970, -1.5700), LatLng(53.8150, -1.6020)),
        Triple("Birmingham Five Ways to Edgbaston", LatLng(52.4720, -1.9140), LatLng(52.4600, -1.9300)),
        Triple("Vauxhall Cross to Clapham", LatLng(51.4860, -0.1240), LatLng(51.4620, -0.1380)),
        Triple("Hanger Lane to Ealing", LatLng(51.5300, -0.2930), LatLng(51.5130, -0.3050)),
        Triple("Fareham to Titchfield (minis)", LatLng(50.8520, -1.1800), LatLng(50.8480, -1.2340)),
        Triple("Eastleigh to Bishopstoke (minis)", LatLng(50.9690, -1.3500), LatLng(50.9670, -1.3280)),
        Triple("Welwyn Garden City to Hatfield", LatLng(51.8000, -0.2000), LatLng(51.7630, -0.2250)),
        Triple("Stevenage to Knebworth", LatLng(51.9030, -0.2000), LatLng(51.8660, -0.1870)),
        Triple("Harlow to Old Harlow", LatLng(51.7700, 0.0950), LatLng(51.7820, 0.1300)),
        Triple("Basildon to Wickford", LatLng(51.5760, 0.4880), LatLng(51.6110, 0.5200)),
        Triple("Bracknell to Crowthorne", LatLng(51.4130, -0.7500), LatLng(51.3700, -0.7930)),
        Triple("Crawley to Three Bridges", LatLng(51.1100, -0.1870), LatLng(51.1170, -0.1620)),
        Triple("Peterborough to Orton", LatLng(52.5730, -0.2430), LatLng(52.5450, -0.2850)),
        Triple("Warrington to Birchwood", LatLng(53.3900, -2.5970), LatLng(53.4120, -2.5310)),
        Triple("Cumbernauld to Condorrat", LatLng(55.9460, -3.9900), LatLng(55.9330, -4.0300)),
        Triple("East Kilbride to Hairmyres", LatLng(55.7640, -4.1770), LatLng(55.7650, -4.2200)),
        Triple("Livingston to Dedridge", LatLng(55.8860, -3.5230), LatLng(55.8690, -3.5150)),
        Triple("Newport to Caerleon", LatLng(51.5880, -2.9980), LatLng(51.6100, -2.9560)),
        Triple("Exeter Countess Wear to Topsham", LatLng(50.6990, -3.4950), LatLng(50.6830, -3.4640)),
        Triple("Ringwood to St Leonards", LatLng(50.8460, -1.7870), LatLng(50.8250, -1.8420)),
        Triple("Norwich ring to Thorpe", LatLng(52.6350, 1.2700), LatLng(52.6280, 1.3300)),
        Triple("Ipswich Copdock to centre", LatLng(52.0310, 1.1170), LatLng(52.0570, 1.1480)),
        Triple("Lincoln to North Hykeham", LatLng(53.2300, -0.5400), LatLng(53.1900, -0.5800)),
        Triple("Hull to Hessle", LatLng(53.7450, -0.3350), LatLng(53.7230, -0.4320)),
        Triple("Plymouth Marsh Mills to Plympton", LatLng(50.3990, -4.0920), LatLng(50.3870, -4.0510)),
        Triple("Belfast to Dundonald", LatLng(54.5970, -5.9300), LatLng(54.5930, -5.8100)),
        Triple("Calais to Coquelles (right-hand)", LatLng(50.9480, 1.8560), LatLng(50.9310, 1.8070)),
    )
    // Big motorway junction roundabouts (Matteo, 2026-12-26: Stoneham, Redbridge).
    val mj = listOf(
        Triple("mj Matteo Redbridge M271 to A35 Totton", LatLng(50.9600, -1.4800), LatLng(50.9180, -1.4950)),
        Triple("mj M3 J11 to Winchester", LatLng(51.0010, -1.3600), LatLng(51.0400, -1.3200)),
        Triple("mj M27 J9 Whiteley", LatLng(50.8640, -1.1750), LatLng(50.8840, -1.2480)),
        Triple("mj M27 J7 Hedge End", LatLng(50.9300, -1.3400), LatLng(50.9100, -1.2950)),
        Triple("mj M40 J4 Handy Cross", LatLng(51.5950, -0.7800), LatLng(51.6280, -0.7500)),
        Triple("mj M25 J9 Leatherhead", LatLng(51.3200, -0.3700), LatLng(51.2950, -0.3300)),
        Triple("mj M4 J12 Theale", LatLng(51.4400, -1.1000), LatLng(51.4350, -1.0700)),
        Triple("mj M1 J24 Kegworth", LatLng(52.8300, -1.2800), LatLng(52.8340, -1.2780)),
        Triple("mj M62 J26 Chain Bar", LatLng(53.7480, -1.7500), LatLng(53.7600, -1.7300)),
        Triple("mj M5 J16 Almondsbury", LatLng(51.5600, -2.5900), LatLng(51.5500, -2.5700)),
        Triple("mj M6 J10 Walsall", LatLng(52.6000, -2.0300), LatLng(52.5900, -2.0050)),
        Triple("mj M3 J4 Frimley", LatLng(51.3200, -0.7300), LatLng(51.3100, -0.7400)),
        Triple("mj M27 J3 Nursling to Totton", LatLng(50.9500, -1.4300), LatLng(50.9300, -1.4700)),
        Triple("mj M60 J1 Stockport", LatLng(53.4120, -2.1700), LatLng(53.4060, -2.1550)),
        Triple("mj Stoneham from Eastleigh to M27 west", LatLng(50.9640, -1.3660), LatLng(50.9400, -1.4400)),
        Triple("mj Stoneham from M27 east to Southampton", LatLng(50.9560, -1.3200), LatLng(50.9300, -1.3850)),
    )
    if (filter == "mj") { for ((name, from, to) in mj) { runDrive(name, from, to); delay(1500) }; println("LANECHECKS $laneChecks wrong $laneWrong RULECHECKS $ruleChecks wrong $ruleWrong"); return }
    val list = if (filter == "more" || filter == "all") (if (filter == "all") drives + more + mj else more) else drives + more + mj
    for ((name, from, to) in list) {
        if (filter == "more" || filter == "all") { runDrive(name, from, to); delay(1500); continue }
        if (filter != null && !name.contains(filter)) continue
        runDrive(name, from, to)
        delay(1500)
    }
    println("LANECHECKS $laneChecks wrong $laneWrong RULECHECKS $ruleChecks wrong $ruleWrong")
}

var laneChecks = 0; var laneWrong = 0; var ruleChecks = 0; var ruleWrong = 0
suspend fun runDrive(name: String, from: LatLng, to: LatLng) {
        val res = Directions.routes(from, to, TravelMode.DRIVE)
        var r = res.routes.firstOrNull() ?: run { println("##### $name: NO ROUTE"); null } ?: return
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
            println("     picture=$src taken=${s?.let { it.taken + 1 }}/${s?.exits?.size}  drawnTurn=${s?.let { it.turn(it.taken).toInt() }}  osmRealTurn=${raw?.let { it.turn(it.taken).toInt() }} (osm exits ${raw?.exits?.size}, taken ${raw?.let { it.taken + 1 }})  lineOut=${out?.toInt()} ringPos=${Roundabouts.ringPosition(r.polyline, cum, m.alongMeters, Roundabouts.wayOff(r.maneuvers, i), left)?.let { (it - 180 + 360) % 360 }?.toInt()}")
            println("     routerLanes=${if (m.lanes.isEmpty()) "-" else m.lanes.joinToString("|") { (if (it.valid) "*" else "") + it.indications.joinToString("/") }}  hint=${m.laneHint ?: "-"}  osmEntry=${el?.first ?: "-"} arrows=${el?.second?.joinToString("|") ?: "-"}  valhallaLanes=${vEntry ?: "-"}  picLanes=${s?.entryLanes ?: "-"}")
            println("     SHOWN: ${lanesShown ?: "no lanes"}")
            s?.let { sh ->
                val inHd = if (m.alongMeters > 60) Geo.bearing(Geo.point(r.polyline, m.alongMeters - 60, cum), Geo.point(r.polyline, m.alongMeters - 5, cum)) else null
                val outHd = Roundabouts.wayOff(r.maneuvers, i)?.let { o -> if (o + 60 < cum.last()) Geo.bearing(Geo.point(r.polyline, o + 5, cum), Geo.point(r.polyline, o + 60, cum)) else null }
                val felt = Roundabouts.routeTurn(r.polyline, cum, m.alongMeters, Roundabouts.wayOff(r.maneuvers, i), m.location, r.maneuvers.getOrNull(i + 1)?.location)?.let { Geo.signedGap(0.0, it).toInt() }
                println("     SHAPE exits=${sh.exits.map { it.toInt() }} entriesOnly=${sh.entriesOnly.map { it.toInt() }} taken=${sh.taken} inAt=${sh.inAt.toInt()} feltTurn=$felt (in ${inHd?.toInt()} out ${outHd?.toInt()}) outBend=${sh.outBend?.toInt()} BEND=${sh.outBend?.let { kotlin.math.abs(it) > 40 }}")
                val dr = sh.forDrawing(); println("     DRAWN exits=${dr.exits.map { it.toInt() }} faint=${dr.entriesOnly.map { it.toInt() }} head=${sh.outHead?.toInt()} bend=${dr.outBend?.toInt()}")
                Roundabouts.wayOff(r.maneuvers, i)?.let { o ->
                    val pts = generateSequence(maxOf(0.0, m.alongMeters - 150)) { it + 8 }.takeWhile { it < minOf(cum.last(), o + 150) }
                        .map { Geo.point(r.polyline, it, cum) }.joinToString(" ") { "%.6f,%.6f".format(it.lat, it.lng) }
                    println("     GEO along=${m.alongMeters.toInt()} off=${o.toInt()} start=${maxOf(0.0, m.alongMeters - 150).toInt()} $pts")
                }
            }
            val arrows = el?.second
            // The truth for lanes: which way the route really goes (the line, not the picture).
            val feltT = Roundabouts.routeTurn(r.polyline, cum, m.alongMeters, Roundabouts.wayOff(r.maneuvers, i), m.location, r.maneuvers.getOrNull(i + 1)?.location)
                ?.let { val g = Geo.signedGap(0.0, it); (if (left) 180 + g else 180 - g).let { t -> if (t < 60 && (m.exit ?: 1) >= 2) t + 360 else t } }
            val shownAll = RoundaboutShape.lanesFor(m, left)
            if (arrows == null && feltT != null && shownAll != null && shownAll.size >= 2 && m.roundabout?.mini != true) {
                val n = shownAll.size
                val lit = shownAll.map { it.valid }.let { if (left) it else it.reversed() }
                val first = (m.exit ?: 0) == 1
                // Highway Code: left lane for left / 1st exit, right lane for right, left (or left two) straight on.
                val ok = when {
                    first && feltT <= 200 || feltT <= 120 -> lit[0] && !lit[n - 1]
                    feltT >= 240 -> lit[n - 1] && !lit[0]
                    feltT in 150.0..210.0 -> lit[0] && !lit[n - 1]
                    else -> true
                }
                ruleChecks++; if (!ok) ruleWrong++
                println("     RULECHECK ${if (ok) "ok" else "WRONG"} felt=${feltT.toInt()} exit=${m.exit} shown=${lit.joinToString("") { if (it) "*" else "." }}")
            }
            if (arrows != null && raw != null && (m.exit == null || raw.taken + 1 == m.exit)) {
                val t = feltT ?: raw.turn(raw.taken)
                val near = if (left) "left" else "right"; val far = if (left) "right" else "left"
                fun has(a: String, set: Set<String>) = a.split(";").any { it.trim() in set }
                val want = when {
                    raw.taken == 0 && t <= 200 -> setOf(near, "slight_$near", "sharp_$near")
                    t <= 135 -> setOf(near, "slight_$near", "sharp_$near")
                    t <= 225 -> setOf("through")
                    t <= 330 -> setOf(far, "slight_$far", "sharp_$far")
                    else -> setOf("reverse", far, "sharp_$far")
                }
                val expected = arrows.map { has(it, want) }
                val shown = RoundaboutShape.lanesFor(m, left)?.map { it.valid }
                if (expected.any { it } && expected.size == (shown?.size ?: expected.size)) {
                    laneChecks++
                    val ok = shown == expected || (shown == null && expected.all { it })
                    if (!ok) laneWrong++
                    println("     LANECHECK ${if (ok) "ok" else "WRONG"} arrows=${arrows.joinToString("|")} turn=${t.toInt()} expected=${expected.joinToString("") { if (it) "*" else "." }} shown=${shown?.joinToString("") { if (it) "*" else "." } ?: "none"}")
                }
            }
            if (raw != null && m.exit != null && raw.taken + 1 != m.exit) {
                println("     MISMATCH osm exits at " + raw.exits.indices.joinToString(" ") { "${raw.turn(it).toInt()}" } + "  only-in " + raw.entriesOnly.joinToString(" ") { "%.0f".format(it) } +
                    "\n     LINE " + (-40..200 step 10).joinToString(" ") { d -> Geo.point(r.polyline, m.alongMeters + d, cum).let { "%.6f,%.6f".format(it.lat, it.lng) } } +
                    "\n     next google step: " + (r.maneuvers.getOrNull(i + 1)?.let { "${it.type} '${it.instruction}' +${(it.alongMeters - m.alongMeters).toInt()} m" } ?: "-"))
            }
        }
}

fun rbLanes(m: Maneuver): String? {
    val l = RoundaboutShape.lanesFor(m, Geo.drivesOnLeft(m.location)) ?: (if (m.lanes.size > 1) m.lanes else null) ?: return null
    val from = if (m.roundabout == null && m.lanes.size > 1) "router" else if (m.roundabout?.entryArrows == null && m.lanes.size > 1) "router-arrows" else if (m.roundabout?.entryArrows != null) "osm-arrows" else if (m.laneHint != null) "google-hint" else "rule"
    return "[$from] " + l.joinToString(" ") { if (it.valid) "[*${it.indications.joinToString("/")}]" else "[${it.indications.joinToString("/")}]" }
}
