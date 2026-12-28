package app.kite.core

import kotlin.test.*

/** Found by the 2026-12-28 overnight break-it run. */
class OvernightBreak093Tests {
    @Test fun looseMapNamesDontJumpAheadOfAFarPlace() {
        // "Lands End" typed in Southampton: Google's answer is 310 km away; OpenStreetMap's loose
        // near answers ("Old Lands", "King John's Palace") must not go above it.
        assertFalse(PlaceSearch.namesMatch("Lands End", "Old Lands"))
        assertFalse(PlaceSearch.namesMatch("John o' Groats", "King John's Palace"))
        assertTrue(PlaceSearch.namesMatch("Lands End", "Land's End"))
        assertTrue(PlaceSearch.namesMatch("john o groats", "John o’ Groats"))
        assertTrue(PlaceSearch.namesMatch("cafe nero", "Caffè Nero Café Nero"))
        assertTrue(PlaceSearch.namesMatch("paris", "Paris Smith"))
        assertTrue(PlaceSearch.namesMatch("Zürich", "Zurich Insurance"))
        assertFalse(PlaceSearch.namesMatch("", "Anything"))
        assertFalse(PlaceSearch.namesMatch("%%%", "Anything"))
    }
}
