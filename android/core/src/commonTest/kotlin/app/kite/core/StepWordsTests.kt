package app.kite.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Google's step text in Kite's languages: American words, lane advice, named exits, the destination line. */
class StepWordsTests {
    @AfterTest fun back() { I18n.lang = "en" }

    @Test fun americanRampsAreTranslated() {
        for (l in I18n.supported.filter { it != "en" }) {
            I18n.lang = l
            for (s in listOf("Take the ramp onto I-80 W", "Take the ramp to US-50 E", "Exit onto Calle Mayor")) assertTrue(tr(s) != s, "$l: $s")
        }
        I18n.lang = "es"; assertEquals("Toma la vía de acceso a I-80 W", tr("Take the ramp onto I-80 W"))
        I18n.lang = "en"; assertEquals("Take the ramp onto I-80 W", tr("Take the ramp onto I-80 W"))
    }

    @Test fun laneAdviceUsesTheInfinitive() {
        I18n.lang = "es"
        assertEquals("Usa los 2 carriles izquierdos para girar a la izquierda hacia Calle Mayor", tr("Use the left 2 lanes to turn left onto Calle Mayor"))
        assertEquals("Usa cualquier carril para girar a la izquierda", tr("Use any lane to turn left"))
        I18n.lang = "fr"; assertFalse(tr("Use any lane to turn left").contains("pour tournez"), tr("Use any lane to turn left"))
        assertTrue(tr("Use any lane to turn left").contains("pour tourner"), tr("Use any lane to turn left"))
        I18n.lang = "it"; assertTrue(tr("Use any lane to turn left").contains("per svoltare"), tr("Use any lane to turn left"))
        I18n.lang = "pt"; assertTrue(tr("Use any lane to turn left").contains("para virar"), tr("Use any lane to turn left"))
        I18n.lang = "de"; val d = tr("Use any lane to turn left"); assertTrue(d.endsWith("abzubiegen"), d)
    }

    @Test fun namedExitsReadNaturally() {
        I18n.lang = "es"
        assertEquals("Toma la salida Calle Mayor", tr("Take the Calle Mayor exit"))
        assertEquals("Toma la 2.ª salida", tr("Take the 2nd exit"))
    }

    @Test fun distanceBeforeABendingRoad() {
        I18n.lang = "de"
        assertEquals("In 200 Metern Monbijoupl. biegt leicht rechts ab und wird zu Kleine Präsidentenstraße",
            tr("In 200 meters, Monbijoupl. turns slightly right and becomes Kleine Präsidentenstraße"))
        val bends = "Station Rd turns left and becomes High St"
        for (l in I18n.supported) {
            I18n.lang = l
            for (d in listOf("In 200 meters, ", "In 1.5 miles, ", "In three quarters of a mile, ", "In 400 yards, ")) assertTrue(tr(d + bends).endsWith(tr(bends)) && !tr(d + bends).startsWith(d), "$l: ${tr(d + bends)}")
        }
    }

    @Test fun destinationLine() {
        I18n.lang = "de"
        assertEquals("In 300 Metern ist dein Ziel links", tr("In 300 meters, your destination is on the left"))
    }
}
