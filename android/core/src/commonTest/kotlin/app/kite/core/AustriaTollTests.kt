package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AustriaTollTests {
    @Test fun brennerOnTheWayToItaly() {
        // Down the A13 past the Schönberg toll station (Innsbruck to the Brenner): the extra toll shows.
        val a13 = listOf(LatLng(47.2300, 11.4020), LatLng(47.1841, 11.4052), LatLng(47.1200, 11.4300))
        val found = RoadCharges.on(a13)
        assertTrue(found.any { it.name == "Brenner motorway (A13)" && it.note == AUSTRIA_SECTION_TOLL }, found.toString())
        // The old Brenner road (B182) runs a few kilometres east of the station: nothing.
        val b182 = listOf(LatLng(47.2300, 11.4400), LatLng(47.1800, 11.4450), LatLng(47.1200, 11.4600))
        assertTrue(RoadCharges.on(b182).none { it.note == AUSTRIA_SECTION_TOLL })
    }

    @Test fun motorwayMetersFromTheMatcher() {
        val answer = """{"edges":[{"length":0.15,"road_class":"trunk"},{"length":0.12,"road_class":"motorway"},{"length":0.1,"toll":true,"road_class":"primary"}]}"""
        assertEquals(220.0, Valhalla.motorwayOrTollMeters(answer.encodeToByteArray()), 0.01)
        assertEquals(setOf("AT", "CH", "CZ", "SK", "HU", "SI"), Abroad.vignetteCodes().values.toSet())
    }
}
