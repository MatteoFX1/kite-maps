package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.Compass
import app.kite.core.JumpFilter
import app.kite.core.LatLng

/** A GPS fix as the app uses it. */
data class Fix(
    val lat: Double, val lng: Double,
    val accuracy: Double, val speed: Double, val course: Double, val altitude: Double, val timeMillis: Long,
    /**
     * When the fix was taken by the phone's own running timer (not its clock), for how old it is:
     * a clock a few seconds out showed "GPS lost" with GPS working.
     */
    val elapsedMs: Long = elapsedRealtime(),
) {
    /** How old the fix is, in milliseconds. */
    val ageMs get() = elapsedRealtime() - elapsedMs
    val coord get() = LatLng(lat, lng)
    /** Meters per second; negative when unknown. */
    val speedKnown get() = speed >= 0
    val courseKnown get() = course >= 0
}

/** What the phone says about Kite's location access. */
data class LocationAccess(val authorized: Boolean, val reducedAccuracy: Boolean, val systemOff: Boolean)

/**
 * The phone's own GPS (Android's LocationManager, Apple's Core Location), with no Google Play
 * Services. Kite's rules about which fixes to use are in [LocationService], the same on both.
 */
expect object GpsHardware {
    /** The current permission and the phone's Location switch; [onChange] is called when either flips. */
    fun access(onChange: () -> Unit): LocationAccess
    /** Asks the phone for Kite's location permission (and notifications on Android). */
    fun ask()
    /** Starts fixes every [intervalMs] (0 = as fast as the GPS gives them), replacing any earlier request. */
    fun request(intervalMs: Long, navigating: Boolean, onFix: (Fix, fromGps: Boolean) -> Unit)
    fun removeUpdates()
    /** The newest position the phone already knows, if any. */
    fun lastKnown(): Fix?
    /** Kite's page in the phone's Settings, where location can be turned back on. */
    fun openSettings()
    /**
     * The phone's compass on or off. [onHeading] gets the way the top of the phone points (degrees
     * from true north where known) and how sure the phone is, in degrees either way (negative when unknown).
     */
    fun compass(on: Boolean, onHeading: (degrees: Double, accuracy: Double) -> Unit)
}

/**
 * GPS for search bias and navigation. The map draws the dot from this too.
 */
object LocationService {
    var last by mutableStateOf<Fix?>(null); private set
    var authorized by mutableStateOf(false); private set
    var denied by mutableStateOf(false)
    /** The phone's own Location switch is off (Kite's permission can still be on). */
    var systemOff by mutableStateOf(false); private set
    var reducedAccuracy by mutableStateOf(false); private set
    var onUpdate: ((Fix) -> Unit)? = null

    /** Which way the phone points (degrees, smoothed), for the cone round your dot; null with no compass. */
    var heading: Double? = null; private set
    /** How sure the compass is, in degrees either way; negative when the phone doesn't say. */
    var headingAccuracy = -1.0; private set
    /** When the compass last answered, on the phone's running timer. */
    var headingAt = 0L; private set
    /** Called when the heading turns enough to redraw the cone. */
    var onHeading: (() -> Unit)? = null
    private var shownHeading: Double? = null

    /** Fixes that jump somewhere you can't have got to are left out (see [JumpFilter]). */
    private val jumps = JumpFilter()

    private var started = false
    private var navigating = false

    /** Test drives: fixes come from a made-up drive, not the GPS. */
    var simulating = false

    fun inject(f: Fix) { last = f; onUpdate?.invoke(f) }

    private fun handle(f: Fix, fromGps: Boolean) {
        if (simulating) return
        // Approximate location only: the phone answers rarely (every ~10 min), so an older fix still beats none.
        if (elapsedRealtime() - f.elapsedMs > (if (reducedAccuracy) 600_000 else 120_000)) return
        // A network fix is only taken while GPS hasn't given anything for a while.
        val prev = last
        if (!fromGps && prev != null && prev.accuracy < f.accuracy && f.elapsedMs - prev.elapsedMs < 10_000) return
        if (!jumps.accept(f.coord, f.accuracy, f.speed, f.elapsedMs)) {
            klog("KiteGps", "jump ignored: ${prev?.let { it.coord.distanceTo(f.coord).toInt() } ?: 0} m from the last fix, ±${f.accuracy.toInt()} m (${jumps.dropped} in a row)")
            return
        }
        last = f
        onUpdate?.invoke(f)
    }

    fun refreshPermission() {
        val a = GpsHardware.access { refreshPermission() }
        authorized = a.authorized
        reducedAccuracy = a.reducedAccuracy
        val wasOff = systemOff
        systemOff = a.systemOff
        // Switched back on while Kite was away: ask every provider again.
        if (wasOff && !systemOff && started) request()
        if (authorized) denied = false
        // Only while Kite is on screen or driving: the Location switch flipped with Kite in the
        // background mustn't turn GPS back on.
        if (authorized && (visible || navigating)) start()
    }

    /** Asks for location access (once the welcome screens are done). */
    fun ask() = GpsHardware.ask()

    /** Kite is on screen (set by each phone's shell). */
    var visible = false

    private fun request() = GpsHardware.request(if (navigating) 0 else 1000, navigating) { f, gps -> handle(f, gps) }

    fun start() {
        if (!authorized) return
        if (started) return
        started = true
        request()
        compass()
        // At most 2 minutes old: an older one is somewhere already left.
        val best = GpsHardware.lastKnown()
        // (approximate location only: up to 10 minutes, it only says roughly where you are anyway)
        val maxAge = if (reducedAccuracy) 10 * 60_000 else 2 * 60_000
        if (best != null && last == null && elapsedRealtime() - best.elapsedMs < maxAge) { last = best; if (reducedAccuracy) onUpdate?.invoke(best) }
    }

    /** Full-rate GPS for a drive (it keeps running with the screen off). */
    fun setNavigating(on: Boolean) {
        navigating = on
        // A drive that ended with Kite out of sight (arrived with the phone locked): GPS off, as on leaving Kite.
        if (!on && !visible) { stop(); return }
        // (and a drive started straight after, from out of sight, turns it back on)
        if (on && !started) { start(); return }
        if (started) request()
        compass()
    }

    /** The compass runs while the map is up and you're not driving (the car arrow shows the way then). */
    private fun compass() {
        val on = started && !navigating
        GpsHardware.compass(on) { deg, acc -> newHeading(deg, acc) }
        if (!on && heading != null) { heading = null; shownHeading = null; onHeading?.invoke() }
    }

    private fun newHeading(deg: Double, acc: Double) {
        if (!deg.isFinite()) return
        heading = Compass.smooth(heading, deg)
        headingAccuracy = acc
        headingAt = elapsedRealtime()
        val h = heading ?: return
        val was = shownHeading
        // Redrawn only once it has turned a little, not 60 times a second.
        if (was == null || Compass.gap(was, h) >= 3 || Compass.wide(acc) != wideShown) {
            shownHeading = h
            wideShown = Compass.wide(acc)
            onHeading?.invoke()
        }
    }
    private var wideShown = false

    fun stop() {
        if (navigating) return
        started = false
        GpsHardware.removeUpdates()
        compass()
        jumps.reset()
        // Back later, perhaps somewhere else: the last fix isn't where the phone is any more.
        last = null
    }

    fun openSettings() = GpsHardware.openSettings()
}

/** Whether the phone has an internet connection, so a failed search or route can say why. */
object Connectivity {
    var online by mutableStateOf(true)
        internal set

    fun start() = NetworkWatch.start { v -> online = v && !app.kite.core.Http.demoOffline }

    /** "No internet connection." when offline, else [fallback]. */
    fun explain(fallback: String) = if (online) fallback else "No internet connection. Check your signal and try again."
}

/** Tells [Connectivity] when the phone goes on or offline (always on the main thread). */
expect object NetworkWatch {
    fun start(onChange: (Boolean) -> Unit)
}
