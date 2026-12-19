package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The second break-it pass's lower-confidence notes, checked. */
class SecondPassMoreTests {
    // A pasted text of links inside links, thousands deep: answered quickly, no stack overflow.
    @Test fun deeplyNestedLinkIsCheap() {
        val sb = StringBuilder()
        repeat(20_000) { sb.append("https://www.google.com/url?continue=") }
        sb.append("https://www.google.com/maps/@51.5,-0.12,15z")
        val t0 = nowMillis()
        MapLinks.parse(Link(sb.toString()))
        assertTrue(nowMillis() - t0 < 2_000, "took ${nowMillis() - t0} ms")
    }

    // A real wrapped link (a consent page around a share link) still opens.
    @Test fun wrappedLinkStillOpens() {
        val t = MapLinks.parse(Link("https://consent.google.com/ml?continue=https://www.google.com/maps/@51.5,-0.12,15z"))
        assertNotNull(t)
    }

    // "Avoid this road" keeps Avoid tolls and Avoid motorways on the way round.
    @Test fun avoidRoadKeepsTheRouteSettings() {
        val a = LatLng(51.5, -0.12); val b = LatLng(51.6, -0.2)
        @Suppress("UNCHECKED_CAST")
        val auto = (Valhalla.avoidBody(a, b, emptyList(), listOf(a), avoidHighways = true, avoidTolls = true)["costing_options"] as Map<String, Any?>)["auto"] as Map<String, Any?>
        assertEquals(0.0, auto["use_tolls"]); assertEquals(0.0, auto["use_highways"])
        assertEquals(null, Valhalla.avoidBody(a, b, emptyList(), listOf(a), false, false)["costing_options"])
    }

    @Test fun offlineSizeInEachLanguage() {
        assertEquals("1.2 GB", OfflineMath.size(1_200_000_000, "en"))
        assertEquals("1,2 Go", OfflineMath.size(1_200_000_000, "fr"))
        assertEquals("66 Mo", OfflineMath.size(66_000_000, "fr"))
        assertEquals("1,2 GB", OfflineMath.size(1_200_000_000, "de"))
    }
}
