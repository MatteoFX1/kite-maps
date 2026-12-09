package app.kite.core

import kotlin.math.abs
import kotlin.math.min

/**
 * Throws away GPS fixes that jump somewhere you can't have got to. Under a bridge, in a tunnel
 * mouth or between tall buildings a phone can say you're suddenly 200 m away on another road for a
 * second; believed, the arrow jumps and the route may be worked out again for nothing.
 *
 * A fix is kept when the distance from the last kept one, less how unsure the two are, could be
 * covered at a believable speed in the time between them. Anything kept the jumps out for only a
 * few seconds: after [giveUpMs] with nothing kept, the next fix is taken whatever it says (you
 * really are somewhere else: off a ferry, out of a long tunnel).
 */
class JumpFilter(private val giveUpMs: Long = 5_000) {
    private class Kept(val at: LatLng, val accuracy: Double, val speed: Double, val ms: Long)
    private var kept: Kept? = null

    /** How many fixes were thrown away since the last kept one (for the log). */
    var dropped = 0; private set

    /** Starts again from nothing (GPS switched off, or a test drive). */
    fun reset() { kept = null; dropped = 0 }

    /**
     * True to use the fix at [at], [accuracy] metres sure, going [speed] m/s (negative when unknown),
     * taken at [ms] on the phone's running timer.
     */
    fun accept(at: LatLng, accuracy: Double, speed: Double, ms: Long): Boolean {
        val k = kept
        if (k == null || ms - k.ms >= giveUpMs || ms < k.ms) return keep(at, accuracy, speed, ms)
        val secs = maxOf((ms - k.ms) / 1000.0, 0.5)
        // A rough fix's own circle can't excuse a jump of a kilometre: each counts for 100 m at most.
        val slack = min(accuracy, 100.0) + min(k.accuracy, 100.0)
        val beyond = at.distanceTo(k.at) - slack
        if (beyond <= 0 || beyond / secs <= fastest(k.speed, speed)) return keep(at, accuracy, speed, ms)
        // The last kept fix was a rough one (a phone mast's guess at start-up or out of a tunnel) and
        // this sharper one lands inside its circle: that's the GPS settling, not a jump.
        if (accuracy < k.accuracy && k.accuracy > 100 && at.distanceTo(k.at) <= k.accuracy + accuracy) return keep(at, accuracy, speed, ms)
        dropped++
        return false
    }

    private fun keep(at: LatLng, accuracy: Double, speed: Double, ms: Long): Boolean {
        kept = Kept(at, accuracy, speed, ms)
        dropped = 0
        return true
    }

    companion object {
        /** The most speed believable in m/s: well over what the phone says you're doing, and never more than about 155 mph. */
        fun fastest(before: Double, now: Double): Double {
            val known = maxOf(before, now)
            return if (known < 0) 70.0 else min(70.0, known * 1.3 + 20.0)
        }
    }
}

/** The phone's compass, for the cone round your dot. */
object Compass {
    /**
     * Eases [prev] toward [next] (degrees) by [k], the short way round: from 359° to 1° it turns 2°,
     * not back through 180°.
     */
    fun smooth(prev: Double?, next: Double, k: Double = 0.3): Double {
        if (prev == null) return norm(next)
        var d = norm(next) - norm(prev)
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return norm(prev + d * k)
    }

    fun norm(deg: Double): Double { val r = deg % 360.0; return if (r < 0) r + 360.0 else r }

    /** The shortest turn between two headings, in degrees (0 to 180). */
    fun gap(a: Double, b: Double): Double { val d = abs(norm(a) - norm(b)); return if (d > 180) 360 - d else d }

    /** The wide cone when the phone says its compass is unsure (more than 30° either way, or not known). */
    fun wide(accuracyDeg: Double): Boolean = accuracyDeg < 0 || accuracyDeg > 30
}

/** When to offer "Search this area" after the map has been moved away from the results. */
object SearchArea {
    /**
     * True when the view [now] is far enough from [then] (each a centre and a span in metres) that
     * the results may no longer be the ones wanted: the centre moved more than half the view's
     * width, or the view is over 2.5 times wider or narrower.
     */
    fun moved(then: Pair<LatLng, Double?>, now: Pair<LatLng, Double?>): Boolean {
        val span = then.second ?: now.second ?: 5_000.0
        if (then.first.distanceTo(now.first) > span * 0.5) return true
        val a = then.second ?: return false
        val b = now.second ?: return false
        return b / a > 2.5 || a / b > 2.5
    }
}
