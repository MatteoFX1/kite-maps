package app.kite

import app.kite.core.RoadCamera
import app.kite.core.WazeAlert
import kotlin.math.max
import kotlin.math.min

/**
 * The road painted up to a camera or a police report, and the screen's edge glowing in the same
 * colour (Matteo, 2026-12-14): yellow for speed, red light and average cameras, blue for police
 * and speed traps, red once you're too fast. The glow grows and beats quicker as you get closer,
 * then fades after you pass, in Kite's teal when you went past under the limit.
 * Crashes, hazards and everything else keep only their usual card.
 */
object AlertGlow {
    const val YELLOW = 0xFFC400
    const val RED = 0xFF2D2D
    const val BLUE = 0x2F7BFF
    const val TEAL = 0x6AD2C0

    /** How long the glow takes to fade once the camera or report is behind you, in seconds. */
    const val FADE_SECONDS = 1.6

    /**
     * What to show right now. [rgb] is the colour, [near] how close it is (0 when the warning starts,
     * 1 at the camera), [alpha] how strong (it fades out after passing), [period] seconds per beat.
     * [endAlong] is where the painted road ends (metres along the route), [ringAlong] where the
     * ripple sits; both null when the road isn't painted.
     */
    data class Look(val rgb: Int, val near: Float, val alpha: Float, val period: Float, val endAlong: Double?, val ringAlong: Double?, val red: Boolean)

    /** The camera or report just passed, for the fade after it. */
    data class Passed(val atMs: Long, val rgb: Int)

    private fun smooth(x: Double): Float { val k = x.coerceIn(0.0, 1.0); return (k * k * (3 - 2 * k)).toFloat() }

    /** Whether you're over a camera's limit: the same test as the camera card's "Slow down". */
    fun overCamera(cam: CameraAlert, speedMps: Double): Boolean =
        cam.kind == RoadCamera.Kind.SPEED && cam.limitKmh?.let { speedMps * 3.6 > it + 3 } == true

    fun look(nav: Navigator, nowMs: Long = elapsedRealtime()): Look? {
        // Nothing once you're there (or the last few metres), even if a warning was still up.
        if (nav.arrived || (nav.progress?.remainingMeters ?: 1e9) < 30) return null
        val along = nav.progress?.alongMeters ?: return null
        val cam = nav.cameraAhead?.takeIf { it.kind == RoadCamera.Kind.SPEED || it.kind == RoadCamera.Kind.RED_LIGHT }
        val police = nav.wazeAhead?.takeIf { it.alert.kind == WazeAlert.Kind.POLICE }
        val camOver = cam != null && overCamera(cam, nav.speedMps)
        // The nearer one wins, like the cards; a camera you're too fast for always wins.
        val useCam = cam != null && (police == null || camOver || cam.meters <= police.meters)
        if (cam != null && useCam) {
            val e = smooth(1 - cam.meters / max(cam.startMeters, 1.0))
            return Look(if (camOver) RED else YELLOW, e, 0.45f + 0.55f * e, if (camOver) 0.6f else 1.8f - 1.0f * e,
                along + cam.meters, along + cam.meters, camOver)
        }
        if (police != null) {
            val e = smooth(1 - police.meters / max(police.startMeters, 1.0))
            return Look(BLUE, e, 0.45f + 0.55f * e, 1.8f - 1.0f * e, along + police.meters, along + police.meters, false)
        }
        nav.averageCheck?.let { a ->
            val over = a.limitKmh?.let { a.averageKmh > it + 2 } == true
            return Look(if (over) RED else YELLOW, 0.25f, 0.8f, if (over) 0.6f else 2.0f, along + max(a.metersLeft, 0.0), null, over)
        }
        // Just passed: fade away, teal when it went by under the limit.
        nav.glowPassed?.let { p ->
            val t = (nowMs - p.atMs) / 1000.0
            if (t in 0.0..FADE_SECONDS) {
                val f = 1 - smooth(t / FADE_SECONDS)
                return Look(p.rgb, f, f, 1.2f, null, null, p.rgb == RED)
            }
        }
        return null
    }

    /** The glow's thickness in dp for how close the warning is. */
    fun width(near: Float): Float = 4f + 9f * min(max(near, 0f), 1f)
}
