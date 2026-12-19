package app.kite.core

import kotlin.test.*

/** Matteo's iPhone, 19 Dec: a camera warned about (glow, banner) but not drawn on the map. */
class CamerasOnMapTests {
    private fun cam(id: Long, lat: Double, lng: Double, kind: RoadCamera.Kind = RoadCamera.Kind.SPEED) = RoadCamera(id, kind, LatLng(lat, lng))

    @Test fun aWarnedCameraTheMapLacksIsAdded() {
        val onMap = listOf(cam(1, 50.90, -1.39))
        val warned = listOf(cam(1, 50.90, -1.39), cam(1339490435, 50.7992693, -1.0957096))
        assertEquals(listOf(1339490435L), CameraAlerts.notOnMap(onMap, warned).map { it.id })
    }

    @Test fun theSameCameraFromAnotherListIsNotDrawnTwice() {
        // Waze's copy of an OpenStreetMap camera: another id, 12 m away.
        val onMap = listOf(cam(8112256271, 50.9046919, -1.3976084))
        val warned = listOf(cam(-32171008740403, 50.9047, -1.39745))
        assertTrue(CameraAlerts.notOnMap(onMap, warned).isEmpty())
    }

    @Test fun anotherKindNearbyStillCounts() {
        val onMap = listOf(cam(5, 51.0, 0.0, RoadCamera.Kind.RED_LIGHT))
        val warned = listOf(cam(6, 51.0001, 0.0))
        assertEquals(listOf(6L), CameraAlerts.notOnMap(onMap, warned).map { it.id })
    }

    @Test fun nothingWarnedNothingAdded() {
        assertTrue(CameraAlerts.notOnMap(listOf(cam(1, 0.0, 0.0)), emptyList()).isEmpty())
        assertEquals(1, CameraAlerts.notOnMap(emptyList(), listOf(cam(2, 1.0, 1.0), cam(2, 1.0, 1.0))).size)
    }
}
