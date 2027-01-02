package app.kite.core

import kotlin.math.*
import kotlin.test.*

/** A point [r] metres from [c] at [deg] degrees clockwise from north. */
fun around(c: LatLng, deg: Double, r: Double): LatLng {
    val k = 111_320 * cos(c.lat * PI / 180)
    return LatLng(c.lat + r * cos(deg * PI / 180) / 110_540, c.lng + r * sin(deg * PI / 180) / k)
}

fun steps(from: Double, through: Double, by: Double): List<Double> {
    val out = mutableListOf<Double>(); var d = from
    while (d <= through + 1e-9) { out.add(d); d += by }
    return out
}

class RoundaboutTests {
    private val parkGate = Json.obj("""
        {"maneuver":{"type":"rotary","exit":5,"location":[-1.253292,50.873558]},
         "intersections":[
          {"location":[-1.253292,50.873558],"bearings":[120,165,330],"entry":[false,false,true],"in":1,"out":2},
          {"location":[-1.253542,50.873819],"bearings":[0,150,315],"entry":[true,false,true],"in":1,"out":0},
          {"location":[-1.252877,50.875028],"bearings":[75,225,255],"entry":[true,false,false],"in":1,"out":0},
          {"location":[-1.252625,50.87509],"bearings":[75,255,345],"entry":[true,false,true],"in":1,"out":0},
          {"location":[-1.252442,50.87513],"bearings":[60,90,255],"entry":[true,true,false],"in":2,"out":1},
          {"location":[-1.251731,50.875004],"bearings":[135,315,345],"entry":[true,false,false],"in":1,"out":0},
          {"location":[-1.251667,50.874959],"bearings":[75,150,315],"entry":[true,true,false],"in":2,"out":1}]}
    """)!!
    private val parkGateExit = Json.obj("""
        {"maneuver":{"type":"exit rotary","location":[-1.251482,50.874705]},
         "intersections":[{"location":[-1.251482,50.874705],"bearings":[150,165,345],"entry":[true,true,false],"in":2,"out":0}]}
    """)!!

    private fun route(line: List<LatLng>, steps: List<Maneuver>, meters: Double = 600.0, source: String = "osm") =
        Route(mode = TravelMode.DRIVE, polyline = line, distanceMeters = meters, typicalSeconds = 60.0, trafficSeconds = null,
            summary = null, maneuvers = steps.toMutableList(), source = source)

    @Test fun sketchCountsTheExitsPassed() {
        val s = OSRM.roundaboutSketch(parkGate, parkGateExit, true)!!
        assertEquals(5, s.exits.size)
        assertEquals(4, s.taken)
        assertFalse(s.complete)
        assertEquals(2, s.entriesOnly.size)
        val turns = s.exits.indices.map { s.turn(it) }
        assertEquals(turns.sorted(), turns)
        assertTrue(turns.all { it > 15 && it < 375 })
    }

    @Test fun circleFit() {
        val c = LatLng(51.0, -1.0)
        val pts = (0 until 6).map { i ->
            val a = i * 50.0; val r = 60.0
            LatLng(c.lat + r * cos(a * PI / 180) / 110_540, c.lng + r * sin(a * PI / 180) / (111_320 * cos(51 * PI / 180)))
        }
        assertTrue(OSRM.fitCircle(pts)!!.distanceTo(c) < 2)
    }

    @Test fun highwayCodeLane() {
        val left = RoundaboutShape(exits = listOf(270.0, 0.0, 90.0), taken = 0, clockwise = true, complete = true)
        assertEquals(0, left.ruleLane)
        assertEquals(1, left.copy(taken = 2).ruleLane)
        assertEquals(0, left.copy(taken = 1).ruleLane)
    }

    @Test fun shapeFromOpenStreetMap() {
        val c = LatLng(51.5, -0.1)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ringIds = (1L..12L).toList() + 1L
        val ringPts = (0 until 12).map { at(it * 30.0, 30.0) } + at(0.0, 30.0)
        val ways = mutableListOf(Roundabouts.Way(100, ringIds, ringPts, mapOf("junction" to "roundabout", "highway" to "primary")))
        listOf(0.0, 90.0, 180.0, 270.0).forEachIndexed { i, deg ->
            val ring = listOf(1L, 4L, 7L, 10L)[i]
            ways.add(Roundabouts.Way(200L + i, listOf(ring, 50L + i), listOf(at(deg, 30.0), at(deg, 120.0)), mapOf("highway" to "primary")))
        }
        val line = mutableListOf(at(180.0, 200.0), at(180.0, 30.0))
        for (d in steps(210.0, 450.0, 15.0)) line.add(at(d, 30.0))
        line.add(at(90.0, 200.0))
        val cum = Geo.cumulative(line)
        val along = Geo.project(at(180.0, 30.0), line, cum).along
        val s = Roundabouts.shape(ways, at(180.0, 30.0), line, cum, along, true, 3)!!
        assertEquals(4, s.exits.size)
        assertEquals(2, s.taken)
        assertTrue(s.complete)
        assertEquals(270.0, s.exits[0], 3.0)
        assertTrue(Roundabouts.angleGap(s.exits[1], 0.0) < 3)
        assertEquals(90.0, s.exits[2], 3.0)
        assertEquals(1, s.ruleLane)
    }

    @Test fun roadsReadFurtherOutKeepTheirOrder() {
        // Ring r=60, nodes every 10 degrees. In from the south (180).
        val c = LatLng(51.5, -0.1)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ringIds = (1L..36L).toList() + 1L
        val ringPts = (0 until 36).map { at(it * 10.0, 60.0) } + at(0.0, 60.0)
        val ways = mutableListOf(Roundabouts.Way(100, ringIds, ringPts, mapOf("junction" to "roundabout", "highway" to "primary")))
        fun node(deg: Double) = (deg / 10).toLong() + 1
        // Your road in, and a straight road out at 0 and 90.
        ways.add(Roundabouts.Way(200, listOf(node(180.0), 300), listOf(at(180.0, 60.0), at(180.0, 300.0)), mapOf("highway" to "primary")))
        ways.add(Roundabouts.Way(201, listOf(node(0.0), 301), listOf(at(0.0, 60.0), at(0.0, 300.0)), mapOf("highway" to "primary")))
        ways.add(Roundabouts.Way(202, listOf(node(90.0), 302), listOf(at(90.0, 60.0), at(90.0, 300.0)), mapOf("highway" to "primary")))
        // A slanted exit touching at 200 and running round to 250 before it heads away.
        ways.add(Roundabouts.Way(203, listOf(node(200.0), 303, 304), listOf(at(200.0, 60.0), at(225.0, 75.0), at(250.0, 200.0)), mapOf("highway" to "primary")))
        // A short piece touching at 230, ending 5 m out, carried on by another piece straight out.
        ways.add(Roundabouts.Way(204, listOf(node(230.0), 305), listOf(at(230.0, 60.0), at(230.0, 65.0)), mapOf("highway" to "primary")))
        ways.add(Roundabouts.Way(205, listOf(305, 306), listOf(at(230.0, 65.0), at(230.0, 300.0)), mapOf("highway" to "primary")))
        // A service road leaving at 280, running beside the circle to 320, then away.
        ways.add(Roundabouts.Way(206, listOf(node(280.0), 307, 308), listOf(at(280.0, 60.0), at(320.0, 75.0), at(320.0, 300.0)), mapOf("highway" to "service")))
        // The route takes the piece at 230: the 2nd road round.
        val line = mutableListOf(at(180.0, 300.0), at(180.0, 60.0))
        for (d in steps(190.0, 230.0, 10.0)) line.add(at(d, 60.0))
        line.add(at(230.0, 300.0))
        val cum = Geo.cumulative(line)
        val along = Geo.project(at(180.0, 60.0), line, cum).along
        val s = Roundabouts.shape(ways, at(180.0, 60.0), line, cum, along, true, 2)!!
        assertEquals(1, s.taken, "exits ${s.exits}")
        val t = s.exits.indices.map { s.turn(it) }
        for (k in 1 until t.size) assertTrue(t[k] > t[k - 1], "order $t")
    }

    private fun ring(c: LatLng, r: Double): MutableList<Roundabouts.Way> {
        val ids = (1L..36L).toList() + 1L
        val pts = (0 until 36).map { around(c, it * 10.0, r) } + around(c, 0.0, r)
        return mutableListOf(Roundabouts.Way(100, ids, pts, mapOf("junction" to "roundabout", "highway" to "primary")))
    }

    @Test fun roadsAreDrawnTheWayTheyHeadOff() {
        // Ring r=30, in from the south. The road out touches the circle at the top but heads off to
        // the north-east, as UK exits leave at a slant: it leaves the circle at the top, and the arrow
        // then points north-east, not straight on.
        val c = LatLng(51.5, -0.1)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ways = ring(c, 30.0)
        ways.add(Roundabouts.Way(200, listOf(19, 300), listOf(at(180.0, 30.0), at(180.0, 300.0)), mapOf("highway" to "primary")))
        val far = around(at(0.0, 30.0), 60.0, 200.0)
        ways.add(Roundabouts.Way(201, listOf(1, 301), listOf(at(0.0, 30.0), far), mapOf("highway" to "primary")))
        ways.add(Roundabouts.Way(202, listOf(10, 302), listOf(at(90.0, 30.0), at(90.0, 300.0)), mapOf("highway" to "primary")))
        val line = mutableListOf(at(180.0, 300.0), at(180.0, 30.0))
        for (d in steps(190.0, 350.0, 10.0)) line.add(at(d, 30.0))
        line += listOf(at(0.0, 30.0), far)
        val cum = Geo.cumulative(line)
        val along = Geo.project(at(180.0, 30.0), line, cum).along
        val s = Roundabouts.shape(ways, at(180.0, 30.0), line, cum, along, true, 1)!!
        assertEquals(0, s.taken, "exits ${s.exits}")
        assertTrue(Roundabouts.angleGap(s.exits[0], 0.0) < 8, "drawn at ${s.exits[0]}")
        val d = s.forDrawing()
        assertEquals(60.0, Roundabouts.angleGap(d.exits[0] + d.outBend!!, 0.0), 12.0)
        assertTrue(s.turn(1) > s.turn(0), "order ${s.exits}")
    }

    @Test fun slipRoadThatSkipsTheCircleIsTheFirstExit() {
        // A left-turn lane that leaves just before the give-way line and never joins the circle
        // (M27 J9): the 1st exit off to the left, not all the way round.
        val c = LatLng(50.87, -1.25)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ways = ring(c, 40.0)
        ways.add(Roundabouts.Way(200, listOf(19, 300), listOf(at(180.0, 40.0), at(180.0, 300.0)), mapOf("highway" to "primary", "oneway" to "-1")))
        val slipEnd = around(at(170.0, 40.0), 250.0, 200.0)
        ways.add(Roundabouts.Way(201, listOf(18, 301), listOf(at(170.0, 40.0), slipEnd), mapOf("highway" to "motorway_link", "oneway" to "yes")))
        ways.add(Roundabouts.Way(202, listOf(1, 302), listOf(at(0.0, 40.0), at(0.0, 300.0)), mapOf("highway" to "primary")))
        ways.add(Roundabouts.Way(203, listOf(10, 303), listOf(at(90.0, 40.0), at(90.0, 300.0)), mapOf("highway" to "primary")))
        val line = listOf(at(180.0, 300.0), at(180.0, 41.0), at(170.0, 41.0), slipEnd)
        val cum = Geo.cumulative(line)
        val along = Geo.project(at(180.0, 41.0), line, cum).along
        val s = Roundabouts.shape(ways, at(180.0, 40.0), line, cum, along, true, 1)!!
        assertEquals(0, s.taken, "exits ${s.exits}")
        assertTrue(s.turn(0) < 150, "drawn at ${s.exits[0]}")
    }

    @Test fun uTurnPointsBackTheWayYouCame() {
        // All the way round and back out the road you came in on: the arrow points back down, and
        // nothing about it is a 1st exit, whether or not the directions give a number.
        val c = LatLng(51.2, -1.1)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ways = ring(c, 30.0)
        for ((id, deg) in listOf(200L to 180.0, 201L to 270.0, 202L to 0.0, 203L to 90.0))
            ways.add(Roundabouts.Way(id, listOf((deg / 10).toLong() + 1, 300 + id), listOf(at(deg, 30.0), at(deg, 300.0)), mapOf("highway" to "primary")))
        val line = mutableListOf(at(180.0, 300.0), at(180.0, 30.0))
        for (d in steps(190.0, 530.0, 10.0)) line.add(at(d, 30.0))
        line.add(at(180.0, 300.0).let { LatLng(it.lat, it.lng + 0.0001) })
        val cum = Geo.cumulative(line)
        val along = Geo.project(at(180.0, 30.0), line, cum).along
        for (n in listOf(4, null)) {
            val s = Roundabouts.shape(ways, at(180.0, 30.0), line, cum, along, true, n)!!
            assertEquals(s.exits.size - 1, s.taken, "exit $n: ${s.exits}")
            assertTrue(Roundabouts.angleGap(s.outHead!!, 180.0) < 20, "exit $n heads ${s.outHead}")
            assertEquals(listOf(false, true), s.copy(entryLanes = 2).ruleLanes(true)!!.map { it.valid })
        }
    }

    @Test fun secondExitJustPastStraightOnIsTheLeftLane() {
        val s = RoundaboutShape(listOf(260.0, 30.0, 100.0), 1, clockwise = true, complete = true, entryLanes = 2, outHead = 25.0)
        assertEquals(listOf(true, false), s.ruleLanes(true)!!.map { it.valid })
        // Without knowing which way the road goes on, past 1 o'clock stays the right lane's.
        assertEquals(listOf(false, true), s.copy(outHead = null).ruleLanes(true)!!.map { it.valid })
        val right = RoundaboutShape(listOf(260.0, 70.0), 1, clockwise = true, complete = true, entryLanes = 2)
        assertEquals(listOf(false, true), right.ruleLanes(true)!!.map { it.valid })
        // Just past 12 o'clock but then heading off to the right (Fourposts Hill): the right lane.
        val bearsRight = RoundaboutShape(listOf(223.0, 15.0, 125.0), 1, clockwise = true, complete = true, entryLanes = 2, outHead = 81.0)
        assertEquals(listOf(false, true), bearsRight.ruleLanes(true)!!.map { it.valid })
        // Just past 12 and carrying straight on: still the left lane.
        assertEquals(listOf(true, false), bearsRight.copy(outHead = 10.0).ruleLanes(true)!!.map { it.valid })
    }

    @Test fun dualCarriagewayMerges() {
        val merged = Roundabouts.merge(listOf(
            Roundabouts.Arm(80.0, true, false, "A27"), Roundabouts.Arm(100.0, false, true, "A27"), Roundabouts.Arm(200.0, true, true, null)))
        assertEquals(2, merged.size)
        assertEquals(90.0, merged[0].angle, 0.5)
        assertTrue(merged[0].canExit && merged[0].canEnter)
    }

    @Test fun firstExitStraightOnPointsUp() {
        val c = LatLng(50.97, -1.37)
        fun at(d: Double, r: Double) = around(c, d, r)
        val line = mutableListOf(at(180.0, 300.0), at(180.0, 12.0))
        for (d in steps(200.0, 340.0, 20.0)) line.add(at(d, 12.0))
        line += listOf(at(0.0, 12.0), at(0.0, 300.0))
        val along = Geo.cumulative(line)[1]
        fun m() = Maneuver(ManeuverType.ROUNDABOUT, "At the roundabout, take the 1st exit", at(180.0, 12.0), along, 300.0, exit = 1)
        val s = Roundabouts.settle(route(line, listOf(m()))).maneuvers[0].roundabout!!
        assertEquals(1, s.exits.size)
        assertTrue(Roundabouts.angleGap(s.exits[s.taken], 0.0) < 15)
        assertEquals(0, s.ruleLane)

        val west = listOf(at(180.0, 300.0), at(180.0, 12.0), at(220.0, 12.0), at(250.0, 12.0), at(270.0, 12.0), at(270.0, 300.0))
        val s2 = Roundabouts.settle(route(west, listOf(m()))).maneuvers[0].roundabout!!
        assertTrue(Roundabouts.angleGap(s2.exits[s2.taken], 270.0) < 15)

        val sketched = route(line, listOf(m().also { it.roundabout = RoundaboutShape(listOf(265.0, 5.0), 1, clockwise = true, complete = false); it.exit = 2 }))
        val kept = Roundabouts.settle(sketched).maneuvers[0].roundabout!!
        assertEquals(2, kept.exits.size)
        assertTrue(Roundabouts.angleGap(kept.exits[0], 265.0) < 10)
        assertTrue(Roundabouts.angleGap(kept.exits[1], 0.0) < 15)
    }

    @Test fun bigRoundaboutExitIsReadOffTheRoadOut() {
        val c = LatLng(50.9455, -1.4763)
        val k = cos(c.lat * PI / 180) * 111_320
        fun at(d: Double, r: Double) = around(c, d, r)
        val line = mutableListOf(at(180.0, 500.0), at(180.0, 120.0))
        for (d in steps(185.0, 420.0, 5.0)) line.add(at(d, 120.0))
        val off = at(60.0, 120.0)
        line.add(LatLng(off.lat, off.lng + 400 / k))
        val cum = Geo.cumulative(line)
        val entry = cum[1]; val leave = cum[line.size - 2]
        assertTrue(Roundabouts.angleGap(Roundabouts.exitAngle(line, cum, entry, leave)!!, 90.0) < 10)
        assertTrue(Roundabouts.angleGap(Roundabouts.exitAngle(line, cum, entry)!!, 90.0) < 10)
    }

    @Test fun ruleLanesFollowTheRoadIn() {
        fun v(s: RoundaboutShape, hint: String? = null) = s.ruleLanes(true, hint)!!.map { it.valid }
        var s = RoundaboutShape(listOf(270.0, 0.0, 90.0), 2, clockwise = true, complete = true, entryLanes = 3)
        assertEquals(listOf(false, true, true), v(s))
        s = s.copy(taken = 1); assertEquals(listOf(true, true, false), v(s))
        s = s.copy(taken = 0); assertEquals(listOf(true, false, false), v(s))
        s = s.copy(entryLanes = null); assertEquals(listOf(true, false), v(s))
        s = s.copy(entryLanes = 1); assertNull(s.ruleLanes(true))
        val lap = RoundaboutShape(listOf(270.0, 0.0, 90.0, 170.0), 3, clockwise = true, complete = true, entryLanes = 3)
        assertEquals(listOf(false, false, true), v(lap))
        s = s.copy(entryLanes = 4, entryArrows = listOf("left", "left", "through", "through;right"), taken = 2)
        assertEquals(listOf(false, false, false, true), v(s))
        s = s.copy(taken = 1); assertEquals(listOf(false, false, true, true), v(s))
        s = s.copy(taken = 0); assertEquals(listOf(true, true, false, false), v(s))
        s = s.copy(entryArrows = listOf("left;through", "through", "through", "through"), taken = 2)
        assertEquals(listOf(true, true, true, false), v(s, "Use the left 3 lanes"))
        s = s.copy(entryArrows = null, entryLanes = 2)
        // Google's advice for more lanes than the map gives the road is left out: the map's 2 lanes stand.
        assertEquals(listOf(false, true), v(s, "Use the right 2 lanes"))
        assertEquals(listOf(false, true), v(s, "Use the lane 2nd from the left"))
        assertEquals(listOf(false, true, true), v(s.copy(entryLanes = null), "Use the right 2 lanes"))
        assertEquals(listOf(false, true), v(s, "Use the middle lane"))
        assertEquals(listOf(false, true), v(s, "Use any lane"))
        s = s.copy(entryLanes = 1)
        assertEquals(listOf(true, false), v(s, "Use the left lane"))
    }

    @Test fun firstExitIsTheLeftLane() {
        fun v(s: RoundaboutShape) = s.ruleLanes(true)!!.map { it.valid }
        // A 1st exit that sits nearly opposite the way in (a T-shaped roundabout): still the left lane only.
        val t = RoundaboutShape(listOf(345.0, 90.0), 0, clockwise = true, complete = true, entryLanes = 3)
        assertEquals(listOf(true, false, false), v(t))
        // Straight on with 4 lanes: the left two, not all but one.
        val four = RoundaboutShape(listOf(270.0, 0.0, 90.0), 1, clockwise = true, complete = true, entryLanes = 4)
        assertEquals(listOf(true, true, false, false), v(four))
        // Painted arrows: the 1st exit takes the lanes with a left arrow.
        val painted = t.copy(entryArrows = listOf("left;through", "through", "right"))
        assertEquals(listOf(true, false, false), v(painted))
        // Driving on the right, the 1st exit is the right-hand lane.
        assertEquals(listOf(false, false, true), RoundaboutShape(listOf(15.0, 270.0), 0, clockwise = false, complete = true, entryLanes = 3).ruleLanes(false)!!.map { it.valid })
    }

    @Test fun ownRoadIsNeverTheFirstExit() {
        // A small roundabout, the way in placed 3 m short of the map's point (11 degrees off): the road
        // you came on is still the last way out, and the 1st exit is the road to the left.
        val c = LatLng(50.95, -1.37)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ringIds = (1L..12L).toList() + 1L
        val ringPts = (0 until 12).map { at(it * 30.0, 15.0) } + at(0.0, 15.0)
        val ways = mutableListOf(Roundabouts.Way(100, ringIds, ringPts, mapOf("junction" to "roundabout", "highway" to "primary")))
        listOf(0.0, 90.0, 180.0, 270.0).forEachIndexed { i, deg ->
            val ring = listOf(1L, 4L, 7L, 10L)[i]
            ways.add(Roundabouts.Way(200L + i, listOf(ring, 50L + i), listOf(at(deg, 15.0), at(deg, 150.0)), mapOf("highway" to "primary")))
        }
        val entry = at(169.0, 15.0)
        val line = mutableListOf(at(180.0, 150.0), entry)
        for (d in steps(195.0, 270.0, 15.0)) line.add(at(d, 15.0))
        line.add(at(270.0, 150.0))
        val cum = Geo.cumulative(line)
        val s = Roundabouts.shape(ways, entry, line, cum, cum[1], true, 1)!!
        assertEquals(0, s.taken)
        assertTrue(s.turn(0) < 135)
        assertEquals(listOf(true, false), s.copy(entryLanes = 2).ruleLanes(true)!!.map { it.valid })
    }

    @Test fun routerLaneChoiceIsNotUsedAtRoundabouts() {
        // The router called a 1st exit that bends straight on "straight": its 3 of 4 lanes are not shown.
        val m = Maneuver(ManeuverType.ROUNDABOUT, "Take the 1st exit", LatLng(50.9, -1.4), 100.0, 50.0, exit = 1,
            lanes = listOf(Lane(listOf("left"), true), Lane(listOf("straight"), true), Lane(listOf("straight"), true), Lane(listOf("right"), false)),
            roundabout = RoundaboutShape(listOf(330.0, 60.0), 0, clockwise = true, complete = true))
        assertEquals(listOf(true, false, false, false), RoundaboutShape.lanesFor(m, true)!!.map { it.valid })
        // A 1st exit that's a right turn (the only other road is to the right) is the right lane.
        val right = RoundaboutShape(listOf(90.0, 180.0), 0, clockwise = true, complete = true, entryLanes = 2)
        assertEquals(listOf(false, true), right.ruleLanes(true)!!.map { it.valid })
        // A count of 1 from the map (often half a two-way road) still takes Google's advice.
        assertEquals(listOf(true, false), right.copy(entryLanes = 1).ruleLanes(true, "Use the left lane")!!.map { it.valid })
        // Merge arrows aren't turn arrows.
        val merge = RoundaboutShape(listOf(330.0, 60.0), 0, clockwise = true, complete = true, entryLanes = 3, entryArrows = listOf("left", "through;merge_to_left", "right"))
        assertEquals(listOf(true, false, false), merge.ruleLanes(true)!!.map { it.valid })
        // Driving on the right, Google's "right lane": the arrows still point left on the left and right on the right.
        val fr = RoundaboutShape(listOf(90.0, 0.0), 0, clockwise = false, complete = true, entryLanes = 2).ruleLanes(false, "Use the right lane")!!
        assertEquals(listOf("left", "straight"), fr[0].indications)
        assertEquals(listOf("right", "straight"), fr[1].indications)
    }

    @Test fun exitJustPastTheWayInIsDrawnApart() {
        val s = RoundaboutShape(listOf(187.0, 270.0, 0.0), 0, clockwise = true, complete = true).forDrawing()
        assertTrue(s.turn(0) >= 25 && s.turn(0) < 40)
        assertEquals(270.0, s.exits[1], 0.01)
        val r = RoundaboutShape(listOf(173.0, 90.0), 0, clockwise = false, complete = true).forDrawing()
        assertTrue(r.turn(0) >= 25 && r.turn(0) < 40)
    }

    @Test fun sketchGoesWhereTheLineLeavesTheCircle() {
        // No map layout: the 1st exit leaves the circle a quarter of the way round (to the left), then
        // the road bends back right. The picture goes by where it leaves the circle, not the bend.
        val c = LatLng(50.87, -1.18)
        fun at(d: Double, r: Double) = around(c, d, r)
        val line = mutableListOf(at(180.0, 200.0), at(180.0, 25.0))
        for (d in steps(190.0, 270.0, 10.0)) line.add(at(d, 25.0))
        val off = at(270.0, 25.0)
        line += listOf(at(275.0, 60.0), LatLng(at(275.0, 60.0).lat + 0.002, at(275.0, 60.0).lng + 0.001))
        val cum = Geo.cumulative(line)
        val inAt = cum[1]
        val offAt = Geo.project(off, line, cum).along
        val m = Maneuver(ManeuverType.ROUNDABOUT, "At the roundabout, take the 1st exit", at(180.0, 25.0), inAt, offAt - inAt, exit = 1)
        val leave = Maneuver(ManeuverType.ROUNDABOUT, "Exit the roundabout", off, offAt, 300.0).also { it.leavesRoundabout = true }
        val s = Roundabouts.settle(route(line, listOf(m, leave))).maneuvers[0].roundabout!!
        // Left, a little forward of square as the road starts bending back (never straight on: 180).
        assertTrue(s.turn(s.taken) in 70.0..130.0, "drawn at ${s.turn(s.taken)}")
        assertEquals(listOf(true, false), s.copy(entryLanes = 2).ruleLanes(true)!!.map { it.valid })
    }

    @Test fun ringPositionWorksForSquaresAndOvals() {
        val c = LatLng(51.5, -0.1)
        val k = cos(c.lat * PI / 180) * 111_320
        fun xy(x: Double, y: Double) = LatLng(c.lat + y / 110_540, c.lng + x / k)
        fun pos(pts: List<LatLng>, cw: Boolean = true): Double? {
            val cum = Geo.cumulative(pts)
            return Roundabouts.ringPosition(pts, cum, 0.0, cum.last(), cw)
        }
        // A square gyratory, in at the middle of the south side, 1st exit at the middle of the west side: left.
        assertEquals(270.0, pos(listOf(xy(0.0, -40.0), xy(-40.0, -40.0), xy(-40.0, 0.0)))!!, 3.0)
        // The same driving on the right (anticlockwise): right.
        assertEquals(90.0, pos(listOf(xy(0.0, -40.0), xy(40.0, -40.0), xy(40.0, 0.0)), cw = false)!!, 3.0)
        // A long oval (200 by 80 m), straight across from one short side to the other: straight on.
        val oval = steps(0.0, 180.0, 10.0).map { t -> val a = (180 + t) * PI / 180; xy(100 * sin(a), 40 * cos(a)) }
        val o = pos(oval)!!
        assertTrue(Roundabouts.angleGap(o, 0.0) < 8, "oval gave $o")
        // Going the wrong way round isn't this roundabout.
        assertNull(pos(listOf(xy(0.0, -40.0), xy(40.0, -40.0), xy(40.0, 0.0))))
    }

    @Test fun ringPositionReadsRoundRingsFully() {
        val c = LatLng(50.9, -1.4)
        val k = cos(c.lat * PI / 180) * 111_320
        fun xy(x: Double, y: Double) = LatLng(c.lat + y / 110_540, c.lng + x / k)
        // A ring of [nodes] corners, radius 25 m, joined at the bottom (south) and gone round clockwise
        // (UK) by [deg]; a road in from the south and out the way the exit points.
        fun drive(nodes: Int, deg: Double, round: Boolean = false): List<LatLng> {
            val ring = (0..(nodes * deg / 360).toInt()).map { n ->
                val a = (180 + n * 360.0 / nodes) * PI / 180
                xy(25 * sin(a), 25 * cos(a))
            }.toMutableList()
            if (abs((nodes * deg / 360) - (nodes * deg / 360).toInt()) > 1e-9) {
                val a = (180 + deg) * PI / 180; ring.add(xy(25 * sin(a), 25 * cos(a)))
            }
            val out = (180 + deg) * PI / 180
            val pts = listOf(xy(0.0, -80.0)) + ring + listOf(xy(80 * sin(out), 80 * cos(out)))
            return if (round) pts.map { LatLng(kotlin.math.round(it.lat * 1e5) / 1e5, kotlin.math.round(it.lng * 1e5) / 1e5) } else pts
        }
        fun pos(pts: List<LatLng>, shift: Double = 0.0): Double? {
            val cum = Geo.cumulative(pts)
            // The roundabout step sits on the ring where you join; the "exit" step where you leave.
            val enter = pts[1]
            val exit = pts[pts.size - 2]
            val a = Geo.project(enter, pts, cum).along
            val b = Geo.project(exit, pts, cum).along
            return Roundabouts.ringPosition(pts, cum, a + shift, b + shift, true, enter, exit)
        }
        for (nodes in listOf(8, 12, 16)) {
            assertTrue(Roundabouts.angleGap(pos(drive(nodes, 180.0))!!, 0.0) < 8, "$nodes straight")
            // (A quarter of an 8-corner ring is only 3 points: too few to tell a circle from a square.)
            if (nodes > 8) assertTrue(Roundabouts.angleGap(pos(drive(nodes, 90.0))!!, 270.0) < 8, "$nodes 1st exit")
        }
        // Step distances that run late on the line (long open-router drives) don't move the exit.
        assertTrue(Roundabouts.angleGap(pos(drive(16, 90.0), shift = 20.0)!!, 270.0) < 8)
        // Google's line, rounded to about a metre, with a corner every 3 m.
        val dense = pos(drive(52, 270.0, round = true))!!
        assertTrue(Roundabouts.angleGap(dense, 90.0) < 12, "dense gave $dense")
    }

    @Test fun slipRoadsSideBySideAreDrawnApart() {
        // Redbridge-like: an exit and a slip road a few degrees apart, faint roads in on top of them.
        val s = RoundaboutShape(exits = listOf(262.0, 344.0, 72.0, 84.0), taken = 1, entriesOnly = listOf(268.0, 95.0, 130.0, 172.0),
            clockwise = true, complete = true)
        val d = s.forDrawing()
        val t = d.exits.indices.map { d.turn(it) }
        for (k in 1 until t.size) assertTrue(t[k] - t[k - 1] >= 21.9, "drawn $t")
        assertTrue(t.last() < 360, "drawn $t")
        // The faint ones sitting on a road out (268 by 262, 95 by the 84 moved round) or on the way in
        // (172) go; 130 stays.
        assertTrue(d.entriesOnly.all { e -> d.exits.none { Roundabouts.angleGap(it, e) < 18 } }, "faint ${d.entriesOnly}")
        assertEquals(listOf(130.0), d.entriesOnly)
        // Your exit stays the same number and roughly where it was.
        assertEquals(1, d.taken)
        assertTrue(Roundabouts.angleGap(d.exits[1], 344.0) < 10)
        // Nothing to move: an ordinary 4-way roundabout is drawn as it is.
        val plain = RoundaboutShape(exits = listOf(270.0, 0.0, 90.0), taken = 1, clockwise = true, complete = true)
        assertEquals(plain.exits, plain.forDrawing().exits)
    }

    @Test fun bendIsHowFarTheRoadTurnsFromStraightOut() {
        val c = LatLng(50.92, -1.47)
        val k = cos(c.lat * PI / 180) * 111_320
        fun xy(x: Double, y: Double) = LatLng(c.lat + y / 110_540, c.lng + x / k)
        // A big ring (radius 70 m), in from the south heading north, round clockwise (UK) to the
        // north side (straight across), then the slip road bends right (east).
        val ring = (0..18).map { n -> val a = (180 + n * 10.0) * PI / 180; xy(70 * sin(a), 70 * cos(a)) }
        val line = listOf(xy(0.0, -250.0)) + ring + listOf(xy(10.0, 85.0), xy(150.0, 95.0))
        val cum = Geo.cumulative(line)
        val along = Geo.project(ring.first(), line, cum).along
        val off = Geo.project(ring.last(), line, cum).along
        val f = Roundabouts.felt(line, cum, along, off, 180.0, true)!!
        assertTrue(f in 55.0..75.0, "bend $f")
        // The same shape at ordinary size (radius 15 m): no bend, the arrow points at the road.
        val small = (0..18).map { n -> val a = (180 + n * 10.0) * PI / 180; xy(15 * sin(a), 15 * cos(a)) }
        val line2 = listOf(xy(0.0, -250.0)) + small + listOf(xy(3.0, 25.0), xy(150.0, 35.0))
        val cum2 = Geo.cumulative(line2)
        assertNull(Roundabouts.felt(line2, cum2, Geo.project(small.first(), line2, cum2).along, Geo.project(small.last(), line2, cum2).along, 180.0, true))
    }

    @Test fun differentCountKeepsTheRealLayout() {
        // OpenStreetMap: a side road 12 degrees past the way in, then yours straight across (2nd).
        // The directions say "1st exit": the side road goes, your road stays where it really is.
        val s = RoundaboutShape(exits = listOf(192.0, 0.0, 90.0), taken = 1, clockwise = true, complete = true)
        val r = Roundabouts.recount(s, 0)
        assertEquals(0, r.taken)
        assertEquals(0.0, r.exits[r.taken])
        assertEquals(listOf(0.0, 90.0), r.exits)
        // Read one road late on a flared exit: the road before is where the line leaves, and is
        // yours; nothing is dropped.
        val late = RoundaboutShape(exits = listOf(270.0, 350.0, 10.0, 90.0), taken = 2, clockwise = true, complete = true)
        val r2 = Roundabouts.recount(late, 1, aim = 352.0)
        assertEquals(1, r2.taken); assertEquals(late.exits, r2.exits)
        // The road nearest where the line leaves is never the one dropped.
        val r3 = Roundabouts.recount(RoundaboutShape(exits = listOf(250.0, 260.0, 0.0, 90.0), taken = 2, clockwise = true, complete = true), 0, aim = 2.0)
        assertEquals(0.0, r3.exits[r3.taken])
        // Fewer before yours than the directions count: left as it is.
        assertEquals(s, Roundabouts.recount(s, 2))
    }

    @Test fun firstExitJustPastTheWayInIsNotAFullCircle() {
        assertEquals(10.0, RoundaboutShape.full(10.0, 1), 0.01)
        assertEquals(370.0, RoundaboutShape.full(10.0, 2), 0.01)
        assertEquals(362.0, RoundaboutShape.full(2.0, 1), 0.01)
    }

    @Test fun mapPictureAimsWhereTheRoadGoes() {
        val map = RoundaboutShape(listOf(195.0, 300.0, 12.0, 100.0), 0, listOf(140.0), clockwise = true, complete = true)
        val s = Roundabouts.aim(map, 290.0)
        assertEquals(0, s.taken)
        assertEquals(290.0, s.exits[0], 0.01)
        fun r(a: Double) = (a - 180 + 360) % 360
        assertEquals(s.exits.map(::r).sorted(), s.exits.map(::r))
        assertEquals(4, s.exits.size)
        assertTrue(r(s.entriesOnly[0]) > r(s.exits[3]))
        val fine = Roundabouts.aim(RoundaboutShape(listOf(270.0, 0.0, 90.0), 1, clockwise = true, complete = true), 5.0)
        assertEquals(272.5, fine.exits[0], 0.5)
        assertEquals(5.0, fine.exits[1], 0.01)
    }

    @Test fun miniRoundaboutGetsAStep() {
        val c = LatLng(50.8957, -1.4469)
        fun at(d: Double, r: Double) = around(c, d, r)
        val ways = listOf(
            Roundabouts.Way(1, listOf(10L, 99L, 11L), listOf(at(180.0, 200.0), c, at(0.0, 200.0)), mapOf("highway" to "tertiary", "name" to "Normandy Way")),
            Roundabouts.Way(2, listOf(99L, 12L), listOf(c, at(90.0, 150.0)), mapOf("highway" to "service", "name" to "Test Lane")),
        )
        val line = listOf(at(180.0, 600.0), c, at(0.0, 600.0))
        val st = listOf(
            Maneuver(ManeuverType.DEPART, "Drive along Normandy Way", line[0], 0.0, 1000.0, road = "Normandy Way"),
            Maneuver(ManeuverType.TURN_LEFT, "Turn left onto Cracknore Hard", line[2], 1000.0, 200.0, road = "Cracknore Hard"),
            Maneuver(ManeuverType.ARRIVE, "You have arrived", line[2], 1200.0, 0.0),
        )
        val r = Roundabouts.withMinis(route(line, st, 1200.0, "google"), listOf(99L to c), ways)!!
        assertEquals(4, r.maneuvers.size)
        val m = r.maneuvers[1]
        assertEquals(ManeuverType.ROUNDABOUT, m.type)
        assertEquals(1, m.exit)
        assertEquals(600.0, m.alongMeters, 6.0)
        assertEquals("At the roundabout, take the 1st exit", m.instruction)
        assertEquals(600.0, r.maneuvers[0].distanceMeters, 6.0)
        assertEquals(400.0, m.distanceMeters, 6.0)
        val s = m.roundabout!!
        assertTrue(s.mini)
        assertEquals(2, s.exits.size)
        assertTrue(Roundabouts.angleGap(s.exits[s.taken], 0.0) < 5)
        assertEquals(90.0, s.exits[1], 5.0)
    }

    /** A 4th exit that leaves almost back the way you came is nearly a full circle, not a stub beside the way in. */
    @Test fun lateExitBesideTheWayInGoesAllTheWayRound() {
        val s = Roundabouts.spread(200.0, 4, clockwise = true)
        assertTrue(s.turn(s.taken) > 340, "turn ${s.turn(s.taken)}")
        assertEquals(4, s.exits.size)
        // A first exit just past the way in is still a short turn.
        val first = Roundabouts.spread(200.0, 1, clockwise = true)
        assertTrue(first.turn(0) < 30)
    }
}
