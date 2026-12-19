package app.kite.core

/**
 * Which speed cameras the driving view (no route) has already spoken about. A camera is said once as
 * you come up to it, and again on a later pass: once you've been more than [rearmMeters] away from it
 * (there and back), or after [rearmMillis] — never twice while you're still coming up to or passing it.
 */
class SpokenCameras(private val rearmMeters: Double = 1_000.0, private val rearmMillis: Long = 10 * 60_000L) {
    private val said = HashMap<Long, Long>()

    /** Whether to speak about camera [id] now, noting it as said if so. */
    fun shouldSpeak(id: Long, now: Long): Boolean {
        val at = said[id]
        if (at != null && now - at <= rearmMillis) return false
        said[id] = now
        return true
    }

    /** Every fix: cameras you're now well away from are ready to be said again. */
    fun moved(here: LatLng, where: (Long) -> LatLng?) {
        said.keys.removeAll { id -> where(id)?.let { it.distanceTo(here) > rearmMeters } ?: false }
    }
}
