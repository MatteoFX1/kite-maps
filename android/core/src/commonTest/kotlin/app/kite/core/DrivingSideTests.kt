package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals

/** Which side of the road traffic keeps to: roundabouts, lanes, exits and turn icons all follow it. */
class DrivingSideTests {
    private fun side(name: String, lat: Double, lng: Double, left: Boolean) =
        assertEquals(left, Geo.drivesOnLeft(LatLng(lat, lng)), name)

    @Test fun leftHandPlaces() {
        side("London", 51.5074, -0.1278, true); side("Dublin", 53.35, -6.26, true); side("Belfast", 54.6, -5.93, true)
        side("Valletta", 35.899, 14.514, true); side("Nicosia", 35.17, 33.36, true)
        side("Tokyo", 35.68, 139.69, true); side("Sapporo", 43.06, 141.35, true); side("Fukuoka", 33.59, 130.40, true); side("Tsushima", 34.4, 129.3, true); side("Nagasaki", 32.75, 129.88, true)
        side("Sydney", -33.87, 151.21, true); side("Auckland", -36.85, 174.76, true)
        side("Delhi", 28.61, 77.21, true); side("Mumbai", 19.08, 72.88, true); side("Kolkata", 22.57, 88.36, true)
        side("Karachi", 24.86, 67.0, true); side("Lahore", 31.55, 74.34, true); side("Peshawar", 34.0, 71.5, true); side("Quetta", 30.18, 67.0, true)
        side("Kathmandu", 27.72, 85.32, true); side("Dhaka", 23.81, 90.41, true); side("Thimphu", 27.47, 89.64, true); side("Colombo", 6.93, 79.86, true)
        side("Imphal", 24.82, 93.94, true); side("Guwahati", 26.14, 91.74, true)
        side("Bangkok", 13.76, 100.5, true); side("Chiang Mai", 18.79, 98.98, true); side("Nong Khai", 17.88, 102.74, true)
        side("Udon Thani", 17.41, 102.79, true); side("Ubon", 15.24, 104.85, true); side("Phuket", 7.88, 98.39, true)
        side("Kuala Lumpur", 3.14, 101.69, true); side("Singapore", 1.35, 103.82, true); side("Jakarta", -6.2, 106.85, true)
        side("Kota Kinabalu", 5.98, 116.07, true); side("Sandakan", 5.84, 118.1, true); side("Dili", -8.56, 125.57, true)
        side("Port Moresby", -9.44, 147.18, true); side("Hong Kong", 22.32, 114.17, true); side("Macau", 22.19, 113.55, true)
        side("Johannesburg", -26.2, 28.05, true); side("Nairobi", -1.29, 36.82, true)
        side("Kingston", 18.0, -76.8, true)
    }

    @Test fun rightHandPlaces() {
        side("Paris", 48.85, 2.35, false); side("Boulogne-sur-Mer", 50.7264, 1.6147, false); side("Dieppe", 49.9229, 1.0775, false)
        side("Calais", 50.95, 1.86, false); side("Davis", 38.54, -121.74, false)
        side("Seoul", 37.5665, 126.978, false); side("Busan", 35.1796, 129.0756, false); side("Vladivostok", 43.1155, 131.8855, false); side("Pyongyang", 39.02, 125.75, false); side("Chongjin", 41.8, 129.78, false); side("Jeju", 33.5, 126.53, false); side("Pohang", 36.02, 129.34, false)
        side("Yangon", 16.8409, 96.1735, false); side("Mandalay", 21.97, 96.08, false); side("Sittwe", 20.15, 92.9, false)
        side("Phnom Penh", 11.5564, 104.9282, false); side("Siem Reap", 13.36, 103.86, false)
        side("Vientiane", 17.9757, 102.6331, false); side("Luang Prabang", 19.89, 102.13, false); side("Pakse", 15.12, 105.8, false)
        side("Can Tho", 10.03, 105.78, false); side("Davao", 7.1907, 125.4553, false); side("Zamboanga", 6.91, 122.08, false)
        side("Kabul", 34.5553, 69.2075, false); side("Lhasa", 29.65, 91.1, false); side("Shanghai", 31.23, 121.47, false)
        side("Taipei", 25.03, 121.56, false); side("Manila", 14.6, 120.98, false); side("Hanoi", 21.03, 105.85, false)
    }
}

/** A road across the 180° line (Taveuni, Fiji; the Aleutians) is measured the short way round. */
class DatelineTests {
    private val road = listOf(LatLng(-16.80, 179.95), LatLng(-16.81, -179.95))

    @Test fun aSpotOnTheRoadIsOnIt() {
        val p = Geo.project(LatLng(-16.805, 180.0), road)
        kotlin.test.assertTrue(p.offset < 200, "offset ${p.offset}")
        kotlin.test.assertTrue(p.along in 4_000.0..8_000.0, "along ${p.along}")
        val q = Geo.project(LatLng(-16.806, -179.97), road)
        kotlin.test.assertTrue(q.offset < 300, "offset ${q.offset}")
    }

    @Test fun theCorridorHoldsBothSides() {
        val c = Geo.Corridor(road, 100.0)
        kotlin.test.assertTrue(c.mayHold(LatLng(-16.805, 179.999)))
        kotlin.test.assertTrue(c.mayHold(LatLng(-16.805, -179.999)))
        kotlin.test.assertTrue(!c.mayHold(LatLng(-16.805, 0.0)))
    }
}

class DrivingSideMoreTests {
    private fun side(name: String, lat: Double, lng: Double, left: Boolean) =
        kotlin.test.assertEquals(left, Geo.drivesOnLeft(LatLng(lat, lng)), name)

    @Test fun africaCaribbeanAndThePacific() {
        side("Dar es Salaam", -6.79, 39.21, true); side("Arusha", -3.39, 36.68, true); side("Mwanza", -2.52, 32.9, true)
        side("Kampala", 0.35, 32.58, true); side("Lusaka", -15.39, 28.32, true); side("Harare", -17.83, 31.05, true)
        side("Lilongwe", -13.96, 33.79, true); side("Maputo", -25.97, 32.57, true); side("Nampula", -15.12, 39.27, true)
        side("Windhoek", -22.56, 17.08, true); side("Gaborone", -24.65, 25.91, true); side("Port Louis", -20.16, 57.5, true)
        side("Suva", -18.14, 178.44, true); side("Nadi", -17.8, 177.42, true); side("Apia", -13.83, -171.76, true)
        side("Georgetown", 6.8, -58.16, true); side("Paramaribo", 5.85, -55.2, true); side("Nassau", 25.05, -77.35, true)
        side("Charlotte Amalie", 18.34, -64.93, true); side("Road Town", 18.43, -64.62, true); side("St John's", 17.12, -61.85, true)
        side("Castries", 14.01, -60.99, true); side("George Town", 19.29, -81.38, true); side("Hamilton", 32.29, -64.78, true)
        side("Hong Kong (Mong Kok)", 22.32, 114.17, true); side("Macau", 22.19, 113.55, true)
    }

    @Test fun theirRightHandNeighbours() {
        side("Shenzhen", 22.54, 114.06, false); side("Zhuhai", 22.27, 113.57, false); side("Hengqin", 22.12, 113.51, false)
        side("Kigali", -1.95, 30.06, false); side("Bujumbura", -3.38, 29.36, false); side("Lubumbashi", -11.66, 27.48, false)
        side("Luanda", -8.84, 13.23, false); side("Addis Ababa", 9.03, 38.74, false); side("Mogadishu", 2.05, 45.32, false)
        side("Havana", 23.11, -82.37, false); side("Santiago de Cuba", 20.02, -75.82, false); side("San Juan", 18.47, -66.11, false)
        side("Santo Domingo", 18.49, -69.93, false); side("Cayenne", 4.92, -52.31, false); side("Caracas", 10.48, -66.9, false)
        side("Fort-de-France", 14.6, -61.07, false); side("Miami", 25.76, -80.19, false); side("Honolulu", 21.31, -157.86, false)
    }
}
