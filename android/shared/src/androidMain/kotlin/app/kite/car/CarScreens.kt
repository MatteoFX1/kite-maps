package app.kite.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.compose.runtime.snapshotFlow
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.kite.AppModel
import app.kite.AppSettings
import app.kite.Fmt
import app.kite.TurnArrow
import app.kite.core.ManeuverType
import app.kite.core.Place
import app.kite.core.PlaceSearch
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import kotlin.math.max
import kotlin.math.roundToInt

/** Distances the way Kite words them on the phone (yards and miles in Britain), as the car wants them. */
internal object CarDistance {
    fun of(meters: Double): Distance {
        val m = max(meters, 0.0)
        if (Fmt.metric) {
            return when {
                m < 950 -> Distance.create(((m / 10).roundToInt() * 10).toDouble(), Distance.UNIT_METERS)
                m < 9_950 -> Distance.create(m / 1000, Distance.UNIT_KILOMETERS_P1)
                else -> Distance.create(m / 1000, Distance.UNIT_KILOMETERS)
            }
        }
        if (Fmt.yards) {
            val yd = m * 1.09361
            if (yd < 500) return Distance.create(max((yd / 10).roundToInt() * 10, 10).toDouble(), Distance.UNIT_YARDS)
        } else {
            val ft = m * 3.28084
            if (ft < 1000) return Distance.create(max((ft / 50).roundToInt() * 50, 50).toDouble(), Distance.UNIT_FEET)
        }
        val mi = m / 1609.344
        return if (mi < 9.95) Distance.create(mi, Distance.UNIT_MILES_P1) else Distance.create(mi, Distance.UNIT_MILES)
    }

    /** Changes only when the words on screen would, so the car isn't asked to redraw for nothing. */
    fun key(meters: Double): String = Fmt.distance(max(meters, 0.0))
}

internal object CarTurn {
    /** The car's own name for each of Kite's turns. Roundabouts go clockwise where you drive on the left. */
    fun maneuver(m: app.kite.core.Maneuver, leftTraffic: Boolean): Maneuver {
        val type = when (m.type) {
            ManeuverType.DEPART -> Maneuver.TYPE_DEPART
            ManeuverType.ARRIVE -> Maneuver.TYPE_DESTINATION
            ManeuverType.STRAIGHT -> Maneuver.TYPE_STRAIGHT
            ManeuverType.TURN_LEFT -> Maneuver.TYPE_TURN_NORMAL_LEFT
            ManeuverType.TURN_RIGHT -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            ManeuverType.SLIGHT_LEFT -> Maneuver.TYPE_TURN_SLIGHT_LEFT
            ManeuverType.SLIGHT_RIGHT -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
            ManeuverType.SHARP_LEFT -> Maneuver.TYPE_TURN_SHARP_LEFT
            ManeuverType.SHARP_RIGHT -> Maneuver.TYPE_TURN_SHARP_RIGHT
            ManeuverType.UTURN -> if (leftTraffic) Maneuver.TYPE_U_TURN_RIGHT else Maneuver.TYPE_U_TURN_LEFT
            ManeuverType.MERGE -> Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED
            ManeuverType.RAMP_LEFT -> Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT
            ManeuverType.RAMP_RIGHT -> Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT
            ManeuverType.FORK_LEFT -> Maneuver.TYPE_FORK_LEFT
            ManeuverType.FORK_RIGHT -> Maneuver.TYPE_FORK_RIGHT
            ManeuverType.KEEP_LEFT -> Maneuver.TYPE_KEEP_LEFT
            ManeuverType.KEEP_RIGHT -> Maneuver.TYPE_KEEP_RIGHT
            ManeuverType.ROUNDABOUT -> when {
                m.exit != null && m.exit!! in 1..19 -> if (leftTraffic) Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW else Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW
                else -> if (leftTraffic) Maneuver.TYPE_ROUNDABOUT_ENTER_CW else Maneuver.TYPE_ROUNDABOUT_ENTER_CCW
            }
            ManeuverType.UNKNOWN -> Maneuver.TYPE_UNKNOWN
        }
        val b = Maneuver.Builder(type)
        if (type == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW || type == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW) b.setRoundaboutExitNumber(m.exit!!)
        // The same arrow Kite draws in its own notification.
        runCatching { b.setIcon(CarIcon.Builder(IconCompat.createWithBitmap(TurnArrow.bitmap(m.type, 128))).build()) }
        return b.build()
    }
}

/**
 * The screen the car shows over the map. Driving: the next turn, how far, and when you get there,
 * with End. Not driving: one button, "Where to?".
 */
class CarHomeScreen(context: CarContext, private val model: AppModel) : Screen(context) {
    private val scope = MainScope()
    private var guiding = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                runCatching {
                    carContext.getCarService(NavigationManager::class.java).setNavigationManagerCallback(object : NavigationManagerCallback {
                        override fun onStopNavigation() { model.endNavigation() }
                        override fun onAutoDriveEnabled() {}
                    })
                }
                scope.launch { snapshotFlow { key() }.collect { tellCar(); invalidate() } }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                if (guiding) runCatching { carContext.getCarService(NavigationManager::class.java).navigationEnded() }
                runCatching { carContext.getCarService(NavigationManager::class.java).clearNavigationManagerCallback() }
                scope.cancel()
            }
        })
    }

    /** Everything the car's card shows, as text: when it changes, the card is drawn again. */
    private fun key(): String {
        val n = model.nav ?: return "idle|${model.directions != null}"
        val p = n.progress
        return listOf(n.arrived, n.rerouting, p?.nextIndex, p?.let { CarDistance.key(it.distanceToNext) }, p?.let { (it.remainingSeconds / 60).roundToInt() },
            p?.let { CarDistance.key(it.remainingMeters) }, n.route.id).joinToString("|")
    }

    /** The car is told when guidance starts and stops (it quietens other apps' directions, and can stop ours). */
    private fun tellCar() {
        val on = model.nav?.let { !it.arrived } ?: false
        if (on == guiding) return
        guiding = on
        runCatching {
            val nm = carContext.getCarService(NavigationManager::class.java)
            if (on) nm.navigationStarted() else nm.navigationEnded()
        }
    }

    private fun button(title: String, onClick: () -> Unit) = Action.Builder().setTitle(app.kite.core.tr(title)).setOnClickListener(onClick).build()

    override fun onGetTemplate(): Template {
        val t = NavigationTemplate.Builder()
        val n = model.nav
        when {
            n != null && n.arrived -> {
                t.setNavigationInfo(MessageInfo.Builder(app.kite.core.tr("You have arrived")).setText(n.destination.name).build())
                t.setActionStrip(ActionStrip.Builder().addAction(button("Done") { model.endNavigation() }).build())
            }
            n != null -> {
                val p = n.progress
                val next = p?.nextIndex?.let { n.route.maneuvers.getOrNull(it) }
                if (p != null && next != null && !n.rerouting) {
                    val step = Step.Builder(app.kite.core.tr(app.kite.core.SpokenText.forScreen(next.instruction))).setManeuver(CarTurn.maneuver(next, app.kite.core.Geo.drivesOnLeft(next.location)))
                    next.road?.takeIf { it.isNotBlank() }?.let { step.setRoad(it) }
                    t.setNavigationInfo(RoutingInfo.Builder().setCurrentStep(step.build(), CarDistance.of(p.distanceToNext)).build())
                } else {
                    t.setNavigationInfo(RoutingInfo.Builder().setLoading(true).build())
                }
                if (p != null) {
                    val seconds = p.remainingSeconds.toLong().coerceAtLeast(0)
                    t.setDestinationTravelEstimate(TravelEstimate.Builder(CarDistance.of(p.remainingMeters),
                        DateTimeWithZone.create(ZonedDateTime.now().plusSeconds(seconds))).setRemainingTimeSeconds(seconds).build())
                }
                t.setActionStrip(ActionStrip.Builder().addAction(button("End trip") { model.endNavigation() }).build())
            }
            model.directions != null -> {
                // A place was picked: the route is being worked out and the trip starts by itself.
                t.setNavigationInfo(RoutingInfo.Builder().setLoading(true).build())
                t.setActionStrip(ActionStrip.Builder().addAction(button("Cancel") { model.autoStart = false; model.closeDirections() }).build())
            }
            else -> t.setActionStrip(ActionStrip.Builder().addAction(button("Where to?") { screenManager.push(CarPlacesScreen(carContext, model)) }).build())
        }
        return t.build()
    }
}

private fun placeRow(p: Place, title: String = p.name, onClick: () -> Unit): Row {
    val row = Row.Builder().setTitle(title.ifBlank { app.kite.core.tr("Place") }).setOnClickListener(onClick)
    (if (title == p.name) p.address else p.name)?.takeIf { it.isNotBlank() }?.let { row.addText(it) }
    return row.build()
}

/** "Where to?": Home, Work, then saved and recent places. One press starts the drive. */
class CarPlacesScreen(context: CarContext, private val model: AppModel) : Screen(context) {
    override fun onGetTemplate(): Template {
        val s = AppSettings
        val list = ItemList.Builder()
        var n = 0
        fun add(p: Place, title: String = p.name) {
            if (n >= 6) return
            n++
            list.addItem(placeRow(p, title) { model.driveTo(p); screenManager.popToRoot() })
        }
        s.home?.let { add(it, app.kite.core.tr("Home")) }
        s.work?.let { add(it, app.kite.core.tr("Work")) }
        val seen = HashSet<String>()
        (s.saved + s.recentPlaces).forEach { if (seen.add(it.id)) add(it) }
        if (n == 0) list.setNoItemsMessage(app.kite.core.tr("No saved places yet. Save Home, Work or a place in Kite on the phone, or use Search."))
        @Suppress("DEPRECATION")
        return ListTemplate.Builder().setSingleList(list.build()).setTitle(app.kite.core.tr("Where to?")).setHeaderAction(Action.BACK)
            .setActionStrip(ActionStrip.Builder().addAction(Action.Builder().setTitle(app.kite.core.tr("Search")).setOnClickListener { screenManager.push(CarSearchScreen(carContext, model)) }.build()).build())
            .build()
    }
}

/** Search by typing (or the car's own voice typing) on the car's screen. */
class CarSearchScreen(context: CarContext, private val model: AppModel) : Screen(context) {
    private val scope = MainScope()
    private var job: Job? = null
    private var results: List<Place> = emptyList()
    private var loading = false
    private var asked = ""

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { scope.cancel() }
        })
    }

    private fun search(text: String, wait: Long) {
        val q = text.trim()
        job?.cancel()
        if (q.length < 2) { results = emptyList(); loading = false; asked = q; invalidate(); return }
        job = scope.launch {
            delay(wait)
            loading = true; asked = q; invalidate()
            val center = model.userLatLng ?: model.viewport.first
            val found = runCatching { PlaceSearch.search(q, center, null, !AppSettings.noGoogle).places }.getOrDefault(emptyList())
            results = found.take(6).map { p -> p.copy(distanceMeters = model.userLatLng?.distanceTo(p.location)) }
            loading = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val t = SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) = search(searchText, 700)
            override fun onSearchSubmitted(searchText: String) = search(searchText, 0)
        }).setHeaderAction(Action.BACK).setShowKeyboardByDefault(true).setSearchHint(app.kite.core.tr("Search for a place"))
        if (loading) t.setLoading(true) else {
            val list = ItemList.Builder()
            results.forEach { p ->
                val row = Row.Builder().setTitle(p.name.ifBlank { app.kite.core.tr("Place") }).setOnClickListener { model.driveTo(p); screenManager.popToRoot() }
                listOfNotNull(p.distanceMeters?.let { Fmt.distance(it) }, p.address).joinToString(" · ").takeIf { it.isNotBlank() }?.let { row.addText(it) }
                list.addItem(row.build())
            }
            if (results.isEmpty()) list.setNoItemsMessage(if (asked.length < 2) app.kite.core.tr("Type a place or an address") else app.kite.core.tr("Nothing found for \"%s\"", asked))
            t.setItemList(list.build())
        }
        return t.build()
    }
}
