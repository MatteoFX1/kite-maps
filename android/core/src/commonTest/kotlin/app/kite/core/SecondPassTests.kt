package app.kite.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The second break-it pass on 0.9.0: each failed before its fix.
 */
class SecondPassTests {

    @Test fun leftHandCountriesOutsideTheBoxes() {
        val left = listOf(
            "Dar es Salaam" to LatLng(-6.79, 39.21), "Kampala" to LatLng(0.35, 32.58), "Lusaka" to LatLng(-15.39, 28.32),
            "Harare" to LatLng(-17.83, 31.05), "Lilongwe" to LatLng(-13.96, 33.79), "Beira" to LatLng(-19.84, 34.84),
            "Georgetown, Guyana" to LatLng(6.80, -58.16), "Paramaribo" to LatLng(5.85, -55.20),
            "Nassau" to LatLng(25.05, -77.35), "Suva, Fiji" to LatLng(-18.14, 178.44), "Port Louis" to LatLng(-20.16, 57.50),
        )
        val wrong = left.filter { !Geo.drivesOnLeft(it.second) }.map { it.first }
        assertEquals(emptyList(), wrong, "these keep left, Kite says right")
    }

    @Test fun shenzhenKeepsRight() {
        // Inside the Hong Kong box (22.1..22.6, 113.8..114.4) but in mainland China.
        assertFalse(Geo.drivesOnLeft(LatLng(22.543, 114.058)), "Shenzhen Futian")
        assertFalse(Geo.drivesOnLeft(LatLng(22.548, 114.131)), "Shenzhen Luohu")
    }

    // 2. A route across the 180° line (Taveuni, Fiji): the tracker measures it the long way round (Misc.kt:315).
    private val dateline = listOf(LatLng(-16.80, 179.95), LatLng(-16.81, -179.95))

    @Test fun trackerStaysOnARoadAcrossTheDateline() {
        val route = Route(TravelMode.DRIVE, dateline, 10_700.0, 600.0, null, null, mutableListOf(), source = "osm")
        val t = RouteTracker(route)
        var p: RouteTracker.Progress? = null
        for (i in 0 until 4) p = t.update(LatLng(-16.805, 179.999))
        assertTrue(p!!.offsetMeters < 100, "offset ${p.offsetMeters}")
        assertFalse(p.offRoute, "on the road, but called off route")
        assertTrue(p.alongMeters > 3_000, "along ${p.alongMeters}")
    }

    @Test fun pointAlongALineAcrossTheDateline() {
        // Geo.point interpolates longitude straight (Geo.kt:114): halfway lands near Greenwich.
        val mid = Geo.point(dateline, Geo.length(dateline) / 2)
        assertTrue(abs(mid.lng) > 179.0, "halfway point at ${mid.lng}")
    }

    @Test fun fullStopStaysAtTheEnd() {
        val was = I18n.lang
        try {
            I18n.lang = "de"
            assertEquals("Rechts abbiegen, um auf A-6 zu bleiben.", tr("Turn right to stay on A-6."))
            I18n.lang = "es"
            assertEquals("Atraviesa Calle Mayor recto.", tr("Go straight through Calle Mayor."))
        } finally { I18n.lang = was }
    }

    @Test fun opensDayOnTwelveHourPhones() {
        val was = I18n.lang
        try {
            for (l in listOf("es", "de", "fr", "it", "pt")) {
                I18n.lang = l
                val t = tr("Opens 9 am Mon")
                assertFalse(t.contains("Mon"), "$l: $t")
            }
        } finally { I18n.lang = was }
    }

    // 5. Round trip with a stop: waiting at the start for 3 minutes ends the trip (Navigator.kt:359-368, copied).
    private fun parkedLikeNavigator(remaining: Double, toPin: Double, stopsEmpty: Boolean, offset: Double, stillSeconds: Double): Boolean {
        val nearPin = remaining < 400 && stopsEmpty
        val armed = remaining < 150 || toPin < 150 // speed < 1
        if (!armed) return false
        val offRoad = offset > 20 || remaining < 40 || (toPin < 60 && nearPin)
        return stillSeconds > (if (remaining >= 150 && !nearPin) 180 else if (offRoad) 20 else 90)
    }

    @Test fun directionsViewportInPlainDigits() {
        val pb = DirectionsPb.build(LatLng(-16.80, 179.95), LatLng(-16.81, -179.95), TravelMode.DRIVE)
        val d = Regex("!3m12!1m3!1d([^!]+)").find(pb)!!.groupValues[1]
        assertFalse(d.contains('E'), "viewport span $d")
        assertTrue(d.toDouble() < 100_000, "a 10 km drive asked with a ${d} m viewport")
    }

    @Test fun overpassCoordinatesInPlainDigits() {
        assertFalse(ArrivalHelp.parkingQuery(LatLng(51.4779, -0.0005)).contains("E-"), ArrivalHelp.parkingQuery(LatLng(51.4779, -0.0005)))
        assertFalse(ArrivalHelp.entranceQuery(LatLng(0.0002, 32.58)).contains("E-"))
    }

    // 8. Spoken distances (shared Theme.kt:203-207, metric branch copied exactly).
    private fun spokenKm(m: Double): String {
        if (m < 950) return "${(m / 50).roundToInt() * 50} meters"
        val km = m / 1000
        return if (km < 1.05) "1 kilometer" else fmt("%.1f kilometers", km)
    }

    @Test fun wazeCameraLoopStopsWhenSwitchedOff() = kotlinx.coroutines.runBlocking {
        val wasOffline = Http.demoOffline; val wasOn = WazeCameras.enabled
        Http.demoOffline = true // no network: every Waze request fails at once
        WazeCameras.enabled = true
        val line = listOf(LatLng(51.5, -0.12), LatLng(55.95, -3.19)) // London to Edinburgh: past the first 700 tiles
        val done = try {
            kotlinx.coroutines.withTimeoutOrNull(6_000) {
                // The user turns Waze off the moment the background loop starts.
                WazeCameras.loadRest(line, going = { WazeCameras.enabled = false; true }) {}
                true
            }
        } finally { Http.demoOffline = wasOffline; WazeCameras.enabled = wasOn }
        assertEquals(true, done, "still retrying Waze (30 s waits) after it was switched off")
    }
}
