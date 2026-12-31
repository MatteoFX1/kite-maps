package app.kite

import app.kite.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.kite.map.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp

/**
 * Screenshot runs only (the build starts Kite with an extra "demo" saying which screen): puts
 * the app in a known state so the build's emulator can take a picture of each screen.
 */
object DemoScript {
    var step: String? = null; private set
    /** The map drawer, for the made-up Waze reports. */
    var kite: KiteMap? = null
    val active get() = step != null

    /** How long a test run holds the map's style back, to start things before the map is up. */
    var slowMapMs = 0L
    /** "+slowload": the style is built at once, but the map engine is held back from loading it (as when it opens a big offline store). */
    var slowLoadMs = 0L
    var mapNoCameras = false

    fun start(model: AppModel, full: String) {
        // "settings@fr": the step in French (any of Kite's languages), as if the phone were set to it.
        // "map+offline": the step with no signal (requests fail at once and Kite shows itself offline).
        // "long:berlin+gap": the signal drops 90 s in and comes back 2 minutes later (a tunnel or a dead spot).
        val whole = full.substringBefore('@')
        // "+dark" / "+light" can follow any of the others ("map+offline+dark").
        val theme = when { whole.endsWith("+dark") -> ThemeMode.DARK; whole.endsWith("+light") -> ThemeMode.LIGHT; else -> null }
        val base = whole.removeSuffix("+dark").removeSuffix("+light")
        val offline = base.endsWith("+offline")
        val gap = base.endsWith("+gap")
        if (base.endsWith("+slowmap")) slowMapMs = 8_000
        if (base.endsWith("+slowload")) slowLoadMs = 8_000
        // "+mapnocams": the map's own camera fetch for the screen gives nothing (as when the servers are
        // busy), so any camera on the map came from the trip's own list.
        if (base.endsWith("+mapnocams")) mapNoCameras = true
        // "reviews+faketr": a stand-in translator that marks each review "[es] …", to see the translated look and
        // "Show original" where the phone's own translator can't run (the iPhone simulator has none).
        if (base.endsWith("+faketr")) PhoneTranslate.bridge = object : TranslateBridge {
            override fun translate(texts: List<String>, target: String, done: (List<String>) -> Unit) = done(texts.map { "[$target] $it" })
        }
        // "browse+dark": Kite's dark look (the README pictures), Waze off.
        theme?.let { AppSettings.theme = it; AppSettings.waze = false }
        // "+voice": the voice list's last voice is picked once Kite's speech is ready (it says the sample,
        // silently, so the log shows which voice it's in); without it every run starts on Automatic.
        val pickVoice = base.endsWith("+voice")
        // "+voicegone": a picked voice that isn't on this phone (removed, or from another phone's backup).
        val goneVoice = base.endsWith("+voicegone")
        val s = base.removeSuffix("+voicegone").removeSuffix("+voice").removeSuffix("+offline").removeSuffix("+gap").removeSuffix("+faketr").removeSuffix("+slowmap").removeSuffix("+slowload").removeSuffix("+mapnocams")
        app.kite.core.Http.demoOffline = offline
        if (offline) Connectivity.online = false
        if (gap) model.scope.launch {
            delay(90_000); app.kite.core.Http.demoOffline = true; Connectivity.online = false; klog("KiteTrace", "demo: signal gone")
            delay(120_000); app.kite.core.Http.demoOffline = false; Connectivity.online = true; klog("KiteTrace", "demo: signal back")
        }
        full.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { I18n.lang = it }
        step = s
        Voice.silent = true
        // A drive left over from the last screenshot run isn't one to offer again.
        val keptTrip = AppSettings.trip
        model.dismissResume()
        if (s == "carryon") AppSettings.trip = keptTrip
        val st = AppSettings
        // Past the first-launch pages, unless that's what's being checked.
        if (s != "welcome" && s != "wazeintro") { st.welcomed = true; st.wazeAsked = true }
        // Settings stay between runs: only the trains step has its layers on.
        if (s != "rail") { st.terrain = false; st.transitLines = false }
        // The map button's choice and the zoom setting are kept too: start each shot from the usual view.
        st.driveLook = MapLook.TILTED
        st.mapZoom = if (s == "closer") MapZoom.CLOSER else if (s == "wider") MapZoom.WIDER else MapZoom.NORMAL
        AppSettings.voiceId = ""; AppSettings.voiceName = ""
        if (goneVoice) {
            AppSettings.voiceId = "com.example.voice.gone"; AppSettings.voiceName = "${app.kite.core.I18n.lang}|Gone Voice"
            model.scope.launch { delay(8_000); klog("KiteVoice", "picked voice on this phone: ${Voice.installed(AppSettings.voiceId)}") }
        }
        if (pickVoice) model.scope.launch {
            delay(3_000)
            Voice.voices { list ->
                klog("KiteVoice", "voices: " + (list?.joinToString { "${it.name} (${it.accent}, ${it.id})" } ?: "none (speech app didn't start)"))
                list?.lastOrNull()?.let { Voice.pick(it.id, it.label); klog("KiteVoice", "picked: ${it.id}") }
            }
        }
        model.scope.launch { run(model, s) }
    }

    private fun center(model: AppModel, lat: Double, lng: Double, zoom: Double, bearing: Double = 0.0) {
        kite?.keepCamera()
        model.map?.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder()
            .target(LatLng(lat, lng)).zoom(zoom).bearing(bearing).build()))
    }

    private val home get() = Place("demo-home", "Home", LatLng(51.4600, -0.9750), "demo", address = "Home")
    private val pub get() = Place("demo-pub", "The Old Bell Traditional Pub, Restaurant and Rooms by the River", LatLng(51.4545, -0.9690), "demo",
        address = "123 Long Address Road, Somewhere Quite Far Away, Reading")

    /** Moves the car along the drive's current route (a new one after a reroute) at town speed. */
    private suspend fun drive(model: AppModel, leaveAt: Double?, speed0: Double = 14.0, maxSeconds: Int = 900, realistic: Boolean = false) {
        var pos = LocationService.last?.coord ?: return
        LocationService.simulating = true
        var off = 0
        var offBearing = 0.0
        var speed = if (realistic) 3.0 else speed0
        for (t in 0 until maxSeconds) {
            val nav = model.nav ?: break
            if (nav.arrived) break
            val line = nav.route.polyline
            if (line.size < 2) break
            val cum = Geo.cumulative(line)
            val total = cum.last()
            val along = Geo.project(pos, line, cum).along
            if (realistic) {
                // Speed up at about 2 m/s² and slow down as the road asks.
                val want = targetSpeed(nav, along, speed0)
                speed = if (want > speed) kotlin.math.min(want, speed + 2.0) else kotlin.math.max(want, speed - 3.0)
            }
            if (leaveAt != null && off == 0 && along / total > leaveAt) {
                off = 1
                val ahead = Geo.point(line, kotlin.math.min(along + 30, total), cum)
                offBearing = (Geo.bearing(pos, ahead) + 90) % 360
            }
            val next = if (off in 1..20) {
                off++
                val r = toRadians(offBearing)
                LatLng(pos.lat + speed * kotlin.math.cos(r) / 110_540, pos.lng + speed * kotlin.math.sin(r) / (111_320 * kotlin.math.cos(toRadians(pos.lat))))
            } else Geo.point(line, kotlin.math.min(along + speed, total), cum)
            val course = Geo.bearing(pos, next)
            pos = next
            LocationService.inject(Fix(pos.lat, pos.lng, 5.0, speed, course, 0.0, nowMillis()))
            delay(1000)
        }
        klog("KiteTrace", "test drive over: ${if (model.nav == null) "arrived" else "still driving"}")
    }

    /**
     * Long test drives for a bug hunt ("-demo long:m3"): the car starts at a real spot and drives the
     * whole route in real time, at the road's speed limit, slowing for turns and roundabouts, with
     * everything Kite shows and would say written to the log ("KiteTrace").
     * Flags after the name: ":off" leaves the route halfway (rerouting), ":km" kilometres, ":waze" road
     * alerts on, ":dark" dark theme, ":sat" satellite map, ":flat" the same speed the whole way,
     * ":fast" about 15% over the limit (to see the camera warnings turn red).
     */
    /** [heading]: start already moving that way (degrees), so a motorway start isn't matched to the other side. */
    private class TestDrive(val start: LatLng, val to: Place, val mode: TravelMode = TravelMode.DRIVE, val heading: Double? = null)

    private val longDrives = mapOf(
        // Southampton (St Denys) to Heathrow: town, M27/M3/M25 junctions, motorway merges.
        "m3" to TestDrive(LatLng(50.9228, -1.3851), Place("demo-lhr", "Heathrow Terminal 5", LatLng(51.4723, -0.4900), "demo")),
        // Southampton city centre to the General Hospital: roundabouts, traffic lights, close turns.
        "town" to TestDrive(LatLng(50.9049, -1.4043), Place("demo-sgh", "Southampton General Hospital", LatLng(50.9330, -1.4339), "demo")),
        // Southampton to Portsmouth on the M27, ending in Portsmouth's one-way streets.
        "m27" to TestDrive(LatLng(50.9097, -1.4044), Place("demo-pompey", "Portsmouth Harbour", LatLng(50.7967, -1.1078), "demo")),
        // Cardiff to Swansea on the M4 (Wales).
        "wales" to TestDrive(LatLng(51.4816, -3.1791), Place("demo-swansea", "Swansea", LatLng(51.6214, -3.9436), "demo")),
        // Edinburgh to Glasgow on the M8 (Scotland).
        "scotland" to TestDrive(LatLng(55.9533, -3.1883), Place("demo-glasgow", "Glasgow Central", LatLng(55.8591, -4.2581), "demo")),
        // Eastleigh's roundabouts (0.9.2): the 1st exit onto Stoneham Lane that was drawn as straight on,
        // then Mitchell Way and Wide Lane, for checking each roundabout's picture and lanes.
        "eastleigh" to TestDrive(LatLng(50.9640, -1.3700), Place("demo-eastleigh", "Southampton Airport Parkway", LatLng(50.9507, -1.3634), "demo")),
        // Hedge End and Windhover (0.9.2): roundabouts mapped in many pieces, a side road just past the give-way.
        "hedgeend" to TestDrive(LatLng(50.9100, -1.2950), Place("demo-hedgeend", "Hamble Lane", LatLng(50.8900, -1.3300), "demo")),
        // Reading to Oxford on A roads: country roundabouts, villages, speed limit changes.
        "aroads" to TestDrive(LatLng(51.4543, -0.9731), Place("demo-oxford", "Oxford", LatLng(51.7520, -1.2577), "demo")),
        // Heathrow into central London: the A4, many lanes, ULEZ and the congestion charge zone.
        "london" to TestDrive(LatLng(51.4700, -0.4543), Place("demo-tower", "Tower Bridge", LatLng(51.5055, -0.0754), "demo")),
        // Birmingham: the M6 at Spaghetti Junction into the city centre.
        "brum" to TestDrive(LatLng(52.5307, -1.8247), Place("demo-bullring", "Bullring", LatLng(52.4774, -1.8936), "demo")),
        // Bristol: the M32 into town, then over to Clifton.
        "bristol" to TestDrive(LatLng(51.4935, -2.5611), Place("demo-clifton", "Clifton Suspension Bridge", LatLng(51.4549, -2.6278), "demo")),
        // Manchester: the M60 ring road to Old Trafford.
        "manchester" to TestDrive(LatLng(53.4604, -2.1594), Place("demo-oldtrafford", "Old Trafford", LatLng(53.4631, -2.2913), "demo")),
        // On foot across Southampton: Central station to the Bargate.
        "walk" to TestDrive(LatLng(50.9077, -1.4134), Place("demo-bargate", "Bargate", LatLng(50.9030, -1.4043), "demo"), TravelMode.WALK),
        // By bike: Southampton Common to Woolston over the Itchen Bridge.
        "bike" to TestDrive(LatLng(50.9300, -1.4100), Place("demo-woolston", "Woolston", LatLng(50.8990, -1.3780), "demo"), TravelMode.BIKE),
        // Abroad (0.9.0): a drive across each big city, from the edge into the middle.
        "paris" to TestDrive(LatLng(48.8205, 2.3601), Place("demo-louvre", "Musée du Louvre", LatLng(48.8606, 2.3376), "demo")),
        "berlin" to TestDrive(LatLng(52.5096, 13.2760), Place("demo-alex", "Alexanderplatz", LatLng(52.5219, 13.4132), "demo")),
        "madrid" to TestDrive(LatLng(40.4722, -3.5786), Place("demo-sol", "Puerta del Sol", LatLng(40.4169, -3.7035), "demo")),
        "rome" to TestDrive(LatLng(41.8007, 12.2462), Place("demo-colosseo", "Colosseo", LatLng(41.8902, 12.4922), "demo")),
        "vienna" to TestDrive(LatLng(48.1206, 16.5623), Place("demo-stephansdom", "Stephansdom", LatLng(48.2085, 16.3721), "demo")),
        // Through the Tauern tunnel on the A10: the vignette and the tunnel's own toll on top.
        "tauern" to TestDrive(LatLng(47.7700, 13.0700), Place("demo-villach", "Villach", LatLng(46.6140, 13.8460), "demo")),
        "la" to TestDrive(LatLng(33.9416, -118.4085), Place("demo-griffith", "Griffith Observatory", LatLng(34.1184, -118.3004), "demo")),
        // Out of Madrid on the A-6, past Spain's official camera at km 16.7.
        "madrida6" to TestDrive(LatLng(40.4351, -3.7190), Place("demo-lasrozas", "Las Rozas", LatLng(40.4930, -3.8740), "demo")),
        "barcelona" to TestDrive(LatLng(41.2974, 2.0833), Place("demo-sagrada", "Sagrada Família", LatLng(41.4036, 2.1744), "demo")),
        "lisbon" to TestDrive(LatLng(38.7742, -9.1342), Place("demo-belem", "Torre de Belém", LatLng(38.6916, -9.2160), "demo")),
        "zurich" to TestDrive(LatLng(47.4502, 8.5618), Place("demo-zhbf", "Zürich HB", LatLng(47.3779, 8.5403), "demo")),
        "nyc" to TestDrive(LatLng(40.6413, -73.7781), Place("demo-timessq", "Times Square", LatLng(40.7580, -73.9855), "demo")),
        // Across borders: Munich to Venice (Austria's vignette, Italy's tolls), and London to Rome.
        "munichvenice" to TestDrive(LatLng(48.1374, 11.5755), Place("demo-venice", "Venezia Piazzale Roma", LatLng(45.4381, 12.3185), "demo")),
        // Clean air and ZTL zones on the route sheet (start outside, end inside), and a no-limit Autobahn.
        "versailles" to TestDrive(LatLng(48.8049, 2.1204), Place("demo-louvre", "Musée du Louvre", LatLng(48.8606, 2.3376), "demo")),
        "monza" to TestDrive(LatLng(45.5845, 9.2744), Place("demo-duomo", "Duomo di Milano", LatLng(45.4642, 9.1900), "demo")),
        "potsdam" to TestDrive(LatLng(52.3906, 13.0645), Place("demo-alex", "Alexanderplatz", LatLng(52.5219, 13.4132), "demo")),
        "munichnuremberg" to TestDrive(LatLng(48.1374, 11.5755), Place("demo-nbghbf", "Nürnberg Hbf", LatLng(49.4456, 11.0827), "demo")),
        // Starts on the A9 north of Munich, on a stretch mapped maxspeed=none.
        "a9" to TestDrive(LatLng(48.38300, 11.59718), Place("demo-ingolstadtnord", "Ingolstadt-Nord", LatLng(48.8044, 11.4295), "demo"), heading = 0.0),
        // On the SS12 just south of the Brenner Pass, on to Venice avoiding tolls (the open router's A22 runs close by).
        "brenner" to TestDrive(LatLng(46.99987, 11.50311), Place("demo-venice", "Venezia Piazzale Roma", LatLng(45.4381, 12.3185), "demo"), heading = 210.0),
        "londonrome" to TestDrive(LatLng(51.5072, -0.1276), Place("demo-rome", "Roma Termini", LatLng(41.9010, 12.5016), "demo")),
        // Border checks (overnight break-it run): a town drive inside Konstanz (Germany, on the Swiss border),
        // a short drive across Vienna on town streets (no vignette needed), Strasbourg over the Rhine to
        // Kehl, and Dover to Calais (the ferry or the tunnel).
        "konstanz" to TestDrive(LatLng(47.6589, 9.1773), Place("demo-konstanznord", "Konstanz Petershausen", LatLng(47.6740, 9.1790), "demo")),
        "viennatown" to TestDrive(LatLng(48.1966, 16.3378), Place("demo-stephansdom", "Stephansdom", LatLng(48.2085, 16.3721), "demo")),
        "strasbourgkehl" to TestDrive(LatLng(48.5846, 7.7507), Place("demo-kehl", "Kehl Bahnhof", LatLng(48.5765, 7.8203), "demo")),
        "dovercalais" to TestDrive(LatLng(51.1279, 1.3134), Place("demo-calais", "Calais Ville", LatLng(50.9513, 1.8587), "demo")),
    )

    private suspend fun longDrive(model: AppModel, what: String) {
        val name = what.substringBefore(":")
        val flags = what.split(":").drop(1).toSet()
        val d = longDrives[name] ?: run { klog("KiteTrace", "no test drive called $name"); return }
        val st = AppSettings
        st.units = if ("km" in flags) UnitsMode.METRIC else if ("auto" in flags) UnitsMode.AUTO else UnitsMode.YARDS
        st.theme = if ("dark" in flags) ThemeMode.DARK else ThemeMode.LIGHT
        st.satellite = "sat" in flags
        st.waze = "waze" in flags
        st.avoidTolls = "notolls" in flags
        limitShare = if ("fast" in flags) 1.15 else 0.95
        LocationService.simulating = true
        LocationService.inject(Fix(d.start.lat, d.start.lng, 5.0, if (d.heading != null) 25.0 else 0.0, d.heading ?: 0.0, 0.0, nowMillis()))
        center(model, d.start.lat, d.start.lng, 15.0)
        delay(3000)
        model.select(d.to); delay(2000)
        model.openDirections(d.to)
        delay(1000)
        if (d.mode != TravelMode.DRIVE) model.setMode(d.mode)
        for (i in 0 until 60) { if (model.directions?.route != null) break; delay(1000) }
        val r = model.directions?.route
        klog("KiteTrace", "test drive $what (${d.mode}): ${r?.let { "${(it.distanceMeters / 1000).toInt()} km, ${(it.durationSeconds / 60).toInt()} min, ${it.maneuvers.size} steps" } ?: "no route: ${model.directions?.errors}"}")
        if (r == null) return
        // "card": stay on the route sheet, opened full, for a picture of its notes (zones, tolls).
        if ("card" in flags) { model.detent = SheetDetent.FULL; return }
        delay(2000)
        model.startNavigation(); delay(3000)
        val t0 = nowMillis()
        val average = r.distanceMeters / r.durationSeconds
        val flat = when (d.mode) { TravelMode.WALK -> 1.4; TravelMode.BIKE -> 5.0; TravelMode.DRIVE -> (average * 1.05).coerceIn(8.0, 31.0) }
        drive(model, if ("off" in flags) 0.5 else null, speed0 = flat, maxSeconds = 5 * 3600,
            realistic = d.mode == TravelMode.DRIVE && "flat" !in flags)
        klog("KiteTrace", "test drive $what took ${(nowMillis() - t0) / 60_000} min")
    }

    /**
     * Driving with no route along a test drive's roads: "cruisedrive:paris:km:60" finds the route as a
     * test drive does, closes the sheet, then moves the car along that line (there and back) for 60
     * minutes at about the limit, so the driving view, camera warnings and limits run without a route.
     */
    private suspend fun cruiseDrive(model: AppModel, what: String) {
        val parts = what.split(":")
        val name = parts[0]
        val minutes = parts.drop(1).firstNotNullOfOrNull { it.toIntOrNull() } ?: 60
        val d = longDrives[name] ?: run { klog("KiteTrace", "no test drive called $name"); return }
        val st = AppSettings
        st.units = if ("km" in parts) UnitsMode.METRIC else UnitsMode.AUTO
        st.waze = false
        st.autoDrive = true
        LocationService.simulating = true
        LocationService.inject(Fix(d.start.lat, d.start.lng, 5.0, 0.0, 0.0, 0.0, nowMillis()))
        center(model, d.start.lat, d.start.lng, 15.0)
        delay(3000)
        model.select(d.to); delay(2000)
        model.openDirections(d.to)
        for (i in 0 until 60) { if (model.directions?.route != null) break; delay(1000) }
        val r = model.directions?.route ?: run { klog("KiteTrace", "cruise drive $name: no route"); return }
        // Limits along the line, as navigation would load them (the route sheet doesn't).
        val limits = Valhalla.speedLimits(r.polyline)?.limits ?: emptyList()
        klog("KiteTrace", "cruise drive $name: ${(r.distanceMeters / 1000).toInt()} km, ${limits.size} limits, for $minutes min")
        model.closeDirections(); model.closePlace(); delay(1000)
        val line = r.polyline
        val cum = Geo.cumulative(line)
        val back = line.reversed(); val cumBack = Geo.cumulative(back)
        fun limitAt(m: Double, forward: Boolean): Double? {
            val at = if (forward) m else cum.last() - m
            return limits.lastOrNull { it.startMeters <= at }?.kmh
        }
        val t0 = nowMillis()
        var forward = true
        var laps = 0
        while (nowMillis() - t0 < minutes * 60_000L) {
            val l = if (forward) line else back
            val k = if (forward) cum else cumBack
            var along = 0.0
            while (along < k.last() - 10 && nowMillis() - t0 < minutes * 60_000L) {
                val speed = ((limitAt(along, forward) ?: 50.0) / 3.6 * 0.95).coerceIn(5.0, 33.0)
                val here = Geo.point(l, along, k)
                val course = Geo.bearing(here, Geo.point(l, along + 15, k))
                LocationService.inject(Fix(here.lat, here.lng, 5.0, speed, course, 0.0, nowMillis()))
                along += speed
                delay(1000)
            }
            forward = !forward; laps++
            klog("KiteTrace", "cruise drive $name: lap $laps done at ${(nowMillis() - t0) / 60_000} min, cruising ${model.cruise != null}")
        }
        klog("KiteTrace", "cruise drive $name finished after ${(nowMillis() - t0) / 60_000} min")
    }

    /** How fast a careful driver goes here: the limit (or the route's average), slower into turns and roundabouts. */
    private var limitShare = 0.95
    private fun targetSpeed(nav: Navigator, along: Double, fallback: Double): Double {
        val limit = nav.route.speedLimit(along)?.let { it / 3.6 * limitShare } ?: fallback
        val next = nav.route.maneuvers.firstOrNull { !it.silent && it.alongMeters > along }
        val toTurn = next?.let { it.alongMeters - along } ?: Double.MAX_VALUE
        val slowFor = when (next?.type) {
            ManeuverType.ROUNDABOUT -> 6.0
            ManeuverType.TURN_LEFT, ManeuverType.TURN_RIGHT, ManeuverType.SHARP_LEFT, ManeuverType.SHARP_RIGHT, ManeuverType.UTURN -> 5.0
            ManeuverType.SLIGHT_LEFT, ManeuverType.SLIGHT_RIGHT -> 10.0
            ManeuverType.RAMP_LEFT, ManeuverType.RAMP_RIGHT, ManeuverType.FORK_LEFT, ManeuverType.FORK_RIGHT -> 20.0
            else -> null
        }
        // Braking gently (about 1.5 m/s²) so the slow-down starts in good time.
        val brake = slowFor?.let { kotlin.math.sqrt(it * it + 2 * 1.5 * kotlin.math.max(0.0, toTurn - 15)) } ?: Double.MAX_VALUE
        return kotlin.math.min(limit, brake).coerceIn(3.0, 33.0)
    }

    /** Made-up Waze reports around Reading, so the badges and the heat map show even if Waze turns the build away. */
    private fun demoWaze(): List<WazeAlert> {
        val c = LatLng(51.4543, -0.9731)
        var seed = 7UL
        fun rnd(): Double { seed = seed * 6364136223846793005UL + 1442695040888963407UL; return (seed shr 11).toDouble() / (1UL shl 53).toDouble() }
        val list = mutableListOf<WazeAlert>()
        val now = nowMillis()
        for (i in 0 until 60) {
            // Most police around two hot spots, a few anywhere.
            val spot = when (i % 3) { 0 -> LatLng(51.4620, -0.9950); 1 -> LatLng(51.4480, -0.9500); else -> c }
            list += WazeAlert("demo-p$i", WazeAlert.Kind.POLICE, location = LatLng(spot.lat + (rnd() - 0.5) * 0.012, spot.lng + (rnd() - 0.5) * 0.02),
                reportedAtMillis = now - (rnd() * 7_200_000).toLong())
        }
        WazeAlert.Kind.entries.forEachIndexed { i, k ->
            if (k != WazeAlert.Kind.POLICE) list += WazeAlert("demo-k$i", k, location = LatLng(c.lat + (i - 3) * 0.004, c.lng + 0.01 * (if (i % 2 == 0) 1 else -1)))
        }
        return list
    }

    private suspend fun run(model: AppModel, step: String) {
        val st = AppSettings
        delay(6000)
        if (step.startsWith("long:")) { longDrive(model, step.removePrefix("long:")); return }
        if (step.startsWith("card:")) { longDrive(model, step.removePrefix("card:") + ":card"); return }
        if (step.startsWith("cruisedrive:")) { cruiseDrive(model, step.removePrefix("cruisedrive:")); return }
        when (step) {
            "browse", "icons" -> return
            "browse3d", "browse2d" -> {
                // Off a route: the map button follows you in 3D (one tap) or 2D (two taps).
                model.cycleBrowseLook()
                if (step == "browse2d") { delay(2000); model.cycleBrowseLook() }
                return
            }
            "mapsettings" -> { model.tab = AppTab.SETTINGS; return }
            "puckflat", "puckpitch" -> {
                // The car arrow alone on the map, to check it draws the same flat and tilted.
                val m = model.map ?: return
                val at = LatLng(51.4543, -0.9731)
                kite?.keepCamera()
                m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder()
                    .target(at).zoom(17.0).tilt(if (step == "puckpitch") 50.0 else 0.0).bearing(30.0).build()))
                val style = m.style ?: return
                (style.getSource(NavGlide.PUCK) as? GeoJsonSource)?.setGeoJson(Feature.point(at, mapOf("bearing" to 30.0)))
                return
            }
            "welcome" -> { st.welcomed = false; return }
            "wazeintro" -> { st.welcomed = true; st.noGoogle = false; st.wazeAsked = false; return }
            "layers" -> { model.showLayers = true; return }
            // 0.9.4 bug hunt checks. Layers with "Use Kite without Google" on: no Traffic tile (it did nothing).
            "huntlayers" -> { st.noGoogle = true; model.showLayers = true; return }
            // Recent searches: a category shown in the phone's language, a Smart search kept as one.
            "huntrecents" -> {
                st.recentPlaces = emptyList()
                st.recents = listOf("cheap pizza open now", "Petrol", "Cash machines", "Tesco")
                st.smartRecents = listOf("cheap pizza open now")
                return
            }
            // Swapped trip with two stops: listed in the order they're visited (Maidenhead, then Windsor).
            "huntswap" -> {
                val to = Place("demo-heathrow", "Heathrow Airport", LatLng(51.4700, -0.4543), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                delay(1500); model.addStop(Place("demo-windsor", "Windsor Castle", LatLng(51.4839, -0.6044), "demo"))
                delay(1500); model.addStop(Place("demo-maidenhead", "Maidenhead Station", LatLng(51.5187, -0.7226), "demo"))
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                model.reverseDirections()
                return
            }
            // Links read back (the log says what each became), then a place shared from Kite opened.
            "huntlinks" -> {
                val shared = Place("g:demo", "Tesco Express", LatLng(53.4808, -2.2426), "google").apply { placeId = "ChIJ2_UmUkxNekgRqmv-BDgUvtk" }
                for (t in listOf(shared.shareUrl, "geo:0,0?q=Fish%20%26%20Chips", "geo:51.5,-0.1,30", "https://maps.apple.com/?q=Mexican+Restaurant&sll=51.45,-0.97",
                        "https://www.google.com/maps/search/?api=1&query=GV4C%2BCV%20London", "51,5072 -0,1276", "https://maps.google.com/?q=loc:51.5,-0.1"))
                    klog("KiteTrace", "link: $t -> ${MapLinks.resolve(t, offline = true)}")
                model.openLink(shared.shareUrl)
                return
            }
            "resume" -> {
                // As if the app had closed halfway to Winchester: the card offering to carry on.
                model.resumeOffer = SavedTrip(Place("demo-winchester", "Winchester Cathedral", LatLng(51.0607, -1.3131), "demo"), emptyList(), 0,
                    nowMillis())
                return
            }
            "pickhome" -> { model.picking = PickKind.HOME; return }
            // Choosing an area for an offline map, over Reading.
            // Offline checks (overnight break-it run): "offlinedl" downloads a small box of central Reading,
            // "offlinerm" removes every download; both then show the Offline maps page. Kill Kite right
            // after "removed" in the log to check a removal cut short is finished next launch.
            "offlinedl", "offlinerm" -> {
                model.tab = AppTab.SETTINGS
                for (i in 0 until 30) { if (OfflineMaps.rows.isNotEmpty() || i > 8) break; delay(1000) }
                if (step == "offlinedl") {
                    val e = OfflineMaps.download("Reading centre", 51.448, -0.985, 51.462, -0.955)
                    klog("KiteTrace", "offline demo: download ${e ?: "started"}")
                } else {
                    val r = OfflineMaps.rows
                    klog("KiteTrace", "offline demo: removing ${r.size} rows (${r.map { it.area.name }.distinct()})")
                    OfflineMaps.remove(r)
                    klog("KiteTrace", "offline demo: removed")
                }
                return
            }
            "offlinepick" -> { delay(3000); center(model, 51.4543, -0.9731, 10.5); OfflineMaps.picking = true; return }
            // A wish typed into the search box: the "Ask" row shows at the top of the list.
            "smartask" -> { model.query = "quiet cafe with parking open now"; return }
            "smartbutton" -> { model.smartMode = true; return }
            // The saved drives list, with two made-up trips.
            "drives" -> {
                val now = nowMillis()
                if (DriveLog.all.isEmpty()) {
                    DriveLog.add(Drive(now - 5_400_000, now - 3_600_000, 28_400.0, "Home", 0, 3, 0, 240, true))
                    DriveLog.add(Drive(now - 90_000_000, now - 88_900_000, 9_700.0, "The Old Bell", 0, 1, 0, 95, true))
                }
                model.tab = AppTab.SAVED; model.showDrives = true; return
            }
            "settings", "wazesettings", "diagnostics", "offlinesettings", "smartsettings", "backupsettings", "credits", "voicesettings", "drivingsettings" -> { if (step == "wazesettings") st.waze = true; model.tab = AppTab.SETTINGS; return }
            "transit" -> {
                // Reading to London Paddington: trains.
                val to = Place("demo-paddington", "London Paddington", LatLng(51.5154, -0.1755), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                model.showTransit()
                return
            }
            "cameras" -> { center(model, 48.137, 11.575, 12.5); return }
            "livecams", "livecamcard" -> {
                // Central London's traffic cameras; then one opened, as if tapped.
                center(model, 51.5045, -0.1260, 13.2)
                LiveCamStore.ensureLoaded()
                if (step == "livecams") return
                repeat(40) { if (LiveCamStore.road.isEmpty()) delay(1000) }
                val here = LatLng(51.5045, -0.1260)
                LiveCamStore.road.minByOrNull { it.location.distanceTo(here) }?.let { model.liveCamRoute = emptyList(); model.liveCam = it }
                return
            }
            "livecamroute", "livecamroutecard" -> {
                // Reading along the M4 to Heathrow: the cameras on the way, before pressing Go.
                st.units = UnitsMode.YARDS
                LiveCamStore.ensureLoaded()
                val to = Place("demo-heathrow", "Heathrow Airport", LatLng(51.4700, -0.4543), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                model.detent = SheetDetent.FULL
                if (step == "livecamroute") return
                delay(25_000)
                model.directions?.route?.polyline?.let { line ->
                    val cams = LiveCams.along(LiveCamStore.road, line).map { it.cam }
                    model.liveCamRoute = cams
                    model.liveCam = cams.getOrNull(1) ?: cams.firstOrNull()
                }
                return
            }
            "rail" -> {
                // Central London with the train and tube lines and hill shading on.
                st.transitLines = true; st.terrain = true
                center(model, 51.515, -0.12, 12.6); return
            }
            "wazedemo", "wazetap" -> {
                st.waze = true; st.wazeHeatmap = true; st.wazeOnMap = true
                st.wazeKinds = WazeAlert.Kind.entries.toSet(); st.wazeMaxAge = 0
                val list = demoWaze()
                center(model, 51.4543, -0.9731, 13.6)
                delay(2000)
                kite?.showDemoWaze(list)
                if (step == "wazetap") {
                    delay(1000)
                    model.wazeInfo = list[list.size - 6].copy(subtype = "ACCIDENT_MAJOR", street = "Oxford Road", thumbsUp = 4, reliability = 9,
                        reportedAtMillis = nowMillis() - 18 * 60_000)
                }
                return
            }
            "longname", "longdir" -> {
                // A place with a very long name, its sheet and then directions to it.
                val p = pub.copy(category = "Traditional British pub and restaurant")
                model.select(p)
                if (step == "longdir") { delay(2000); model.openDirections(p) }
                return
            }
            "searchfocus" -> {
                // The search box open with home set and the police heat map on: the legend must hide.
                st.waze = true; st.wazeHeatmap = true; st.home = home; return
            }
            "routestop", "routeavoid" -> {
                // Reading to Heathrow by way of Windsor (a stop added), or with tolls and motorways avoided.
                st.avoidTolls = step == "routeavoid"; st.avoidHighways = step == "routeavoid"
                val to = Place("demo-heathrow", "Heathrow Airport", LatLng(51.4700, -0.4543), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                if (step == "routestop") { delay(4000); model.addStop(Place("demo-windsor", "Windsor Castle", LatLng(51.4839, -0.6044), "demo")) }
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                if (step == "routeavoid") { delay(15000); st.avoidTolls = false; st.avoidHighways = false }
                return
            }
            "stoporder", "stoporderbest", "stopordermove", "stoporderdrive", "stoporderoffline" -> {
                // GitHub #110: Reading to Heathrow with three stops picked out of order (Windsor, Twyford,
                // Maidenhead). As picked; put in the quickest order (Twyford, Maidenhead, Windsor); Heathrow
                // dragged to the top so Maidenhead becomes the end; or on the way, reordered from the trip sheet.
                val to = Place("demo-heathrow", "Heathrow Airport", LatLng(51.4700, -0.4543), "demo")
                val picked = listOf(Place("demo-windsor", "Windsor Castle", LatLng(51.4839, -0.6044), "demo"),
                    Place("demo-twyford", "Twyford Station", LatLng(51.4755, -0.8634), "demo"),
                    Place("demo-maidenhead", "Maidenhead Station", LatLng(51.5187, -0.7226), "demo"))
                model.select(to); delay(2000)
                model.openDirections(to)
                for (p in picked) { delay(1500); model.addStop(p) }
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                fun order() = model.directions?.let { d -> model.tripPlaces(d).joinToString(" > ") { it.name } }
                klog("KiteTrace", "demo: stop order picked ${order()}")
                when (step) {
                    "stoporderbest" -> {
                        model.bestStopOrder()
                        for (i in 0 until 30) { delay(1000); if (!model.stopOrderBusy) break }
                        klog("KiteTrace", "demo: stop order best ${order()} note ${model.stopOrderNote}")
                        for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                        // Again: it's the quickest already, so it says so and nothing moves.
                        delay(2000); model.bestStopOrder()
                        for (i in 0 until 30) { delay(1000); if (!model.stopOrderBusy) break }
                        klog("KiteTrace", "demo: stop order best again ${order()} note ${model.stopOrderNote}")
                    }
                    "stopordermove" -> {
                        model.moveStop(3, 0)
                        for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                        klog("KiteTrace", "demo: stop order moved ${order()} ends at ${model.directions?.destination?.name} route ${model.directions?.route?.distanceMeters?.toInt()} m")
                    }
                    "stoporderdrive", "stoporderoffline" -> {
                        delay(4000)
                        model.startNavigation(); delay(3000)
                        model.demoSheet = "trip"
                        run {
                            val nav = model.nav ?: return@run
                            kotlinx.coroutines.coroutineScope {
                                val car = launch { drive(model, null, maxSeconds = 90) }
                                delay(20_000)
                                val best = nav.quickestOrder()
                                klog("KiteTrace", "demo: drive order before ${(nav.stops + nav.destination).joinToString(" > ") { it.name }}, quickest ${best?.joinToString(" > ") { it.name }}")
                                if (step == "stoporderoffline") { app.kite.core.Http.demoOffline = true; Connectivity.online = false }
                                best?.let { nav.reorder(it) }
                                klog("KiteTrace", "demo: drive reordering ${nav.reordering}")
                                for (i in 0 until 40) { delay(1000); if (!nav.reordering) break }
                                klog("KiteTrace", "demo: drive order after ${(nav.stops + nav.destination).joinToString(" > ") { it.name }} failed ${nav.reorderFailed} route ${nav.route.distanceMeters.toInt()} m")
                                if (step == "stoporderoffline") { app.kite.core.Http.demoOffline = false; Connectivity.online = true }
                                car.join()
                            }
                        }
                    }
                }
                return
            }
            "messy" -> {
                // Everything mixed on one drive (0.9.3 check): stops put in order, reordered on the way, the
                // Saved tab and a folder opened mid-drive, a search, the signal lost while reordering, then
                // back. The test kills Kite after "demo: messy ready to close" and relaunches with -demo carryon.
                val to = Place("demo-heathrow", "Heathrow Airport", LatLng(51.4700, -0.4543), "demo")
                val picked = listOf(Place("demo-windsor", "Windsor Castle", LatLng(51.4839, -0.6044), "demo"),
                    Place("demo-twyford", "Twyford Station", LatLng(51.4755, -0.8634), "demo"),
                    Place("demo-maidenhead", "Maidenhead Station", LatLng(51.5187, -0.7226), "demo"))
                model.select(to); delay(2000)
                model.openDirections(to)
                for (p in picked) { delay(1500); model.addStop(p) }
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                model.bestStopOrder()
                for (i in 0 until 30) { delay(1000); if (!model.stopOrderBusy) break }
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                klog("KiteTrace", "demo: messy planned ${model.directions?.let { d -> model.tripPlaces(d).joinToString(" > ") { it.name } }} note ${model.stopOrderNote}")
                delay(2000)
                model.startNavigation(); delay(3000)
                val nav = model.nav ?: run { klog("KiteTrace", "demo: messy FAIL no trip started"); return }
                fun order() = (nav.stops + nav.destination).joinToString(" > ") { it.name }
                suspend fun settle() { for (i in 0 until 40) { delay(1000); if (!nav.reordering) break } }
                kotlinx.coroutines.coroutineScope {
                    val car = launch { drive(model, null, maxSeconds = 600) }
                    delay(12_000)
                    // As a drag in the trip sheet: the last stop to the top.
                    model.demoSheet = "trip"; delay(2000)
                    val list = nav.stops + nav.destination
                    nav.reorder(listOf(list[nav.stops.size - 1]) + list.filterIndexed { i, _ -> i != nav.stops.size - 1 })
                    settle()
                    klog("KiteTrace", "demo: messy dragged ${order()} failed ${nav.reorderFailed} route ${nav.route.distanceMeters.toInt()} m")
                    delay(4000); model.demoSheet = null
                    // The Saved tab and a folder while driving.
                    model.tab = AppTab.SAVED; delay(3000)
                    model.openFolder = AppSettings.folders.firstOrNull()?.id; delay(4000)
                    klog("KiteTrace", "demo: messy saved tab open, ${AppSettings.saved.size} places, ${AppSettings.folders.size} folders, folder ${model.openFolder}, trip on ${model.nav === nav}")
                    model.openFolder = null; model.tab = AppTab.MAP; delay(3000)
                    // A search while driving.
                    model.query = "petrol"; model.closeSearch = true; model.search(); delay(12_000)
                    klog("KiteTrace", "demo: messy search ${model.results.size} results, trip on ${model.nav === nav}")
                    model.clearSearch(); delay(3000)
                    // No signal: Best order falls back on straight-line distances, and a reorder goes back.
                    app.kite.core.Http.demoOffline = true; Connectivity.online = false
                    val none = nav.quickestOrder()
                    val now = nav.stops + nav.destination
                    nav.reorder(now.reversed().drop(1) + now.last())
                    settle()
                    klog("KiteTrace", "demo: messy offline quickest ${none?.size} order ${order()} failed ${nav.reorderFailed}")
                    delay(5000)
                    app.kite.core.Http.demoOffline = false; Connectivity.online = true; delay(5000)
                    nav.quickestOrder()?.let { nav.reorder(it) }
                    settle()
                    klog("KiteTrace", "demo: messy back online ${order()} failed ${nav.reorderFailed} route ${nav.route.distanceMeters.toInt()} m")
                    delay(70_000)
                    klog("KiteTrace", "demo: messy ready to close ${order()} saved trip ${AppSettings.trip?.let { t -> (t.stops + t.destination).joinToString(" > ") { it.name } }}")
                    car.join()
                }
                return
            }
            "carryon" -> {
                // After "messy" was closed mid-drive: "Carry on" tapped on the card a normal launch shows.
                val t = AppSettings.trip
                klog("KiteTrace", "demo: carryon saved trip ${t?.let { (it.stops + it.destination).joinToString(" > ") { p -> p.name } }}")
                if (t == null) return
                model.resumeOffer = t; model.resumeTrip()
                for (i in 0 until 60) { if (model.nav != null) break; delay(1000) }
                val nav = model.nav ?: run { klog("KiteTrace", "demo: carryon FAIL no trip"); return }
                klog("KiteTrace", "demo: carryon driving ${(nav.stops + nav.destination).joinToString(" > ") { it.name }} route ${nav.route.distanceMeters.toInt()} m")
                drive(model, null, maxSeconds = 60)
                klog("KiteTrace", "demo: carryon still on ${model.nav != null}")
                return
            }
            "transitdepart", "transitarrive" -> {
                // Trains to London Paddington leaving at, or arriving by, 9:00 tomorrow.
                val to = Place("demo-paddington", "London Paddington", LatLng(51.5154, -0.1755), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                model.showTransit(); delay(3000)
                val day = 86_400_000L
                val nine = (nowMillis() / day + 1) * day + 9 * 3_600_000L
                model.setTransitTime(if (step == "transitarrive") 2 else 1, nine)
                return
            }
            "tripsheet", "endtrip", "arrive", "notify" -> {
                // The Reading test drive with the trip sheet open (Share ETA, Other routes), the end-trip
                // question, the arrival card at the stadium, or just driving (to look at the notification).
                val to = Place("demo-stadium", "Select Car Leasing Stadium", LatLng(51.4222, -0.9827), "demo")
                model.select(to); delay(2000)
                model.openDirections(to); delay(10000)
                model.startNavigation(); delay(3000)
                when (step) {
                    "tripsheet" -> { model.demoSheet = "trip"; drive(model, null, maxSeconds = 40) }
                    "endtrip" -> { drive(model, null, maxSeconds = 20); model.demoSheet = "end" }
                    "arrive" -> { drive(model, null, speed0 = 30.0); klog("KiteTrace", "demo: arrived") }
                    else -> drive(model, null)
                }
                return
            }
            "parked" -> {
                // Where you parked: saved here, then opened like a tap on the P button.
                st.parking = null
                for (i in 0 until 20) { if (model.userLatLng != null) break; delay(1000) }
                model.saveParking(); delay(4000)
                st.parking?.let { model.select(it) }
                return
            }
            "routechoice", "routepick" -> {
                // Reading to Heathrow: several ways to go (M4, A4...), to check the route screen shows the
                // picked one in teal and the others grey; "routepick" then picks the second one.
                val to = Place("demo-heathrow", "Heathrow Airport", LatLng(51.4700, -0.4543), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                for (i in 0 until 40) { if ((model.directions?.current?.size ?: 0) > 1) break; delay(1000) }
                if (step == "routepick" && (model.directions?.current?.size ?: 0) > 1) { delay(2000); model.selectRoute(1) }
                return
            }
            "locationoff" -> return
            "nextshop" -> {
                // A shop whose name is also a word Kite translates ("Next"): its card keeps the name (0.9.0).
                val at = LatLng(51.4553, -0.9718)
                LocationService.simulating = true
                LocationService.inject(Fix(at.lat, at.lng, 5.0, 0.0, 0.0, 0.0, nowMillis()))
                center(model, at.lat, at.lng, 16.0)
                delay(2000)
                model.search("Next clothing store Reading")
                for (i in 0 until 20) { if (model.visibleResults.isNotEmpty()) break; delay(1000) }
                klog("KiteTrace", "nextshop: results ${model.visibleResults.take(5).joinToString { it.name }}")
                val p = model.visibleResults.firstOrNull { it.name.startsWith("Next") } ?: model.visibleResults.firstOrNull()
                    ?: run { klog("KiteTrace", "nextshop: no place found"); return }
                klog("KiteTrace", "nextshop: ${p.name}")
                model.select(p)
                return
            }
            "reviews", "reviewslondon", "reviewsmadrid", "reviewsberlin" -> {
                // A real, busy place (0.9.0): its reviews tab, read off Google's page. The others are for reviews
                // in other languages (translated on the phone).
                val (at, query) = when (step) {
                    "reviewslondon" -> LatLng(51.5136, -0.1365) to "Dishoom Carnaby London"
                    "reviewsmadrid" -> LatLng(40.4153, -3.7074) to "Mercado de San Miguel Madrid"
                    "reviewsberlin" -> LatLng(52.5096, 13.3759) to "Curry 36 Berlin"
                    else -> LatLng(48.8606, 2.3376) to "Angelina Paris rue de Rivoli"
                }
                LocationService.simulating = true
                LocationService.inject(Fix(at.lat, at.lng, 5.0, 0.0, 0.0, 0.0, nowMillis()))
                center(model, at.lat, at.lng, 15.0)
                delay(2000)
                model.search(query)
                for (i in 0 until 20) { if (model.visibleResults.isNotEmpty()) break; delay(1000) }
                val p = model.visibleResults.firstOrNull() ?: run { klog("KiteTrace", "reviews: no place found"); return }
                model.select(p)
                model.showReviews = p.id
                model.detent = SheetDetent.FULL
                for (i in 0 until 30) { if (ReviewsWeb.cached(p.featureId ?: "") != null) break; delay(1000) }
                val r = ReviewsWeb.cached(p.featureId ?: "")
                klog("KiteTrace", "reviews: ${p.name}: ${r?.reviews?.size ?: 0} reviews, stars ${r?.stars}")
                r?.reviews?.take(10)?.forEach { klog("KiteTrace", "review: ${it.text.take(90).replace('\n', ' ')}") }
                return
            }
            "trtest" -> {
                // The phone's translator on reviews in four languages: English goes straight to Kite's language,
                // the others through English. Each line in the log is "from > to".
                val samples = listOf(
                    "The food was delicious and the staff were very friendly. We will definitely come back.",
                    "La comida estaba buenísima y el personal fue muy amable. Volveremos sin duda.",
                    "Le service était un peu lent, mais les desserts étaient incroyables. Je recommande la tarte au citron.",
                    "Das Essen war lecker, aber es war sehr laut und wir mussten lange auf einen Tisch warten.",
                    "Ottima pizza e prezzi onesti. Il personale è stato gentilissimo 😊",
                )
                val got = PhoneTranslate.translate(samples)
                samples.forEachIndexed { i, t -> klog("KiteTrace", "trtest: ${t.take(40)} > ${got[i] ?: "(as written)"}") }
                return
            }
            "abroadroute" -> {
                // Munich to Venice before pressing Go: Austria's vignette and Italy's tolls on the route sheet.
                LocationService.simulating = true
                LocationService.inject(Fix(48.1374, 11.5755, 5.0, 0.0, 0.0, 0.0, nowMillis()))
                center(model, 48.1374, 11.5755, 12.0)
                delay(2000)
                val to = Place("demo-venice", "Venezia Piazzale Roma", LatLng(45.4381, 12.3185), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                model.detent = SheetDetent.FULL
                return
            }
            "cruise", "cruisesearch" -> {
                // Driving with no route: along the A33 (Mountbatten Way, Southampton) at about 38 mph,
                // so the driving view starts by itself and the car glides low on the screen.
                // "cruisesearch": once it's on, its search button is tapped and the drive goes on: the
                // search box must stay open, through a search and its results, with no driving view.
                AppSettings.autoDrive = true
                val searchTest = step == "cruisesearch"
                var phase = 0
                var t0 = 0L
                val road = listOf(LatLng(50.90531, -1.41638), LatLng(50.90555, -1.41696), LatLng(50.90625, -1.41819), LatLng(50.90666, -1.41902), LatLng(50.90685, -1.41962), LatLng(50.90688, -1.42136), LatLng(50.90703, -1.42268), LatLng(50.90725, -1.42372), LatLng(50.90772, -1.42522), LatLng(50.90900, -1.42872), LatLng(50.90922, -1.42918), LatLng(50.90947, -1.42954), LatLng(50.91022, -1.43033), LatLng(50.91043, -1.43057), LatLng(50.91082, -1.43115), LatLng(50.91148, -1.43262), LatLng(50.91182, -1.43353), LatLng(50.91206, -1.43427), LatLng(50.91263, -1.43614), LatLng(50.91289, -1.43748), LatLng(50.91306, -1.43948), LatLng(50.91315, -1.44189), LatLng(50.91323, -1.44346), LatLng(50.91330, -1.44439), LatLng(50.91348, -1.44620), LatLng(50.91367, -1.44759), LatLng(50.91393, -1.44898), LatLng(50.91420, -1.45020), LatLng(50.91444, -1.45111))
                val cum = Geo.cumulative(road)
                LocationService.simulating = true
                var along = 0.0
                while (along < cum.last() - 20) {
                    val here = Geo.point(road, along, cum)
                    val course = Geo.bearing(here, Geo.point(road, along + 15, cum))
                    LocationService.inject(Fix(here.lat, here.lng, 5.0, 17.0, course, 0.0, nowMillis()))
                    along += 17.0
                    delay(1000)
                    if (!searchTest) continue
                    val now = nowMillis()
                    when (phase) {
                        0 -> if (model.cruise != null) {
                            klog("KiteTrace", "cruisesearch: driving view on, tapping search")
                            delay(3000); model.searchFromCruise(); phase = 1; t0 = nowMillis()
                        }
                        1 -> {
                            if (model.cruise != null) klog("KiteTrace", "cruisesearch: FAIL driving view back while the search box is open")
                            if (now - t0 > 12_000) {
                                klog("KiteTrace", "cruisesearch: box open ${model.searchFocused}, searching for coffee")
                                // As the keyboard's Search key does: the box closes, then the search runs.
                                model.query = "coffee"; model.closeSearch = true; model.search(); phase = 2; t0 = now
                            }
                        }
                        2 -> {
                            if (model.cruise != null) klog("KiteTrace", "cruisesearch: FAIL driving view back during the search")
                            if (now - t0 > 15_000) {
                                klog("KiteTrace", "cruisesearch: ${model.results.size} results, driving view ${model.cruise != null}; clearing")
                                model.clearSearch(); phase = 3; t0 = now
                            }
                        }
                        3 -> if (model.cruise != null || now - t0 > 14_000) {
                            klog("KiteTrace", "cruisesearch: after clearing, driving view back ${model.cruise != null} in ${(now - t0) / 1000} s, box open ${model.searchFocused}")
                            if (model.cruise == null) { phase = 6; continue }
                            // Search tapped again and the box left open and empty: back by itself after about 30 s.
                            delay(2000); model.searchFromCruise(); phase = 4; t0 = nowMillis()
                        }
                        4 -> if (model.cruise != null || now - t0 > 50_000) {
                            klog("KiteTrace", "cruisesearch: box left empty, driving view back ${model.cruise != null} after ${(now - t0) / 1000} s (expect about 36)")
                            phase = 5
                        }
                    }
                }
                if (searchTest) klog("KiteTrace", "cruisesearch: finished at phase $phase")
                return
            }
            "quickstart" -> {
                // Matteo's iPhone, 19 Dec: a place, its route and Start all tapped while the map was still
                // loading. The route line must still be drawn once the map is up.
                val to = Place("demo-stadium", "Select Car Leasing Stadium", LatLng(51.4222, -0.9827), "demo")
                model.select(to)
                model.openDirections(to)
                for (i in 0 until 300) { if (model.directions?.route != null) break; delay(50) }
                klog("KiteTrace", "quickstart: route at ${nowMillis() % 100000}, map drawn ${model.kiteMap?.drawn}")
                model.startNavigation(); delay(3000)
                drive(model, null)
                return
            }
            "drive", "drivewrong" -> {
                // A test drive: Reading town centre to the stadium, the car moved along the route
                // second by second; "drivewrong" leaves the route halfway to check it finds a new one.
                val to = Place("demo-stadium", "Select Car Leasing Stadium", LatLng(51.4222, -0.9827), "demo")
                model.select(to); delay(2000)
                model.openDirections(to); delay(10000)
                model.startNavigation(); delay(3000)
                drive(model, if (step == "drivewrong") 0.45 else null)
                return
            }
            "transituk" -> {
                // A long trip with many changes: a real plan to central London.
                val to = Place("demo-london", "London", LatLng(51.5072, -0.1276), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                model.showTransit()
                model.detent = SheetDetent.FULL
                return
            }
            "wazelink" -> { model.search("https://waze.com/ul/hgcpuvpk4"); return }
            "googlelink" -> {
                model.search("Big Ben https://www.google.com/maps/place/Big+Ben/@51.5007292,-0.1272003,17z/data=!3m1!4b1!4m6!3m5!1s0x487604c38c8cd1d9:0xb78f2474b9a45aa9!8m2!3d51.5007292!4d-0.1246254!16zL20vMGNrcA")
                return
            }
            "mine" -> {
                // Home, work and a parked car around Reading, as icons on the map.
                st.home = home
                st.work = Place("demo-work", "The Oracle", LatLng(51.4515, -0.9655), "demo")
                st.parking = Place("parking:demo", "Parked car", LatLng(51.4560, -0.9690), "osm", category = "Parked at 9:41 AM")
                center(model, 51.4555, -0.9700, 14.2, bearing = 35.0); return
            }
            "board" -> { model.select(Place("demo-reading", "Reading Station", LatLng(51.4588, -0.9719), "demo", category = "Train station")); return }
            "streetview" -> {
                // A fixed place in the town centre, so every run looks the same way.
                val hall = Place("demo-townhall", "Reading Town Hall", LatLng(51.4566, -0.9694), "demo", category = "Concert hall")
                model.select(hall)
                // What Google sends back for the pictures, for the build's log.
                val pano = StreetView.find(hall.location)
                if (pano == null) { klog("KiteTrace", "street view: no panorama"); return }
                val thumb = Http.getOrNull(StreetView.thumbnailUrl(pano, 0.0))
                val tile = Http.getOrNull(StreetView.tileUrl(pano, 0, 0, 1))
                klog("KiteTrace", "street view: pano ${pano.id} thumbnail ${thumb?.code} ${thumb?.body?.size} bytes ${thumb?.headers?.get("content-type")}; tile ${tile?.code} ${tile?.body?.size} bytes")
                return
            }
            "wazemap" -> {
                st.waze = true; st.wazeOnMap = true; st.wazeHeatmap = true
                st.wazeKinds = WazeAlert.Kind.entries.toSet()
                center(model, 51.507, -0.12, 12.3)
                delay(22000)
                klog("KiteTrace", "waze after 28 s: ${Waze.lastStatus?.summary ?: "no answer yet"}; ${WazeWeb.note}")
                return
            }
            "saved", "savedfolder", "newfolder", "filefolder", "savedempty" -> {
                st.saved = listOf(
                    Place("demo-pub", "The Old Bell Traditional Pub, Restaurant and Rooms by the River", LatLng(51.4545, -0.9690), "demo",
                        category = "Pub", address = "123 Long Address Road, Somewhere Quite Far Away, Reading"),
                    Place("demo-cafe", "Workhouse Coffee", LatLng(51.4560, -0.9700), "demo", category = "Coffee shop"),
                    Place("demo-cafe2", "Nibsy's Cafe", LatLng(51.4553, -0.9763), "demo", category = "Cafe"),
                    Place("demo-hotel", "Malmaison Reading", LatLng(51.4588, -0.9714), "demo", category = "Hotel"),
                    Place("demo-park", "Forbury Gardens", LatLng(51.4566, -0.9662), "demo", category = "Park"),
                    Place("demo-shop", "The Oracle", LatLng(51.4535, -0.9700), "demo", category = "Shopping mall"))
                st.home = Place("demo-home", "Home", LatLng(51.4600, -0.9750), "demo", address = "Home")
                // Folders (0.9.4): "savedempty" shows the page before any are made.
                if (step == "savedempty") { st.folders = emptyList(); st.folderMembers = emptyMap() }
                else {
                    st.folders = listOf(SavedFolder("demo-food", "Food", 0, "food"), SavedFolder("demo-hol", "Holiday", 1, "sun"),
                        SavedFolder("demo-pubs", "Pubs", 2, "drink"), SavedFolder("demo-walks", "Walks", 3, "tree"))
                    st.folderMembers = mapOf("demo-cafe" to listOf("demo-food"), "demo-cafe2" to listOf("demo-food"), "demo-pub" to listOf("demo-food", "demo-pubs"),
                        "demo-hotel" to listOf("demo-hol"), "demo-park" to listOf("demo-walks", "demo-hol"))
                }
                model.openFolder = if (step == "savedfolder") "demo-food" else null
                model.tab = AppTab.SAVED
                if (step == "newfolder" || step == "filefolder") { delay(1500); model.demoSheet = step }
                return
            }
            "savesheet" -> {
                st.folders = listOf(SavedFolder("demo-food", "Food", 0, "food"), SavedFolder("demo-hol", "Holiday", 1, "sun"),
                    SavedFolder("demo-pubs", "Pubs", 2, "drink"))
                st.folderMembers = emptyMap()
                val p = Place("demo-mett", "Mettricks", LatLng(51.4553, -0.9700), "demo", category = "Coffee shop", address = "Reading")
                st.saved = st.saved.filterNot { it.id == p.id }
                model.select(p); delay(2500); model.demoSheet = "savesheet"; return
            }
            "roundabout", "roundaboutfirst", "roundaboutbend", "uk", "nextlimit", "flat", "northup", "closer", "wider" -> {
                st.units = UnitsMode.YARDS
                // The 2D, north-up and zoom views only need a drive going: a short one starts quicker.
                val to = if (step in setOf("flat", "northup", "closer", "wider")) Place("demo-oxford", "Oxford", LatLng(51.7520, -1.2577), "demo")
                    else Place("demo-pitlochry", "Pitlochry", LatLng(56.7030, -3.7340), "demo")
                model.select(to); delay(2000)
                model.openDirections(to)
                // A long drive's route can take a while: wait for it rather than a fixed time.
                for (i in 0 until 40) { if (model.directions?.route != null) break; delay(1000) }
                delay(1000)
                model.startNavigation(); delay(5000)
                if (step == "roundabout" || step == "roundaboutfirst" || step == "roundaboutbend") model.nav?.showDemoRoundabout(first = step == "roundaboutfirst", bend = step == "roundaboutbend")
                if (step == "roundabout" || step == "uk") model.nav?.showDemoAlerts()
                if (step == "uk") model.nav?.showDemoSpeed(96.6, 57.0)
                // A 30 coming up in a 60, the 2D and north-up views, and the zoom setting.
                if (step == "nextlimit") model.nav?.showDemoLimitDrop()
                if (step in setOf("flat", "northup", "closer", "wider")) model.nav?.showDemoSpeed(96.6, 57.0)
                if (step == "flat") model.cycleDriveLook()
                if (step == "northup") { model.cycleDriveLook(); model.cycleDriveLook() }
                return
            }
        }
        model.search("restaurants", title = "Restaurants")
        delay(8000)
        if (step == "search") return
        if (step == "listscroll") { model.detent = SheetDetent.FULL; return }
        val first = model.visibleResults.firstOrNull() ?: return
        model.select(first)
        delay(5000)
        if (step == "place") return
        if (step == "charges") app.kite.ui.RouteChargesDemo.charges =
            listOf(RoadCharge("Dartford Crossing", "No barriers. Charged 6 am to 10 pm. Pay the Dart Charge online by midnight the day after.", price = "£3.50"))
        model.openDirections(first)
        if (step == "stops") model.visibleResults.drop(1).firstOrNull()?.let { model.addStop(it) }
        delay(8000)
        if (step == "directions" || step == "stops") return
        if (step == "addstop") { model.addingStop = true; return }
        if (step == "charges") { model.detent = SheetDetent.FULL; return }
        if (step !in setOf("nav", "camalert", "wazealert", "trafficalert", "allalerts", "endtrip", "faster")) return
        model.startNavigation()
        delay(4000)
        when (step) {
            "camalert" -> model.nav?.showDemoAlerts()
            "wazealert" -> model.nav?.showDemoWaze()
            "trafficalert" -> model.nav?.showDemoTraffic()
            "faster" -> model.nav?.showDemoFaster()
            "allalerts" -> { model.nav?.showDemoAlerts(); model.nav?.showDemoWaze() }
        }
    }
}

/** Screenshot runs only: the map's own pictures on plain backgrounds, to check they draw right. */
@androidx.compose.runtime.Composable
fun DemoIcons() {
    val pics = listOf(MapIcons.puck(false), MapIcons.puck(true), MapIcons.waze(WazeAlert.Kind.POLICE))
    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize()) {
        for (bg in listOf(androidx.compose.ui.graphics.Color(0xFFF2F0EC), androidx.compose.ui.graphics.Color(0xFF1E293B))) {
            androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.weight(1f).fillMaxWidth().background(bg)) {
                pics.forEach { androidx.compose.foundation.Image(it, null, androidx.compose.ui.Modifier.size(96.dp)) }
            }
        }
    }
}
