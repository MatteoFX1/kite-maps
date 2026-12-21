package app.kite.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** Choosing another way mid-drive: which of the fresh routes really are another way, and what to call them. */
object RouteChoice {
    /** Whether [other] follows [mine] (the road still to drive) all the way: about as long, and never far from it. */
    fun sameWay(other: List<LatLng>, mine: List<LatLng>): Boolean {
        if (other.size < 2 || mine.size < 2) return other.size < 2
        val a = Geo.length(other); val b = Geo.length(mine)
        if (abs(a - b) > maxOf(300.0, b * 0.03)) return false
        val cum = Geo.cumulative(mine)
        val oc = Geo.cumulative(other)
        return (1..9).all { Geo.project(Geo.point(other, a * it / 10, oc), mine, cum).offset < 80 }
    }

    /** The time bubble on another way: how it compares with carrying on. */
    fun label(seconds: Double, currentSeconds: Double): String {
        val min = ((seconds - currentSeconds) / 60).roundToInt()
        return when {
            // In Kite's language: these go straight onto the map, not through the screen's text.
            min >= 1 -> tr("+%s min", min)
            min <= -1 -> tr("%s min faster", -min)
            else -> tr("Same time")
        }
    }

    /** Where to put a route's bubble: the middle of the longest stretch that only this route uses. */
    fun bubbleSpot(route: List<LatLng>, others: List<List<LatLng>>): LatLng {
        val cum = Geo.cumulative(route)
        val len = cum.last()
        val cums = others.map { Geo.cumulative(it) }
        var bestStart = -1; var bestLen = 0; var start = -1
        val n = 40
        for (i in 1 until n) {
            val pt = Geo.point(route, len * i / n, cum)
            val own = others.indices.none { j -> others[j].size >= 2 && Geo.project(pt, others[j], cums[j]).offset < 120 }
            if (own) { if (start < 0) start = i; if (i - start + 1 > bestLen) { bestLen = i - start + 1; bestStart = start } } else start = -1
        }
        val at = if (bestStart < 0) 0.5 else (bestStart + (bestLen - 1) / 2.0) / n
        return Geo.point(route, len * at, cum)
    }
}
