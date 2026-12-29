package app.kite

import app.kite.core.*
import app.kite.ui.Banner

/** What the lock screen shows during a drive: the next turn and when you'll arrive. */
data class TurnState(
    /** Android's notification title and text. */
    val title: String,
    val text: String,
    /** The iPhone lock screen's: an SF Symbol name ("arrow.turn.up.left"), "300 yds", "Turn left"... */
    val symbol: String,
    val distance: String,
    val instruction: String,
    val road: String?,
    val arrival: String,
    val arrived: Boolean,
    /** The next turn's kind, for the arrow on Android's bigger notification. */
    val type: ManeuverType = ManeuverType.STRAIGHT,
)

/**
 * A drive keeps going with the screen off and shows the next turn on the lock screen: Android's
 * "Driving with Kite" notification, the iPhone's Live Activity. Both are filled from the same [TurnState].
 * With notifications turned off in Settings a drive starts [quiet]: nothing on the iPhone's lock
 * screen, and on Android only the one small silent line it insists on while an app uses GPS in the
 * background.
 */
expect object DriveSession {
    fun start(destination: String, quiet: Boolean = false)
    /** Where the trip ends changed on the way (the stops put in another order): the lock screen says the new place. */
    fun rename(destination: String)
    fun show(state: TurnState)
    fun stop()
}

object TurnStates {
    fun of(n: Navigator): TurnState {
        val p = n.progress
        val m = n.nextManeuver
        val left = p?.remainingSeconds ?: n.route.durationSeconds
        val title: String
        val text: String
        if (n.arrived) {
            title = tr("You have arrived"); text = n.destination.name
        } else {
            title = if (m == null || p == null) tr("To %s", n.destination.name) else "${Fmt.distance(p.distanceToNext)} · ${tr(SpokenText.forScreen(m.instruction))}"
            text = if (p == null) tr("Tap to go back to the map") else tr("Arrive %s · %s to go", Fmt.arrival(p.remainingSeconds), Fmt.distance(p.remainingMeters))
        }
        return TurnState(title, text,
            symbol = m?.let { symbol(it.type) } ?: "arrow.up",
            // Ready-made words for the lock screen, in Kite's language (the widget has no translations of its own).
            distance = if (n.arrived) tr("Here") else p?.let { Fmt.distance(it.distanceToNext) } ?: "",
            instruction = app.kite.core.I18n.places(tr(if (n.arrived) "You've arrived" else Banner.headline(m))),
            road = if (n.arrived) null else m?.road,
            arrival = tr("Arrive %s", Fmt.arrival(left)),
            arrived = n.arrived,
            type = if (n.arrived) ManeuverType.ARRIVE else m?.type ?: ManeuverType.STRAIGHT)
    }

    /** The iPhone's arrow for a turn (an SF Symbol name). */
    fun symbol(t: ManeuverType): String = when (t) {
        ManeuverType.DEPART, ManeuverType.STRAIGHT, ManeuverType.UNKNOWN -> "arrow.up"
        ManeuverType.ARRIVE -> "mappin.circle.fill"
        ManeuverType.TURN_LEFT -> "arrow.turn.up.left"
        ManeuverType.TURN_RIGHT -> "arrow.turn.up.right"
        ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.RAMP_LEFT, ManeuverType.FORK_LEFT -> "arrow.up.left"
        ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.RAMP_RIGHT, ManeuverType.FORK_RIGHT -> "arrow.up.right"
        ManeuverType.SHARP_LEFT -> "arrow.down.left"
        ManeuverType.SHARP_RIGHT -> "arrow.down.right"
        ManeuverType.UTURN -> "arrow.uturn.down"
        ManeuverType.MERGE -> "arrow.triangle.merge"
        ManeuverType.ROUNDABOUT -> "arrow.triangle.2.circlepath"
    }
}
