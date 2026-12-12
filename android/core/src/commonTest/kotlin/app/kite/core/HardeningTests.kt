package app.kite.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

/** Checks added with 0.8.9: files and links made to trip Kite up, and the faster route sums. */
class HardeningTests {
    @Test fun aFileNestedThousandsDeepIsRefusedNotACrash() {
        val deep = "[".repeat(100_000) + "]".repeat(100_000)
        assertNull(Json.parse(deep))
        assertNull(Json.parse("{\"a\":".repeat(5_000) + "1" + "}".repeat(5_000)))
        assertNull(Backup.decode("{\"file\":\"kite-backup\",\"settings\":" + "[".repeat(50_000) + "}"))
        // Ordinary nesting, deeper than any answer Kite reads, still works.
        assertNotNull(Json.parse("[".repeat(60) + "1" + "]".repeat(60)))
    }

    @Test fun onlyTheRealMapSitesAreFollowed() {
        for (ok in listOf("https://maps.app.goo.gl/abc", "https://goo.gl/maps/x", "https://www.google.com/maps/place/x", "https://google.co.uk/maps",
            "https://maps.google.de/?q=x", "https://www.google.com.au/maps", "https://waze.com/ul?ll=1,2", "https://www.waze.com/live-map",
            "https://maps.apple.com/?ll=1,2", "https://share.google/abc", "https://consent.google.com/x")) {
            assertTrue(MapLinks.trusted(Link(ok)), ok)
        }
        for (bad in listOf("https://goo.gl.example.com/x", "https://evilgoo.gl/x", "https://example.com/waze.com/x", "http://maps.app.goo.gl/abc",
            "https://waze.com.example.org/ul", "https://google.com.example.net/maps", "https://notgoogle.com/maps", "https://192.168.1.1/maps.apple.com",
            "https://maps.apple.com@example.com/x", "geo:51.5,-0.1", "https://google.example/maps")) {
            assertFalse(MapLinks.trusted(Link(bad)), bad)
        }
    }

    @Test fun plainHttpMapLinksBecomeHttps() {
        assertEquals("https://maps.app.goo.gl/abc", MapLinks.link("look http://maps.app.goo.gl/abc")?.raw)
    }

    private fun wiggle(n: Int): List<LatLng> = (0 until n).map { i ->
        // A line that also stands still now and then (two points in the same place), like real routes do.
        val t = (i - (if (i % 7 == 0 && i > 0) 1 else 0)) / 40.0
        LatLng(51.0 + t * 0.01 + sin(t) * 0.002, -1.0 + t * 0.013 + cos(t * 1.3) * 0.002)
    }

    @Test fun cuttingTheLineGivesTheSamePiecesAsTheSlowWay() {
        val line = wiggle(400)
        val cum = Geo.cumulative(line)
        val total = cum.last()
        fun slow(from: Double, to: Double): List<LatLng> {
            if (to <= from) return emptyList()
            val out = mutableListOf(Geo.point(line, from, cum))
            for (i in line.indices) if (cum[i] > from && cum[i] < to) out.add(line[i])
            out.add(Geo.point(line, to, cum))
            return out
        }
        val cuts = listOf(-50.0, 0.0, 1.0, total * 0.25, cum[10], cum[11], total * 0.5, cum[200], total - 1, total, total + 500)
        for (a in cuts) for (b in cuts) assertEquals(slow(a, b), Geo.slice(line, a, b, cum), "from $a to $b")
    }

    @Test fun theQuickNearTheRouteTestNeverMissesANearPoint() {
        // A long line with far-apart points (a motorway), in Britain and far north where squares get narrow.
        for (base in listOf(LatLng(51.0, -1.0), LatLng(69.5, 18.9), LatLng(-33.9, 151.2))) {
            val line = (0 until 120).map { i -> LatLng(base.lat + i * 0.011 + sin(i / 5.0) * 0.004, base.lng + i * 0.017 + cos(i / 3.0) * 0.006) }
            val cum = Geo.cumulative(line)
            for (reach in listOf(35.0, 40.0, 150.0, 600.0)) {
                val corridor = Geo.Corridor(line, reach)
                var near = 0
                var far = 0
                for (k in 0 until 4000) {
                    // Points scattered beside the line, from right on it to a few kilometres off.
                    val on = Geo.point(line, cum.last() * ((k * 37) % 4000) / 4000.0, cum)
                    val p = Geo.destination(on, (k * 73 % 360).toDouble(), (k % 40) * (k % 40) * 3.0)
                    val really = Geo.project(p, line, cum).offset <= reach
                    if (really) { near++; assertTrue(corridor.mayHold(p), "missed a point ${Geo.project(p, line, cum).offset} m from the line (reach $reach)") }
                    else if (!corridor.mayHold(p)) far++
                }
                assertTrue(near > 50, "the test made too few near points")
                assertTrue(far > 500, "the quick test should rule out most far points, ruled out $far")
            }
        }
    }

    @Test fun camerasOnALongRouteAreTheSameWithTheQuickTest() {
        val line = wiggle(3000)
        val cum = Geo.cumulative(line)
        val cams = (0 until 600).map { k ->
            val on = Geo.point(line, cum.last() * k / 600.0, cum)
            RoadCamera(k.toLong(), RoadCamera.Kind.SPEED, Geo.destination(on, (k * 50 % 360).toDouble(), (k % 12) * 9.0), null, null)
        }
        val placed = CameraAlerts.project(cams, line)
        val slow = cams.filter { Geo.project(it.location, line, cum).offset <= 35.0 }.map { it.id }.toSet()
        assertEquals(slow, placed.map { it.camera.id }.toSet())
        assertTrue(slow.size in 100..500)
    }
}
