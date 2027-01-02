package app.kite.core

/**
 * The order of a trip's stops (GitHub #110): moving one by hand, and the quickest order Kite can find.
 * A trip's places in order are its stops and then its destination: the last one is where it ends.
 */
object StopOrder {
    /** [list] with the item at [from] moved to [to]; the same list when either is out of range. */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val out = list.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /**
     * The order of the stops (by index into them) that makes the whole trip quickest, from the start
     * to the end with every stop on the way. [cost] is between the trip's points: 0 is the start, 1..n
     * the stops, n + 1 the end; null when one can't be reached from the other. Every order is tried
     * (Kite takes at most 8 stops: 40,320 orders, a few milliseconds), so the answer is the best one,
     * and the order the stops are in already wins a tie, so nothing moves for no gain.
     */
    fun best(n: Int, cost: (Int, Int) -> Double?): List<Int> {
        if (n <= 1) return (0 until n).toList()
        require(n <= 9) { "too many stops" }
        val big = 1e15
        fun c(a: Int, b: Int) = cost(a, b) ?: big
        // Every leg's cost once, rather than asked for again in each order.
        val m = Array(n + 2) { a -> DoubleArray(n + 2) { b -> if (a == b) 0.0 else c(a, b) } }
        fun total(order: IntArray): Double {
            var t = m[0][order[0] + 1]
            for (i in 1 until order.size) t += m[order[i - 1] + 1][order[i] + 1]
            return t + m[order.last() + 1][n + 1]
        }
        val cur = IntArray(n) { it }
        var bestOrder = cur.copyOf()
        var bestCost = total(cur)
        // Heap's algorithm: every order of the stops, one swap at a time.
        val idx = IntArray(n)
        var i = 0
        while (i < n) {
            if (idx[i] < i) {
                if (i % 2 == 0) { val t = cur[0]; cur[0] = cur[i]; cur[i] = t } else { val t = cur[idx[i]]; cur[idx[i]] = cur[i]; cur[i] = t }
                val t = total(cur)
                // A real gain only (a second, or a metre): two orders as good as each other leave yours as it is.
                if (t < bestCost - 1.0) { bestCost = t; bestOrder = cur.copyOf() }
                idx[i]++
                i = 0
            } else {
                idx[i] = 0
                i++
            }
        }
        return bestOrder.toList()
    }

    /** Straight-line distances, for when the router can't be asked: still far better than no order at all. */
    fun straightCost(points: List<LatLng>): (Int, Int) -> Double? = { a, b -> points[a].distanceTo(points[b]) }

    /**
     * The quickest order for [stops] between [start] and [end], by driving (or walking, cycling) time from
     * the open router's table; by distance as the crow flies when it can't be reached. Indexes into [stops].
     */
    suspend fun bestOrder(start: LatLng, stops: List<LatLng>, end: LatLng, mode: TravelMode): List<Int> {
        if (stops.size <= 1) return stops.indices.toList()
        val points = listOf(start) + stops + end
        val table = runCatching { OSRM.durations(points, mode) }.getOrNull()
        val cost: (Int, Int) -> Double? = if (table != null) { a, b -> table[a][b] } else straightCost(points)
        return best(stops.size, cost)
    }
}
