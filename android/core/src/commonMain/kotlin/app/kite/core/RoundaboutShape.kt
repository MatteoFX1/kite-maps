package app.kite.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A roundabout as you meet it: the way in at the bottom, every road around it by its angle
 * (degrees clockwise from straight ahead, so the way in is at 180), and the exit to take.
 */
data class RoundaboutShape(
    /** Roads you can leave by, in the order you pass them. */
    val exits: List<Double>,
    /** Which of [exits] to take. */
    val taken: Int,
    /** Roads that only come in (one way), drawn faint and not counted. */
    val entriesOnly: List<Double> = emptyList(),
    /** Traffic goes round clockwise (Britain, Ireland and other keep-left countries). */
    val clockwise: Boolean,
    /** False when only the exits up to yours are known. */
    val complete: Boolean,
    /** A mini-roundabout (a painted circle, one lane): no "which lane" advice. */
    val mini: Boolean = false,
    /** Lanes on the road in at the give-way line, when OpenStreetMap says. */
    val entryLanes: Int? = null,
    /** The arrows painted on those lanes, left to right, when OpenStreetMap maps them. */
    val entryArrows: List<String>? = null,
    /**
     * How far the road you leave by turns away from straight out of the circle, soon after the exit:
     * plus to the right, minus to the left. The arrow leaves the circle where the exit really is, then
     * points that way. At big junction roundabouts the slip road often bends hard (M271 to the A35 at
     * Redbridge leaves straight across, then turns right), and an arrow that only showed the spot on
     * the circle pointed the other way from the road on the map. Null on ordinary roundabouts.
     */
    val outBend: Double? = null,
    /**
     * Which way the route itself heads once off the circle, in this picture's angles (straight on 0,
     * right 90). Roads leave at a slant, so where an exit meets the circle and which way it then goes
     * differ: the arrow leaves where the exit is (that's what you count, and what the Highway Code's
     * lanes go by) and points the way you'll actually drive. [forDrawing] turns it into [outBend].
     */
    val outHead: Double? = null,
    /**
     * Where your way in meets the circle as you see it coming up to it, the way you're heading being
     * up: 180 (straight below the middle) for a road that heads at the middle, more or less for one
     * that joins at a slant. Only the picture turns by it; every other angle here keeps the way in at 180.
     */
    val inAt: Double = 180.0,
    /** In a picture from [forDrawing]: where your exit really is, before it was moved apart from others. */
    val realOut: Double? = null,
) {
    /** How far round the exit is, the way traffic goes, from the way in: 15 to 375. */
    fun turn(i: Int): Double {
        val a = exits[i]
        val d = if (clockwise) a - 180 else 180 - a
        val t = ((d % 360) + 360) % 360
        return full(t, i + 1)
    }

    /** The lane the Highway Code says to use when no lanes are mapped: 0 nearest the kerb, 1 nearest the middle. */
    val ruleLane: Int get() = if (headTurn == null) (if (turn(taken) > 200) 1 else 0) else if (turn(taken) > 225 || (turn(taken) > 180 && headTurn!! >= 235)) 1 else 0

    /** How far round the way the route heads off is ([outHead]), like [turn]: 180 straight on. */
    val headTurn: Double? get() = outHead?.let { h -> val d = if (clockwise) h - 180 else 180 - h; ((d % 360) + 360) % 360 }

    /**
     * The lanes to draw when the router has none, left to right: the road's painted arrows when
     * OpenStreetMap maps them, or else by the Highway Code. Null for a one-lane road in or a mini-roundabout.
     */
    fun ruleLanes(leftTraffic: Boolean, hint: String? = null): List<Lane>? {
        if (mini) return null
        var n = entryLanes ?: 2
        if (taken !in exits.indices) return null
        val t = turn(taken)
        val near = if (leftTraffic) "left" else "right"
        val far = if (leftTraffic) "right" else "left"
        if (hint != null) {
            val r = hintLanes(hint, n)
            // Google's advice that needs more lanes than the map says the road has is for another road
            // (it once made a 3-lane road into 4, "use the left 3"): the map's count stands.
            // A count of 1 is often half a two-way road's lanes, with the widening at the give-way line
            // not mapped: there Google's advice is believed.
            if (r != null && (entryLanes == null || entryLanes <= 1 || r.second == n)) {
                n = r.second
                val picked = r.first
                return (0 until n).map { k ->
                    val a = if (entryArrows?.size == n) entryArrows[k].split(";").map { if (it == "through") "straight" else it } else emptyList()
                    val ind = if (a.isNotEmpty() && !a.contains("none")) a
                    else if (k == 0) listOf("left", "straight") else if (k == n - 1) listOf("right", "straight") else listOf("straight")
                    Lane(ind, k in picked)
                }
            }
        }
        if (n <= 1) return null
        val arrows = entryArrows
        // The 1st exit is the left lane's (the Highway Code's "left lane for the first exit"), and where
        // the arrows are painted, the lanes with a left arrow, wherever the exit sits round the circle.
        val first = taken == 0 && t <= 200
        if (arrows != null && arrows.size == n) {
            // Painted arrows show the way each lane goes: matched against the way the route heads off,
            // not the spot on the circle (an exit touching at 11 o'clock that carries straight on is the
            // straight-on lanes', not the left lane's too).
            // Painted arrows are for the exits, so mostly where the exit is; halfway towards where the
            // road then heads, so an exit just left of 12 that carries straight on is the straight-on
            // lanes' and not the left lane's too (Norwich).
            val t = headTurn?.let { h -> (listOf(h - 360, h, h + 360).minByOrNull { abs(it - t) }!! + t) / 2 } ?: t
            val turnsNear = setOf(near, "slight_$near", "sharp_$near")
            val nearArrow = arrows.map { a -> a.split(";").any { it.trim() in turnsNear } }
            val lanes = arrows.mapIndexed { k, a ->
                val ind = a.split(";").filter { it.isNotEmpty() && it != "none" }
                val ok = if (first && nearArrow.any { it }) nearArrow[k] else (if (ind.isEmpty()) listOf("through") else ind).any { d ->
                    when {
                        d.endsWith(near) -> t <= 150
                        d == "through" -> t >= 120 && t <= 240
                        d.endsWith(far) -> t >= 210
                        d == "reverse" -> t >= 300
                        else -> false
                    }
                }
                Lane(
                    if (ind.isEmpty()) listOf("straight") else ind.map {
                        if (it == "through") "straight" else if (it == "reverse") "uturn" else it.replace("_", " ")
                    }, ok,
                )
            }
            if (lanes.any { it.valid }) return lanes
        }
        // Right lane for a road to the right: clearly past 12 o'clock (half past one), or just past 12
        // and then heading off to the right. A 2nd exit just past straight on that carries on straight
        // is still the left lane's (Hamble Lane was shown as the right lane's).
        val right = if (headTurn == null) t > 200 else t > 225 || (t > 180 && headTurn!! >= 235)
        val good: IntRange = when {
            first || t <= 135 -> 0..0
            t > 300 || (right && n < 3) -> (n - 1)..(n - 1)
            right -> (n / 2)..(n - 1)
            // Straight on: the left lane, or the left two on a wide road, never all but one of four.
            else -> 0..minOf(1, n - 2)
        }
        val fromKerb = (0 until n).map { k ->
            val ind = if (k == 0) (if (n == 2) listOf(near, "straight") else listOf(near))
            else if (k == n - 1) listOf(far) else listOf("straight", far)
            Lane(ind, k in good)
        }
        return if (leftTraffic) fromKerb else fromKerb.reversed()
    }

    /**
     * The same roundabout for the small picture: a road a few degrees past the way in (a slip road
     * straight after the give-way line) is moved a little further round, so it doesn't sit on top of
     * the way in and read as a U-turn. Order and everything past 40 degrees stay as they are.
     */
    fun forDrawing(): RoundaboutShape {
        if (exits.isEmpty()) return this
        fun travelOf(a: Double): Double { val d = if (clockwise) a - 180 else 180 - a; return ((d % 360) + 360) % 360 }
        fun angleOf(t: Double): Double { val b = if (clockwise) 180 + t else 180 - t; return ((b % 360) + 360) % 360 }
        val t = exits.indices.map { turn(it) }.toMutableList()
        // A road just past the way in moves a little further round.
        if (t[0] < 40) t[0] = 25 + t[0] * 15 / 40
        // Roads drawn at least 22 degrees apart, in the same order, so a pair of slip roads side by side
        // reads as two roads and not one blob. Squeezed back in if that runs past the way in.
        val keepLast = t.last()
        for (k in 1 until t.size) if (t[k] < t[k - 1] + 22) t[k] = t[k - 1] + 22
        val room = max(keepLast, 335.0)
        if (t.last() > room && t.size > 1) {
            val a0 = t[0]; val span = t.last() - a0
            for (k in t.indices) t[k] = a0 + (t[k] - a0) * (room - a0) / span
        }
        // Your own road's way back out, right by the way in, goes under it rather than beside it as a
        // second stub (unless it's the one you take: a U-turn).
        val drawn = t.mapIndexed { k, v -> if (k == t.lastIndex && k != taken && keepLast >= 340) 180.0 else angleOf(v) }
        // Faint one-way roads in only where they don't sit on top of a road out or the way in.
        val faint = entriesOnly.filter { e ->
            val te = travelOf(e)
            te > 18 && te < 342 && t.none { abs(((it % 360) - te + 540) % 360 - 180) < 18 }
        }
        val bend = if (taken in drawn.indices) outHead?.let { h ->
            val g = ((h - drawn[taken] + 540) % 360) - 180
            // Never so far round that the arrow turns back over the circle.
            max(-75.0, min(75.0, g))
        } ?: outBend else outBend
        return copy(exits = drawn, entriesOnly = faint, realOut = if (taken in drawn.indices) drawn[taken] else null, outBend = bend)
    }

    companion object {
        /**
         * The lanes for roundabout step [m] by the rules above, with the router's lanes (from the same
         * map's painted arrows) as the arrows when the map's own answer gave none. The router's own
         * choice of lanes isn't used: it goes by the way the road heads after the exit, and gave a 1st
         * exit that bends straight on the straight-on lanes ("left 3 of 4"). Null when it's not a
         * roundabout with a picture.
         */
        fun lanesFor(m: Maneuver, leftTraffic: Boolean): List<Lane>? {
            val s = m.roundabout ?: return null
            if (m.type != ManeuverType.ROUNDABOUT || m.leavesRoundabout || s.mini) return null
            val routed = m.lanes
            val use = if (s.entryArrows == null && routed.size > 1 && (s.entryLanes == null || s.entryLanes == routed.size)) {
                s.copy(entryLanes = routed.size, entryArrows = routed.map { l ->
                    l.indications.joinToString(";") { when (it) { "straight" -> "through"; "uturn" -> "reverse"; else -> it.replace(" ", "_") } }
                })
            } else s
            return use.ruleLanes(leftTraffic, m.laneHint)
        }

        /**
         * [t] degrees round to the [nth] exit, read as nearly a full circle when it must be one: an
         * exit pointing back along the way in, or a second or later exit that seems to sit just past
         * the way in (it is the road you came on, reached by going all the way round). A 1st exit a
         * little way round is just that: a road straight after the give-way line.
         */
        fun full(t: Double, nth: Int): Double = if (t < 5 || (nth >= 2 && t < 15) || (nth >= 3 && t < 45)) min(t + 360, 375.0) else t
        /**
         * Which lanes, left to right, Google's lane advice means, out of [count] (raised when the advice
         * needs more). Null for "any lane" or words it doesn't know. Returns the lanes and the new count.
         */
        fun hintLanes(hint: String, count: Int): Pair<IntRange, Int>? {
            var n = count
            val h = hint.lowercase()
            fun number(pattern: String): Int? = Regex(pattern).find(h)?.value?.filter { it.isDigit() }?.toIntOrNull()
            if (h.contains("any lane")) return null
            number("left \\d lanes")?.let { k -> n = maxOf(n, k + 1); return (0..k - 1) to n }
            number("right \\d lanes")?.let { k -> n = maxOf(n, k + 1); return (n - k..n - 1) to n }
            number("lane \\d(st|nd|rd|th) from the left")?.let { k -> n = maxOf(n, k + 1); return (k - 1..k - 1) to n }
            number("lane \\d(st|nd|rd|th) from the right")?.let { k -> n = maxOf(n, k + 1); return (n - k..n - k) to n }
            if (h.contains("left lane")) { n = maxOf(n, 2); return (0..0) to n }
            if (h.contains("right lane")) { n = maxOf(n, 2); return (n - 1..n - 1) to n }
            if (h.contains("middle lane")) return if (n == 3) (1..1) to n else null
            if (h.contains("middle 2 lanes")) return if (n == 4) (1..2) to n else null
            return null
        }
    }
}
