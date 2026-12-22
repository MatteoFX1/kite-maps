package app.kite.core

import kotlin.test.*

class PlaceZoneTests {
    @Test fun knownZones() {
        Countries.warm()
        assertEquals("Atlantic/Canary", PlaceZone.known(LatLng(28.12, -15.43))?.id)   // Las Palmas
        assertEquals("Atlantic/Madeira", PlaceZone.known(LatLng(32.65, -16.91))?.id)  // Funchal
        assertEquals("Atlantic/Azores", PlaceZone.known(LatLng(37.74, -25.67))?.id)   // Ponta Delgada
        assertEquals("Europe/Lisbon", PlaceZone.known(LatLng(38.72, -9.14))?.id)
        assertEquals("Europe/Paris", PlaceZone.known(LatLng(48.86, 2.35))?.id)
        // Not the Canaries any more (the old box took in everything south-west of them).
        assertNull(PlaceZone.known(LatLng(29.76, -95.37)))   // Houston
        assertNull(PlaceZone.known(LatLng(25.76, -80.19)))   // Miami
        assertNull(PlaceZone.known(LatLng(19.43, -99.13)))   // Mexico City
    }

    @Test fun closingMinutes() {
        val w = ClosingCheck.warning("Open · Closes noon", 11 * 60 + 50, 20 * 60.0)
        assertEquals(12 * 60, w?.minutes)
    }
}
