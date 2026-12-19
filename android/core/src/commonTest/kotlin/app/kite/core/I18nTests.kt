package app.kite.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class I18nTests {
    @AfterTest fun back() { I18n.lang = "en" }

    @Test fun english() {
        I18n.lang = "en"
        assertEquals("Turn left onto Rue de Rivoli", tr("Turn left onto Rue de Rivoli"))
    }

    @Test fun pick() {
        assertEquals("es", I18n.pick("es-ES"))
        assertEquals("pt", I18n.pick("pt_BR"))
        assertEquals("en", I18n.pick("nl"))
    }

    @Test fun tripTimes() {
        // Fmt.duration's English ("5 h 57 min", "6 h") translated, as in "Other routes" and the map's bubbles.
        I18n.lang = "de"
        assertEquals("5 Std. 57 Min.", tr("5 h 57 min"))
        assertEquals("6 Std.", tr("6 h"))
        assertEquals("12 Min.", tr("12 min"))
        I18n.lang = "fr"
        assertEquals("6 h", tr("6 h"))
    }

    @Test fun homeAndWorkTiles() {
        // The Home and Work tiles have room for one short word under the title, and the long-press menu
        // says "Change home", which the "Change %s" pattern would leave half English.
        for (l in listOf("es", "fr", "de", "it", "pt")) {
            I18n.lang = l
            for (s in listOf("Tap to set", "Tap to go")) assertTrue(tr(s) != s && tr(s).length <= 10, "$l: $s -> ${tr(s)}")
            for (s in listOf("Change home", "Change work")) assertTrue(!tr(s).contains("home") && !tr(s).contains("work"), "$l: $s -> ${tr(s)}")
        }
        I18n.lang = "de"
        assertEquals("Zuhause ändern", tr("Change home"))
    }

    @Test fun breakItTwoStrings() {
        // Found untranslated by the second break-it run: the drives dialog, the date picker, the heat-map
        // legend and the no-signal route message.
        val keys = listOf("Remove all drives?", "Remove all", "Next", "often",
            "No signal. Routes need the internet; the offline map still shows where you are. Kite will look again when the signal is back.")
        for (l in listOf("es", "fr", "de", "it", "pt")) {
            I18n.lang = l
            for (k in keys) assertTrue(tr(k) != k, "$l: $k")
        }
        I18n.lang = "fr"; assertEquals("Retirer tous les trajets ?", tr("Remove all drives?"))
        I18n.lang = "it"; assertEquals("Indicazioni", tr("Steps"))
        assertTrue(!tr("Some roads in %s have tolls with no booths: cameras read your number plate. Pay online, or turn on Avoid tolls.").contains(" in %s"))
    }

    @Test fun decimalCommaDistances() {
        // Distances written with a decimal comma ("1,7 km") are figures too, so "In 1,7 km" translates.
        I18n.lang = "es"; assertEquals("En 1,7 km", tr("In 1,7 km"))
        I18n.lang = "fr"; assertEquals("Dans 1,7 km", tr("In 1,7 km"))
        I18n.lang = "it"; assertEquals("Tra 1,7 km", tr("In 1,7 km"))
        I18n.lang = "es"; assertTrue(tr("In 850 meters, turn").startsWith("In 850"), tr("In 850 meters, turn"))
    }

    @Test fun exactAndPatterns() {
        I18n.lang = "fr"
        assertEquals("Réglages", tr("Settings"))
        assertEquals("Tournez à gauche sur Rue de Rivoli", tr("Turn left onto Rue de Rivoli"))
        assertEquals("Au rond-point, prenez la 2e sortie sur A6", tr("At the roundabout, take the 2nd exit onto A6"))
        assertEquals("612 avis", tr("612 reviews"))
        I18n.lang = "de"
        assertEquals("Einstellungen", tr("Settings"))
        assertEquals("Im Kreisverkehr die 3. Ausfahrt nehmen", tr("At the roundabout, take the 3rd exit"))
    }

    @Test fun turnCardLinesStayInOneLanguage() {
        val en = "Take the exit toward" to "Las Rozas sur and El Escorial"
        val whole = "Take the exit toward Las Rozas sur and El Escorial"
        I18n.lang = "en"
        assertEquals(en, I18n.splitStep(whole, en))
        I18n.lang = "es"
        assertEquals("Toma la salida hacia" to "Las Rozas sur y El Escorial", I18n.splitStep(whole, en))
        I18n.lang = "it"
        val j = "At the 6-Kreuz München-Süd junction, keep right toward A8"
        val parts = I18n.splitStep(j, "At the 6-Kreuz München-Süd junction, keep right toward" to "A8")!!
        assertEquals("A8", parts.second)
        kotlin.test.assertFalse(parts.first.contains("junction"), parts.first)
    }

    @Test fun reopensOnTheHoursLine() {
        I18n.lang = "de"
        assertEquals("Öffnet wieder um 17:00", tr("Reopens 17:00"))
        I18n.lang = "es"
        assertEquals("Vuelve a abrir a las 17:00", tr("Reopens 17:00"))
    }

    @Test fun headTowardIsTranslated() {
        I18n.lang = "fr"
        assertEquals("Allez en direction de Pl. Léon Gambetta", tr("Head toward Pl. Léon Gambetta"))
        I18n.lang = "de"
        assertEquals("Fahre Richtung Heinrich-Mann-Allee", tr("Head toward Heinrich-Mann-Allee"))
    }

    @Test fun spokenWithDistance() {
        I18n.lang = "es"
        assertEquals("En 300 metros, gira a la derecha hacia Calle Mayor.", tr("In 300 meters, turn right onto Calle Mayor."))
        I18n.lang = "it"
        assertEquals("Tra 1 chilometro, svolta a sinistra.", tr("In 1 kilometer, turn left."))
    }

    @Test fun decimalCommaOnlyInTranslatedSpeech() {
        I18n.lang = "en"
        assertEquals("In 2.5 kilometers, turn left.", I18n.spoken("In 2.5 kilometers, turn left."))
        I18n.lang = "es"
        assertEquals(false, I18n.spoken("In 2.5 kilometers, turn left.").contains("2.5"))
    }

    @Test fun prices() {
        I18n.lang = "en"
        assertEquals("€9.60", I18n.price("€9.60"))
        I18n.lang = "de"
        assertEquals("9,60\u00A0€", I18n.price("€9.60"))
        assertEquals("40\u00A0CHF", I18n.price("CHF 40"))
        assertEquals("£3.50", I18n.price("£3.50"))
    }

    @Test fun arrivalSideAndGoogleAnd() {
        I18n.lang = "es"
        assertEquals("Has llegado a Sagrada Família, a la derecha.", I18n.spoken("You have arrived at Sagrada Família, on the right."))
        assertEquals(false, I18n.spoken("Keep right at the fork toward Barcelona and Ronda de Dalt").contains(" and "))
    }

    @Test fun bareStepWithFullStop() {
        I18n.lang = "pt"
        assertEquals(false, tr("Starting route to Torre de Belém. Slight right.").contains("Slight right"))
    }

    @Test fun spokenLinesFromTheDrives() {
        I18n.lang = "es"
        val es = tr("Turn slight right onto Ronda del Guinardó, then turn left onto Carrer de Lepant")
        assertEquals(false, es.contains("then") || es.contains("turn left"), es)
        I18n.lang = "fr"
        val fr = tr("In 1 kilometer, turn slightly right onto Pl. Denfert-Rochereau")
        assertEquals(false, fr.contains("kilometer") || fr.contains("turn"), fr)
        I18n.lang = "it"
        val it = tr("In 250 meters, keep left to continue on A995")
        assertEquals(false, it.contains("keep left"), it)
        I18n.lang = "de"
        val de = tr("In 600 meters, take the slip road toward Bern")
        assertEquals(true, de.contains(" nimm "), de)
    }

    @Test fun bareTurnIsNotTimeLeft() {
        for (l in listOf("it", "de", "es", "fr", "pt")) {
            I18n.lang = l
            val out = tr("In 850 meters, turn left")
            assertEquals(false, out.contains("turn") || out.contains("meters"), "$l: $out")
        }
        I18n.lang = "it"
        assertEquals("Tra 850 metri, svolta a sinistra", tr("In 850 meters, turn left"))
        assertEquals("mancano 12 min", tr("12 min left"))
    }

    @Test fun carParkNames() {
        I18n.lang = "es"
        assertEquals("Autopark Doge", ArrivalHelp.localName(mapOf("name" to "Autopark Doge")))
        assertEquals("Parking Plaza", ArrivalHelp.localName(mapOf("name" to "Венеция", "name:en" to "Parking Plaza")))
        assertEquals(null, ArrivalHelp.localName(mapOf("name" to "Венеция")))
        assertEquals("Aparcamiento", ArrivalHelp.localName(mapOf("name" to "Parkhaus", "name:es" to "Aparcamiento")))
        assertEquals("Garage Saint-Éloi", ArrivalHelp.localName(mapOf("name" to "Garage Saint-Éloi")))
    }

    @Test fun namesStayAsTheyAre() {
        I18n.lang = "es"
        // A short pattern ("%s in %s") must not touch a name or a review.
        assertEquals("The Inn in the Park", tr("The Inn in the Park"))
        assertEquals("Great food, friendly staff", tr("Great food, friendly staff"))
    }

    @Test fun fillReorders() {
        assertEquals("b a", I18n.fill("%2\$s %1\$s", listOf("a", "b")))
        assertEquals("x · y", tr("%s · %s", "x", "y"))
    }

    /** The voice list's words (0.9.1) in every language, and the numbered Android voices. */
    @Test fun voicePickerWords() {
        for (l in I18n.supported) {
            I18n.lang = l
            for (k in listOf("Get more voices", "Loading voices…", "Which voice", "Couldn't load the phone's voices. Try again in a moment.", "Enhanced", "The best-sounding voice",
                "Tap a voice to hear it. Automatic picks the best-sounding voice on this phone."))
                assertTrue(tr(k) != k, "$l: $k")
            assertTrue(tr("Voice %s", 2).endsWith(" 2") && !tr("Voice %s", 2).startsWith("Voice "), l)
        }
        I18n.lang = "en"
        assertEquals("Voice 2", tr("Voice %s", 2))
    }

    @Test fun everyTableLoads() {
        for (l in I18n.supported) {
            I18n.lang = l
            check(tr("Settings") != "Settings") { "$l has no Settings" }
        }
    }

    @Test fun shortPatternsDoNotSwallowWholeSentences() {
        I18n.lang = "es"
        val a = tr("In 300 meters, keep left")
        assertTrue(a.startsWith("En 300 metros, "), a)
        assertTrue("izquierda" in a && "quedan" !in a && "keep" !in a, a)
        val b = tr("Speed camera ahead, in 800 meters.")
        assertTrue("Radar" in b && "en 800 metros" in b && "ahead" !in b, b)
        I18n.lang = "de"
        val c = tr("At the roundabout, take the 2nd exit.")
        assertTrue("Kreisverkehr" in c && c.endsWith(".") && "exit" !in c, c)
    }

    @Test fun takeTheFirstLeftAndOpeningDay() {
        I18n.lang = "es"
        assertEquals("Toma la 1.ª a la izquierda hacia Calle Mayor", tr("Take the 1st left onto Calle Mayor"))
        assertEquals("Abre mar a las 10:30", tr("Opens 10:30 Tue"))
        I18n.lang = "de"
        assertEquals("3. Ausfahrt", tr("%s exit", tr("3rd")))
    }
}
