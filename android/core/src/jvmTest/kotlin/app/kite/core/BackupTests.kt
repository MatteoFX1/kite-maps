package app.kite.core

import kotlin.test.*

class BackupTests {
    @Test fun roundTrip() {
        val text = Backup.encode(mapOf("voice" to false, "wazeMaxAge" to 90, "theme" to "DARK", "wazeKinds" to setOf("police", "accident"), "skip" to 1.5),
            "0.8.8", 1234L, listOf(mapOf("to" to "Home", "meters" to 1200.0)))
        assertTrue(Backup.looksLikeBackup(text))
        val b = Backup.decode(text)!!
        assertEquals(false, b.settings["voice"])
        assertEquals(90, b.settings["wazeMaxAge"])
        assertEquals("DARK", b.settings["theme"])
        assertEquals(setOf("police", "accident"), b.settings["wazeKinds"])
        assertFalse("skip" in b.settings)
        assertEquals("Home", b.drives.single()["to"])
        assertEquals(1234L, b.madeAt)
    }
    @Test fun notABackup() {
        assertNull(Backup.decode("{\"type\":\"FeatureCollection\",\"features\":[]}"))
        assertNull(Backup.decode("hello"))
    }
}

class PlaceImportTests {
    @Test fun takeoutStarred() {
        val json = """{"type":"FeatureCollection","features":[
          {"geometry":{"coordinates":[-1.4043,50.9097],"type":"Point"},"properties":{"date":"2024-01-02T10:00:00Z","google_maps_url":"http://maps.google.com/?cid=123","location":{"address":"Civic Centre Rd, Southampton","country_code":"GB","name":"Guildhall"}},"type":"Feature"},
          {"geometry":{"coordinates":[0,0],"type":"Point"},"properties":{"google_maps_url":"https://www.google.com/maps/place/Costa/data=!4m2!3m1!1s0x48747:0x1d0a","location":{"name":"Costa"}},"type":"Feature"},
          {"geometry":{"coordinates":[0,0],"type":"Point"},"properties":{"Title":"Old one","Location":{"Business Name":"Old Cafe","Geo Coordinates":{"Latitude":"51.5","Longitude":"-0.12"}}},"type":"Feature"}]}"""
        val rows = PlaceImport.parse(json)!!
        assertEquals(3, rows.size)
        assertEquals("Guildhall", rows[0].name)
        assertEquals(50.9097, rows[0].at!!.lat, 1e-6)
        assertEquals("Civic Centre Rd, Southampton", rows[0].place()!!.address)
        assertNull(rows[1].at)
        assertEquals("0x48747:0x1d0a", rows[1].featureId)
        assertNull(rows[1].place())
        assertEquals(51.5, rows[2].at!!.lat, 1e-6)
        assertEquals("Old Cafe", rows[2].name)
    }
    @Test fun takeoutListCsv() {
        val csv = "Title,Note,URL,Tags,Comment\r\n" +
            "\"Tesco, Bursledon\",\"big \"\"Extra\"\" one\",https://www.google.com/maps/place/Tesco/data=!4m2!3m1!1s0x4874:0x99,,\r\n" +
            "Pin,,\"https://www.google.com/maps/search/50.9,-1.4\",,\r\n,,,,\r\n"
        val rows = PlaceImport.parse(csv)!!
        assertEquals(2, rows.size)
        assertEquals("Tesco, Bursledon", rows[0].name)
        assertEquals("big \"Extra\" one", rows[0].note)
        assertNull(rows[0].at)
        assertEquals(50.9, rows[1].at!!.lat, 1e-6)
    }
    @Test fun unknownFiles() {
        assertNull(PlaceImport.parse("just some text\nmore"))
        assertNull(PlaceImport.parse("a,b\n1,2"))
        assertNull(PlaceImport.parse("{\"hello\":1}"))
    }
}

class DriveMeterTests {
    @Test fun addsUpADrive() {
        val m = DriveMeter(0, "Home", 0)
        var t = 0L
        // 100 fixes a second apart going north at about 11 m/s, then 30 s stopped, then a GPS jump.
        for (i in 0..100) { m.fix(LatLng(50.9 + i * 0.0001, -1.4), t, 11.0); t += 1000 }
        for (i in 0 until 30) { m.fix(LatLng(50.91, -1.4), t, 0.0); t += 1000 }
        m.fix(LatLng(51.5, -1.4), t, 0.0)
        m.passedCamera(false); m.passedCamera(true)
        val d = m.finish(t, true)!!
        assertEquals(1112.0, d.meters, 15.0)
        assertTrue(d.stoppedSeconds in 28..31, "stopped ${d.stoppedSeconds}")
        assertEquals(2, d.cameras); assertEquals(1, d.camerasOver)
        assertEquals(d, Drive.fromMap(Json.obj(Json.write(d.toMap()))!!))
    }
    @Test fun falseStartIsNothing() {
        val m = DriveMeter(0, "Shop", 0)
        m.fix(LatLng(50.9, -1.4), 0, 0.0); m.fix(LatLng(50.9003, -1.4), 5000, 5.0)
        assertNull(m.finish(90_000, false))
    }
}

class RouteChoiceTests {
    private fun line(lng: Double, n: Int = 50) = (0..n).map { LatLng(50.9 + it * 0.001, lng) }
    @Test fun sameWayOrNot() {
        val mine = line(-1.40)
        assertTrue(RouteChoice.sameWay(line(-1.4002), mine))
        assertFalse(RouteChoice.sameWay(line(-1.41), mine))
        // Leaves in the middle and comes back: a different way even though both ends match.
        val detour = mine.mapIndexed { i, p -> if (i in 15..35) LatLng(p.lat, -1.405) else p }
        assertFalse(RouteChoice.sameWay(detour, mine))
    }
    @Test fun labels() {
        assertEquals("+4 min", RouteChoice.label(1440.0, 1200.0))
        assertEquals("3 min faster", RouteChoice.label(1020.0, 1200.0))
        assertEquals("Same time", RouteChoice.label(1210.0, 1200.0))
    }
    @Test fun bubbleOnItsOwnStretch() {
        val mine = line(-1.40)
        val detour = mine.mapIndexed { i, p -> if (i in 15..35) LatLng(p.lat, -1.405) else p }
        val spot = RouteChoice.bubbleSpot(detour, listOf(mine))
        assertEquals(-1.405, spot.lng, 1e-4)
        assertEquals(50.925, spot.lat, 0.004)
    }
}
