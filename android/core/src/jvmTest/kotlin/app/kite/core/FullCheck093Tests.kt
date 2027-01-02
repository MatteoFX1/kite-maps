package app.kite.core

import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.*

/** The problems the full check of 0.9.3 found (January 2027), each with the case that showed it. */
class FullCheck093Tests {
    private fun step(text: String, road: String? = null) = Maneuver(ManeuverType.STRAIGHT, text, LatLng(53.3, -4.6), 0.0, 10.0, road)
    private fun ferry(text: String, road: String? = null) = takesFerry(Route(TravelMode.DRIVE, listOf(LatLng(53.3, -4.6), LatLng(53.35, -6.2)),
        1000.0, 60.0, null, null, mutableListOf(step(text, road)), source = "google"))

    @Test fun roadsNamedAfterAFerry() {
        for (t in listOf("Turn left onto Ferry Road", "Turn left onto Queensferry Rd/A90", "Take the exit toward Ferrybridge/Pontefract",
            "Take the exit toward Woolwich ferry", "Take the slip road to Hull Ferry", "Continue onto Ferry Ln", "Take the 2nd exit onto Ferry Rd",
            "Take the ramp to Ferry", "Take the A554 to Seacombe Ferry", "At the roundabout, take the 1st exit onto Ferry Lane", "Take Ferry Rd to A90")) assertFalse(ferry(t), t)
        for (t in listOf("Take the Stena Line ferry to Dublin", "Take the Holyhead, UK - Dublin, IE ferry", "Take the ferry", "Take the Woolwich Ferry",
            "Take the Portsmouth - Fishbourne ferry", "Take the ferry to Calais")) assertTrue(ferry(t), t)
        assertTrue(ferry("Continue", "Holyhead, UK - Dublin, IE"))
    }

    // 20 km of town at 30 mph, then 40 km of motorway at 70 mph.
    private val north = (0..600).map { LatLng(51.0 + it * 100 / 111_195.0, -1.0) }
    private val town = 20_000 / 13.4112
    private val motorway = 40_000 / 31.2928
    private fun trip(pace: List<Pace>) = Route(TravelMode.DRIVE, north, 60_000.0, town + motorway, null, null, mutableListOf(), source = "google", pace = pace)

    @Test fun timeLeftKnowsSlowFromFast() {
        val t = RouteTracker(trip(Route.paceOf(listOf(20_000.0 to town, 40_000.0 to motorway), 60_000.0)))
        assertEquals(town + motorway, t.update(north[0]).remainingSeconds, 5.0)
        assertEquals(motorway + town / 2, t.update(north[100]).remainingSeconds, 8.0)
        assertEquals(motorway, t.update(north[200]).remainingSeconds, 8.0)
        assertEquals(motorway / 2, t.update(north[400]).remainingSeconds, 8.0)
        assertEquals(0.0, t.update(north[600]).remainingSeconds, 2.0)
        // Nothing known about the steps: by distance, as before.
        val plain = RouteTracker(trip(emptyList())).update(north[200])
        assertEquals((town + motorway) * 2 / 3, plain.remainingSeconds, 8.0)
    }

    @Test fun paceOnlyFromStepsThatMakeSense() {
        assertEquals(emptyList(), Route.paceOf(listOf(100.0 to 10.0, 100.0 to null), 200.0))
        assertEquals(emptyList(), Route.paceOf(listOf(100.0 to 10.0), 10_000.0))
        assertEquals(emptyList(), Route.paceOf(listOf(9_000.0 to 1.0, 1_000.0 to 100.0), 10_000.0))
        assertEquals(emptyList(), Route.paceOf(emptyList(), 0.0))
        val p = Route.paceOf(listOf(0.0 to 0.0, 100.0 to 10.0, 0.0 to 30.0, 300.0 to 10.0, 0.0 to null), 400.0)
        assertTrue(p.zipWithNext().all { (a, b) -> b.far >= a.far && b.time >= a.time })
        val r = trip(p)
        assertEquals(1.0, r.timeLeft(0.0), 1e-9); assertEquals(0.0, r.timeLeft(1.0), 1e-9)
        var last = 1.0
        for (i in 0..100) { val l = r.timeLeft(i / 100.0); assertTrue(l <= last + 1e-9 && l in -1e-9..1.000001); last = l }
    }

    @Test fun osrmAndGoogleGiveTheirStepTimes() {
        val poly = "_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI"
        val json = """{"routes":[{"geometry":"$poly","distance":1000,"duration":100,"legs":[{"steps":[
            {"distance":600,"duration":80,"maneuver":{"type":"depart"}},{"distance":400,"duration":20,"maneuver":{"type":"arrive"}}]}]}]}"""
        // The made-up line isn't 1000 m, so nothing is claimed about it.
        OSRM.parse(json.encodeToByteArray(), TravelMode.DRIVE).forEach { assertEquals(emptyList(), it.pace) }
        val g = mutableListOf<Maneuver>()
        DirectionsParser.collectSteps(Json.parse("""[[[0,"<step maneuver='TURN' meters='158'>Turn left</step>",[158,"0.1 mi",3],[37,"37 sec"]]],
            [[0,"",[27,"30 yd",3],[6,"6 sec"]]]]"""), g)
        assertEquals(listOf<Double?>(37.0, 6.0), g.map { it.seconds })
        // As Google sends the Torpoint and Fishbourne ferries (2 January 2027), and the car train, which isn't one.
        g.clear()
        DirectionsParser.collectSteps(Json.parse("""[[[0,"<step maneuver='FERRY' meters='640'>Take the <roadlist><road lang='en'>Torpoint - Devonport</road></roadlist> ferry</step>",[640,"0.4 mi",3],[600,"10 min"]]],
            [[0,"",[11000,"7 mi",3],[2700,"45 min"],null,null,null,[[2,["Take the "]],[2,["Fishbourne - Portsmouth",1]],[2,[" ferry"]]]],null,["x","dir-tt dir-tt-ferry"]],
            [[0,"",[11000,"7 mi",3],[2700,"45 min"]],null,["x","dir-tt dir-tt-ferry-train"]]]"""), g)
        assertEquals(listOf(true, true, false), g.map { it.ferry })
    }

    private fun walk(speed: Double, seconds: Int): Double {
        val m = DriveMeter(0, "Shop", 1)
        for (i in 0..seconds) m.fix(LatLng(50.9 + i * speed / 111_195.0, -1.4), i * 1000L, speed)
        return m.finish(seconds * 1000L, true)?.meters ?: 0.0
    }

    @Test fun walksAndQueuesAreCounted() {
        assertEquals(1680.0, walk(1.4, 1200), 20.0)
        assertEquals(1080.0, walk(1.8, 600), 20.0)
        assertEquals(1200.0, walk(1.0, 1200), 20.0)
    }

    @Test fun parkedDoesNotAddUp() {
        val m = DriveMeter(0, "Shop", 0)
        val r = kotlin.random.Random(4)
        for (i in 0..1800) m.fix(LatLng(50.9 + r.nextDouble(-3.0, 3.0) / 111_195.0, -1.4 + r.nextDouble(-3.0, 3.0) / 70_000.0), i * 1000L, 0.0)
        assertTrue(m.meters < 100, "${m.meters}")
    }

    @Test fun offlineHasTheNeighbours() {
        fun has(f: List<Double>, lat: Double, lng: Double) =
            OfflineMath.pieces(f[0], f[1], f[2], f[3]).any { lat in it[0]..it[2] && lng in it[1]..it[3] }
        val isles = listOf(49.5, -10.6, 59.0, 2.4)
        val uk = listOf(49.8, -8.3, 61.0, 2.0)
        for (f in listOf(isles, uk)) for ((name, p) in listOf("Dublin" to LatLng(53.349, -6.260), "Douglas" to LatLng(54.150, -4.480),
            "Calais" to LatLng(50.951, 1.858), "Cork" to LatLng(51.898, -8.20), "Letterkenny" to LatLng(54.95, -7.73), "London" to LatLng(51.5, -0.12),
            "Dieppe" to LatLng(49.922, 1.078), "Cherbourg" to LatLng(49.64, -1.62)).filter { (_, p) -> p.lat > f[0] && p.lng > f[1] && p.lng < f[3] })
            assertTrue(has(f, p.lat, p.lng), name)
        assertTrue(has(isles, 53.27, -9.05), "Galway")
        assertTrue(OfflineMath.pieces(51.3, -8.7, 54.0, -5.9).isNotEmpty())
        // No part fetched twice.
        val all = (OfflineMath.ukPieces + OfflineMath.neighbours).map { it.second }
        val extra = all.drop(OfflineMath.ukPieces.size)
        for (e in extra) for (o in all) if (e !== o) assertFalse(minOf(e[2], o[2]) - maxOf(e[0], o[0]) > 1e-9 && minOf(e[3], o[3]) - maxOf(e[1], o[1]) > 1e-9,
            "${e.toList()} and ${o.toList()}")
        // Only open sea: nothing, so Kite can say so rather than begin an empty download.
        assertEquals(0, OfflineMath.pieces(57.0, 0.5, 58.6, 2.1).size)
    }

    @Test fun oldHalfMadeDownloadsCanStillFinish() {
        val whole = listOf(49.8, -8.3, 61.0, 2.0)
        // 43 pieces before the neighbours were added: still the first 43, all of them Britain's, so an old
        // download's missing ones are found, and an update only has to add what comes after.
        val now = OfflineMath.pieces(whole[0], whole[1], whole[2], whole[3])
        assertTrue(now.size > 43)
        fun near(b: DoubleArray) = OfflineMath.neighbours.any { (_, p) -> b[0] >= p[0] && b[1] >= p[1] && b[2] <= p[2] && b[3] <= p[3] }
        assertTrue(now.take(43).none(::near)); assertTrue(now.drop(43).all(::near))
    }

    @Test fun congestionZoneToItsEdge() {
        for ((name, p) in listOf("Fitzroy Square" to LatLng(51.5233, -0.1403), "Bidborough Street" to LatLng(51.5278, -0.1270),
            "Tower west side" to LatLng(51.5090, -0.0790), "Grosvenor Square" to LatLng(51.5116, -0.1512), "Borough Market" to LatLng(51.5055, -0.0910),
            "Tate Modern" to LatLng(51.5076, -0.0994), "Trafalgar Square" to LatLng(51.5080, -0.1281))) assertTrue(RoadCharges.insideCongestionZone(p), name)
        // On the ring road itself, which is free.
        for ((name, p) in listOf("Marylebone Road" to LatLng(51.5226, -0.1540), "Euston Road" to LatLng(51.5273, -0.1310), "King's Cross" to LatLng(51.5303, -0.1225),
            "Old Street Roundabout" to LatLng(51.5257, -0.0875), "Tower Bridge" to LatLng(51.5055, -0.0754), "Elephant and Castle" to LatLng(51.4946, -0.1005),
            "Vauxhall Bridge" to LatLng(51.4875, -0.1265), "Park Lane" to LatLng(51.5085, -0.1560), "Marble Arch" to LatLng(51.5133, -0.1590),
            "Paddington" to LatLng(51.5154, -0.1755), "Camden" to LatLng(51.5390, -0.1426), "Shoreditch" to LatLng(51.5265, -0.0780)))
            assertFalse(RoadCharges.insideCongestionZone(p), name)
        // A straight road drawn only at its two ends still counts for what's between them.
        assertEquals(listOf("London Congestion Charge zone"), RoadCharges.on(listOf(LatLng(51.5400, -0.1281), LatLng(51.4800, -0.1281))).map { it.name })
    }

    private val pin = LatLng(51.5246, -0.1364)
    private fun box(id: Int, lat: Double, lng: Double, node: Int, tags: String, half: Double = 0.0002) =
        """{"type":"way","id":$id,"nodes":[$node,91,92,93,$node],"tags":{$tags},"geometry":[${listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1, -1 to -1)
            .joinToString(",") { (a, b) -> """{"lat":${lat + a * half},"lon":${lng + b * half}}""" }}]}"""
    private fun door(id: Int, lat: Double, lng: Double) = """{"type":"node","id":$id,"lat":$lat,"lon":$lng,"tags":{"entrance":"main"}}"""
    private fun entrance(vararg e: String) = ArrivalHelp.parseEntrance("""{"elements":[${e.joinToString(",")}]}""".encodeToByteArray(), pin, "University College Hospital")

    @Test fun mainEntranceIsThisPlacesOwn() {
        val near = door(1, 51.5251, -0.1364); val far = door(2, 51.5262, -0.1364)
        val hotel = box(10, 51.5253, -0.1364, 1, """"building":"yes","name":"Guild Hotel"""")
        // Only the neighbour's door: none, rather than the wrong one.
        assertNull(entrance(near, hotel))
        // The hospital's own, further off, beats the neighbour's.
        val own = box(11, 51.5264, -0.1364, 2, """"building":"hospital","name":"University College Hospital"""")
        assertEquals(51.5262, entrance(near, far, hotel, own)!!.lat, 1e-9)
        // The building the pin is in, whatever it's called.
        val around = box(12, 51.5246, -0.1364, 2, """"building":"yes"""", half = 0.0017)
        assertEquals(51.5262, entrance(near, far, hotel, around)!!.lat, 1e-9)
        // Nothing says whose: only close by.
        assertEquals(51.5251, entrance(near)!!.lat, 1e-9)
        assertNull(entrance(far))
        // "Main Building" could be the hospital's.
        assertNotNull(entrance(near, box(13, 51.5253, -0.1364, 1, """"building":"yes","name":"Main Building"""")))
        assertEquals(true, ArrivalHelp.sameName("University College Hospital", "University College Hospital Elizabeth Garrett Anderson Wing"))
        assertEquals(false, ArrivalHelp.sameName("University College Hospital", "Lewis Building"))
        for ((p, b) in listOf("St Thomas' Hospital" to "St John's House", "St Mary's Hospital" to "St Mary's Church", "Guy's Hospital" to "King's Court",
            "Royal London Hospital" to "London Hotel", "London Bridge Station" to "London Bridge Hospital", "Victoria and Albert Museum" to "Victoria House"))
            assertNotEquals(true, ArrivalHelp.sameName(p, b), "$p / $b")
        assertNull(ArrivalHelp.sameName("University College Hospital", "College"))
        assertEquals(true, ArrivalHelp.sameName("St Thomas' Hospital", "St Thomas\u2019 Hospital North Wing"))
    }

    @Test fun goneDeparturesLeaveTheBoard() {
        fun d(t: Long) = Transitous.Departure("7", "BUS", null, null, "Town", t, null)
        val b = Transitous.Board("Stop", listOf(d(0), d(500_000), d(1_000_000)))
        assertEquals(listOf(500_000L, 1_000_000L), b.left(520_000).map { it.time })
        assertEquals(emptyList(), b.left(2_000_000))
    }

    @Test fun everyRoundaboutOfALongDriveIsAskedFor() {
        // 600 km with a point every 45 m: four times what one question takes.
        val line = (0..13_333).map { LatLng(50.0 + it * 45 / 111_195.0, -1.0) }
        val steps = (1..130).map { Maneuver(ManeuverType.ROUNDABOUT, "r", line[it * 100], it * 4500.0, 0.0) }.toMutableList()
        val r = Route(TravelMode.DRIVE, line, 600_000.0, 30_000.0, null, null, steps, source = "google")
        val parts = Roundabouts.miniParts(r)
        assertTrue(parts.size in 4..10, "${parts.size}")
        assertEquals(line.first(), parts.first().first()); assertEquals(line.last(), parts.last().last())
        assertTrue(parts.zipWithNext().all { (a, b) -> a.last() == b.first() })
        assertTrue(parts.all { it.size in 2..3000 })
        assertEquals(steps.map { it.location }, Roundabouts.spots(r).chunked(Roundabouts.SPOTS).flatten())
        assertEquals(emptyList(), Roundabouts.miniParts(r.copy(mode = TravelMode.WALK)))
    }

    private fun square(a: Double, b: Double, c: Double, d: Double) =
        listOf(a to c, b to c, b to d, a to d, a to c).joinToString(",", "[", "]") { (la, lo) -> """{"lat":$la,"lon":$lo}""" }

    @Test fun holeInAZoneIsOutside() {
        val z = EuroZones.parse("""{"elements":[{"type":"relation","id":5,"tags":{"boundary":"low_emission_zone","name":"Ring"},"members":[
            {"type":"way","role":"outer","geometry":${square(48.0, 48.3, 11.0, 11.3)}},{"type":"way","role":"inner","geometry":${square(48.1, 48.2, 11.1, 11.2)}}]}]}""".encodeToByteArray()).single()
        assertTrue(z.contains(LatLng(48.05, 11.05)))
        assertFalse(z.contains(LatLng(48.15, 11.15)))
        // Along the gap's edge is the free road round it.
        assertFalse(z.contains(LatLng(48.0999, 11.15)))
        assertTrue(z.contains(LatLng(48.09, 11.15)))
        assertFalse(z.contains(LatLng(48.4, 11.15)))
    }

    @Test fun zonesCheckedToTheEndOfAVeryLongDrive() = runBlocking {
        EuroZones.reset()
        try {
            // Calais to beyond Istanbul, about 2,800 km.
            val line = (0..2800).map { LatLng(50.0 - it * 0.003, 2.5 + it * 0.0135) }
            val total = Overpass.pieces(line, 40_000.0).size
            assertTrue(total > 60, "$total")
            val last = line.last()
            val zone = """{"elements":[{"type":"way","id":7,"tags":{"boundary":"low_emission_zone","name":"Far"},"geometry":${square(last.lat - 0.05, last.lat + 0.05, last.lng - 0.05, last.lng + 0.05)}}]}"""
            val empty = """{"elements":[]}"""
            var whole = false
            var asked = 0
            // The server answers for the first 30 only, then goes quiet.
            val first = EuroZones.load(line, listOf("FR", "TR"), complete = { whole = it }) { q -> synchronized(this) { asked++; asked <= 30 }.let { if (it) empty.encodeToByteArray() else null } }
            assertEquals(emptyList(), first); assertFalse(whole)
            // The next try asks only for the rest, and finds the zone at the far end.
            asked = 0
            val end = fmt("is_in(%.5f,%.5f)->.ib", last.lat, last.lng)
            val then = EuroZones.load(line, listOf("FR", "TR"), complete = { whole = it }) { q -> synchronized(this) { asked++ }; (if (end in q) zone else empty).encodeToByteArray() }
            assertTrue(whole); assertEquals(total - 30, asked)
            if (then!!.isNotEmpty()) assertEquals("Far", then.single().name)
            // And the third has nothing left to ask.
            asked = 0
            assertNotNull(EuroZones.load(line, listOf("FR", "TR"), complete = { whole = it }) { asked++; null })
            assertEquals(0, asked); assertTrue(whole)
            // Nothing at all answered: not "no zones".
            EuroZones.reset()
            assertNull(EuroZones.load(line, listOf("FR", "TR"), complete = { whole = it }) { null }); assertFalse(whole)
        } finally { EuroZones.reset() }
    }

    @Test fun aServerMissingItsRoadsIsntBelieved() = runBlocking {
        val none = """{"elements":[]}""".encodeToByteArray()
        val lights = """{"elements":[{"type":"node","id":1}]}""".encodeToByteArray()
        val roads = """{"elements":[{"type":"way","id":2}]}""".encodeToByteArray()
        suspend fun servers(sure: Boolean, vararg a: ByteArray) = Overpass.believed(sure) { valid -> a.firstOrNull { valid(it) } }
        assertSame(roads, servers(true, none, roads))
        assertSame(roads, servers(true, lights, roads))
        assertSame(lights, servers(true, lights))
        assertNull(servers(true, none))
        // Two that agree are believed (a road with nothing mapped), and a short stretch needs no proof.
        assertSame(none, servers(true, none, none, roads))
        assertSame(none, servers(false, none, roads))
    }

    @Test fun germanLocationWording() {
        val was = I18n.lang
        try {
            I18n.lang = "de"
            assertEquals("Kite braucht ihn, um zu zeigen, wo du bist, und dich zu führen.", I18n.tr("Kite needs it to show where you are and to guide you."))
            for (l in listOf("de", "es", "fr", "it", "pt")) {
                I18n.lang = l
                for (t in listOf("There's only sea here. Move the map over some land.", "Couldn't load departures. Trying again soon."))
                    assertNotEquals(t, I18n.tr(t), l)
                assertTrue("14:05" in I18n.tr("These times may have changed: not updated since 14:05."), l)
                assertFalse("These" in I18n.tr("These times may have changed: not updated since 14:05."), l)
            }
        } finally { I18n.lang = was }
    }
}
