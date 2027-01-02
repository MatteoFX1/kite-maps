package app.kite.core

import kotlin.math.max


data class AboutSection(val title: String, val items: List<String>)

/** One place, as the place sheet shows it. Every field but name and location is optional:
 *  Google sends a different subset per business, and Photon sends almost none. */
data class Place(
    var id: String,
    var name: String,
    var location: LatLng,
    /** Where the place came from: "google", "osm", "postcodes.io". */
    var source: String,
    var category: String? = null,
    var address: String? = null,
    var rating: Double? = null,
    var reviewCount: Int? = null,
    var priceText: String? = null,
    var website: String? = null,
    var phone: String? = null,
    var statusText: String? = null,
    var openNow: Boolean? = null,
    var permanentlyClosed: Boolean = false,
    var hours: List<String> = emptyList(),
    var photoUrls: List<String> = emptyList(),
    var featuredReview: String? = null,
    var editorialSummary: String? = null,
    var about: List<AboutSection> = emptyList(),
    var featureId: String? = null,
    var placeId: String? = null,
    var distanceMeters: Double? = null,
) {
    /** The same nearby named feature across map and search providers. */
    fun matchesNearby(other: Place): Boolean {
        if (id == other.id) return true
        val a = fold(name.trim())
        val b = fold(other.name.trim())
        if (a.isEmpty() || a != b) return false
        return location.distanceTo(other.location) <= 150
    }

    /** A Google Maps link for the place, for sharing and for opening it in Google Maps. */
    val shareUrl: String
        get() {
            placeId?.let {
                // The spot rides along (Google itself goes by the place id) so another Kite opens this
                // very place, not the nearest branch with the same name.
                return "https://www.google.com/maps/search/?api=1&query=" + enc(name) + "&query_place_id=" + enc(it) +
                    "&center=${location.lat.plain()},${location.lng.plain()}"
            }
            return "https://www.google.com/maps/search/?api=1&query=${location.lat.plain()},${location.lng.plain()}"
        }

    companion object {
        fun fold(s: String): String =
            foldAccents(s).lowercase()

        private fun enc(s: String) = formEnc(s).replace("+", "%20")
    }
}

enum class TravelMode(val raw: Int, val label: String, val osrmBackend: String, val osrmProfile: String) {
    DRIVE(0, "Drive", "routed-car", "driving"),
    BIKE(1, "Bike", "routed-bike", "bike"),
    WALK(2, "Walk", "routed-foot", "foot"),
}

enum class ManeuverType {
    DEPART, ARRIVE, STRAIGHT,
    TURN_LEFT, TURN_RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, SHARP_LEFT, SHARP_RIGHT, UTURN,
    MERGE, RAMP_LEFT, RAMP_RIGHT, FORK_LEFT, FORK_RIGHT, KEEP_LEFT, KEEP_RIGHT,
    ROUNDABOUT, UNKNOWN,
}

/** One lane: where it goes ("left", "straight", "slight right"…) and whether it's a lane for this maneuver. */
data class Lane(val indications: List<String>, val valid: Boolean)

data class Maneuver(
    var type: ManeuverType,
    var instruction: String,
    /** Where on the route line the maneuver happens. */
    var location: LatLng,
    /** Meters from the route start to this maneuver, along the line. */
    var alongMeters: Double,
    /** Length of the step this maneuver starts. */
    var distanceMeters: Double,
    var road: String? = null,
    var laneHint: String? = null,
    /** The lanes on the way into this maneuver, left to right, when OpenStreetMap maps them. */
    var lanes: List<Lane> = emptyList(),
    /** Which exit to take at a roundabout. */
    var exit: Int? = null,
    /** The roundabout's real layout, for drawing it. */
    var roundabout: RoundaboutShape? = null,
    /** The point where the route leaves a roundabout, shown with that roundabout's picture. */
    var leavesRoundabout: Boolean = false,
    /** Only the road's name changes here: kept for the road name, never shown or said. */
    var silent: Boolean = false,
    /** A slip road Google names without saying which side it leaves on. */
    var sideUnknown: Boolean = false,
    /** The step is a ferry crossing. */
    var ferry: Boolean = false,
    /** How long the step takes without traffic, when the router said. */
    var seconds: Double? = null,
)

/** The posted limit from [startMeters] on, in km/h; null where it isn't mapped. */
data class SpeedLimit(val startMeters: Double, val kmh: Double?)

/** How a route's time is spread along it: by [far] (0 to 1) of the way, [time] (0 to 1) of the trip's time has gone. */
data class Pace(val far: Double, val time: Double)

/** A congested stretch of the route: level 1 slow, 2 heavy, 3 stopped. */
data class TrafficSpan(val level: Int, val startMeters: Double, val lengthMeters: Double)

data class Route(
    var mode: TravelMode,
    var polyline: List<LatLng>,
    var distanceMeters: Double,
    /** Seconds without traffic. */
    var typicalSeconds: Double,
    /** Seconds in current traffic, when Google knows it. */
    var trafficSeconds: Double?,
    var summary: String?,
    var maneuvers: MutableList<Maneuver>,
    var trafficSpans: List<TrafficSpan> = emptyList(),
    /** Speed limits along the route, from OpenStreetMap. */
    var speedLimits: List<SpeedLimit> = emptyList(),
    /** "google" or "osm". */
    var source: String,
    /** False when Google left steps out (it folds long motorway stretches away), so the turns can't be placed. */
    var stepsComplete: Boolean = true,
    /** Where the time goes: slow streets and fast motorways, from the router's own steps. Empty when it didn't say. */
    var pace: List<Pace> = emptyList(),
    val id: String = newId(),
) {
    /**
     * The share of the trip's time still to go once [far] (0 to 1) of the way is behind. Town streets at the
     * start of a trip take far more of it than the same miles of motorway, so distance alone is only the fallback.
     */
    fun timeLeft(far: Double): Double {
        val f = far.coerceIn(0.0, 1.0)
        val i = pace.indexOfFirst { it.far >= f }
        if (i < 0) return 1 - f
        val b = pace[i]
        val a = pace.getOrNull(i - 1) ?: return 1 - b.time
        val t = if (b.far > a.far) (f - a.far) / (b.far - a.far) else 1.0
        return 1 - (a.time + (b.time - a.time) * t)
    }

    val durationSeconds: Double get() = trafficSeconds ?: typicalSeconds

    /** The limit at [meters] along the route. */
    fun speedLimit(meters: Double): Double? = speedLimits.lastOrNull { it.startMeters <= meters }?.kmh

    /**
     * The next lower limit within [within] meters ahead of [meters], for a heads-up before it starts.
     * Only a known drop from a known limit counts: an unmapped stretch, or a limit that goes up first,
     * shows nothing, so nothing is ever guessed. Drops of under 5 km/h (map noise) don't count either.
     * Same as the iPhone's.
     */
    fun nextLimitDrop(meters: Double, within: Double): SpeedLimit? {
        val now = speedLimit(meters) ?: return null
        val next = speedLimits.firstOrNull { it.startMeters > meters } ?: return null
        val kmh = next.kmh ?: return null
        return if (next.startMeters - meters <= within && kmh < now - 5) next else null
    }

    /** How much slower than usual: 0 green, 1 amber, 2 red. */
    val delayLevel: Int
        get() {
            val t = trafficSeconds ?: return 0
            if (typicalSeconds <= 0) return 0
            val r = t / typicalSeconds
            return if (r > 1.35) 2 else if (r > 1.12) 1 else 0
        }

    /** A copy whose steps can be changed without touching this one (Swift structs copy on assignment). */
    fun deep(): Route = copy(maneuvers = maneuvers.map { it.copy() }.toMutableList())

    companion object {
        /**
         * [Route.pace] from each step's metres and seconds. Empty when a step has no time, when the steps
         * don't cover the route's [total] metres, or when they would have the car go impossibly fast.
         */
        fun paceOf(steps: List<Pair<Double, Double?>>, total: Double): List<Pace> {
            val meters = steps.sumOf { it.first }
            val seconds = steps.sumOf { it.second ?: 0.0 }
            if (steps.any { (m, s) -> (s == null && m > 0) || m < 0 || (s ?: 0.0) < 0 }) return emptyList()
            if (meters <= 0 || seconds <= 0 || meters < total * 0.85 || meters > total * 1.15 + 50) return emptyList()
            if (steps.any { (m, s) -> m > 500 && m / max(s ?: 0.0, 0.1) > 70 }) return emptyList()
            val out = mutableListOf(Pace(0.0, 0.0))
            var m = 0.0
            var s = 0.0
            for ((dm, ds) in steps) { m += dm; s += ds ?: 0.0; out.add(Pace(m / meters, s / seconds)) }
            out[out.size - 1] = Pace(1.0, 1.0)
            return out
        }
    }
}

fun String.capitalizedFirst(): String = if (isEmpty()) this else substring(0, 1).uppercase() + substring(1)

fun String.nilIfBlank(): String? = if (isBlank()) null else this
