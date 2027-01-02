package app.kite.core

/**
 * One finished trip, as "My drives" lists it and the arrival card sums it up. Only what was
 * measured on the phone during the trip; kept on the phone and never sent anywhere.
 */
data class Drive(
    val startMillis: Long,
    val endMillis: Long,
    /** How far the phone actually moved, from its GPS fixes. */
    val meters: Double,
    val to: String,
    val mode: Int = 0,
    /** Speed cameras the route went past, and how many of them were passed over the limit Kite knew. */
    val cameras: Int = 0,
    val camerasOver: Int = 0,
    /** Time standing still or crawling (under walking pace) once under way. */
    val stoppedSeconds: Int = 0,
    val arrived: Boolean = true,
) {
    val seconds: Int get() = ((endMillis - startMillis) / 1000).toInt().coerceAtLeast(0)
    /** Average over the whole trip, stops included, in metres a second. */
    val averageSpeed: Double get() = if (seconds > 0) meters / seconds else 0.0

    fun toMap(): Map<String, Any?> = linkedMapOf("start" to startMillis, "end" to endMillis, "meters" to meters, "to" to to, "mode" to mode,
        "cameras" to cameras, "camerasOver" to camerasOver, "stopped" to stoppedSeconds, "arrived" to arrived)

    companion object {
        fun fromMap(m: Map<String, Any?>): Drive? {
            val start = m["start"].long() ?: return null
            val end = m["end"].long() ?: return null
            return Drive(start, end, m["meters"].num() ?: 0.0, m["to"].text() ?: "", m["mode"].int() ?: 0, m["cameras"].int() ?: 0,
                m["camerasOver"].int() ?: 0, m["stopped"].int() ?: 0, m["arrived"] as? Boolean ?: true)
        }
    }
}

/**
 * Adds a trip up as it is driven: feed it every GPS fix, then [finish]. Jumps (a tunnel exit, a
 * bad fix) don't count as distance, and a trip too short to mean anything gives no [Drive].
 */
class DriveMeter(private val startMillis: Long, private val to: String, private val mode: Int) {
    private var last: LatLng? = null
    private var lastAt = 0L
    /** Where the distance was last counted from. */
    private var from: LatLng? = null
    var meters = 0.0; private set
    private var stoppedMillis = 0L
    private var moved = false
    var cameras = 0; private set
    var camerasOver = 0; private set

    fun fix(at: LatLng, timeMillis: Long, speed: Double?) {
        val prev = last
        if (prev != null) {
            val dt = (timeMillis - lastAt) / 1000.0
            val d = prev.distanceTo(at)
            // Faster than 70 m/s (about 155 mph) between fixes is the GPS jumping, not the car.
            if (dt > 0 && d / dt < 70) {
                // Counted once it adds up to a real move: on foot, or creeping in a queue, one fix is under
                // 2 m from the last. Standing still, the GPS wanders a few metres and mustn't add up.
                val step = (from ?: prev).distanceTo(at)
                if (step >= STEP) { meters += step; from = at }
                val v = speed ?: (d / dt)
                if (v > 2) moved = true
                // Gaps longer than a minute are the phone asleep or a tunnel, not a queue.
                if (moved && v < 1.5 && dt < 60) stoppedMillis += (dt * 1000).toLong()
            } else if (dt > 0) from = at
        }
        if (from == null) from = at
        last = at; lastAt = timeMillis
    }

    fun passedCamera(over: Boolean) { cameras++; if (over) camerasOver++ }

    /** The trip so far, or null if it was under 200 m or under a minute (a false start). */
    fun finish(endMillis: Long, arrived: Boolean): Drive? {
        if (meters < 200 || endMillis - startMillis < 60_000) return null
        return Drive(startMillis, endMillis, meters, to, mode, cameras, camerasOver, (stoppedMillis / 1000).toInt(), arrived)
    }

    private companion object {
        /** Metres moved before they count: more than a parked phone's fixes wander about. */
        const val STEP = 8.0
    }
}
