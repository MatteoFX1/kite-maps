package app.kite.core

import kotlin.test.*

class FerryTests {
    private fun route(vararg steps: Maneuver) = Route(TravelMode.DRIVE, listOf(LatLng(53.3, -4.6), LatLng(53.35, -6.2)), 1000.0, 60.0, null, null,
        steps.toMutableList(), source = "osm")
    private fun step(text: String, road: String? = null, ferry: Boolean = false) =
        Maneuver(ManeuverType.STRAIGHT, text, LatLng(53.3, -4.6), 0.0, 10.0, road, ferry = ferry)

    @Test fun spotsFerries() {
        assertTrue(takesFerry(route(step("Take the ferry", ferry = true))))
        assertTrue(takesFerry(route(step("Take the Stena Line ferry to Dublin"))))
        assertTrue(takesFerry(route(step("Continue", road = "Holyhead, UK - Dublin, IE"))))
        assertFalse(takesFerry(route(step("Turn left onto A55", road = "A55"), step("Continue", road = "Stoke-on-Trent - Leek Road"))))
    }

    @Test fun avoidFerriesFlag() {
        val o = LatLng(51.45, -0.97); val d = LatLng(53.35, -6.26)
        try {
            RouteAvoid.ferries = { true }
            val pb = DirectionsPb.build(o, d, TravelMode.DRIVE)
            assertTrue(pb.contains("!6m57!1m5!18b1!30b1!31m1!1b1!34e1!2m5!3b1"), pb.take(400))
            val both = DirectionsPb.build(o, d, TravelMode.DRIVE, avoidTolls = true)
            assertTrue(both.contains("!6m58!1m5!18b1!30b1!31m1!1b1!34e1!2m6!2b1!3b1"))
            assertEquals(0.0, (Valhalla.avoidBody(o, d, emptyList(), emptyList(), false, false)["costing_options"] as Map<*, *>)
                .let { (it["auto"] as Map<*, *>)["use_ferry"] })
        } finally { RouteAvoid.ferries = { false } }
        assertFalse(DirectionsPb.build(o, d, TravelMode.DRIVE).contains("!3b1!5m1"))
    }
}
