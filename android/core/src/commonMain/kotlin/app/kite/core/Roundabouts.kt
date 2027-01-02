package app.kite.core

import kotlin.math.*

/**
 * The real layout of the roundabouts on a route, from OpenStreetMap: the circle, every road that
 * meets it, which of those you can leave by, and the one the route takes.
 */
object Roundabouts {
    data class Way(val id: Long, val nodes: List<Long>, val points: List<LatLng>, val tags: Map<String, String>) {
        val isRing: Boolean get() = (tags["junction"] ?: "") in setOf("roundabout", "circular")
    }

    /** A road meeting the circle: where (compass bearing from the middle), and which ways traffic can go. */
    data class Arm(val angle: Double, val canExit: Boolean, val canEnter: Boolean, val name: String?, val way: Long = 0, val far: Double = angle, val at: LatLng? = null)

    private fun norm(a: Double) = Geo.norm(a)
    fun angleGap(a: Double, b: Double) = Geo.angleGap(a, b)
    private fun signedGap(a: Double, b: Double) = Geo.signedGap(a, b)

    /** Fills in [Maneuver.roundabout] on every roundabout of [route] that OpenStreetMap answers for. */
    suspend fun apply(route: Route): Route? = applyOrFail(route).first

    /** [apply], and whether OpenStreetMap didn't answer at all (worth asking again), as against having nothing. */
    suspend fun applyOrFail(route: Route): Pair<Route?, Boolean> {
        var r: Route? = null
        var failed = false
        for (part in spots(route).chunked(SPOTS)) {
            val (drawn, silent) = applyOrFail(r ?: route, part)
            if (drawn != null) r = drawn
            failed = failed || silent
        }
        return r to failed
    }

    /** Roundabouts asked about at once: a long drive can have hundreds, and one question for all of them times out. */
    const val SPOTS = 40

    /** Where the route goes into each roundabout, in driving order. */
    fun spots(route: Route): List<LatLng> =
        route.maneuvers.filter { it.type == ManeuverType.ROUNDABOUT && !it.leavesRoundabout }.map { it.location }

    /** [applyOrFail] for only the roundabouts at [part] (up to [SPOTS] of [spots]); the others stay as they are. */
    suspend fun applyOrFail(route: Route, part: List<LatLng>): Pair<Route?, Boolean> {
        if (part.isEmpty()) return null to false
        val data = fetch(part) ?: return null to true
        val ways = parse(data)
        if (ways.isEmpty()) return null to false
        return drawPart(route, part, ways) to false
    }

    /** The pictures [ways] give the roundabouts at [part]. Null when none changes. */
    fun drawPart(route: Route, part: List<LatLng>, ways: List<Way>): Route? {
        val drawn = applyWays(route, ways, null) ?: return null
        val at = part.toSet()
        var changed = false
        val steps = route.maneuvers.mapIndexed { i, m ->
            val own = if (m.leavesRoundabout) route.maneuvers.getOrNull(i - 1)?.location else m.location
            if (own !in at || m.type != ManeuverType.ROUNDABOUT) return@mapIndexed m
            changed = true
            m.copy(roundabout = drawn.maneuvers[i].roundabout, exit = drawn.maneuvers[i].exit)
        }.toMutableList()
        return if (changed) route.copy(maneuvers = steps) else null
    }

    /** [clockwise] null: each roundabout's own side of the road (a trip from Kent into France changes over). */
    fun applyWays(route: Route, ways: List<Way>, clockwise0: Boolean?): Route? {
        val r = route.deep()
        val cum = Geo.cumulative(route.polyline)
        var changed = false
        for (i in r.maneuvers.indices) {
            val m = r.maneuvers[i]
            if (m.type != ManeuverType.ROUNDABOUT) continue
            val clockwise = clockwise0 ?: Geo.drivesOnLeft(m.location)
            if (m.leavesRoundabout) {
                if (i > 0 && r.maneuvers[i - 1].type == ManeuverType.ROUNDABOUT) {
                    r.maneuvers[i - 1].roundabout?.let { prev ->
                        m.roundabout = prev
                        m.exit = m.exit ?: r.maneuvers[i - 1].exit
                    }
                }
                continue
            }
            val leave = leaving(ways, m.location, route.polyline, cum, m.alongMeters) ?: wayOff(r.maneuvers, i)
            val out = sketchOut(route, cum, i, clockwise) ?: exitAngle(route.polyline, cum, m.alongMeters, leave)
            val s = shape(ways, m.location, route.polyline, cum, m.alongMeters, clockwise, m.exit)
            val sketch = m.roundabout
            if (s != null && (m.exit == null || s.taken + 1 == m.exit)) {
                // Each road where it really meets the circle. Not turned to the way the road heads once
                // you're off: plenty of exit roads bend soon after, and a 1st exit well round to the left
                // was drawn as straight on (Stoneham Lane, Eastleigh), with the lanes for straight on.
                m.roundabout = s
                changed = true
            } else if (s != null && m.exit != null && m.exit!! >= 1) {
                // The two maps count the exits differently (a slip road one counts and the other doesn't,
                // an exit that splits just after the circle). Still OpenStreetMap's real layout, which way
                // the route really leaves, with the count the directions say out loud.
                m.roundabout = recount(s, m.exit!! - 1, out)
                changed = true
            } else if (out != null && sketch != null && sketch.taken in sketch.exits.indices && angleGap(sketch.exits[sketch.taken], out) > 1) {
                m.roundabout = if (angleGap(sketch.exits[sketch.taken], out) < 50 && (m.exit == null || sketch.taken + 1 == m.exit)) aim(sketch, out)
                else spread(out, m.exit ?: 1, clockwise)
                changed = true
            }
            m.roundabout = headed(m.roundabout, r, cum, i)
            if (m.roundabout != null) {
                entryLanes(ways, route.polyline, cum, m.alongMeters)?.let { e ->
                    m.roundabout = m.roundabout!!.copy(entryLanes = e.first, entryArrows = e.second)
                    changed = true
                }
            }
        }
        return if (changed) r else null
    }

    /** Makes every roundabout's picture point the way the route really leaves it. */
    /**
     * The lanes of the road into each roundabout, from the road matcher, where OpenStreetMap's own
     * answer hasn't given them (the Overpass servers were down for much of 12 and 13 November 2026,
     * and every roundabout fell back on a guess of 2 lanes). Null when nothing changes.
     */
    fun withEntryLanes(steps: List<Maneuver>, entries: List<RoundaboutEntry>): MutableList<Maneuver>? {
        var changed = false
        val out = steps.map { m ->
            val s = m.roundabout
            if (m.type != ManeuverType.ROUNDABOUT || m.leavesRoundabout || s == null || s.entryLanes != null || s.mini) return@map m
            val e = entries.minByOrNull { it.at.distanceTo(m.location) }
            if (e == null || e.at.distanceTo(m.location) >= 40) return@map m
            changed = true
            m.copy(roundabout = s.copy(entryLanes = e.lanes))
        }.toMutableList()
        return if (changed) out else null
    }

    fun settle(route: Route): Route {
        val r = route.deep()
        val cum = Geo.cumulative(route.polyline)
        for (i in r.maneuvers.indices) {
            val m = r.maneuvers[i]
            if (m.type != ManeuverType.ROUNDABOUT) continue
            if (m.leavesRoundabout) {
                if (i > 0 && r.maneuvers[i - 1].type == ManeuverType.ROUNDABOUT) m.roundabout = r.maneuvers[i - 1].roundabout
                continue
            }
            val off = wayOff(r.maneuvers, i)
            val out = sketchOut(r, cum, i, Geo.drivesOnLeft(m.location)) ?: exitAngle(route.polyline, cum, m.alongMeters, off) ?: continue
            val s = m.roundabout
            // A sketch that counts a different exit from the words is drawn again with the spoken count.
            m.roundabout = if (s != null && s.taken in s.exits.indices && angleGap(s.exits[s.taken], out) < 50 && (m.exit == null || s.taken + 1 == m.exit)) aim(s, out)
            else spread(out, m.exit ?: 1, Geo.drivesOnLeft(m.location))
            m.roundabout = headed(m.roundabout?.copy(outHead = null), r, cum, i)
        }
        return r
    }

    /**
     * Where a sketch puts your exit: how far round the line goes on the circle, or (when that can't
     * be read) which way the route heads once off.
     */
    fun sketchOut(route: Route, cum: DoubleArray, i: Int, clockwise: Boolean): Double? {
        val m = route.maneuvers[i]
        val off = wayOff(route.maneuvers, i)
        val next = route.maneuvers.getOrNull(i + 1)?.location
        return ringPosition(route.polyline, cum, m.alongMeters, off, clockwise, m.location, next)
            ?: routeTurn(route.polyline, cum, m.alongMeters, off, m.location, next)
    }

    /** [s] with the arrow pointing the way the route heads off (see [RoundaboutShape.outHead]). */
    private fun headed(s: RoundaboutShape?, route: Route, cum: DoubleArray, i: Int): RoundaboutShape? {
        if (s == null || s.outHead != null) return s
        val m = route.maneuvers[i]
        return routeTurn(route.polyline, cum, m.alongMeters, wayOff(route.maneuvers, i), m.location, route.maneuvers.getOrNull(i + 1)?.location)
            ?.let { s.copy(outHead = it) } ?: s
    }

    /**
     * Which way the route heads once off the roundabout against the way it came in, in the picture's
     * angles (straight on 0, right 90): the road just before the circle and just after it. Null when
     * the line is too short either side.
     */
    fun routeTurn(line: List<LatLng>, cum: DoubleArray, along0: Double, leaving0: Double?, enter: LatLng? = null, exit: LatLng? = null): Double? {
        if (leaving0 == null || cum.isEmpty() || line.size < 2) return null
        val along = enter?.let { onLine(it, line, cum, along0) } ?: along0
        val leaving = exit?.let { onLine(it, line, cum, leaving0) } ?: leaving0
        if (along < 45 || leaving + 45 > cum.last()) return null
        val inHd = Geo.bearing(Geo.point(line, along - 45, cum), Geo.point(line, along - 5, cum))
        val outHd = Geo.bearing(Geo.point(line, leaving + 5, cum), Geo.point(line, leaving + 45, cum))
        return norm(outHd - inHd)
    }

    /**
     * How far the road turns away from straight out of the circle once you're off ([leaving]): plus
     * right, minus left. Straight out is square to the way round just before the exit (traffic going
     * round clockwise has the middle on its right). Taken over the 80 m after the exit, about what the
     * map shows there. [travel] is how far round the exit is. Null when the line is too short either
     * side, or the roundabout is an ordinary-sized one.
     */
    fun felt(
        line: List<LatLng>, cum: DoubleArray, along0: Double, leaving0: Double?, travel: Double?, clockwise: Boolean,
        enter: LatLng? = null, exit: LatLng? = null,
    ): Double? {
        if (leaving0 == null || cum.isEmpty() || line.size < 2) return null
        // Step distances can run a little late on long drives: find the points on the line itself.
        val along = enter?.let { onLine(it, line, cum, along0) } ?: along0
        val leaving = exit?.let { onLine(it, line, cum, leaving0) } ?: leaving0
        if (along < 50 || leaving <= along || leaving + 40 > cum.last()) return null
        // Only big roundabouts (motorway junctions, gyratories): on an ordinary one the road you take is
        // what counts, and a 1st exit well to the left that soon bends straight must still point left
        // (Stoneham Lane, 0.9.2). Size from the way round: distance driven on it against how far round.
        val arc = leaving - along
        if (travel != null && travel > 10 && arc / (travel * PI / 180) < 45) return null
        if (travel == null && arc < 90) return null
        if (leaving - along < 12) return null
        val round = Geo.bearing(Geo.point(line, leaving - 12, cum), Geo.point(line, leaving - 1, cum))
        val straightOut = norm(if (clockwise) round - 90 else round + 90)
        val outHd = Geo.bearing(Geo.point(line, leaving + 15, cum), Geo.point(line, min(leaving + 90, cum.last()), cum))
        // Never so far that the arrow turns back over the circle.
        return max(-75.0, min(75.0, signedGap(straightOut, outHd)))
    }

    /**
     * Where the route comes off the roundabout, read off the route line itself: how far it turns going
     * round, from the way in ([along]) to the way off ([leaving], the "exit the roundabout" step), in the
     * picture's angles (the way in at 180, straight across at 0). Going round any roundabout, round or
     * square or long, the road turns by just as much as you go round it (counting only the turning the
     * way traffic goes, so the turns in and out don't count). For when OpenStreetMap's layout
     * isn't there or doesn't agree: the road's heading once off can be far from where it leaves, and a 1st
     * exit was drawn on the right. Null when the line doesn't go round the way traffic does.
     */
    fun ringPosition(
        line: List<LatLng>, cum: DoubleArray, along: Double, leaving: Double?, clockwise: Boolean,
        enter: LatLng? = null, exit: LatLng? = null,
    ): Double? {
        if (leaving == null || cum.isEmpty() || line.size < 2) return null
        // The open router's step distances run a little long against the line (about 0.2%, so 60 m
        // after 30 km): put the two step points back on the line where they really are.
        val from = enter?.let { onLine(it, line, cum, along) } ?: along
        val to = exit?.let { onLine(it, line, cum, leaving) } ?: leaving
        if (!(to >= from + 15) || to > from + 1500 || to > cum.last() + 1) return null
        // The line's own corners between the two points, thinned to 4 m apart: rounded coordinates
        // wobble by a metre and would add up.
        val pts = mutableListOf(Geo.point(line, from, cum))
        for (k in line.indices) {
            if (cum[k] <= from + 0.5 || cum[k] >= to - 0.5) continue
            if (line[k].distanceTo(pts.last()) >= 4) pts.add(line[k])
        }
        val end = Geo.point(line, to, cum)
        if (pts.size > 1 && end.distanceTo(pts.last()) < 4) pts.removeAt(pts.size - 1)
        pts.add(end)
        // A ring that is round: the angle round its middle, from where you join to where you leave.
        if (pts.size >= 4) {
            OSRM.fitCircle(pts)?.let { c ->
                val r = pts.sumOf { it.distanceTo(c) } / pts.size
                val worst = pts.maxOf { abs(it.distanceTo(c) - r) }
                if (worst <= 0.1 * r + 1.5) {
                    var swept = 0.0
                    for (k in 1 until pts.size) swept += Geo.signedGap(Geo.bearing(c, pts[k - 1]), Geo.bearing(c, pts[k]))
                    val travel = if (clockwise) swept else -swept
                    if (travel !in 10.0..400.0) return null
                    // A short stretch fits a circle whatever it is: there, a line that cuts across a
                    // small roundabout must also agree with the turn from the road in to the road out.
                    if (to - from < 40 && crossesInstead(line, cum, from, to, travel, clockwise)) return null
                    return norm(if (clockwise) 180 + travel else 180 - travel)
                }
            }
        }
        // Any other shape (square, long): going round, the road turns by as much as you go round.
        // Only the turning the way traffic goes counts: the turns in and out go the other way.
        var turned = 0.0
        for (k in 1 until pts.size - 1) {
            val g = Geo.signedGap(Geo.bearing(pts[k - 1], pts[k]), Geo.bearing(pts[k], pts[k + 1]))
            turned += if (clockwise) max(0.0, g) else min(0.0, g)
        }
        val travel = if (clockwise) turned else -turned
        if (travel < 10 || travel > 400) return null
        // A line that cuts across a small roundabout instead of going round it (Google's often does)
        // turns far less than the way round: then the turn from the road in to the road out says more.
        if (crossesInstead(line, cum, from, to, travel, clockwise)) return null
        return norm(if (clockwise) 180 + travel else 180 - travel)
    }

    /** The turn from the road in to the road out is far from [travel] round: the line cut across. */
    private fun crossesInstead(line: List<LatLng>, cum: DoubleArray, from: Double, to: Double, travel: Double, clockwise: Boolean): Boolean {
        if (from < 40 || to + 40 > cum.last()) return false
        val inHd = Geo.bearing(Geo.point(line, from - 40, cum), Geo.point(line, from - 3, cum))
        val outHd = Geo.bearing(Geo.point(line, to + 3, cum), Geo.point(line, to + 40, cum))
        val g = signedGap(inHd, outHd)
        val roads = norm(180 + if (clockwise) g else -g)
        return angleGap(norm(travel), roads) > 70
    }

    /** Where [p] sits on [line], looking near [approx] meters along it (within 150 m and 1%). */
    private fun onLine(p: LatLng, line: List<LatLng>, cum: DoubleArray, approx: Double): Double? {
        val slack = 150 + approx * 0.01
        var a = 0
        while (a < line.size - 1 && cum[a + 1] < approx - slack) a++
        var b = a
        while (b < line.size - 1 && cum[b] < approx + slack) b++
        val pr = Geo.project(p, line, cum, a, b)
        return if (pr.offset <= 25) pr.along else null
    }

    /** [shape] with your exit turned to point at [out]; the other roads move round with it in the same order. */
    fun aim(shape: RoundaboutShape, out: Double): RoundaboutShape {
        if (shape.taken !in shape.exits.indices) return shape
        val cw = shape.clockwise
        fun travel(a: Double, nth: Int = 1): Double = RoundaboutShape.full(norm(if (cw) a - 180 else 180 - a), nth)
        fun angle(t: Double) = norm(if (cw) 180 + t else 180 - t)
        val from = travel(shape.exits[shape.taken], shape.taken + 1)
        if (from >= 345) return shape
        val to = min(max(travel(out, shape.taken + 1), 10.0), 350.0)
        fun move(a: Double): Double {
            val t = travel(a)
            return angle(if (t <= from) t * to / from else to + (t - from) * (375 - to) / (375 - from))
        }
        return shape.copy(
            exits = shape.exits.indices.map { if (it == shape.taken) angle(to) else move(shape.exits[it]) },
            entriesOnly = shape.entriesOnly.map { move(it) },
        )
    }

    private fun ringAt(ways: List<Way>, entry: LatLng): Pair<List<Way>, Set<Long>>? {
        val rings = ways.filter { it.isRing }
        val first = rings.minByOrNull { distance(entry, it) } ?: return null
        if (distance(entry, first) >= 40) return null
        val ring = mutableListOf(first)
        val nodes = first.nodes.toMutableSet()
        var grew = true
        while (grew) {
            grew = false
            for (w in rings) {
                if (ring.any { it.id == w.id } || w.nodes.none { it in nodes }) continue
                ring.add(w)
                nodes.addAll(w.nodes)
                grew = true
            }
        }
        return ring to nodes
    }

    /** Where [line] comes off the roundabout it enters at [along]: the first point more than 20 m from the circle. */
    fun leaving(ways: List<Way>, entry: LatLng, line: List<LatLng>, cum: DoubleArray, along: Double): Double? {
        val (ring, _) = ringAt(ways, entry) ?: return null
        val total = cum.last()
        var d = along + 10
        while (d < min(total, along + 2500)) {
            val p = Geo.point(line, d, cum)
            if (ring.all { distance(p, it) > 20 }) return max(along + 10, d - 15)
            d += 4
        }
        return null
    }

    /** Where the route comes off the roundabout entered at step [i]: the "exit roundabout" step after it. */
    fun wayOff(steps: List<Maneuver>, i: Int): Double? =
        if (i + 1 < steps.size && steps[i + 1].leavesRoundabout) steps[i + 1].alongMeters else null

    /** The lanes of the road the route comes in on, just before the roundabout. Null when the map doesn't say. */
    fun entryLanes(ways: List<Way>, line: List<LatLng>, cum: DoubleArray, along: Double): Pair<Int, List<String>?>? {
        if (along <= 30) return null
        val p = Geo.point(line, along - 15, cum)
        val back = Geo.point(line, along - 30, cum)
        val roads = ways.filter { !it.isRing && it.tags["highway"] != null }
        val w = roads.minByOrNull { distance(p, it) } ?: return null
        if (distance(p, w) >= 10) return null
        fun count(k: String) = w.tags[k]?.trim()?.toIntOrNull()
        val n: Int?
        val turns: String?
        if (onewayDirection(w.tags) != 0) {
            n = count("lanes")
            turns = w.tags["turn:lanes"]
        } else {
            val forward = Geo.project(p, w.points).along > Geo.project(back, w.points).along
            n = count(if (forward) "lanes:forward" else "lanes:backward") ?: count("lanes")?.let { max(1, it / 2) }
            turns = w.tags[if (forward) "turn:lanes:forward" else "turn:lanes:backward"]
        }
        val arrows = turns?.split("|")?.map { it.trim() }
        if (n == null || n !in 1..6) return null
        return n to (if (arrows?.size == n && arrows.any { it.isNotEmpty() && it != "none" }) arrows else null)
    }

    /** [exit] exits, the last one at [out] and the ones before it spaced evenly on the way round. */
    fun spread(out: Double, exit: Int, clockwise: Boolean): RoundaboutShape {
        val n = max(exit, 1)
        val t = norm(if (clockwise) out - 180 else 180 - out)
        // Only one exit pointing back the way you came: all the way round, not a stub beside the way in.
        val travel = if (n == 1 && t < 15) t + 360 else RoundaboutShape.full(t, n)
        val exits = (1..n).map { k ->
            val d = travel * k / n
            norm(if (clockwise) 180 + d else 180 - d)
        }
        return RoundaboutShape(exits, n - 1, clockwise = clockwise, complete = false)
    }

    /**
     * Which way [line] leaves the roundabout it reaches at [along], degrees clockwise from straight
     * ahead (0 straight on, 90 right, 270 left, 180 back).
     */
    fun exitAngle(line: List<LatLng>, cum: DoubleArray, along: Double, leaving: Double? = null): Double? {
        val total = cum.last()
        fun heading(a: Double, b: Double): Double? {
            val p = Geo.point(line, max(0.0, a), cum)
            val q = Geo.point(line, min(total, b), cum)
            return if (p.distanceTo(q) > 3) Geo.bearing(p, q) else null
        }
        val into = heading(along - 40, along - 6) ?: return null
        if (leaving != null && leaving > along && leaving < along + 1500 && leaving + 30 < total) {
            heading(leaving + 5, min(total, leaving + 65))?.let { return norm(it - into) }
        }
        val start = along + 6
        val steady = 5.0
        var d = start
        while (d + 40 <= min(total, start + 1000)) {
            val h = heading(d, d + 40)
            if (h != null) {
                var ok = true
                var a = d
                while (a < d + 40) {
                    val s = heading(a, a + 10)
                    if (s == null || angleGap(s, h) >= steady) { ok = false; break }
                    a += 10
                }
                if (ok) return norm(h - into)
            }
            d += 4
        }
        if (total < start + 60) return heading(along + 10, total)?.let { norm(it - into) }
        return heading(start, start + 60)?.let { norm(it - into) }
    }

    /** Mini-roundabouts on the route, from OpenStreetMap; each one crossed becomes a roundabout step. */
    suspend fun addMinis(route: Route): Route? = addMinisOrFail(route).first

    /** [addMinis], and whether OpenStreetMap didn't answer at all (worth asking again). */
    suspend fun addMinisOrFail(route: Route): Pair<Route?, Boolean> {
        var r: Route? = null
        var failed = false
        for (part in miniParts(route)) {
            val (found, silent) = addMinisOrFail(r ?: route, part)
            if (found != null) r = found
            failed = failed || silent
        }
        return r to failed
    }

    /** The route's line in stretches short enough to ask about one at a time, in driving order, each starting where the last ended. */
    fun miniParts(route: Route): List<List<LatLng>> {
        if (route.mode != TravelMode.DRIVE || route.polyline.size < 2) return emptyList()
        val line = mutableListOf(route.polyline[0])
        for (p in route.polyline.drop(1)) if (line.last().distanceTo(p) >= 40) line.add(p)
        line.add(route.polyline.last())
        return (0 until line.size - 1 step MINI_POINTS).map { line.subList(it, minOf(it + MINI_POINTS + 1, line.size)).toList() }
    }
    private const val MINI_POINTS = 2000

    /** [addMinisOrFail] for only the stretch [part] of the route. */
    suspend fun addMinisOrFail(route: Route, part: List<LatLng>): Pair<Route?, Boolean> {
        val coords = part.joinToString(",") { fmt("%.5f,%.5f", it.lat, it.lng) }
        val q = "[out:json][timeout:25];node[\"highway\"=\"mini_roundabout\"](around:15,$coords)->.m;.m out;" +
            "way(bn.m)[\"highway\"][\"highway\"!~\"^(footway|cycleway|path|pedestrian|steps|bridleway|corridor|construction|proposed|platform)$\"];out geom;"
        val data = Overpass.query(q) ?: return null to true
        val minis = parseNodes(data)
        if (minis.isEmpty()) return null to false
        return withMinis(route, minis, parse(data)) to false
    }

    fun parseNodes(data: ByteArray): List<Pair<Long, LatLng>> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return elements.mapNotNull { e ->
            if (e["type"] != "node") return@mapNotNull null
            val id = e["id"].long() ?: return@mapNotNull null
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lon = e["lon"].num() ?: return@mapNotNull null
            id to LatLng(lat, lon)
        }
    }

    fun withMinis(route: Route, minis: List<Pair<Long, LatLng>>, ways: List<Way>): Route? {
        val r = route.deep()
        val cum = Geo.cumulative(route.polyline)
        val total = cum.last()
        var changed = false
        for ((id, at) in minis) {
            val clockwise = Geo.drivesOnLeft(at)
            val p = Geo.project(at, route.polyline, cum)
            if (!(p.offset < 15 && p.along > 20 && p.along < total - 30)) continue
            val s = miniShape(id, at, ways, route.polyline, cum, p.along, clockwise) ?: continue
            val n = s.first.taken + 1
            val near = r.maneuvers.indices.filter { abs(r.maneuvers[it].alongMeters - p.along) < 30 && !r.maneuvers[it].silent }
            if (near.any { r.maneuvers[it].type == ManeuverType.ROUNDABOUT }) continue
            val i = near.firstOrNull { r.maneuvers[it].type != ManeuverType.DEPART && r.maneuvers[it].type != ManeuverType.ARRIVE }
            if (i != null) {
                val m = r.maneuvers[i]
                val road = m.road
                m.type = ManeuverType.ROUNDABOUT
                m.exit = n
                m.roundabout = s.first
                m.lanes = emptyList()
                m.laneHint = null
                m.instruction = OSRM.instruction("roundabout", null, road, n, TravelMode.DRIVE)
            } else {
                val k = r.maneuvers.indexOfLast { it.alongMeters <= p.along }.let { if (it < 0) 0 else it }
                val current = r.maneuvers.subList(0, k + 1).lastOrNull { it.road != null }?.road
                val onto = s.second?.takeIf { it != current }
                val m = Maneuver(ManeuverType.ROUNDABOUT, OSRM.instruction("roundabout", null, onto, n, TravelMode.DRIVE),
                    Geo.point(route.polyline, p.along, cum), p.along, 0.0, s.second ?: current, exit = n, roundabout = s.first)
                if (k + 1 < r.maneuvers.size) m.distanceMeters = r.maneuvers[k + 1].alongMeters - p.along
                r.maneuvers[k].distanceMeters = p.along - r.maneuvers[k].alongMeters
                r.maneuvers.add(k + 1, m)
            }
            changed = true
        }
        return if (changed) r else null
    }

    /** The picture of mini-roundabout [id]: every road meeting at the point, the way in at the bottom. */
    fun miniShape(id: Long, center: LatLng, ways: List<Way>, line: List<LatLng>, cum: DoubleArray, along: Double, clockwise: Boolean): Pair<RoundaboutShape, String?>? {
        data class A(val angle: Double, val canExit: Boolean, val name: String?)
        val arms = mutableListOf<A>()
        for (w in ways) {
            val oneway = onewayDirection(w.tags)
            for ((i, n) in w.nodes.withIndex()) {
                if (n != id) continue
                for (dir in listOf(1, -1)) {
                    var j = i + dir
                    while (j >= 0 && j < w.points.size && w.points[j].distanceTo(center) < 15 && j + dir >= 0 && j + dir < w.points.size) j += dir
                    if (j < 0 || j >= w.points.size || w.points[j].distanceTo(center) <= 2) continue
                    arms.add(A(Geo.bearing(center, w.points[j]), oneway == 0 || oneway == dir, w.tags["name"] ?: w.tags["ref"]))
                }
            }
        }
        if (arms.size < 3) return null
        val back = Geo.point(line, max(0.0, along - 20), cum)
        val ahead = Geo.point(line, along + 20, cum)
        if (back.distanceTo(center) <= 5 || ahead.distanceTo(center) <= 5) return null
        val inAngle = Geo.bearing(center, back)
        val outAngle = Geo.bearing(center, ahead)
        val entry = arms.indices.minByOrNull { angleGap(arms[it].angle, inAngle) } ?: return null
        if (angleGap(arms[entry].angle, inAngle) >= 45) return null
        fun rel(a: Double) = norm(a - arms[entry].angle + 180)
        fun travel(r: Double): Double {
            val t = norm(if (clockwise) r - 180 else 180 - r)
            return if (t < 15) t + 360 else t
        }
        val exits = arms.indices.filter { it != entry && arms[it].canExit }.sortedBy { travel(rel(arms[it].angle)) }
        val taken = exits.indices.minByOrNull { angleGap(arms[exits[it]].angle, outAngle) } ?: return null
        if (angleGap(arms[exits[taken]].angle, outAngle) >= 45) return null
        val inOnly = arms.indices.filter { it != entry && !arms[it].canExit }.map { rel(arms[it].angle) }
        val shape = RoundaboutShape(exits.map { rel(arms[it].angle) }, taken, inOnly, clockwise, true, mini = true)
        return shape to arms[exits[taken]].name
    }

    suspend fun fetch(spots: List<LatLng>): ByteArray? {
        val around = spots.take(SPOTS).joinToString("") {
            fmt("way[\"junction\"~\"^(roundabout|circular)$\"](around:35,%.6f,%.6f);", it.lat, it.lng)
        }
        // A big roundabout is often mapped as ten or more short pieces, and only the ones near the way in
        // are within 35 m: the rest are found piece by piece through the points they share, or the circle
        // comes back half drawn, with half its exits (Windhover, Bursledon: 10 pieces).
        val ring = "[\"junction\"~\"^(roundabout|circular)$\"]"
        val grow = "node(w.r)->.g;way(bn.g)$ring->.h;(.r;.h;)->.r;".repeat(8)
        val q = "[out:json][timeout:25];($around)->.r;$grow.r out geom;node(w.r)->.n;" +
            "way(bn.n)[\"highway\"][\"highway\"!~\"^(footway|cycleway|path|pedestrian|steps|bridleway|corridor|construction|proposed|platform|bus_guideway|escape|raceway)$\"];out geom;"
        return Overpass.query(q)
    }

    fun parse(data: ByteArray): List<Way> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        val seen = HashSet<Long>()
        val out = mutableListOf<Way>()
        for (e in elements) {
            if (e["type"] != "way") continue
            val id = e["id"].long() ?: continue
            if (!seen.add(id)) continue
            val nodes = e["nodes"].asList()?.mapNotNull { it.long() } ?: continue
            val geom = e["geometry"].asMaps() ?: continue
            if (geom.size != nodes.size || nodes.size < 2) continue
            val pts = geom.mapNotNull { g ->
                val lat = g["lat"].num()
                val lon = g["lon"].num()
                if (lat != null && lon != null) LatLng(lat, lon) else null
            }
            if (pts.size != nodes.size) continue
            out.add(Way(id, nodes, pts, e.tags()))
        }
        return out
    }

    /** The roundabout entered at [entry]: the ring ways near it and every road touching them. */
    fun shape(ways: List<Way>, entry: LatLng, line: List<LatLng>, cum: DoubleArray, along: Double, clockwise: Boolean, exitNumber: Int?): RoundaboutShape? {
        val (ring, nodes) = ringAt(ways, entry) ?: return null
        var sx = 0.0
        var sy = 0.0
        var total = 0.0
        for (w in ring) for (k in 1 until w.points.size) {
            val a = w.points[k - 1]
            val b = w.points[k]
            val len = a.distanceTo(b)
            sx += (a.lat + b.lat) / 2 * len
            sy += (a.lng + b.lng) / 2 * len
            total += len
        }
        if (total <= 10) return null
        val center = LatLng(sx / total, sy / total)
        val all = ring.flatMap { it.points }
        val radius = all.sumOf { it.distanceTo(center) } / all.size
        if (radius <= 3 || radius >= 250) return null
        var arms = mutableListOf<Arm>()
        val reach = radius + max(15.0, radius * 0.5)
        for (w in ways) {
            if (w.isRing) continue
            val access = w.tags["access"] ?: w.tags["motor_vehicle"]
            if (access != null && access in setOf("no", "private")) continue
            val oneway = onewayDirection(w.tags)
            for ((i, n) in w.nodes.withIndex()) {
                if (n !in nodes) continue
                val p = w.points[i]
                for (dir in listOf(1, -1)) {
                    val j = i + dir
                    if (j < 0 || j >= w.nodes.size || w.nodes[j] in nodes) continue
                    val leaves = oneway == 0 || oneway == dir
                    val comes = oneway == 0 || oneway == -dir
                    // Counted in order by where it touches the circle; drawn where the road is a little
                    // way out: roads leave and join at a slant, so the touching point sits well round
                    // from where the road goes (every exit came out drawn turned back against the traffic).
                    // Drawn the way the road itself heads off the circle: UK roads leave and join at a
                    // slant, and drawing them where they touch put every arrow about 30 degrees too far
                    // left of the road you actually take (271 roundabouts, 2026-12-27).
                    val q = outAlong(ways, w, i, dir, nodes, center, reach)
                    val heads = if (q != null && q.distanceTo(p) > 5) Geo.bearing(p, q) else Geo.bearing(center, p)
                    arms.add(Arm(Geo.bearing(center, p), leaves, comes, w.tags["ref"] ?: w.tags["name"], w.id, heads, p))
                }
            }
        }
        arms = merge(arms).toMutableList()
        if (arms.isEmpty()) return null
        // Where the route comes in, from the line itself just outside the circle: the step's own point
        // can sit anywhere on or in the circle (on small roundabouts often well round), and every road
        // was then drawn turned by that much (a right turn's exit drawn straight on).
        val inAt0 = enteringAt(line, cum, along, center, radius)
        val entryFar = Geo.bearing(center, inAt0?.let { Geo.point(line, it, cum) } ?: entry)
        val entryAngle = Geo.bearing(center, enteringAt(line, cum, along, center, radius, radius + max(4.0, radius * 0.1))?.let { Geo.point(line, it, cum) } ?: entry)
        // The road you come in on, by the way under the route just before the circle: its way back out
        // is the last "exit" (all the way round), however the two maps' points sit a few metres apart.
        val inWay = if (along > 30) Geo.point(line, along - 15, cum).let { p ->
            ways.filter { !it.isRing && it.tags["highway"] != null }.minByOrNull { distance(p, it) }?.takeIf { distance(p, it) < 10 }?.id
        } else null
        val inHeading = inAt0?.takeIf { it >= 40 }?.let { a -> Geo.bearing(Geo.point(line, a - 40, cum), Geo.point(line, a, cum)) }
            ?: norm(entryFar + 180)
        // Your own road's way back out heads back the way you came: the same road carrying on as a slip
        // road just round from you is the 1st exit (M27 J9's slip, counted as all the way round).
        val own = arms.filter { inWay != null && it.way == inWay && angleGap(it.angle, entryAngle) < 40 && angleGap(norm(it.far - inHeading), 180.0) < 50 }.toSet()
        fun rel(a: Double) = norm(a - entryAngle + 180)
        fun travel(r: Double): Double {
            val t = norm(if (clockwise) r - 180 else 180 - r)
            // Only a road right on the way in is your own road's way back out. One a little way round is
            // the 1st exit: a slip road or side road just past the give-way line (Pylands Lane, 10 degrees
            // round, was counted last and every exit after it came out one too low).
            return if (t < 5) t + 360 else t
        }
        val outPoint = leavingPoint(line, cum, along, center, radius) ?: return null
        val outAngle = rel(Geo.bearing(center, outPoint))
        // A road you leave by that touches the circle just behind where you join is a slip road that
        // skips the circle (a left turn lane): the 1st exit, not all the way round (M27 J9).
        val skip = arms.filter { it.canExit && it !in own }.minByOrNull { angleGap(rel(it.angle), outAngle) }
            ?.takeIf { a ->
                // Only for a 1st exit, and only when the route really doesn't drive round: it is off
                // again within about a fifth of the way round (a U-turn drives all the way round).
                val off = leavingAt(line, cum, along, center, radius, radius + max(4.0, radius * 0.1))
                exitNumber == 1 && angleGap(rel(a.angle), outAngle) < 50 && travel(rel(a.angle)) > 300 &&
                    off != null && off - along < radius * 1.3 + 20
            }
        fun order(a: Arm) = if (a in own) 400.0 else if (a == skip) travel(rel(a.angle)) - 360 else travel(rel(a.angle))
        val outArms = arms.filter { it.canExit }.sortedBy { order(it) }
        val exits = outArms.map { rel(it.angle) }
        if (exits.isEmpty()) return null
        val taken = skip?.let { outArms.indexOf(it) } ?: exits.indices.minByOrNull { angleGap(exits[it], outAngle) } ?: return null
        if (angleGap(exits[taken], outAngle) >= 50) return null
        // Each road the way it heads, against the way you're heading as you come in (straight on at the
        // top), kept in the order counted above. Without the line before the circle, the way in's own
        // direction from the middle stands in.
        fun relFar(a: Double) = norm(a - inHeading)
        fun farTravel(a: Double) = norm(if (clockwise) relFar(a) - 180 else 180 - relFar(a))
        // Your own exit the way the route itself heads off: the map's road can split, curl or run on
        // past a slip road, the route can't (a 1st exit drawn back down to the left, a U-turn as a right).
        val routeFar = if (outArms[taken] in own) norm(inHeading + 180) else outArms[taken].at?.let { p ->
            // Where the route passes the road's own point on the circle (the last time, if it passes
            // twice), then the 15 to 40 m after it.
            var best = Double.MAX_VALUE; var d = along
            val near = mutableListOf<Pair<Double, Double>>()
            while (d <= min(cum.last(), along + radius * 8 + 200)) {
                val e = Geo.point(line, d, cum).distanceTo(p)
                near.add(d to e)
                if (e < best) best = e
                d += 2
            }
            val at = near.lastOrNull { it.second <= best + 2 }?.first ?: -1.0
            val len = max(15.0, min(40.0, radius * 0.5))
            if (best < 25 && at + 3 + len <= cum.last()) Geo.bearing(Geo.point(line, at + 3, cum), Geo.point(line, at + 3 + len, cum)) else null
        }
        // How far round each road is drawn: where it meets the circle, seen the way you're heading
        // as you come in (straight on at the top), in the order counted above.
        fun pos(a: Double) = norm(if (clockwise) relFar(a) - 180 else 180 - relFar(a))
        val seen = outArms.mapIndexed { k, arm ->
            val touch = if (arm in own) 360.0 else order(arm)
            val t = pos(arm.angle)
            listOf(t - 360, t, t + 360).minByOrNull { abs(it - touch) }!!
        }.toMutableList()
        // None on or behind the way in, each a little past the one before.
        for (k in seen.indices) seen[k] = max(seen[k], if (k == 0) 20.0 else seen[k - 1] + 3)
        val drawn = seen.map { t -> norm(if (clockwise) 180 + t else 180 - t) }
        val inOnly = arms.filter { !it.canExit && angleGap(relFar(it.angle), 180.0) > 25 }.map { relFar(it.angle) }
        return RoundaboutShape(drawn, taken, inOnly, clockwise, true, outHead = routeFar?.let { norm(it - inHeading) })
    }

    /**
     * [s] with your exit as number [want] (from 0): when OpenStreetMap has more roads before yours than
     * the directions count, the ones the directions most likely skip go (the one squeezed closest to
     * its neighbour first: the second road of a pair of slip roads, a side road right by the give-way
     * line). When it has fewer, the picture stays as it is (the number in the middle still says the
     * directions' count).
     */
    fun recount(s: RoundaboutShape, want: Int, aim: Double? = null): RoundaboutShape {
        if (s.taken !in s.exits.indices || want >= s.taken) return s
        // The road just before is where the route line really leaves: it was yours all along (the
        // line was read a little late on a flared exit), and nothing needs dropping.
        if (aim != null && want == s.taken - 1 && angleGap(s.exits[want], aim) < 30 && angleGap(s.exits[want], aim) < angleGap(s.exits[s.taken], aim))
            return s.copy(taken = want)
        val keep = aim?.let { a -> s.exits.indices.minByOrNull { angleGap(s.exits[it], a) } }
        val exits = s.exits.toMutableList()
        var taken = s.taken
        fun travel(a: Double) = norm(if (s.clockwise) a - 180 else 180 - a)
        while (taken > want) {
            // Gap from each road before yours back to the one before it (or the way in).
            val nearest = keep?.let { exits.indexOf(s.exits[it]) }
            val drop = (0 until taken).filter { it != nearest }
                .minByOrNull { k -> travel(exits[k]) - (if (k == 0) 0.0 else travel(exits[k - 1])) } ?: break
            exits.removeAt(drop)
            taken--
        }
        return s.copy(exits = exits, taken = taken)
    }

    /** 1 when traffic may only go along the way's node order, -1 only against it, 0 both ways. */
    fun onewayDirection(tags: Map<String, String>): Int = when (tags["oneway"] ?: "") {
        "yes", "true", "1" -> 1
        "-1", "reverse" -> -1
        else -> if (tags["highway"] == "motorway") 1 else 0
    }

    /** A dual carriageway meets the circle twice close together: that's one road in the picture. */
    fun merge(arms: List<Arm>): List<Arm> {
        val list = arms.sortedBy { it.angle }.toMutableList()
        var i = 0
        while (list.size > 1 && i < list.size) {
            val j = (i + 1) % list.size
            val a = list[i]
            val b = list[j]
            val pair = (a.canExit && !a.canEnter && b.canEnter && !b.canExit) || (b.canExit && !b.canEnter && a.canEnter && !a.canExit)
            val sameRoad = a.name == null || b.name == null || a.name == b.name
            if (i != j && pair && sameRoad && angleGap(a.angle, b.angle) < 40) {
                val mid = norm(a.angle + signedGap(a.angle, b.angle) / 2)
                val midFar = norm(a.far + signedGap(a.far, b.far) / 2)
                list[i] = Arm(mid, true, true, a.name ?: b.name, if (a.way == b.way) a.way else 0, midFar, if (a.canExit) a.at else b.at)
                list.removeAt(j)
                if (j < i) i -= 1
            } else i += 1
        }
        return list
    }

    fun leavingPoint(line: List<LatLng>, cum: DoubleArray, along: Double, center: LatLng, radius: Double): LatLng? =
        leavingAt(line, cum, along, center, radius, radius + max(12.0, radius * 0.4))?.let { Geo.point(line, it, cum) }

    /** How far along the line it first gets further than [beyond] from the middle after the roundabout. */
    fun leavingAt(line: List<LatLng>, cum: DoubleArray, along: Double, center: LatLng, radius: Double, beyond: Double): Double? {
        // From where the line is nearest the middle (the step's point can sit before the give-way
        // line, and the road in was then read as the way out), forward to just outside.
        var m = along
        var best = Double.MAX_VALUE
        var d = max(0.0, along - 60)
        while (d <= min(cum.last(), along + 150)) {
            val dist = Geo.point(line, d, cum).distanceTo(center)
            if (dist < best - 0.5) { best = dist; m = d }
            d += 4
        }
        val end = min(cum.last(), m + radius * 8 + 200)
        while (m <= end) {
            if (Geo.point(line, m, cum).distanceTo(center) > beyond) return m
            m += 2
        }
        return null
    }

    /** The last point of the route before the circle, a little outside it: the twin of [leavingPoint]. */
    fun enteringPoint(line: List<LatLng>, cum: DoubleArray, along: Double, center: LatLng, radius: Double): LatLng? =
        enteringAt(line, cum, along, center, radius)?.let { Geo.point(line, it, cum) }

    /** How far along the line [enteringPoint] is. */
    fun enteringAt(line: List<LatLng>, cum: DoubleArray, along: Double, center: LatLng, radius: Double,
                   beyond: Double = radius + max(15.0, radius * 0.5)): Double? {
        // Start from the nearest point on the line to the middle around the step, then walk back.
        var m = along
        var best = Double.MAX_VALUE
        var d = max(0.0, along - 150)
        while (d <= min(cum.last(), along + 150)) {
            val dist = Geo.point(line, d, cum).distanceTo(center)
            if (dist < best - 0.5) { best = dist; m = d }
            d += 4
        }
        if (best > radius + 15) return null
        val stop = max(0.0, m - radius * 8 - 200)
        while (m >= stop) {
            val p = Geo.point(line, m, cum)
            // Just outside the circle: further out, a road that joins at an angle (as most do) is still
            // swinging in, and the way in came out 20-30 degrees early, turning the whole picture.
            if (p.distanceTo(center) > beyond) return m
            m -= 2
        }
        return null
    }

    /**
     * Where road [w] is once [reach] from the middle [c], walking from its point [i] on the circle in
     * direction [dir], on into the next piece of road where the map splits it. Null (use the point on
     * the circle) when it touches the circle again, heads back in, or swings more than 60 degrees
     * round on the way (a service road beside the circle, a petrol station loop): reading those
     * further out would put them out of order.
     */
    private fun outAlong(ways: List<Way>, w0: Way, i0: Int, dir0: Int, ring: Set<Long>, c: LatLng, reach: Double): LatLng? {
        val touch = Geo.bearing(c, w0.points[i0])
        var w = w0; var k = i0 + dir0; var dir = dir0
        var prev = w0.points[i0]
        var far = prev.distanceTo(c)
        var hops = 0
        while (true) {
            if (k !in w.points.indices) {
                // The piece ends: carry on along the next piece from the same end point.
                val end = w.nodes[k - dir]
                val next = ways.firstOrNull { it !== w && !it.isRing && it.tags["highway"] != null && (it.nodes.first() == end || it.nodes.last() == end) }
                if (next == null || ++hops > 4) return null
                w = next
                if (next.nodes.first() == end) { k = 1; dir = 1 } else { k = next.nodes.size - 2; dir = -1 }
                if (k !in w.points.indices) return null
                continue
            }
            if (w.nodes[k] in ring) return null
            val q = w.points[k]
            val d = q.distanceTo(c)
            if (d < far - 3) return null
            if (angleGap(Geo.bearing(c, q), touch) > 60) return null
            if (d >= reach) return toReach(prev, q, c, reach)
            far = max(far, d)
            prev = q
            k += dir
        }
    }

    /** The point between [a] (inside [reach] of [c]) and [b] (outside) at [reach] from [c]. */
    private fun toReach(a: LatLng, b: LatLng, c: LatLng, reach: Double): LatLng {
        var lo = 0.0; var hi = 1.0
        repeat(20) {
            val mid = (lo + hi) / 2
            val p = LatLng(a.lat + (b.lat - a.lat) * mid, a.lng + (b.lng - a.lng) * mid)
            if (p.distanceTo(c) < reach) lo = mid else hi = mid
        }
        return LatLng(a.lat + (b.lat - a.lat) * hi, a.lng + (b.lng - a.lng) * hi)
    }

    fun distance(p: LatLng, w: Way): Double = Geo.project(p, w.points).offset
}
