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
    // 2026-12-28 overnight: Wales, Scotland, the North, Ireland and abroad (right-hand traffic too).
    val wide = listOf(
        Triple("w Swansea to Port Talbot", LatLng(51.6210, -3.9430), LatLng(51.5920, -3.7800)),
        Triple("w Bridgend to Pencoed", LatLng(51.5050, -3.5770), LatLng(51.5250, -3.5000)),
        Triple("w Cwmbran to Pontypool", LatLng(51.6530, -3.0210), LatLng(51.7010, -3.0440)),
        Triple("w Wrexham to Mold", LatLng(53.0460, -2.9930), LatLng(53.1660, -3.1420)),
        Triple("w Llandudno Junction to Conwy", LatLng(53.2830, -3.8090), LatLng(53.2800, -3.8300)),
        Triple("w Carmarthen to Cross Hands", LatLng(51.8570, -4.3100), LatLng(51.8000, -4.0900)),
        Triple("w Newport M4 J24 to Langstone", LatLng(51.5780, -2.9500), LatLng(51.5960, -2.9100)),
        Triple("s Glenrothes roundabouts", LatLng(56.1950, -3.1750), LatLng(56.2100, -3.1300)),
        Triple("s Dunfermline to Rosyth", LatLng(56.0710, -3.4520), LatLng(56.0390, -3.4300)),
        Triple("s Inverness Raigmore to Culloden", LatLng(57.4800, -4.2000), LatLng(57.4880, -4.1100)),
        Triple("s Aberdeen AWPR Kingswells to Dyce", LatLng(57.1600, -2.2000), LatLng(57.2050, -2.1800)),
        Triple("s Perth Broxden to Scone", LatLng(56.3820, -3.4800), LatLng(56.4150, -3.4000)),
        Triple("s Stirling to Bannockburn", LatLng(56.1190, -3.9370), LatLng(56.0920, -3.9200)),
        Triple("s Irvine to Kilwinning", LatLng(55.6130, -4.6700), LatLng(55.6530, -4.7030)),
        Triple("s Dundee Kingsway", LatLng(56.4800, -3.0200), LatLng(56.4750, -2.9300)),
        Triple("n Washington to Sunderland", LatLng(54.9000, -1.5300), LatLng(54.9070, -1.4000)),
        Triple("n Middlesbrough to Stockton", LatLng(54.5700, -1.2350), LatLng(54.5650, -1.3200)),
        Triple("n York ring road A64 to A1237", LatLng(53.9450, -1.0300), LatLng(53.9900, -1.1300)),
        Triple("n Preston to Leyland", LatLng(53.7600, -2.7000), LatLng(53.6950, -2.6900)),
        Triple("n Carlisle M6 J43 to centre", LatLng(54.8950, -2.8800), LatLng(54.8920, -2.9300)),
        Triple("n Doncaster to Rossington", LatLng(53.5230, -1.1300), LatLng(53.4800, -1.0600)),
        Triple("n Kendal to Windermere", LatLng(54.3280, -2.7460), LatLng(54.3800, -2.9070)),
        Triple("e Colchester to Stanway", LatLng(51.8890, 0.9000), LatLng(51.8850, 0.8350)),
        Triple("e Cambridge to Milton", LatLng(52.2050, 0.1200), LatLng(52.2400, 0.1650)),
        Triple("e Chelmsford to Great Baddow", LatLng(51.7350, 0.4700), LatLng(51.7180, 0.5100)),
        Triple("sw Truro to Newquay", LatLng(50.2630, -5.0510), LatLng(50.4120, -5.0750)),
        Triple("sw Taunton M5 J25 to centre", LatLng(51.0130, -3.0750), LatLng(51.0150, -3.1030)),
        Triple("i Dublin M50 Red Cow to Tallaght", LatLng(53.3170, -6.3700), LatLng(53.2880, -6.3730)),
        Triple("i Galway to Oranmore", LatLng(53.2750, -9.0500), LatLng(53.2690, -8.9300)),
        Triple("ni Lisburn to Sprucefield", LatLng(54.5120, -6.0430), LatLng(54.4900, -6.0900)),
        Triple("fr Rennes rocade", LatLng(48.1170, -1.6800), LatLng(48.0900, -1.6200)),
        Triple("fr Caen to Herouville", LatLng(49.1830, -0.3700), LatLng(49.2050, -0.3300)),
        Triple("fr Tours to Joue", LatLng(47.3900, 0.6900), LatLng(47.3500, 0.6600)),
        Triple("fr Paris Etoile", LatLng(48.8690, 2.3080), LatLng(48.8780, 2.2850)),
        Triple("de Berlin Ernst-Reuter-Platz", LatLng(52.5130, 13.3150), LatLng(52.5160, 13.3400)),
        Triple("de Kassel to Baunatal", LatLng(51.3130, 9.4800), LatLng(51.2550, 9.4200)),
        Triple("nl Almere roundabouts", LatLng(52.3700, 5.2200), LatLng(52.3500, 5.1600)),
        Triple("nl Eindhoven to Veldhoven", LatLng(51.4400, 5.4700), LatLng(51.4200, 5.4050)),
        Triple("es Madrid Plaza de Castilla", LatLng(40.4660, -3.6890), LatLng(40.4800, -3.6880)),
        Triple("es Valencia to Paterna", LatLng(39.4750, -0.3800), LatLng(39.5020, -0.4400)),
        Triple("it Rome Piazza Venezia", LatLng(41.8950, 12.4830), LatLng(41.9000, 12.4700)),
        Triple("pt Lisbon Marques de Pombal", LatLng(38.7230, -9.1450), LatLng(38.7300, -9.1550)),
        Triple("tr Antalya airport to Lara", LatLng(36.9000, 30.8000), LatLng(36.8550, 30.8450)),
        Triple("tr Antalya Konyaalti to centre", LatLng(36.8700, 30.6400), LatLng(36.8900, 30.7000)),
        Triple("tr Antalya to Belek", LatLng(36.9000, 30.8200), LatLng(36.8600, 31.0550)),
        Triple("tr Side to Manavgat", LatLng(36.7700, 31.3900), LatLng(36.7870, 31.4430)),
        Triple("tr Alanya centre", LatLng(36.5500, 31.9800), LatLng(36.5430, 32.0300)),
        Triple("tr Istanbul Taksim to Besiktas", LatLng(41.0370, 28.9850), LatLng(41.0430, 29.0070)),
        Triple("tr Izmir Alsancak to Bornova", LatLng(38.4370, 27.1430), LatLng(38.4620, 27.2200)),
        Triple("tr Ankara Kizilay to Cankaya", LatLng(39.9200, 32.8540), LatLng(39.8900, 32.8600)),
        Triple("tr Bodrum to Gumbet", LatLng(37.0380, 27.4300), LatLng(37.0300, 27.4050)),
        Triple("tr Fethiye to Oludeniz", LatLng(36.6200, 29.1100), LatLng(36.5500, 29.1300)),
        Triple("us Carmel Indiana roundabouts", LatLng(39.9780, -86.1260), LatLng(39.9560, -86.1600)),
        Triple("us Clearwater Beach roundabout", LatLng(27.9660, -82.8000), LatLng(27.9780, -82.8270)),
    )
    if (filter == "wide" || filter?.startsWith("wide:") == true) {
        val only = filter.removePrefix("wide").removePrefix(":")
        for ((name, from, to) in wide) { if (only.isNotEmpty() && !name.startsWith(only)) continue; runDrive(name, from, to); delay(1500) }
        println("LANECHECKS $laneChecks wrong $laneWrong RULECHECKS $ruleChecks wrong $ruleWrong PICCHECKS $picChecks off $picOff"); return
    }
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

var picChecks = 0; var picOff = 0
var laneChecks = 0; var laneWrong = 0; var ruleChecks = 0; var ruleWrong = 0
suspend fun runDrive(name: String, from: LatLng, to: LatLng) {
        val res = Directions.routes(from, to, TravelMode.DRIVE)
        var r = res.routes.firstOrNull() ?: run { println("##### $name: NO ROUTE"); null } ?: return
        val sketches = r.maneuvers.map { it.roundabout }
        Roundabouts.addMinis(r)?.let { r.maneuvers = it.maneuvers }
        val spots = r.maneuvers.filter { it.type == ManeuverType.ROUNDABOUT && !it.leavesRoundabout }.map { it.location }
        // The container's map servers are flaky: ask up to three times so the audit sees what a phone would.
        var data = if (spots.isEmpty()) null else Roundabouts.fetch(spots)
        repeat(2) { if (spots.isNotEmpty() && (data == null || Roundabouts.parse(data!!).isEmpty())) { delay(4000); data = Roundabouts.fetch(spots) } }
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
                // Where the drawn arrow finally points (exit spot + bend) against the route's real turn (heading out minus heading in).
                if (felt != null && sh.taken in dr.exits.indices) {
                    val tip = dr.exits[sh.taken] + (dr.outBend ?: 0.0)
                    val err = Geo.angleGap(tip, felt.toDouble())
                    picChecks++; if (err > 60) picOff++
                    println("     PICCHECK ${if (err > 60) "OFF" else "ok"} tip=${tip.toInt()} felt=$felt err=${err.toInt()} src=$src")
                }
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
