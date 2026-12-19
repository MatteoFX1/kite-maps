package app.kite.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpokenCamerasTests {
    private val cam = LatLng(40.4600, -3.7900)
    private fun at(metersNorth: Double) = LatLng(cam.lat + metersNorth / 111_000, cam.lng)

    @Test fun onceWhilePassing() {
        val s = SpokenCameras()
        assertTrue(s.shouldSpeak(1, 0))
        // Coming up to it and passing it: never again.
        for (m in listOf(-400.0, -200.0, 0.0, 150.0, 600.0)) { s.moved(at(m), { cam }); assertFalse(s.shouldSpeak(1, 30_000)) }
    }

    @Test fun againAfterGoingAwayAndBack() {
        val s = SpokenCameras()
        assertTrue(s.shouldSpeak(1, 0))
        s.moved(at(1_500.0), { cam })   // more than 1 km past it
        s.moved(at(300.0), { cam })     // on the way back, within 10 minutes
        assertTrue(s.shouldSpeak(1, 4 * 60_000L))
    }

    @Test fun againAfterTenMinutes() {
        val s = SpokenCameras()
        assertTrue(s.shouldSpeak(1, 0))
        s.moved(at(500.0), { cam })
        assertFalse(s.shouldSpeak(1, 9 * 60_000L))
        assertTrue(s.shouldSpeak(1, 11 * 60_000L))
    }
}
