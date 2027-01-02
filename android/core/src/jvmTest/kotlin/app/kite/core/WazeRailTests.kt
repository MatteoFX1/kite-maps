package app.kite.core

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** GitHub #109: Waze's railway crossing markers (its kind 3) aren't speed cameras. */
class WazeRailTests {
    private val saved = WazeRail.ask

    @BeforeTest fun clean() { WazeRail.file = null; WazeRail.forget() }
    @AfterTest fun back() { WazeRail.ask = saved; WazeRail.file = null; WazeRail.forget() }

    // Real spots from the December check: a Waze kind 3 marker on the level crossing at Llanelli (Wales),
    // and one at the GoSafe speed camera on Penygraig Road, Swansea, nowhere near a railway.
    private val llanelliCrossing = LatLng(51.673552, -4.159478)
    private val swanseaCamera = LatLng(51.627543, -3.965033)
    private fun dummy(id: Long, at: LatLng) = RoadCamera(id, RoadCamera.Kind.SPEED, at, dummy = true)

    /** OpenStreetMap's answer: the crossing node 9 m away and the railway line through it. */
    private val answer = """{"elements":[
        {"type":"node","id":1,"lat":51.67347,"lon":-4.15960,"tags":{"railway":"level_crossing"}},
        {"type":"way","id":2,"tags":{"railway":"rail"},"geometry":[{"lat":51.6730,"lon":-4.1600},{"lat":51.6740,"lon":-4.1590}]}
    ]}""".encodeToByteArray()

    @Test fun onlyTheMarkerOnTheRailwayIsACrossing() {
        val (rail, road) = WazeRail.classify(listOf(llanelliCrossing, swanseaCamera), answer)!!
        assertEquals(listOf(llanelliCrossing), rail)
        assertEquals(listOf(swanseaCamera), road)
        // Only a railway line close by, no crossing node (not every crossing is mapped as one).
        val lineOnly = """{"elements":[{"type":"way","id":2,"tags":{"railway":"tram"},"geometry":[{"lat":51.6730,"lon":-4.1600},{"lat":51.6740,"lon":-4.1590}]}]}"""
        assertEquals(listOf(llanelliCrossing), WazeRail.classify(listOf(llanelliCrossing), lineOnly.encodeToByteArray())!!.first)
        // A railway 60 m off: still a camera.
        val far = """{"elements":[{"type":"node","id":1,"lat":51.67409,"lon":-4.15948,"tags":{"railway":"level_crossing"}}]}"""
        assertEquals(listOf(llanelliCrossing), WazeRail.classify(listOf(llanelliCrossing), far.encodeToByteArray())!!.second)
        assertNull(WazeRail.classify(listOf(llanelliCrossing), "oops".encodeToByteArray()))
        // A railway line 20 m off with no crossing on it (a road beside the tracks): a camera still.
        val beside = """{"elements":[{"type":"way","id":2,"tags":{"railway":"rail"},"geometry":[{"lat":51.67373,"lon":-4.1610},{"lat":51.67373,"lon":-4.1580}]}]}"""
        assertEquals(listOf(llanelliCrossing), WazeRail.classify(listOf(llanelliCrossing), beside.encodeToByteArray())!!.second)
        // A tram line down the street 10 m off: a camera still (trams run along streets, not just across them).
        val tram = """{"elements":[{"type":"way","id":2,"tags":{"railway":"tram"},"geometry":[{"lat":51.67364,"lon":-4.1610},{"lat":51.67364,"lon":-4.1580}]}]}"""
        assertEquals(listOf(llanelliCrossing), WazeRail.classify(listOf(llanelliCrossing), tram.encodeToByteArray())!!.second)
        // An answer cut short at the cap isn't trusted: nothing is called a road from it.
        val capped = "{\"elements\":[" + (0 until WazeRail.maxElements).joinToString(",") { """{"type":"node","id":$it,"lat":10,"lon":10}""" } + "]}"
        assertNull(WazeRail.classify(listOf(llanelliCrossing), capped.encodeToByteArray()))
    }

    @Test fun realCamerasNeverGo() = runBlocking {
        var asked = 0
        WazeRail.ask = { asked++; answer }
        val speed = RoadCamera(-1, RoadCamera.Kind.SPEED, llanelliCrossing, maxspeedKmh = 48.0)
        val red = RoadCamera(-2, RoadCamera.Kind.RED_LIGHT, llanelliCrossing)
        val osm = RoadCamera(7, RoadCamera.Kind.SPEED, llanelliCrossing)
        val onRail = dummy(-3, llanelliCrossing)
        val onRoad = dummy(-4, swanseaCamera)
        val all = listOf(speed, red, osm, onRail, onRoad)
        // Before OpenStreetMap is asked, everything shows as it did.
        assertEquals(all, WazeRail.cameras(all))
        assertNull(WazeRail.onRail(onRail))
        assertTrue(WazeRail.check(all))
        assertEquals(1, asked)
        // Speed, red light and OpenStreetMap cameras stay even standing on a crossing; only the marker goes.
        assertEquals(listOf(speed, red, osm, onRoad), WazeRail.cameras(all))
        assertEquals(true, WazeRail.onRail(onRail))
        assertEquals(false, WazeRail.onRail(onRoad))
        // Each spot is asked about once.
        assertFalse(WazeRail.check(all))
        assertEquals(1, asked)
    }

    @Test fun noAnswerMeansNoChange() = runBlocking {
        WazeRail.ask = { null }
        val all = listOf(dummy(-3, llanelliCrossing), dummy(-4, swanseaCamera))
        assertFalse(WazeRail.check(all))
        assertEquals(all, WazeRail.cameras(all))
        // And it waits a while before asking again, rather than at every look at the map.
        var asked = 0
        WazeRail.ask = { asked++; answer }
        assertFalse(WazeRail.check(all))
        assertEquals(0, asked)
    }

    @Test fun manySpotsAreAskedInBatches() = runBlocking {
        val qs = mutableListOf<String>()
        WazeRail.ask = { q -> qs.add(q); """{"elements":[]}""".encodeToByteArray() }
        val many = (0 until 100).map { dummy(-100L - it, LatLng(50.0 + it * 0.001, -1.0)) }
        // The same spot twice (Waze lists both ways) is asked once.
        assertFalse(WazeRail.check(many + many.take(5).map { it.copy(id = it.id - 1000) }))
        assertEquals(3, qs.size)
        // One small search round each spot: one "around" with many points searches along the line joining them.
        assertEquals(listOf(40, 40, 20), qs.map { Regex("around:30,").findAll(it).count() })
        assertEquals(listOf(40, 40, 20), qs.map { Regex("around:12,").findAll(it).count() })
        assertTrue(qs.all { "tram_level_crossing" in it && "\"tunnel\"!~" in it && "\"bridge\"!~" in it })
        assertEquals(many, WazeRail.cameras(many))
    }

    @Test fun whatWasFoundIsKeptOnThePhone() = runBlocking {
        val file = File.createTempFile("waze-rail", ".json")
        try {
            WazeRail.file = file.path
            WazeRail.forget()
            WazeRail.ask = { answer }
            WazeRail.check(listOf(dummy(-3, llanelliCrossing), dummy(-4, swanseaCamera)))
            Thread.sleep(3500)
            // A fresh start reads it back: nothing is asked again.
            WazeRail.forget()
            val f = WazeRail::class.java.getDeclaredField("marks"); f.isAccessible = true; f.set(WazeRail, null)
            var asked = 0
            WazeRail.ask = { asked++; answer }
            assertEquals(true, WazeRail.onRail(dummy(-3, llanelliCrossing)))
            assertEquals(false, WazeRail.onRail(dummy(-4, swanseaCamera)))
            assertFalse(WazeRail.check(listOf(dummy(-3, llanelliCrossing))))
            assertEquals(0, asked)
            // A damaged file starts over.
            file.writeText("{not json")
            f.set(WazeRail, null)
            assertNull(WazeRail.onRail(dummy(-3, llanelliCrossing)))
        } finally {
            file.delete()
        }
    }
}
