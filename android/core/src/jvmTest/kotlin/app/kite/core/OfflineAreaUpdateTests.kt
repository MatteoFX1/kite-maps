package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals

class OfflineAreaUpdateTests {
    private val first = OfflineArea("a1", "Hampshire", 50.7, -1.9, 51.4, -0.7, 1_000L, "20261214_190122_pt")

    @Test fun neverUpdatedKeepsItsOwnTime() {
        assertEquals(1_000L, first.since)
        assertEquals(0L, OfflineArea.decode(first.encode())!!.firstAt)
    }

    @Test fun updateKeepsTheFirstDownloadTime() {
        // An update's new copy is made later, but the area keeps its place in the list.
        val update = first.copy(tiles = "20261221_190122_pt", madeAt = 9_000L, firstAt = first.since)
        val back = OfflineArea.decode(update.encode())!!
        assertEquals(9_000L, back.madeAt)
        assertEquals(1_000L, back.since)
        // And a second update still remembers the first download.
        assertEquals(1_000L, back.copy(madeAt = 20_000L, firstAt = back.since).since)
    }
}
