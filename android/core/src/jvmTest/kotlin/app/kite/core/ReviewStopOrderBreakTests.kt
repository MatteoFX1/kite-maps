package app.kite.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Reviewer's break tests for StopOrder.best (GitHub #110). */
class ReviewStopOrderBreakTests {
    private fun perms(n: Int): List<List<Int>> = if (n == 0) listOf(emptyList()) else
        perms(n - 1).flatMap { p -> (0..p.size).map { i -> p.toMutableList().also { it.add(i, n - 1) } } }

    @Test fun matchesBruteForceOnRandomAsymmetricTables() {
        val r = Random(7)
        for (trial in 0 until 300) {
            val n = 2 + r.nextInt(6)
            val m = Array(n + 2) { DoubleArray(n + 2) { r.nextDouble(10.0, 5000.0) } }
            val nulls = Array(n + 2) { BooleanArray(n + 2) { r.nextInt(10) == 0 } }
            val cost: (Int, Int) -> Double? = { a, b -> if (nulls[a][b]) null else m[a][b] }
            fun c(a: Int, b: Int) = if (a == b) 0.0 else cost(a, b) ?: 1e15
            fun total(o: List<Int>): Double { var t = c(0, o[0] + 1); for (i in 1 until o.size) t += c(o[i - 1] + 1, o[i] + 1); return t + c(o.last() + 1, n + 1) }
            val best = StopOrder.best(n, cost)
            val bf = perms(n).minOf { total(it) }
            assertEquals(n, best.toSet().size)
            assertTrue(total(best) <= bf + 1.0 + 1e-6, "trial $trial n $n: ${total(best)} vs $bf")
        }
    }

    @Test fun heapVisitsEveryOrder() {
        // Only one order is cheap: each n, every possible order once being the cheap one.
        for (n in 2..6) for (target in perms(n)) {
            val next = IntArray(n + 2) { -1 }
            next[0] = target[0] + 1
            for (i in 1 until n) next[target[i - 1] + 1] = target[i] + 1
            next[target.last() + 1] = n + 1
            val got = StopOrder.best(n) { a, b -> if (next[a] == b) 1.0 else 100.0 }
            assertEquals(target, got)
        }
    }

    @Test fun tenStopsThrows() {
        // Navigator.addStop (search along the route) has no 8-stop limit; quickestOrder's runCatching
        // turns this into "Your stops are already in the quickest order".
        assertFailsWith<IllegalArgumentException> { StopOrder.best(10) { _, _ -> 1.0 } }
    }
}
