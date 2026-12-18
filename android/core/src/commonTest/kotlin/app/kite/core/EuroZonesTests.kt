package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EuroZonesTests {
    private fun way(tags: String) = """{"elements":[{"type":"way","id":7,"tags":{$tags},"geometry":[
        {"lat":45.46,"lon":9.18},{"lat":45.47,"lon":9.18},{"lat":45.47,"lon":9.20},{"lat":45.46,"lon":9.20},{"lat":45.46,"lon":9.18}]}]}""".encodeToByteArray()

    @Test fun milanAreaCIsAChargedZtl() {
        val z = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Area C","alt_name:en":"Limited Traffic Zone Milan - Area C","toll:motorcar:conditional":"yes @ (Mo-Fr 07:30-19:30)""""))
        assertEquals(1, z.size)
        assertTrue(z[0].ztl)
        assertTrue(z[0].charged)
        assertTrue(z[0].contains(LatLng(45.465, 9.19)))
    }

    @Test fun zoneNameInThePhonesLanguage() {
        val z = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Umweltzone Berlin","name:en":"Berlin Environmental Zone""""))[0]
        try {
            I18n.lang = "de"; assertEquals("Umweltzone Berlin", z.localName())
            I18n.lang = "fr"; assertEquals("Umweltzone Berlin", z.localName())
            I18n.lang = "en"; assertEquals("Berlin Environmental Zone", z.localName())
        } finally { I18n.lang = "en" }
    }

    @Test fun milanAreaBIsALowEmissionZone() {
        val z = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Area B","official_name":"ZTL Area B""""))
        assertEquals(false, z[0].ztl)
    }

    @Test fun plainLowEmissionZoneStaysOne() {
        val z = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Umweltzone""""))
        assertEquals(false, z[0].ztl)
        assertEquals(false, z[0].charged)
    }

    /** "out tags geom" drops a relation's members, so no zone ever had an edge (Paris showed none). */
    @Test fun queryAsksForTheEdges() {
        val q = EuroZones.query(listOf(LatLng(48.80, 2.12), LatLng(48.86, 2.34)), LatLng(48.80, 2.12), LatLng(48.86, 2.34))
        kotlin.test.assertTrue(q.endsWith("out body geom;"), q)
    }

    /** The route note's heading: Area C is a ZTL with a charge, Area B a plain low emission zone. */
    @Test fun routeNoteKnowsAZtlFromACleanAirZone() {
        val c = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Area C","alt_name:en":"Limited Traffic Zone Milan - Area C","toll:motorcar:conditional":"yes @ (Mo-Fr 07:30-19:30)""""))[0]
        val b = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Area B","official_name":"ZTL Area B""""))[0]
        assertTrue(EuroZones.charge(c).ztl)
        assertTrue(EuroZones.charge(c).zone)
        assertEquals(false, EuroZones.charge(b).ztl)
    }
}
