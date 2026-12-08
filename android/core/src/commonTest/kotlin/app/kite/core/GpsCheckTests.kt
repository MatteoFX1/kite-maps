package app.kite.core

import kotlin.test.*

class GpsCheckTests {
    // About 0.00001° of latitude is 1.1 m.
    private fun north(m: Double) = LatLng(50.9 + m / 111_195.0, -1.4)

    @Test fun keepsNormalDriving() {
        val f = JumpFilter()
        // 30 mph (13.4 m/s), a fix a second.
        for (i in 0..20) assertTrue(f.accept(north(i * 13.4), 8.0, 13.4, 1_000L * i))
    }

    @Test fun dropsSidewaysJump() {
        val f = JumpFilter()
        assertTrue(f.accept(north(0.0), 8.0, 13.4, 0))
        assertTrue(f.accept(north(13.4), 8.0, 13.4, 1_000))
        // Suddenly 200 yd away a second later.
        val jump = LatLng(north(26.8).lat, -1.4 + 183.0 / 70_000.0)
        assertFalse(f.accept(jump, 10.0, 13.4, 2_000))
        assertEquals(1, f.dropped)
        // Back on the road: kept, and measured from the last good fix.
        assertTrue(f.accept(north(40.2), 8.0, 13.4, 3_000))
        assertEquals(0, f.dropped)
    }

    @Test fun motorwaySpeedIsFine() {
        val f = JumpFilter()
        // 80 mph (35.8 m/s) with a fix every 2 s.
        for (i in 0..10) assertTrue(f.accept(north(i * 71.6), 5.0, 35.8, 2_000L * i))
    }

    @Test fun roughFixesAreForgiven() {
        val f = JumpFilter()
        assertTrue(f.accept(north(0.0), 60.0, -1.0, 0))
        // 150 m on, but both fixes unsure by 60 m: could be the same spot.
        assertTrue(f.accept(north(150.0), 60.0, -1.0, 1_000))
    }

    @Test fun sharpFixAfterARoughStartIsKept() {
        val f = JumpFilter()
        // Start-up: a phone mast's guess 1.4 km off, ±2 km, then the real GPS fixes.
        assertTrue(f.accept(north(1_460.0), 2_000.0, -1.0, 0))
        for (i in 1..5) assertTrue(f.accept(north(i * 13.4), 8.0, 13.4, 1_000L * i))
    }

    @Test fun roughFixCantExcuseItsOwnJump() {
        val f = JumpFilter()
        assertTrue(f.accept(north(0.0), 8.0, 13.4, 0))
        // A ±2 km guess 1.4 km away a second later is still thrown away.
        assertFalse(f.accept(north(1_400.0), 2_000.0, -1.0, 1_000))
    }

    @Test fun givesUpAfterAFewSeconds() {
        val f = JumpFilter()
        assertTrue(f.accept(north(0.0), 5.0, 1.0, 0))
        // 2 km away: off a ferry, say. Dropped at first...
        assertFalse(f.accept(north(2_000.0), 5.0, 1.0, 1_000))
        assertFalse(f.accept(north(2_001.0), 5.0, 1.0, 2_000))
        // ...but after 5 s with nothing kept it's believed.
        assertTrue(f.accept(north(2_002.0), 5.0, 1.0, 5_000))
        assertTrue(f.accept(north(2_003.0), 5.0, 1.0, 6_000))
    }

    @Test fun afterATunnelTheNewPlaceIsTaken() {
        val f = JumpFilter()
        assertTrue(f.accept(north(0.0), 5.0, 20.0, 0))
        // No GPS for 40 s, then 800 m on.
        assertTrue(f.accept(north(800.0), 5.0, 20.0, 40_000))
    }

    @Test fun resetForgets() {
        val f = JumpFilter()
        assertTrue(f.accept(north(0.0), 5.0, 1.0, 0))
        f.reset()
        assertTrue(f.accept(north(5_000.0), 5.0, 1.0, 500))
    }

    @Test fun compassTurnsTheShortWay() {
        assertEquals(359.6, Compass.smooth(359.0, 1.0, 0.3), 1e-9)
        assertEquals(0.4, Compass.smooth(1.0, 359.0, 0.3), 1e-9)
        assertEquals(90.0, Compass.smooth(null, 450.0))
        assertEquals(2.0, Compass.gap(359.0, 1.0), 1e-9)
        assertEquals(180.0, Compass.gap(0.0, 180.0), 1e-9)
        assertTrue(Compass.wide(-1.0)); assertTrue(Compass.wide(45.0)); assertFalse(Compass.wide(15.0))
    }

    @Test fun levelCrossingsOnRoute() {
        val json = """{"elements":[
            {"type":"node","id":1,"lat":0.0050,"lon":0.00005,"tags":{"railway":"level_crossing"}},
            {"type":"node","id":2,"lat":0.0052,"lon":0,"tags":{"railway":"level_crossing"}},
            {"type":"node","id":3,"lat":0.0080,"lon":0.001,"tags":{"railway":"level_crossing"}},
            {"type":"node","id":4,"lat":0.0090,"lon":0,"tags":{"railway":"crossing"}},
            {"type":"node","id":5,"lat":0.004,"lon":0,"tags":{"highway":"speed_camera"}}]}""".toByteArray()
        // Not cameras.
        assertEquals(listOf(5L), Overpass.parse(json)!!.map { it.id })
        val all = Overpass.parseLevelCrossings(json)
        assertEquals(3, all.size)
        val on = Overpass.crossingsOnRoute(all, listOf(LatLng(0.0, 0.0), LatLng(0.01, 0.0)))
        // Double track (22 m apart) is one crossing; the one 110 m up a side road isn't on the route.
        assertEquals(1, on.size)
        assertEquals(0.0050, on[0].lat, 1e-6)
        assertEquals(0.0, on[0].lng, 1e-9)
    }
}

class SearchAreaTests {
    private val here = LatLng(50.92, -1.40)
    @Test fun smallPanDoesNothing() = assertFalse(SearchArea.moved(here to 4_000.0, LatLng(50.93, -1.40) to 4_000.0))
    @Test fun newTownOffers() = assertTrue(SearchArea.moved(here to 4_000.0, LatLng(51.06, -1.31) to 4_000.0))
    @Test fun zoomingOutOffers() = assertTrue(SearchArea.moved(here to 4_000.0, here to 15_000.0))
    @Test fun zoomingInALittleDoesNothing() = assertFalse(SearchArea.moved(here to 4_000.0, here to 2_500.0))
}
