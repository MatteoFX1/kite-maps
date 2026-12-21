package app.kite.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Found by the overnight 0.9.0 / 0.9.1 break-it run (2026-12-21). */
class BreakNight091Tests {
    @AfterTest fun back() { I18n.lang = "en" }

    @Test fun offlineRoomWithUpdateTranslated() {
        // OfflineMaps.start joins two sentences when other downloads must be updated too: it was English in every language.
        val s = "Your other offline maps need updating at the same time. This needs about 1.2 GB free and the phone has 640 MB. Free up some space, or choose a smaller area."
        for (l in listOf("es", "fr", "de", "it", "pt")) {
            I18n.lang = l
            val t = tr(s)
            assertFalse(t.contains("Your other") || t.contains("Free up"), "$l: $t")
            assertTrue(t.contains("1.2 GB") && t.contains("640 MB"), "$l: $t")
        }
    }
}

class BreakNight091PlacesTests {
    @Test fun sanMarinoIsItsOwnCountry() {
        // Italy's outline takes it in; the first matching outline used to win, so it came out "IT".
        kotlin.test.assertEquals("SM", Countries.at(LatLng(43.9356, 12.4473)))
        kotlin.test.assertEquals("IT", Countries.at(LatLng(43.9, 12.6)))      // Rimini side, still Italy
        kotlin.test.assertEquals("MC", Countries.at(LatLng(43.7384, 7.4246)))
        kotlin.test.assertEquals("LI", Countries.at(LatLng(47.141, 9.521)))
    }

    @Test fun channelIslandsAndNorthernCyprusKeepLeft() {
        assertTrue(Geo.drivesOnLeft(LatLng(49.186, -2.107)), "St Helier")
        assertTrue(Geo.drivesOnLeft(LatLng(49.455, -2.536)), "St Peter Port")
        assertTrue(Geo.drivesOnLeft(LatLng(49.714, -2.205)), "Alderney")
        assertTrue(Geo.drivesOnLeft(LatLng(35.336, 33.319)), "Kyrenia")
        assertFalse(Geo.drivesOnLeft(LatLng(49.373, -1.776)), "Barneville-Carteret, France")
        assertFalse(Geo.drivesOnLeft(LatLng(49.64, -1.62)), "Cherbourg")
        assertFalse(Geo.drivesOnLeft(LatLng(36.1, 32.8)), "Anamur, Turkey")
    }
}
