package app.kite.core

import kotlin.math.max

/** Where along the route a stop is, for "You've reached…" (routes don't say where each of their stops sits). */
object StopPoint {
    /** A pin farther than this from the route isn't on it at all. */
    const val farthest = 600.0
    /** Within this the stop is right by the road, and the first place the road comes closest is it. */
    const val beside = 150.0

    /**
     * Metres along [line] of the stop at [pin], looking only at the road still ahead of [traveled]: a
     * later stop beside a road already driven (a petrol station near home, passed on the way out)
     * isn't "reached" back there. Null when the route doesn't go near it.
     *
     * The pin of a big site can sit well off the road the router took to it (Stonehenge's was 231 m).
     * A road past one side of the site can then be nearer the pin than its entrance is, so for those
     * it is the LAST time the road comes about that close: never reached while only driving past.
     */
    fun along(pin: LatLng, line: List<LatLng>, cum: DoubleArray, traveled: Double): Double? {
        if (line.size < 2) return null
        var from = 0
        while (from < line.size - 2 && cum[from + 1] < traveled - 100) from++
        val best = Geo.project(pin, line, cum, from, line.size - 1)
        if (best.offset >= farthest) return null
        if (best.offset < beside) return best.along
        val near = best.offset + 100
        // Back from the end to the last piece of road that close, then on back while it stays close.
        var i = line.size - 2
        while (i > from && Geo.project(pin, line, cum, i, i + 1).offset > near) i--
        val end = i
        while (i > from && Geo.project(pin, line, cum, i - 1, i).offset <= near) i--
        return Geo.project(pin, line, cum, max(i, from), end + 1).along
    }
}
