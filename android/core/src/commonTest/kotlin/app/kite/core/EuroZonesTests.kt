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

    @Test fun plainLowEmissionZoneStaysOne() {
        val z = EuroZones.parse(way(""""boundary":"low_emission_zone","name":"Umweltzone""""))
        assertEquals(false, z[0].ztl)
        assertEquals(false, z[0].charged)
    }
}
