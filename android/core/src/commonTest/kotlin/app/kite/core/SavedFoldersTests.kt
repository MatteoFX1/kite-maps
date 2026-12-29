package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SavedFoldersTests {
    private fun place(id: String, name: String, lat: Double = 51.0, lng: Double = -1.0) = Place(id, name, LatLng(lat, lng), "test")

    @Test fun roundTrip() {
        val fs = listOf(SavedFolder("a", "Food", 0, "food"), SavedFolder("b", "Holiday \"24\"", 5, "sun"))
        assertEquals(fs, SavedFolders.decode(SavedFolders.encode(fs)))
        val m = mapOf("p1" to listOf("a", "b"), "p2" to listOf("b"))
        assertEquals(m, SavedFolders.decodeMembers(SavedFolders.encodeMembers(m)))
    }

    @Test fun badDataIsSkipped() {
        assertEquals(emptyList(), SavedFolders.decode(null))
        assertEquals(emptyList(), SavedFolders.decode("not json"))
        // No name, a repeated id, a colour out of range and an unknown picture.
        val fs = SavedFolders.decode("""[{"id":"a","name":"  "},{"id":"b","name":"X","color":99,"icon":"rocket"},{"id":"b","name":"Y"}]""")
        assertEquals(listOf(SavedFolder("b", "X", SavedFolders.colors.size - 1, "folder")), fs)
        assertEquals(emptyMap(), SavedFolders.decodeMembers("""{"p":[]}"""))
    }

    @Test fun namesAreTidied() {
        assertEquals("Food and drink", SavedFolders.cleanName("  Food   and\ndrink "))
        assertEquals(SavedFolders.MAX_NAME, SavedFolders.cleanName("x".repeat(80)).length)
    }

    @Test fun newIdsNeverClash() {
        val fs = listOf(SavedFolder("f" + 10L.toString(36), "A", 0, "folder"))
        val id = SavedFolders.newId(fs, 10)
        assertTrue(fs.none { it.id == id })
    }

    @Test fun tidyDropsGoneFoldersAndPlaces() {
        val fs = listOf(SavedFolder("a", "A", 0, "folder"))
        val saved = listOf(place("p1", "One"))
        val m = SavedFolders.tidy(mapOf("p1" to listOf("a", "zz"), "gone" to listOf("a")), fs, saved)
        assertEquals(mapOf("p1" to listOf("a")), m)
    }

    @Test fun backupMergeKeepsBothSides() {
        val mineF = listOf(SavedFolder("m1", "Food", 0, "food"), SavedFolder("m2", "Walks", 3, "tree"))
        val theirF = listOf(SavedFolder("t1", "food", 1, "food"), SavedFolder("t2", "Holiday", 1, "sun"))
        val mineP = listOf(place("cafe-mine", "Mettricks", 51.0, -1.0), place("walk", "Forbury Gardens", 51.1, -1.1))
        // The backup has the same café under another id, plus its own hotel.
        val saved = listOf(place("cafe-theirs", "Mettricks", 51.0001, -1.0), place("hotel", "Malmaison", 51.2, -1.2), mineP[1])
        val (fs, m) = SavedFolders.merge(mineF, mapOf("cafe-mine" to listOf("m1"), "walk" to listOf("m2")), mineP,
            theirF, mapOf("hotel" to listOf("t2")), saved)
        // "Food" matched "food" by name; my "Walks" kept as it was.
        assertEquals(3, fs.size)
        assertEquals(listOf("t1"), m["cafe-theirs"])
        assertEquals(listOf("t2"), m["hotel"])
        assertEquals(listOf("m2"), m["walk"])
    }

    @Test fun renamedFolderIsNotDoubled() {
        // A folder renamed since the backup (same id) stays one folder.
        val (fs, _) = SavedFolders.merge(listOf(SavedFolder("a", "Eats", 0, "food")), emptyMap(), emptyList(),
            listOf(SavedFolder("a", "Food", 0, "food")), emptyMap(), emptyList())
        assertEquals(1, fs.size)
    }

    @Test fun kindPictures() {
        assertEquals("food", SavedFolders.kindIcon("Coffee shop"))
        assertEquals("drink", SavedFolders.kindIcon("Pub"))
        assertEquals("car", SavedFolders.kindIcon("Car park"))
        assertEquals("tree", SavedFolders.kindIcon("Park"))
        assertEquals("bed", SavedFolders.kindIcon("Hotel"))
        assertEquals(null, SavedFolders.kindIcon("Library"))
        // "bar" inside a longer word is not a bar.
        assertEquals(null, SavedFolders.kindIcon("Barber"))
        assertEquals("car", SavedFolders.kindIcon("Park and ride"))
        assertEquals(null, SavedFolders.kindIcon("Theme park"))
        assertEquals("drink", SavedFolders.kindIcon("Beer garden"))
        assertEquals(null, SavedFolders.kindIcon("Steakhouse"))
    }
}
