package app.kite.core

import kotlin.test.*

/** The 2026-12-31 bug hunt (part of 0.9.3): links, folder names, cameras and average speed checks. */
class BugHunt093LinkTests {
    @Test fun kiteShareLinkOpensThatPlace() {
        val p = Place("g:1", "Tesco Express", LatLng(53.4808, -2.2426), "google").apply { placeId = "ChIJ2_UmUkxNekgRqmv-BDgUvtk" }
        val t = MapLinks.parse(MapLinks.link(p.shareUrl)!!)
        assertEquals(MapLinks.Target.Spot(LatLng(53.4808, -2.2426), "Tesco Express"), t)
    }
    @Test fun geoAmpersand() {
        assertEquals("Fish & Chips", (MapLinks.parse(Link("geo:0,0?q=Fish%20%26%20Chips")) as? MapLinks.Target.Search)?.text)
    }
    @Test fun geoLabelAmpersand() {
        assertEquals(MapLinks.Target.Spot(LatLng(51.5, -0.1), "M&S"), MapLinks.parse(Link("geo:0,0?q=51.5,-0.1(M%26S)")))
    }
    @Test fun geoAltitude() { assertEquals(MapLinks.Target.Spot(LatLng(51.5, -0.1), null), MapLinks.parse(Link("geo:51.5,-0.1,30"))) }
    @Test fun googlePlusCode() {
        assertEquals("GV4C+CV London", (MapLinks.parse(Link("https://www.google.com/maps/search/?api=1&query=GV4C%2BCV%20London")) as? MapLinks.Target.Search)?.text)
        assertEquals("GV4C+CV London", (MapLinks.parse(Link("https://www.google.com/maps/search/GV4C%2BCV+London")) as? MapLinks.Target.Search)?.text)
    }
    @Test fun googlePlusIsSpace() {
        assertEquals("Big Ben", (MapLinks.parse(Link("https://www.google.com/maps/search/?api=1&query=Big+Ben")) as? MapLinks.Target.Search)?.text)
        assertEquals("Big Ben", (MapLinks.parse(Link("https://www.google.com/maps/place/Big+Ben/@51.5007,-0.1246,17z")) as? MapLinks.Target.Spot)?.name)
    }
    @Test fun applePlus() {
        assertEquals("Mexican Restaurant", (MapLinks.parse(Link("https://maps.apple.com/?q=Mexican+Restaurant&sll=50.894967,4.341626")) as? MapLinks.Target.Search)?.text)
        assertEquals("Fish + Chips", (MapLinks.parse(Link("https://maps.apple.com/?ll=51.5,-0.1&q=Fish+%2B+Chips")) as? MapLinks.Target.Spot)?.name)
    }
    @Test fun wazePlus() {
        assertEquals("66 Acacia Avenue", (MapLinks.parse(Link("https://waze.com/ul?q=66+Acacia+Avenue")) as? MapLinks.Target.Search)?.text)
    }
    @Test fun appleShort() { assertNotNull(MapLinks.link("see https://maps.apple/p/AbCdEf")) }
    @Test fun decimalComma() {
        assertEquals(LatLng(51.5072, -0.1276), MapLinks.coordinates("51,5072 -0,1276"))
        assertEquals(LatLng(51.5072, -0.1276), MapLinks.coordinates("51,5072; -0,1276"))
        assertEquals(LatLng(51.5, -0.12), MapLinks.coordinates("51.5, -0.12"))
        assertNull(MapLinks.coordinates("M27 5"))
    }
    @Test fun locPrefix() { assertEquals(MapLinks.Target.Spot(LatLng(51.5, -0.1), null), MapLinks.parse(Link("https://maps.google.com/?q=loc:51.5,-0.1"))) }
}

class BugHunt093FolderTests {
    @Test fun nameNeverCutThroughAnEmoji() {
        val n = SavedFolders.cleanName("a".repeat(29) + "🍕")
        assertFalse(n.last().isHighSurrogate())
        assertEquals("a".repeat(29), n)
        assertEquals("a".repeat(28) + "🍕", SavedFolders.cleanName("a".repeat(28) + "🍕🍕"))
        assertEquals("Food", SavedFolders.cleanName("  Food  "))
    }
}

class BugHunt093CameraTests {
    // A straight road heading east, ~5 km (drives on the left).
    private val line = (0..50).map { LatLng(51.0, -1.4 + it * 0.0014) }

    @Test fun officialAverageEndKeptWhenNextToAnotherCamera() {
        val osm = RoadCamera(101, RoadCamera.Kind.SPEED, LatLng(51.0, -1.4 + 0.0014 * 5))
        val a = RoadCamera(-8_000_000_000_000L, RoadCamera.Kind.SPEED, LatLng(51.0, -1.4 + 0.0014 * 5 + 0.0002), average = true)
        val b = RoadCamera(-8_000_000_000_001L, RoadCamera.Kind.SPEED, LatLng(51.0, -1.4 + 0.0014 * 40), average = true)
        val zones = CameraAlerts.averageZones(CameraAlerts.project(WazeCameras.merge(listOf(osm), listOf(a, b)), line))
        assertEquals(1, zones.size)
    }

    @Test fun wazeCameraOnOurCarriagewayKeptBesideOsmOtherWay() {
        // OSM maps only the westbound camera, on the far (south) carriageway; Waze has ours on the north one.
        val osmOther = RoadCamera(202, RoadCamera.Kind.SPEED, LatLng(51.0 - 0.00015, -1.4 + 0.0014 * 20), directions = listOf(270.0))
        val wazeOurs = RoadCamera(-(1L * 100_000 + 5), RoadCamera.Kind.SPEED, LatLng(51.0 + 0.00015, -1.4 + 0.0014 * 20 + 0.0003), maxspeedKmh = 80.0)
        val placed = CameraAlerts.project(WazeCameras.merge(listOf(osmOther), listOf(wazeOurs)), line)
        assertTrue(placed.any { !it.camera.quiet })
    }

    @Test fun wazeDoubleOfSameSideCameraStillMerged() {
        // OSM's eastbound camera and Waze's, 15 m apart on the same carriageway: one camera.
        val osm = RoadCamera(203, RoadCamera.Kind.SPEED, LatLng(51.0 + 0.0001, -1.4 + 0.0014 * 20), directions = listOf(90.0))
        val waze = RoadCamera(-(1L * 100_000 + 6), RoadCamera.Kind.SPEED, LatLng(51.0 + 0.0001, -1.4 + 0.0014 * 20 + 0.0002), maxspeedKmh = 80.0)
        assertEquals(1, WazeCameras.merge(listOf(osm), listOf(waze)).size)
    }

    @Test fun noZoneForARouteThatOnlyPassesUnderTheCheck() {
        val motorway = (0..100).map { LatLng(51.0 + it * 0.001, -1.40) }
        val geom = motorway.joinToString(",") { "{\"lat\":${it.lat},\"lon\":${it.lng}}" }
        val json = """{"elements":[{"type":"relation","id":1,"tags":{"enforcement":"average_speed","maxspeed":"50 mph"},
            "members":[{"type":"way","ref":5,"role":"","geometry":[$geom]}]}]}"""
        val under = listOf(LatLng(51.02, -1.43), LatLng(51.02, -1.37), LatLng(51.05, -1.37), LatLng(51.05, -1.43))
        assertTrue(Overpass.averageZones(json.encodeToByteArray(), under).isEmpty())
        // Driving along it still finds the check.
        val along = listOf(LatLng(50.99, -1.40)) + motorway + listOf(LatLng(51.11, -1.40))
        assertEquals(1, Overpass.averageZones(json.encodeToByteArray(), along).size)
    }
}

/** From the second try-to-break round on these fixes. */
class BugHunt093SecondRoundTests {
    private fun rel(members: String) = """{"elements":[{"type":"relation","id":1,"tags":{"enforcement":"average_speed","maxspeed":"50 mph"},"members":[$members]}]}""".encodeToByteArray()
    private val road = (0..120).map { LatLng(51.0 + it * 0.001, -1.40) }

    @Test fun checkMappedByItsTwoCamerasOnly() {
        val json = rel("""{"type":"node","ref":1,"role":"device","lat":51.01,"lon":-1.40},{"type":"node","ref":2,"role":"device","lat":51.082,"lon":-1.40}""")
        assertEquals(1, Overpass.averageZones(json, road).size)
    }

    @Test fun checkRoadWithFewPoints() {
        val geom = listOf(51.01, 51.046, 51.082).joinToString(",") { "{\"lat\":$it,\"lon\":-1.40}" }
        assertEquals(1, Overpass.averageZones(rel("""{"type":"way","ref":5,"role":"","geometry":[$geom]}"""), road).size)
    }

    @Test fun flagNotCutInHalf() {
        assertEquals("a".repeat(27), SavedFolders.cleanName("a".repeat(27) + "\uD83C\uDDEC\uD83C\uDDE7"))
        assertEquals("a".repeat(26) + "\uD83C\uDDEC\uD83C\uDDE7", SavedFolders.cleanName("a".repeat(26) + "\uD83C\uDDEC\uD83C\uDDE7xyz"))
    }

    @Test fun sameCameraOnTheVergeIsOneCamera() {
        val line = (0..50).map { LatLng(51.0, -1.4 + it * 0.0014) }
        val osm = RoadCamera(204, RoadCamera.Kind.SPEED, LatLng(51.0 + 0.0001, -1.4 + 0.0014 * 20), directions = listOf(90.0))
        // 15 m to the right of it (the central reservation), same camera.
        val waze = RoadCamera(-(1L * 100_000 + 7), RoadCamera.Kind.SPEED, LatLng(51.0 + 0.0001 - 0.000135, -1.4 + 0.0014 * 20), maxspeedKmh = 80.0)
        assertEquals(1, WazeCameras.merge(listOf(osm), listOf(waze)).size)
        assertTrue(line.isNotEmpty())
    }
}

/** From the last review before the fixes went into 0.9.3. */
class BugHunt093LastReviewTests {
    private fun rel(members: String) = """{"elements":[{"type":"relation","id":1,"tags":{"enforcement":"average_speed","maxspeed":"50 mph"},"members":[$members]}]}""".encodeToByteArray()
    private fun way(pts: List<LatLng>) = """{"type":"way","ref":5,"role":"","geometry":[${pts.joinToString(",") { "{\"lat\":${it.lat},\"lon\":${it.lng}}" }}]}"""
    private fun at(kmNorth: Double, kmEast: Double) = LatLng(51.0 + kmNorth / 110.54, -1.4 + kmEast / (111.32 * 0.62932))
    private fun along(pin: LatLng, line: List<LatLng>, traveled: Double) = StopPoint.along(pin, line, Geo.cumulative(line), traveled)

    @Test fun crossingTheCheckThenJoiningItKeepsTheRealStretch() {
        // The check runs north for 12 km; the route goes under it, loops round and joins it further on.
        val check = (0..24).map { at(it * 0.5, 0.0) }
        for (km in listOf(1.0, 3.0, 5.0)) {
            val route = listOf(at(1.0, -1.0), at(1.0, 0.7), at(2.0, 0.7), at(2.0, 0.0), at(2.0 + km, 0.0), at(2.0 + km, -2.0))
            val z = Overpass.averageZones(rel(way(check)), route)
            assertEquals(1, z.size, "followed for $km km")
            assertTrue(z[0].endMeters - z[0].startMeters in km * 1000 - 250..km * 1000 + 250, "$z")
        }
    }

    @Test fun bothEndsMappedButOnlyPartOfTheRoad() {
        val route = listOf(at(0.0, 0.0), at(12.0, 0.0))
        val ends = listOf(0.5, 11.5).joinToString(",") { """{"type":"node","ref":1,"role":"device","lat":${at(it, 0.0).lat},"lon":-1.4}""" }
        val z = Overpass.averageZones(rel(ends + "," + way(listOf(at(5.0, 0.0), at(5.8, 0.0)))), route)
        assertEquals(1, z.size)
        assertTrue(z[0].endMeters - z[0].startMeters > 10_500, "$z")
    }

    @Test fun wazeCameraAcrossTheRoadChecksTheOtherWay() {
        val line = (0..50).map { LatLng(51.0, -1.4 + it * 0.0014) }
        val ours = RoadCamera(205, RoadCamera.Kind.SPEED, LatLng(51.00005, -1.4 + 0.0014 * 20), directions = listOf(90.0))
        val theirs = RoadCamera(-(1L * 100_000 + 8), RoadCamera.Kind.SPEED, LatLng(51.00005 - 0.00026, -1.4 + 0.0014 * 20), maxspeedKmh = 80.0)
        val merged = WazeCameras.merge(listOf(ours), listOf(theirs))
        assertEquals(listOf(205L), CameraAlerts.project(merged, line).filter { !it.camera.quiet }.map { it.camera.id })
        assertEquals(listOf(theirs.id), CameraAlerts.project(merged, line.reversed()).filter { !it.camera.quiet }.map { it.camera.id })
    }

    @Test fun laterStopBesideARoadAlreadyDrivenIsStillAhead() {
        // Out 5 km past the petrol station at 1 km, and back to it.
        val line = listOf(at(0.0, 0.0), at(1.0, 0.0), at(5.0, 0.0), at(5.0, 0.1), at(1.0, 0.1), at(0.0, 0.1))
        assertTrue(along(at(1.0, 0.05), line, 5050.0)!! > 9000)
    }

    @Test fun bigSiteReachedAtItsEntranceNotDrivingPast() {
        // Past the site 250 m from its pin, then round to the entrance 300 m away on the far side.
        val line = listOf(at(0.0, 0.0), at(3.0, 0.0), at(3.0, 3.0), at(1.0, 3.0), at(1.0, 0.55), at(1.0, 3.0), at(4.0, 3.0))
        val s = along(at(1.0, 0.25), line, 900.0)!!
        assertTrue(s in 10_300.0..10_600.0, "$s")
        // The one road past a pin 231 m off it: reached level with it.
        assertEquals(1000.0, along(at(1.0, 0.231), listOf(at(0.0, 0.0), at(3.0, 0.0)), 900.0)!!, 60.0)
        // Nowhere near.
        assertNull(along(at(1.0, 0.8), listOf(at(0.0, 0.0), at(3.0, 0.0)), 900.0))
    }
}

class BugHunt093ServerRestTests {
    private var t = 1_000_000L
    private val rest = ServerRest { t }

    @Test fun restsAsLongAsTheServerSays() {
        rest.answered("a", 429, "2940")
        assertTrue(rest.resting("a")); assertFalse(rest.resting("b"))
        t += 2_939_000; assertTrue(rest.resting("a"))
        t += 1_000; assertFalse(rest.resting("a"))
    }

    @Test fun shortFirstThenLongerAndResetByAnAnswer() {
        repeat(4) { rest.answered("a", 429) }   // four at once: one refusal
        t += 15_000; assertFalse(rest.resting("a"))
        rest.answered("a", 429)
        t += 29_000; assertTrue(rest.resting("a"))
        t += 1_000; assertFalse(rest.resting("a"))
        rest.answered("a", 200); rest.answered("a", 429)
        t += 15_000; assertFalse(rest.resting("a"))
    }

    @Test fun neverLongOnItsOwnGuessAndForgottenAfterAWhile() {
        repeat(8) { rest.answered("a", 504); t += rest.wait("a") }
        rest.answered("a", 504); assertEquals(120_000, rest.wait("a"))
        assertEquals(120_000, rest.soonest(listOf("a", "b"))); assertEquals(0, rest.soonest(listOf("b")))
        t += 120_000 + 600_000
        rest.answered("a", 504); assertEquals(15_000, rest.wait("a"))
    }

    @Test fun busyRestsTooButNotOtherFailures() {
        rest.answered("a", 504); assertEquals(15_000, rest.wait("a"))
        rest.answered("b", 400); assertFalse(rest.resting("b"))
        assertEquals(Overpass.endpoints.size, Overpass.endpoints.toSet().size)
        assertFalse(Overpass.endpoints.any { "private.coffee" in it })   // the same machine as kumi.systems
    }

    @Test fun missedStretchesAreAskedFromTheCarOnAndNeverTheSameOneFirst() {
        fun piece(k: Int) = listOf(LatLng(50.0 + k, 0.0), LatLng(50.5 + k, 0.0))
        val m = List(4) { piece(it) }
        assertEquals(listOf(m[2], m[3], m[0], m[1]), Overpass.askOrder(m, LatLng(52.2, 0.0), 0))
        assertEquals((0..3).toSet(), (0..3).map { m.indexOf(Overpass.askOrder(m, LatLng(52.2, 0.0), it).first()) }.toSet())
        assertEquals(m, Overpass.askOrder(m, null, 0))
    }
}
