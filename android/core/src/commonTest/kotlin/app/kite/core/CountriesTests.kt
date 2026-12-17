package app.kite.core

import kotlin.test.*

class CountriesTests {
    @Test fun whichCountry() {
        assertEquals("GB", Countries.at(LatLng(50.9097, -1.4044)))   // Southampton
        assertEquals("FR", Countries.at(LatLng(48.8566, 2.3522)))    // Paris
        assertEquals("DE", Countries.at(LatLng(52.52, 13.405)))      // Berlin
        assertEquals("ES", Countries.at(LatLng(40.4168, -3.7038)))   // Madrid
        assertEquals("IT", Countries.at(LatLng(41.9028, 12.4964)))   // Rome
        assertEquals("AT", Countries.at(LatLng(48.2082, 16.3738)))   // Vienna
        assertEquals("CH", Countries.at(LatLng(46.948, 7.4474)))     // Bern
        assertEquals("US", Countries.at(LatLng(34.0522, -118.2437))) // Los Angeles
        assertEquals("IE", Countries.at(LatLng(53.3498, -6.2603)))   // Dublin
        assertNull(Countries.at(LatLng(45.0, -30.0)))                // the Atlantic
    }

    @Test fun along() {
        // Munich to Venice goes through Austria.
        val line = listOf(LatLng(48.1351, 11.582), LatLng(47.2692, 11.4041), LatLng(46.6, 11.6), LatLng(45.4408, 12.3155))
        val dense = buildList { for (i in 0 until line.size - 1) for (k in 0 until 50) add(LatLng(line[i].lat + (line[i + 1].lat - line[i].lat) * k / 50, line[i].lng + (line[i + 1].lng - line[i].lng) * k / 50)); add(line.last()) }
        assertEquals(listOf("DE", "AT", "IT"), Countries.along(dense))
    }
}
