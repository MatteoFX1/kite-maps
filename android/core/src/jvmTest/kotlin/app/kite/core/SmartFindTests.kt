package app.kite.core

import kotlin.test.*

class WishTests {
    @Test fun wishOrNot() {
        assertTrue(Wish.looksLikeWish("quiet cafe with parking"))
        assertTrue(Wish.looksLikeWish("somewhere to eat open late"))
        assertFalse(Wish.looksLikeWish("Tesco"))
        assertFalse(Wish.looksLikeWish("12 High Street Southampton"))
        assertFalse(Wish.looksLikeWish("flat near SO17 1BJ"))
    }
    @Test fun rules() {
        assertEquals(Wish.Plan("quiet cafe with parking", openNow = true), Wish.plan("Quiet cafe with parking open now"))
        assertEquals(Wish.Plan("pizza", topRated = true), Wish.plan("best pizza near me"))
        assertEquals(Wish.Plan("eat", openNow = true), Wish.plan("Find me somewhere to eat that's open late?"))
        assertEquals(Wish.Plan("car wash"), Wish.plan("car wash"))
        // Nothing left after tidying: the words as typed.
        assertEquals("the best", Wish.plan("the best").search)
    }
    @Test fun phoneAnswer() {
        val p = Wish.fromAnswer("search: cafe parking\nopen: yes\nrated: no", "quiet cafe with parking open now")
        assertEquals(Wish.Plan("cafe parking", openNow = true, topRated = false), p)
        assertEquals(Wish.plan("best pizza near me"), Wish.fromAnswer("Sure! Here you go.", "best pizza near me"))
        assertEquals(Wish.plan("best pizza near me"), Wish.fromAnswer(null, "best pizza near me"))
    }
}

class GeminiMapsTests {
    private val answer = """{"candidates":[{"content":{"role":"model","parts":[{"text":"1. **The Docks Coffee** :: Quiet, own car park, open until 6.\n"},{"text":"- Mettricks Guildhall :: Central and well reviewed\nSomething else entirely\n"}]},
      "groundingMetadata":{"groundingChunks":[
        {"maps":{"uri":"https://maps.google.com/?cid=111","title":"The Docks Coffee","placeId":"places/ChIJaaa"}},
        {"maps":{"uri":"https://maps.google.com/?cid=222","title":"Mettricks - Guildhall","placeId":"places/ChIJbbb"}},
        {"maps":{"uri":"https://maps.google.com/?cid=333","title":"Unused Cafe","placeId":"places/ChIJccc"}}]}}]}"""

    @Test fun readsLinesAndSources() {
        val a = GeminiMaps.parse(answer.encodeToByteArray())
        assertNull(a.error)
        assertEquals(2, a.picks.size)
        assertEquals(GeminiMaps.Pick("The Docks Coffee", "Quiet, own car park, open until 6", "https://maps.google.com/?cid=111", "ChIJaaa"), a.picks[0])
        assertEquals("Mettricks - Guildhall", a.picks[1].name)
        assertEquals("ChIJbbb", a.picks[1].placeId)
    }
    @Test fun sourcesOnly() {
        val a = GeminiMaps.parse("""{"candidates":[{"content":{"parts":[{"text":"Here are some cafes."}]},"groundingMetadata":{"groundingChunks":[{"maps":{"uri":"u","title":"A Cafe","placeId":"places/x"}}]}}]}""".encodeToByteArray())
        assertEquals(listOf("A Cafe"), a.picks.map { it.name })
    }
    @Test fun errors() {
        val bad = GeminiMaps.parse("""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}""".encodeToByteArray(), 400)
        assertTrue(bad.picks.isEmpty())
        assertTrue(bad.error!!.contains("key"))
        assertTrue(GeminiMaps.parse("{}".encodeToByteArray(), 429).error!!.contains("used up"))
        assertNotNull(GeminiMaps.parse("""{"candidates":[{"content":{"parts":[{"text":"Sorry."}]}}]}""".encodeToByteArray()).error)
    }
    @Test fun bodyShape() {
        val b = Json.obj(GeminiMaps.body("quiet \"cafe\"", LatLng(50.9, -1.4)))!!
        assertEquals(listOf(mapOf("googleMaps" to emptyMap<String, Any?>())), b["tools"])
        assertEquals(50.9, b["toolConfig"].asMap()!!["retrievalConfig"].asMap()!!["latLng"].asMap()!!["latitude"])
    }
    @Test fun matching() {
        val near = LatLng(50.9, -1.4)
        val far = Place("1", "The Docks Coffee", LatLng(53.0, -2.0), "google")
        val close = Place("2", "The Docks Coffee", LatLng(50.91, -1.41), "google")
        val byId = Place("3", "Docks", LatLng(50.92, -1.4), "google", placeId = "ChIJaaa")
        val pick = GeminiMaps.Pick("The Docks Coffee", null, null, "ChIJaaa")
        assertEquals("3", GeminiMaps.match(pick, listOf(far, close, byId), near)!!.id)
        assertEquals("2", GeminiMaps.match(pick.copy(placeId = null), listOf(far, close), near)!!.id)
        assertNull(GeminiMaps.match(pick.copy(placeId = null), listOf(Place("4", "Tesco", near, "google")), near))
    }
}

class OfflineAreaTests {
    @Test fun roundTrip() {
        val a = OfflineArea("a1", "Southampton", 50.85, -1.55, 50.98, -1.25, 99L, "20261122_124456_pt")
        assertEquals(a, OfflineArea.decode(a.encode()))
        assertNull(OfflineArea.decode("nope".encodeToByteArray()))
        assertNull(OfflineArea.decode(null))
        val g = a.copy(group = "uk")
        assertEquals(g, OfflineArea.decode(g.encode()))
        // A piece of a big download remembers the whole box and how many pieces it has.
        val p = g.copy(id = "uk-3", parts = 43, whole = listOf(49.8, -8.0, 61.0, 2.0))
        assertEquals(p, OfflineArea.decode(p.encode()))
        assertTrue(a.contains(LatLng(50.9, -1.4)))
        assertFalse(a.contains(LatLng(51.5, -0.1)))
    }
    @Test fun ukLandCoversTheUk() {
        val towns = listOf(50.07 to -5.71, 50.37 to -4.14, 51.45 to -2.59, 51.51 to -0.13, 51.13 to 1.31, 52.63 to 1.30,
            51.48 to -3.18, 51.88 to -5.27, 53.29 to -4.47, 52.48 to -1.90, 53.48 to -2.24, 53.80 to -1.55, 54.97 to -1.61,
            55.77 to -2.01, 54.60 to -3.14, 55.86 to -4.25, 55.95 to -3.19, 57.15 to -2.09, 57.48 to -4.22, 56.82 to -5.11,
            57.41 to -6.19, 58.21 to -6.39, 58.64 to -3.07, 58.98 to -2.96, 60.15 to -1.15, 54.60 to -5.93, 55.00 to -7.32, 55.47 to -5.10)
        for ((lat, lng) in towns) assertTrue(OfflineMath.ukPieces.any { (_, b) -> lat in b[0]..b[2] && lng in b[1]..b[3] }, "$lat,$lng")
        assertTrue(OfflineMath.ukPieces.all { (_, b) -> b[0] < b[2] && b[1] < b[3] })
    }

    @Test fun tileCounts() {
        assertEquals(1, OfflineMath.tilesAt(50.85, -1.55, 50.98, -1.25, 0))
        // Southampton and around: a few hundred street-level tiles, far under the cap.
        val n = OfflineMath.tilesAt(50.85, -1.55, 50.98, -1.25, 14)
        assertTrue(n in 100..400, "$n")
        assertFalse(OfflineMath.tooBig(50.85, -1.55, 50.98, -1.25))
        // The whole UK in one frame is fine now: it's fetched in pieces, leaving out the open sea.
        assertFalse(OfflineMath.tooBig(49.8, -8.3, 61.0, 2.0))
        val uk = OfflineMath.pieces(49.8, -8.3, 61.0, 2.0)
        assertTrue(uk.size in 15..80, "${uk.size}")
        assertTrue(uk.all { OfflineMath.tiles(it[0], it[1], it[2], it[3]) <= OfflineMath.pieceTiles })
        assertTrue(OfflineMath.bytes(49.8, -8.3, 61.0, 2.0) in 2_000_000_000L..4_500_000_000L, "${OfflineMath.bytes(49.8, -8.3, 61.0, 2.0)}")
        // A town is still one piece; most of Europe is still too much.
        assertEquals(1, OfflineMath.pieces(50.85, -1.55, 50.98, -1.25).size)
        assertTrue(OfflineMath.tooBig(36.0, -10.0, 60.0, 25.0))
        assertTrue(OfflineMath.bytes(50.85, -1.55, 50.98, -1.25) in 62_000_000L..95_000_000L)
        assertEquals("84 MB", OfflineMath.size(84_300_000))
    }
    @Test fun pinning() {
        val json = Json.obj("""{"tiles":["https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf"],"maxzoom":14}""")
        assertEquals("20261122_124456_pt", OfflineMath.issue(json))
        assertNull(OfflineMath.issue(mapOf("tiles" to listOf("https://example.org/{z}/{x}/{y}.pbf"))))
        val style = Json.obj("""{"version":8,"sources":{"ne2_shaded":{"type":"raster","tiles":["x"]},"openmaptiles":{"type":"vector","url":"https://tiles.openfreemap.org/planet"}},"layers":[]}""")!!
        val p = OfflineMath.pinned(style, "20261122_124456_pt")!!
        val src = p["sources"].asMap()!!["openmaptiles"].asMap()!!
        assertEquals(listOf("https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf"), src["tiles"])
        assertNull(src["url"])
        assertNotNull(p["sources"].asMap()!!["ne2_shaded"])
        assertNull(OfflineMath.pinned(mapOf("sources" to mapOf("a" to mapOf("type" to "vector", "url" to "https://example.org"))), "x"))
    }
    @Test fun issueAge() {
        // 22 Nov 2026 is day 20779 since 1970.
        assertEquals(0L, OfflineMath.ageDays("20261122_124456_pt", 20779L * 86_400_000L + 5))
        assertEquals(20L, OfflineMath.ageDays("20261122_124456_pt", 20799L * 86_400_000L))
        assertEquals(0L, OfflineMath.ageDays("19700101_x", 0L))
        assertNull(OfflineMath.ageDays("latest", 0L))
    }
}
