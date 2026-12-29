package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** GitHub #110: the order of a trip's stops. */
class StopOrderTests {
    @Test fun moveOneEarlierOrLater() {
        val l = listOf("A", "B", "C", "D")
        assertEquals(listOf("C", "A", "B", "D"), StopOrder.move(l, 2, 0))
        assertEquals(listOf("B", "C", "A", "D"), StopOrder.move(l, 0, 2))
        // The destination into the middle: the last stop becomes where the trip ends.
        assertEquals(listOf("A", "B", "D", "C"), StopOrder.move(l, 3, 2))
        assertEquals(listOf("B", "A"), StopOrder.move(listOf("A", "B"), 1, 0))
    }

    @Test fun moveOutOfRangeChangesNothing() {
        val l = listOf("A", "B", "C")
        assertSame(l, StopOrder.move(l, 1, 1))
        assertSame(l, StopOrder.move(l, -1, 0))
        assertSame(l, StopOrder.move(l, 0, 3))
        assertSame(l, StopOrder.move(l, 5, 0))
        val none = emptyList<String>()
        assertSame(none, StopOrder.move(none, 0, 0))
    }

    /** Points along a straight road: 0 is the start, the end at 100 km. */
    private fun line(vararg km: Double): List<LatLng> = km.map { LatLng(50.0 + it / 111.0, -1.0) }

    @Test fun bestOrderAlongOneRoad() {
        // Start at 0 km, end at 100 km; stops picked at 80, 20 and 50 km: visit them on the way, 20, 50, 80.
        val pts = line(0.0, 80.0, 20.0, 50.0, 100.0)
        assertEquals(listOf(1, 2, 0), StopOrder.best(3, StopOrder.straightCost(pts)))
    }

    @Test fun alreadyBestStaysPut() {
        val pts = line(0.0, 10.0, 20.0, 30.0, 40.0)
        assertEquals(listOf(0, 1, 2), StopOrder.best(3, StopOrder.straightCost(pts)))
        // Two orders exactly as good: yours stays (stops at the same spot).
        val same = line(0.0, 10.0, 10.0, 40.0)
        assertEquals(listOf(0, 1), StopOrder.best(2, StopOrder.straightCost(same)))
    }

    @Test fun oneOrNoStop() {
        assertEquals(emptyList(), StopOrder.best(0) { _, _ -> 1.0 })
        assertEquals(listOf(0), StopOrder.best(1) { _, _ -> 1.0 })
    }

    @Test fun eightStopsIsBruteForcedQuickly() {
        // Eight stops round a circle, given in a jumbled order: the best tour goes round it.
        val start = LatLng(51.0, -1.0)
        val ring = (0 until 8).map { k -> val a = k * kotlin.math.PI / 4; LatLng(51.0 + 0.05 * kotlin.math.sin(a), -1.0 + 0.08 * kotlin.math.cos(a)) }
        val jumbled = listOf(3, 7, 0, 5, 2, 6, 1, 4).map { ring[it] }
        val pts = listOf(start) + jumbled + start
        val t0 = nowMillis()
        val order = StopOrder.best(8, StopOrder.straightCost(pts))
        assertTrue(nowMillis() - t0 < 5_000)
        assertEquals((0 until 8).toSet(), order.toSet())
        // Each next stop in the tour is a neighbour on the ring (going round one way or the other).
        val ringIdx = order.map { listOf(3, 7, 0, 5, 2, 6, 1, 4)[it] }
        for (i in 1 until ringIdx.size) {
            val step = (ringIdx[i] - ringIdx[i - 1] + 8) % 8
            assertTrue(step == 1 || step == 7, "not round the ring: $ringIdx")
        }
    }

    @Test fun unreachableLegsAreAvoided() {
        // From the start the router can't reach stop 1 (index 0) directly: it must come second.
        val order = StopOrder.best(2) { a, b -> if (a == 0 && b == 1) null else 10.0 }
        assertEquals(listOf(1, 0), order)
    }

    @Test fun routerTableIsRead() {
        val answer = """{"code":"Ok","durations":[[0,10.5,20],[11,0,null],[19,8,0]]}"""
        val t = assertNotNull(OSRM.parseDurations(answer.encodeToByteArray(), 3))
        assertEquals(10.5, t[0][1])
        assertNull(t[1][2])
        assertNull(OSRM.parseDurations("""{"code":"Ok","durations":[[0,1],[1,0]]}""".encodeToByteArray(), 3))
        assertNull(OSRM.parseDurations("""{"code":"NoTable"}""".encodeToByteArray(), 2))
        assertNull(OSRM.parseDurations("not json".encodeToByteArray(), 2))
    }

    @Test fun wordsInEveryLanguage() {
        val words = listOf("Drag to change the order", "Move up", "Move down", "Best order", "Your stops", "Your stops are already in the quickest order",
            "Stops put in the quickest order", "Couldn't work out the quickest order just now", "Finding the route in this order…", "Couldn't find a route in that order", "No signal: the order stays as it was")
        try {
            for (l in I18n.supported.filter { it != "en" }) {
                I18n.lang = l
                for (w in words) assertTrue(tr(w) != w, "$l lacks \"$w\"")
            }
        } finally { I18n.lang = "en" }
    }
}
