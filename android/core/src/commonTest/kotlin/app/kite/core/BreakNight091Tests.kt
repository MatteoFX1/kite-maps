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

    @Test fun routeChoiceBubblesAndNoRouteReasons() {
        for (l in listOf("es", "fr", "de", "it", "pt")) {
            I18n.lang = l
            // The bubbles go straight onto the map: RouteChoice.label must translate itself.
            for (b in listOf(RouteChoice.label(600.0, 300.0), RouteChoice.label(300.0, 600.0), RouteChoice.label(300.0, 310.0)))
                assertFalse(b.contains("faster") || b == "Same time", "$l: $b")
            assertTrue(RouteChoice.label(300.0, 600.0).contains("5"), l)
            for (s in listOf("Too far to walk.", "Too far to cycle.", "Too far to drive.", "No road goes all the way there. The sea may be in the way.",
                    "No road goes all the way there. The sea or a ferry may be in the way.", "Avoid this road?", "Driving with Kite", "Kite is guiding you"))
                assertTrue(tr(s) != s, "$l: $s")
            // A street name in the blank: translated with the pattern, not looked up whole.
            assertFalse(tr("Avoid %s?", "Bassett Avenue").startsWith("Avoid"), l)
        }
        I18n.lang = "en"
        kotlin.test.assertEquals("5 min faster", RouteChoice.label(300.0, 600.0))
        kotlin.test.assertEquals("+5 min", RouteChoice.label(600.0, 300.0))
        kotlin.test.assertEquals("Same time", RouteChoice.label(300.0, 310.0))
    }

    @Test fun closingDayTranslated() {
        // Curry 36 Berlin on a German phone read "Schließt um 05:00 Tue".
        I18n.lang = "de"
        kotlin.test.assertEquals("Schließt Di um 05:00", tr("Closes 05:00 Tue"))
        kotlin.test.assertEquals("Öffnet Mo um 09:00", tr("Opens 09:00 Mon"))
        I18n.lang = "fr"
        assertFalse(tr("Closes 05:00 Tue").contains("Tue"))
        I18n.lang = "es"
        assertFalse(tr("Opens 9 am Mon").contains("Mon"))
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
