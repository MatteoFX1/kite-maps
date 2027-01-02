package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import app.kite.core.*
import kotlinx.coroutines.*
import app.kite.map.*
import kotlin.math.*

/** The dock's pages. */
enum class AppTab { MAP, SAVED, SETTINGS }

/** Which of your places the "pick a place" sheet is choosing. */
enum class PickKind { HOME, WORK }

enum class SheetDetent { PEEK, HALF, FULL }

enum class SortMode(val label: String) { RELEVANCE("Relevance"), DISTANCE("Distance"), RATING("Rating") }

/** What a home-screen shortcut asked the app to do once it's open. */
enum class LaunchKind { HOME, WORK, CAR }

data class Category(val label: String, val icon: ImageVector, val query: String) {
    companion object {
        /** British words where units are British: petrol, supermarkets, chemists, cash machines. */
        val all: List<Category> get() = if (Fmt.yards) british else american

        val british = listOf(
            Category("Restaurants", Icons.Filled.Restaurant, "restaurants"),
            Category("Coffee", Icons.Filled.LocalCafe, "coffee"),
            Category("Petrol", Icons.Filled.LocalGasStation, "petrol station"),
            Category("Supermarkets", Icons.Filled.ShoppingCart, "supermarket"),
            Category("Pubs", Icons.Filled.SportsBar, "pub"),
            Category("Hotels", Icons.Filled.Hotel, "hotels"),
            Category("Parking", Icons.Filled.LocalParking, "car park"),
            Category("EV charging", Icons.Filled.EvStation, "ev charging station"),
            Category("Chemists", Icons.Filled.LocalPharmacy, "pharmacy"),
            Category("Cash machines", Icons.Filled.LocalAtm, "atm"),
        )
        val american = listOf(
            Category("Restaurants", Icons.Filled.Restaurant, "restaurants"),
            Category("Coffee", Icons.Filled.LocalCafe, "coffee"),
            Category("Gas", Icons.Filled.LocalGasStation, "gas stations"),
            Category("Groceries", Icons.Filled.ShoppingCart, "grocery stores"),
            Category("Hotels", Icons.Filled.Hotel, "hotels"),
            Category("Parking", Icons.Filled.LocalParking, "parking"),
            Category("Pharmacies", Icons.Filled.LocalPharmacy, "pharmacy"),
            Category("ATMs", Icons.Filled.LocalAtm, "atm"),
        )
    }
}

/** Directions to one place: routes for every mode, the one picked, and where from. */
data class DirectionsState(
    val destination: Place,
    /** True when the trip goes from the place back to you. */
    val reversed: Boolean = false,
    val mode: TravelMode,
    val routes: Map<TravelMode, List<Route>> = emptyMap(),
    val loading: Set<TravelMode> = emptySet(),
    val errors: Map<TravelMode, String> = emptyMap(),
    val selected: Int = 0,
    /** Places to stop at on the way, in order. */
    val stops: List<Place> = emptyList(),
    /** The Transit tab is showing (its trips come from Transitous, not the road routers). */
    val transit: Boolean = false,
    val trips: List<TransitTrip>? = null,
    val tripsError: String? = null,
    /** Null for "leave now". */
    val transitTime: Long? = null,
    val arriveBy: Boolean = false,
    val trip: Int = 0,
    /** Somewhere else to start from instead of where you are (GitHub #55): to look at a trip, not drive it. */
    val origin: Place? = null,
    /** Spots on roads tapped to avoid, with the roads' names. */
    val avoid: List<LatLng> = emptyList(),
    val avoidNames: List<String> = emptyList(),
    /** The driving routes from before avoiding a road, for Undo. */
    val beforeAvoid: List<Route>? = null,
    /** The place as first picked, while the trip goes to its main entrance or a car park instead. */
    val original: Place? = null,
    /** What the trip ends at instead of the place itself: "Main entrance", or the car park's name. */
    val endNote: String? = null,
    /** Still finding routes after 10 s: probably a weak signal, and the card says so. */
    val slow: Boolean = false,
) {
    /** Just looking: the trip doesn't start where you are, so there's no Go. */
    val previewOnly: Boolean get() = reversed || origin != null
    val current: List<Route> get() = if (transit) emptyList() else routes[mode] ?: emptyList()
    val route: Route? get() = current.getOrNull(selected) ?: current.firstOrNull()
    val pickedTrip: TransitTrip? get() = if (transit) trips?.let { it.getOrNull(trip) ?: it.firstOrNull() } else null
}

/** A road tapped on the planned route, waiting for "Avoid" or "Cancel". */
data class AvoidAsk(val point: LatLng, val road: String?)

/** The whole app's state; the map and every sheet read it. */
class AppModel {
    val settings = AppSettings
    val location = LocationService
    val scope = MainScope()

    var query by mutableStateOf("")
    /** The Smart button in the search bar was tapped: what's typed next is asked in your own words. */
    var smartMode by mutableStateOf(false)
    /** Autocomplete while typing: Google's, or OpenStreetMap's without Google. */
    var suggestions by mutableStateOf(SuggestParser.Result())
    private var suggestTask: Job? = null
    var results by mutableStateOf<List<Place>>(emptyList())
    var resultsTitle by mutableStateOf("")
    var selected by mutableStateOf<Place?>(null)
    var searching by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    /** Goes up each time the Settings tab is tapped while already on it: the page goes back to its main list. */
    /** Kite is being shown on a car's screen (Android Auto): the map lives there, not on the phone. */
    var onCar by mutableStateOf(false)
    var settingsHome by mutableStateOf(0)
    /** Set to open Settings on one of its pages ("offline", "smart"); Settings clears it. */
    var settingsOpen by mutableStateOf<String?>(null)
    /** How the last trip was made (drive, bike or walk), for the time on a place card. Not saved: the default stays as set. */
    var lastMode by mutableStateOf<TravelMode?>(null)
    var detent by mutableStateOf(SheetDetent.HALF)
    var openNowOnly by mutableStateOf(false)
    var rating4Only by mutableStateOf(false)
    var sort by mutableStateOf(SortMode.RELEVANCE)
    var directions by mutableStateOf<DirectionsState?>(null)
    var nav by mutableStateOf<Navigator?>(null)
    var showLayers by mutableStateOf(false)
    var tab by mutableStateOf(AppTab.MAP)
    /** Live Waze reports in view, for the "Live from Waze" chip; null until Waze answers. */
    var wazeLiveCount by mutableStateOf<Int?>(null)
    /** The police risk around you (0 to 100), for the chip on the map. */
    var areaRisk by mutableStateOf<Int?>(null)
    /** A Waze report tapped on the map, shown in a small card. */
    var wazeInfo by mutableStateOf<WazeAlert?>(null)
    var surveillanceInfo by mutableStateOf<SurveillanceCamera?>(null)
    /** The live camera whose photo is open (tapped on the map or in a route's camera row). */
    var liveCam by mutableStateOf<LiveCam?>(null)
    /** The route's cameras in order, when the open one was picked from the route's row (for next/previous). */
    var liveCamRoute by mutableStateOf<List<LiveCam>>(emptyList())
    /** The "Add stop" search sheet. */
    var addingStop by mutableStateOf(false)
    var picking by mutableStateOf<PickKind?>(null)
    /** The "My drives" list is open on the Saved page. */
    var showDrives by mutableStateOf(false)
    /** The folder open on the Saved page (0.9.4), by id. */
    var openFolder by mutableStateOf<String?>(null)
    /** A place just saved from its card, whose "which folders?" sheet is open (kept here, not on the card, so it survives the card's place being swapped for a fuller copy). */
    var folderPickFor by mutableStateOf<Place?>(null)
    var showSteps by mutableStateOf(false)
    /** Test runs only ("-demo tripsheet" / "endtrip"): opens that sheet of the driving screen as if tapped. */
    var demoSheet by mutableStateOf<String?>(null)
    /** "Start" on a place: begin the drive as soon as its route arrives. */
    var autoStart by mutableStateOf(false)
    /** A drive that was under way when the app last closed, offered again on the home map. */
    var resumeOffer by mutableStateOf<SavedTrip?>(null)
    private var tripSavedAt = 0L
    /** Bumped when the map should redraw overlays that don't come from a state value. */
    var mapTick by mutableIntStateOf(0)
    /** Which way the map faces, for the compass button. */
    var mapHeading by mutableStateOf(0.0)
    /**
     * The browse map's 3D, 2D or north-up button. North up is the map as it always was; 3D and 2D
     * follow you round like the driving map, without a route. Starts north up each time Kite opens.
     */
    var browseLook by mutableStateOf(MapLook.NORTH)
    /** Whether the browse map is following you in 3D or 2D; dragging the map stops it. */
    var browseFollowing by mutableStateOf(false)
    /** Street View opened from a place. */
    var streetView by mutableStateOf<StreetViewRequest?>(null)
    /** The driving view with no route, switched to by itself when you set off (null when not driving). */
    var cruise by mutableStateOf<Cruise?>(null)
    /** When fast driving with no route began, for switching to the driving view after a few seconds. */
    private var movingSince: Long? = null
    /** Closed with the ✕: stays closed until the car next stops for a while. */
    private var cruiseClosed = false
    private var cruiseClosedStill: Long? = null
    /** The search box is open (keyboard up) on the map: the driving view must not cut in while you type. */
    var searchFocused by mutableStateOf(false)
    /** When the search box was opened: left open and empty, it stops holding the driving view off after 30 s. */
    var searchFocusedAt = 0L
    /** Voice search is listening: the same. */
    var dictating by mutableStateOf(false)
    /** Set by the driving view's search button: the map opens with the search box ready to type in. */
    var openSearch by mutableStateOf(false)
    /** Closes the search box from outside the map page (the test drives). */
    var closeSearch by mutableStateOf(false)

    var map: MapHandle? = null
        set(v) { field = v; glide.map = v }
    /** The map's own drawing, once the map screen has made it. */
    var kiteMap: KiteMap? = null

    /** A PNG of the map as it is on screen, for "Share diagnostics". */
    suspend fun mapPicture(): ByteArray? = kiteMap?.picture()
    /** The map view's size in dp, for framing. */
    var mapWidthDp = 400f
    var mapHeightDp = 800f
    /** Moves the nav arrow and camera every frame between GPS fixes. */
    val glide = NavGlide().also { g -> g.cruiseFollowing = { browseFollowing } }
    private var routesRequest = 0
    private var transitRequest = 0
    private var transitLoadedAt = 0L
    private var searchTask: Job? = null

    init {
        app.kite.core.RouteAvoid.ferries = { settings.avoidFerries }
        // The country outlines (which country a spot is in) are read now, away from the screen's thread.
        scope.launch(kotlinx.coroutines.Dispatchers.Default) { runCatching { Countries.warm() } }
        location.onUpdate = { locationChanged(it) }
        settings.forgetGoogleAiKey()
        // A drive cut short (the app closed, the phone restarted): offer it again, for two hours.
        settings.trip?.let { t ->
            // A test run leaves it for its own steps ("carryon" picks it up, the others clear it).
            if (DemoScript.active) Unit else if (nowMillis() - t.atMillis < 2 * 3600_000L) resumeOffer = t else settings.trip = null
        }
    }

    /** "Carry on": the same place, stops and way of travelling, started as soon as the route arrives. */
    fun resumeTrip() {
        val t = resumeOffer ?: return
        resumeOffer = null
        settings.trip = null
        selected = null
        results = emptyList()
        forgetRoutePlan()
        directions = DirectionsState(destination = t.destination, mode = TravelMode.entries.firstOrNull { it.raw == t.mode } ?: TravelMode.DRIVE,
            stops = t.stops)
        detent = SheetDetent.PEEK
        autoStart = true
        loadAllModes()
    }

    /** Straight to driving there (from a car's screen): the route is worked out and the trip starts by itself. */
    fun driveTo(place: Place) {
        if (nav != null) endNavigation()
        resumeOffer = null
        selected = null
        results = emptyList()
        forgetRoutePlan()
        directions = DirectionsState(destination = place, mode = TravelMode.DRIVE)
        detent = SheetDetent.PEEK
        autoStart = true
        loadAllModes()
    }

    fun dismissResume() {
        resumeOffer = null
        settings.trip = null
    }

    private fun rememberTrip(n: Navigator) {
        tripSavedAt = nowMillis()
        settings.trip = SavedTrip(n.destination, n.stops, n.route.mode.raw, tripSavedAt)
    }

    fun edit(f: (DirectionsState) -> DirectionsState) { directions?.let { directions = f(it) } }

    val userLatLng: LatLng? get() = location.last?.coord

    // Search

    val visibleResults: List<Place>
        get() {
            var r = results
            if (openNowOnly) r = r.filter { it.openNow == true }
            if (rating4Only) r = r.filter { (it.rating ?: 0.0) >= 4 }
            return when (sort) {
                SortMode.RELEVANCE -> r
                SortMode.DISTANCE -> r.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
                SortMode.RATING -> r.sortedByDescending { it.rating ?: 0.0 }
            }
        }

    val viewport: Pair<LatLng, Double?>
        get() {
            val m = map ?: return Pair(userLatLng ?: LatLng(51.5074, -0.1278), null)
            val c = m.cameraPosition.target
            // Searched right after launch, before the map has gone to you: near you, not the London start view.
            val me = userLatLng
            if (me != null && c.distanceTo(LatLng(51.5074, -0.1278)) < 5 && me.distanceTo(LatLng(51.5074, -0.1278)) > 5_000) return Pair(me, null)
            val b = m.visibleBounds ?: return Pair(c, null)
            val span = LatLng(b.latitudeSouth, b.longitudeWest).distanceTo(LatLng(b.latitudeNorth, b.longitudeEast)) / 1.4
            return Pair(c, if (span.isFinite() && span > 0) span else null)
        }

    /** The map has moved well away from where the results were found: "Search this area" shows. */
    var searchHere by mutableStateOf(false)
    private var searchedText: String? = null
    private var searchedTitle: String? = null
    /** The view the results were shown in, once the map has settled on them (null until then). */
    private var searchedView: Pair<LatLng, Double?>? = null
    private var awaitingResultsView = false

    /** The camera stopped: note where the results were shown, or offer to search the new view. */
    fun checkSearchHere() {
        if (results.isEmpty() || searching || nav != null || directions != null) { searchHere = false; return }
        val vp = viewport
        if (awaitingResultsView || searchedView == null) { searchedView = vp; awaitingResultsView = false; searchHere = false; return }
        searchHere = SearchArea.moved(searchedView!!, vp)
    }

    /** "Search this area": the same search again, in the view on screen now. */
    fun searchThisArea() {
        val q = searchedText ?: return
        searchHere = false
        search(q, searchedTitle, again = true)
    }

    fun search(text: String? = null, title: String? = null, again: Boolean = false) {
        val q = (text ?: query).trim()
        if (q.isEmpty()) return
        if (title == null && MapLinks.looksLikeLink(q)) { openLink(q); return }
        query = title?.let { app.kite.core.tr(it) } ?: q
        searchedText = q; searchedTitle = title; searchedView = null; searchHere = false
        if (!again) settings.addRecent(title ?: q)
        searchTask?.cancel()
        selected = null
        directions = null
        searching = true
        notice = null
        openNowOnly = false
        rating4Only = false
        sort = SortMode.RELEVANCE
        val vp = viewport
        val useGoogle = !settings.noGoogle
        val user = userLatLng
        searchTask = scope.launch {
            val r = PlaceSearch.search(q, vp.first, vp.second, useGoogle)
            // Cleared or replaced while it was loading: leave the screen to the newer one.
            ensureActive()
            var places = r.places
            if (user != null) places = places.map { it.copy(distanceMeters = user.distanceTo(it.location)) }
            searching = false
            resultsTitle = title ?: q
            results = places
            awaitingResultsView = true
            if (places.isEmpty() && r.googleError != null && useGoogle) {
                // Google failed (often a slow connection timing out) and the open-data search found
                // nothing either: that's not "no results", so don't send them off to try other words.
                notice = Connectivity.explain("The search didn't answer just now. Try again in a moment.")
            } else if (places.isEmpty()) {
                notice = Connectivity.explain("No results for \"$q\" here. Try another word, or move the map.")
            } else if (r.googleError != null && useGoogle) {
                notice = "Google didn't answer, so these results are from OpenStreetMap."
            }
            if (places.size == 1) select(places[0]) else {
                detent = SheetDetent.HALF
                frame(nearbyToFrame(places, vp.first, vp.second))
            }
        }
    }

    /**
     * The results worth fitting on screen: the ones around here, not a chain's shops all over the country
     * (both phones the same: "Tesco" shows the nearby ones, not Oxford to Brighton). Always at least the closest three.
     */
    private fun nearbyToFrame(places: List<Place>, center: LatLng, span: Double?): List<LatLng> {
        val reach = maxOf((span ?: 5_000.0) * 1.5, 5_000.0)
        val byDistance = places.sortedBy { it.location.distanceTo(center) }
        val near = byDistance.filter { it.location.distanceTo(center) <= reach }
        return (if (near.size >= 3) near else byDistance.take(3)).map { it.location }
    }

    fun typed(text: String) {
        suggestTask?.cancel()
        val q = text.trim()
        if (q.length < 2 || MapLinks.looksLikeLink(q)) { suggestions = SuggestParser.Result(); return }
        val vp = viewport
        val useGoogle = !settings.noGoogle
        val user = userLatLng
        suggestTask = scope.launch {
            delay(250)
            var places = emptyList<Place>()
            var queries = emptyList<String>()
            if (useGoogle) {
                runCatching { GoogleClient.shared.suggest(q, vp.first, vp.second ?: 20_000.0) }.getOrNull()?.let {
                    places = it.places; queries = it.queries
                }
            }
            if (places.isEmpty() && queries.isEmpty()) Postcodes.lookup(q)?.let { places = listOf(it) }
            if (places.isEmpty() && queries.isEmpty()) places = runCatching { Photon.search(q, vp.first, 8) }.getOrDefault(emptyList())
            ensureActive()
            places = PlaceSearch.nearFirst(places, vp.first)
            // The same place listed more than once (a station and its stops, say): keep the first.
            places = places.fold(mutableListOf<Place>()) { out, p ->
                if (out.none { it.name.equals(p.name, ignoreCase = true) && it.location.distanceTo(p.location) < 500 }) out.add(p); out
            }
            if (user != null) places = places.map { it.copy(distanceMeters = user.distanceTo(it.location)) }
            val was = suggestions
            suggestions = SuggestParser.Result(
                SuggestParser.steady(places, was.places) { it.id },
                SuggestParser.steady(queries, was.queries) { it },
            )
        }
    }

    /** A pasted Google Maps, Waze or Apple Maps link (or coordinates): show the spot it points at. */
    /** A link that came in while the welcome page was up: opened once the choice about Google is made, never before. */
    private var heldLink: String? = null
    fun openHeldLink() { heldLink?.let { heldLink = null; openLink(it) } }

    fun openLink(text: String) {
        if (!settings.welcomed) { heldLink = text; return }
        searchTask?.cancel()
        suggestTask?.cancel()
        suggestions = SuggestParser.Result()
        selected = null
        directions = null
        results = emptyList()
        notice = null
        searching = true
        query = tr("Opening link…")
        searchTask = scope.launch {
            // "Nothing is sent to Google": a short Google link is read as it is, not followed through Google.
            val target = try { MapLinks.resolve(text, offline = settings.noGoogle) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            // A newer search (or X) took over while the link was loading: leave its box and spinner alone.
            ensureActive()
            searching = false
            when (target) {
                is MapLinks.Target.Spot -> if (target.name != null) {
                    query = target.name!!
                    resolve(Place(id = "link:${target.at.lat},${target.at.lng}", name = target.name!!, location = target.at, source = "osm"))
                } else {
                    // Keep where it is in the box, not an empty "Where to?" as if nothing was found.
                    query = fmt("%.5f, %.5f", target.at.lat, target.at.lng)
                    dropPin(target.at, "Shared location")
                }
                is MapLinks.Target.Search -> {
                    target.near?.let { n -> map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(n.lat, n.lng), 14.0)) }
                    search(target.text)
                }
                // Shared text with no map link in it at all ("10 Downing Street, London SW1A 2AA"):
                // look it up like a typed search.
                null -> if (MapLinks.link(text) == null && !text.contains("://") && text.isNotBlank() && text.length <= 200) {
                    search(text.trim().replace(Regex("\\s+"), " "))
                } else {
                    query = ""
                    notice = Connectivity.explain("Couldn't find a location in that link.")
                }
            }
        }
    }

    /** A place picked from the suggestions: show it now, then fill in its details from Google. */
    fun openSuggestion(place: Place) {
        suggestTask?.cancel()
        searchTask?.cancel()
        searching = false
        notice = null
        settings.addRecent(place.name)
        query = place.name
        results = emptyList()
        directions = null
        resolve(place)
    }

    /** A wish in the person's own words: the phone boils it down to a plain search and its filters. */
    fun smartSearch(text: String, again: Boolean = false) {
        val q = text.trim()
        if (q.isEmpty()) return
        phoneSmartSearch(q, again)
    }

    /** The wish as a plain search plus filters: by the phone's own AI where there is one, else by word rules. */
    private fun phoneSmartSearch(q: String, again: Boolean) {
        fun run(plan: Wish.Plan) {
            search(plan.search, title = q, again = true)
            // Kept as a wish, so tapping it in Recent asks again with its filters, not a plain search.
            if (!again) settings.addRecent(q, smart = true)
            openNowOnly = plan.openNow
            rating4Only = plan.topRated
        }
        val ai = PhoneAi.bridge?.takeIf { PhoneAi.available }
        if (ai == null) { run(Wish.plan(q)); return }
        searchTask?.cancel()
        query = q
        searching = true
        notice = null
        var answered = false
        val ask = ++smartAsk
        // An answer counts only while this is still the newest ask and the box still holds it: X or a
        // new search in the meantime makes it stale.
        fun current() = ask == smartAsk && query == q
        ai.ask(Wish.instructions, q) { answer -> if (!answered && current()) { answered = true; run(Wish.fromAnswer(answer, q)) } }
        // The phone's AI is given a few seconds; past that the word rules answer instead.
        searchTask = scope.launch { delay(6_000); if (!answered && current()) { answered = true; run(Wish.plan(q)) } }
    }

    /** Counts Smart asks, so an answer to an older one is dropped. */
    private var smartAsk = 0

    fun clearSearch() {
        smartAsk++
        searchTask?.cancel()
        searchHere = false; searchedView = null; searchedText = null
        query = ""
        results = emptyList()
        resultsTitle = ""
        selected = null
        searching = false
        notice = null
    }

    fun select(place: Place, focus: Boolean = true) {
        var p = place
        settings.addRecentPlace(place)
        if (p.distanceMeters == null) userLatLng?.let { p = p.copy(distanceMeters = it.distanceTo(p.location)) }
        selected = p
        detent = SheetDetent.HALF
        if (!focus) return
        val m = map ?: return
        browseFollowing = false
        browseLook = MapLook.NORTH
        // Kite moves the map here, not the user: where it stops is the new spot to compare against,
        // so closing the place doesn't offer "Search this area" for a map nobody moved.
        if (results.isNotEmpty()) awaitingResultsView = true
        val zoom = max(MapCam.zoomFor(900.0, p.location.lat, mapWidthDp), min(m.cameraPosition.zoom, 18.0).let { if (it > 16) it else 0.0 })
        MapCam.animate(m, CameraPosition.Builder().target(p.location).zoom(zoom).tilt(0.0).bearing(0.0).build(),
            padding = intArrayOf(0, 120, 0, (mapHeightDp * 0.45f).toInt()), ms = 600)
    }

    fun closePlace() {
        selected = null
        if (results.isNotEmpty()) detent = SheetDetent.HALF
        // Back on the plain map: an empty box, so it doesn't look like a search is still on.
        else if (directions == null) { query = ""; resultsTitle = "" }
    }

    /** A tap on a place the basemap draws: look it up on Google by name at that spot. */
    fun resolveTapped(name: String, point: LatLng) {
        resolve(Place(id = "tap:${point.lat},${point.lng}", name = name, location = point, source = "osm"))
    }

    /** Show [placeholder] right away, then swap in Google's full place found at the same spot. */
    private fun resolve(placeholder0: Place) {
        val point = placeholder0.location
        val placeholder = placeholder0.copy(distanceMeters = userLatLng?.distanceTo(point))
        select(placeholder, focus = !placeholder.id.startsWith("tap:"))
        if (settings.noGoogle) return
        val q = listOfNotNull(placeholder.name, placeholder.address).joinToString(" ")
        val pid = placeholder.id
        scope.launch {
            val found = runCatching { GoogleClient.shared.search(q, point, 1_000.0, pages = 1) }.getOrDefault(emptyList())
            if (selected?.id != pid) return@launch
            // The same place by name too, not just the nearest: a café next door mustn't take its place.
            val best = found.filter { it.location.distanceTo(point) < 150 && similarNames(it.name, placeholder.name) }
                .minByOrNull { it.location.distanceTo(point) } ?: return@launch
            var b = best
            if (pid.startsWith("tap:")) b = b.copy(location = point)
            b = b.copy(distanceMeters = userLatLng?.distanceTo(b.location))
            selected = b
            settings.addRecentPlace(b)
        }
    }

    /**
     * A saved place: its "Open · Closes 10 pm" was true the day it was saved, not now. Show it
     * without that, then fill in today's from Google (left out with no internet).
     */
    fun openSaved(saved: Place) {
        val p = saved.copy(statusText = null, openNow = null)
        select(p)
        if (settings.noGoogle) return
        val q = listOfNotNull(p.name, p.address).joinToString(" ")
        scope.launch {
            val found = runCatching { GoogleClient.shared.search(q, p.location, 1_000.0, pages = 1) }.getOrDefault(emptyList())
            val fresh = found.firstOrNull { it.location.distanceTo(p.location) < 150 && similarNames(it.name, p.name) } ?: return@launch
            if (selected?.id == p.id) selected = selected?.copy(statusText = fresh.statusText, openNow = fresh.openNow,
                hours = fresh.hours, permanentlyClosed = fresh.permanentlyClosed)
        }
    }

    /** "Costa" and "Costa Coffee", "St Mary's Church" and "St. Mary's": every word of one name is in the other. */
    private fun similarNames(a: String, b: String): Boolean {
        fun words(s: String) = foldAccents(s.lowercase()).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return false
        // Whole words, so "Costa" isn't "Costas" and "Royal Hotel" isn't "Royal Cafe".
        return y.containsAll(x) || x.containsAll(y)
    }

    // My places

    /** A home-screen shortcut: directions home or to work, or back to the car. */
    fun perform(kind: LaunchKind) {
        scope.launch {
            repeat(20) { if (userLatLng == null) delay(250) }
            val target = when (kind) {
                LaunchKind.HOME -> settings.home
                LaunchKind.WORK -> settings.work
                LaunchKind.CAR -> settings.parking
            }
            if (target == null) {
                if (kind == LaunchKind.CAR) { nav?.say("No parking spot saved yet.") ?: run { notice = "No parking spot saved yet. Tap P on the map when you park." } }
                // Mid-drive, keep the trip going: a picker on top of it, cancelled, would lose it.
                else if (nav != null) nav?.say("No ${if (kind == LaunchKind.HOME) "home" else "work"} address saved yet. Set it in Saved after this drive.")
                else picking = if (kind == LaunchKind.HOME) PickKind.HOME else PickKind.WORK
                return@launch
            }
            // Only now that there's somewhere to go does the current drive end.
            if (nav != null) endNavigation()
            openDirections(target)
            if (kind == LaunchKind.CAR) edit { it.copy(mode = TravelMode.WALK) }
        }
    }

    /** Home, work, the parked car or a saved place, by id, for a tap on its map icon. */
    fun myPlace(id: String): Place? =
        listOfNotNull(settings.home, settings.work, settings.parking).firstOrNull { it.id == id } ?: settings.saved.firstOrNull { it.id == id }

    fun setHome(p: Place?) {
        settings.home = p?.copy(distanceMeters = null)
        if (p != null) notice = "Saved as your home."
    }

    fun setWork(p: Place?) {
        settings.work = p?.copy(distanceMeters = null)
        if (p != null) notice = "Saved as your work."
    }

    /** Remember where the car is: here, now, with the street name when one is found. */
    fun saveParking() {
        val me = userLatLng ?: run {
            notice = if (location.denied) "Location is off for Kite. Turn it on in Settings to save where you parked."
            else "Still finding your location. Try again in a moment."
            return
        }
        val p = Place(id = "parking:${nowMillis() / 1000}", name = "Parked car", location = me, source = "osm",
            category = "Parked at ${Fmt.time(nowMillis())}")
        settings.parking = p
        notice = "Parking spot saved. Tap the P button to find your car."
        scope.launch {
            val found = Photon.reverse(me) ?: return@launch
            if (settings.parking?.id != p.id) return@launch
            settings.parking = settings.parking?.copy(address = listOfNotNull(found.name, found.address).joinToString(", "))
        }
    }

    fun clearParking() {
        if (selected?.id == settings.parking?.id) selected = null
        if (notice?.startsWith("Parking spot saved") == true) notice = null
        settings.parking = null
    }

    /** Long press: a dropped pin with the address there. */
    fun dropPin(point: LatLng, name: String = "Dropped pin") {
        val pin = Place(id = "pin:${point.lat},${point.lng}", name = name, location = point, source = "osm",
            category = fmt("%.5f, %.5f", point.lat, point.lng))
        select(pin)
        scope.launch {
            val found = Photon.reverse(point) ?: return@launch
            if (selected?.id != pin.id) return@launch
            selected = pin.copy(address = listOfNotNull(found.name, found.address).joinToString(", "))
        }
    }

    // Directions

    /** What belonged to the last route plan (a tapped road, its Waze icons, a live camera card) goes with it. */
    private fun forgetRoutePlan() {
        avoidAsk = null; avoidFailed = null; routeReports = emptyList()
        liveCam = null; liveCamRoute = emptyList()
    }

    fun openDirections(place: Place) {
        if (resumeOffer != null) dismissResume()
        autoStart = false
        forgetRoutePlan()
        directions = DirectionsState(destination = place, mode = settings.defaultMode)
        // Map first (Matteo, 2026-11-22): the panel starts small, showing just the picked route and Go.
        detent = SheetDetent.PEEK
        loadAllModes()
    }

    fun closeDirections() {
        autoStart = false
        forgetRoutePlan()
        directions = null
        showSteps = false
        selected?.let { select(it) }
    }

    fun reverseDirections() {
        avoidAsk = null; avoidFailed = null
        edit { it.copy(reversed = !it.reversed, routes = emptyMap(), selected = 0, trips = null, trip = 0,
            avoid = emptyList(), avoidNames = emptyList(), beforeAvoid = null) }
        loadAllModes()
    }

    fun setMode(m: TravelMode) {
        // For this trip only: the default stays as set in Settings (Matteo, 2026-11-22).
        if (directions?.transit == true) detent = SheetDetent.PEEK
        edit { it.copy(transit = false, mode = m, selected = 0) }
        frameRoute()
    }

    fun addStop(p: Place) {
        val d = directions ?: return
        if (d.stops.size >= 8) return
        edit { it.copy(stops = it.stops + p) }
        stopOrderNote = null
        reloadRoutes()
    }

    fun removeStop(i: Int) {
        val d = directions ?: return
        if (i !in d.stops.indices) return
        edit { it.copy(stops = it.stops.filterIndexed { j, _ -> j != i }) }
        stopOrderNote = null
        reloadRoutes()
    }

    /**
     * The trip's places in the order they're visited: the stops, then where it ends (GitHub #110).
     * The place as first picked, not its entrance or car park, so it can move like the others.
     */
    fun tripPlaces(d: DirectionsState): List<Place> = d.stops + (d.original ?: d.destination)

    /**
     * Moves one of the trip's places from [from] to [to] in [tripPlaces]: a stop earlier or later, or
     * the destination into the middle, so a stop becomes where the trip ends.
     */
    fun moveStop(from: Int, to: Int) {
        val d = directions ?: return
        if (d.reversed || d.transit) return
        val places = tripPlaces(d)
        val moved = StopOrder.move(places, from, to)
        if (moved === places) return
        setTripPlaces(moved)
    }

    /** A new order for the whole trip: everything but the last is a stop, the last is where it ends. */
    private fun setTripPlaces(places: List<Place>) {
        val d = directions ?: return
        if (places.isEmpty()) return
        val end = places.last()
        val sameEnd = end.id == (d.original ?: d.destination).id
        // A new end loses the old one's entrance or car park, which belonged to that place.
        edit { it.copy(stops = places.dropLast(1), destination = if (sameEnd) it.destination else end,
            original = if (sameEnd) it.original else null, endNote = if (sameEnd) it.endNote else null) }
        stopOrderNote = null
        if (DemoScript.active) klog("KiteTrace", "stop order now ${tripPlaces(directions ?: return).joinToString(" > ") { it.name }}")
        reloadRoutes()
    }

    /** Working out the quickest order of the stops. */
    var stopOrderBusy by mutableStateOf(false); private set
    /** A word on the last "Best order": already the quickest, say. */
    var stopOrderNote by mutableStateOf<String?>(null)
    private var stopOrderAsk = 0

    /** Puts the stops in the quickest order from the start, keeping where the trip ends (GitHub #110). */
    fun bestStopOrder() {
        val d = directions ?: return
        if (d.reversed || d.transit || d.stops.size < 2 || stopOrderBusy) return
        val start = d.origin?.location ?: userLatLng ?: return
        val stops = d.stops
        val end = d.original ?: d.destination
        val ask = ++stopOrderAsk
        stopOrderBusy = true
        stopOrderNote = null
        scope.launch {
            val order = runCatching { StopOrder.bestOrder(start, stops.map { it.location }, end.location, d.mode) }.getOrNull()
            stopOrderBusy = false
            val now = directions ?: return@launch
            // The trip changed while this was worked out (a stop added, moved or removed): the answer is for another trip.
            if (ask != stopOrderAsk || now.stops.map { it.id } != stops.map { it.id } || (now.original ?: now.destination).id != end.id ||
                now.origin?.id != d.origin?.id || now.mode != d.mode || now.reversed || now.transit) return@launch
            if (order == null) {
                stopOrderNote = tr("Couldn't work out the quickest order just now")
                return@launch
            }
            if (order == stops.indices.toList()) {
                stopOrderNote = tr("Your stops are already in the quickest order")
                return@launch
            }
            setTripPlaces(order.map { stops[it] } + end)
            stopOrderNote = tr("Stops put in the quickest order")
        }
    }

    /** 0 leave now, 1 depart at, 2 arrive by. */
    fun setTransitTime(kind: Int, atMillis: Long) {
        edit { it.copy(transitTime = if (kind == 0) null else atMillis, arriveBy = kind == 2) }
        loadTransit()
    }

    fun showTransit() {
        edit { it.copy(transit = true) }
        // Trains and buses come as a list to pick from, so the panel opens up to show it.
        detent = SheetDetent.HALF
        // "Leave now" times found a while ago may have left already: look again.
        if (directions?.transitTime == null && nowMillis() - transitLoadedAt > 120_000) loadTransit()
        frameRoute()
    }

    fun selectTrip(i: Int) { edit { it.copy(trip = i) }; frameRoute() }

    fun selectRoute(i: Int) { edit { it.copy(selected = i) }; mapTick++ }

    fun reloadRoutes() {
        if (directions == null) return
        edit { it.copy(routes = emptyMap(), errors = emptyMap(), selected = 0, avoid = emptyList(), avoidNames = emptyList(), beforeAvoid = null) }
        loadAllModes()
    }

    /**
     * End the trip at [p] instead of the place picked (its main entrance, or a car park near it),
     * with [note] saying so; null goes back to the place itself.
     */
    fun endAt(p: LatLng?, note: String?) {
        val d = directions ?: return
        val place = d.original ?: d.destination
        if (p != null) {
            val dest = place.copy(location = p, name = if (note != null && note != "Main entrance") note else place.name)
            edit { it.copy(original = place, destination = dest, endNote = note) }
        } else {
            edit { it.copy(destination = place, original = null, endNote = null) }
        }
        reloadRoutes()
    }

    /** Start the trip from [p] instead of here; null goes back to your location. */
    fun setOrigin(p: Place?) {
        if (directions == null) return
        edit { it.copy(origin = p) }
        reloadRoutes()
    }

    /** "Avoid Bassett Avenue?" after tapping the planned route. */
    var avoidAsk by mutableStateOf<AvoidAsk?>(null)
    var avoidBusy by mutableStateOf(false)
    /** "Couldn't find a way round X", shown on the route screen itself (the map's notice sits under it). */
    var avoidFailed by mutableStateOf<String?>(null)
    var pickingOrigin by mutableStateOf(false)
    /** Waze reports found along the route being planned, shown as icons on it before you go. */
    var routeReports by mutableStateOf<List<WazeAlert>>(emptyList())
    /** The place whose Reviews tab to open (its stars were tapped). */
    var showReviews by mutableStateOf<String?>(null)

    /** The road under a tap on the planned route, to ask whether to avoid it. */
    fun askAvoid(tap: LatLng) {
        val d = directions ?: return
        if (d.transit || d.mode != TravelMode.DRIVE) return
        val r = d.route ?: return
        val hit = Geo.project(tap, r.polyline)
        if (hit.offset >= 60) return
        val total = Geo.length(r.polyline)
        // Not the very start or end: the trip has to begin and finish somewhere.
        if (hit.along <= 150 || hit.along >= total - 150) return
        val at = Geo.point(r.polyline, hit.along)
        val road = r.maneuvers.lastOrNull { it.alongMeters <= hit.along + 1 }?.road
        avoidAsk = AvoidAsk(at, road)
    }

    /** A way round the road just tapped: the road map's router kept off it, with turn-by-turn from the open router. */
    fun avoidRoad() {
        val ask = avoidAsk ?: return
        avoidAsk = null
        avoidFailed = null
        val d = directions ?: return
        val r = d.route ?: return
        if (r.polyline.size < 2) return
        val name = ask.road ?: "that road"
        val points = d.avoid + ask.point
        val via = (if (d.reversed) d.stops.reversed() else d.stops).map { it.location }
        val from = r.polyline.first(); val to = r.polyline.last()
        val destId = d.destination.id
        // A stop added, the trip reversed or the start changed while this was asked: its answer is stale.
        val asked = routesRequest
        avoidBusy = true
        scope.launch {
            val found = Directions.avoiding(from, to, via, points, settings.avoidHighways, settings.avoidTolls)
            avoidBusy = false
            if (directions?.destination?.id != destId || routesRequest != asked) return@launch
            if (found == null) {
                avoidFailed = tr("Couldn't find a way round %s", if (ask.road == null) tr("that road") else name) + "."
                return@launch
            }
            if (directions?.mode != TravelMode.DRIVE) return@launch
            edit { it.copy(beforeAvoid = it.beforeAvoid ?: it.routes[TravelMode.DRIVE], avoid = points, avoidNames = it.avoidNames + name,
                routes = it.routes + (TravelMode.DRIVE to listOf(found)), selected = 0) }
            frameRoute()
        }
    }

    /** Back to the routes from before any road was avoided. */
    fun undoAvoid() {
        val before = directions?.beforeAvoid ?: return
        edit { it.copy(routes = it.routes + (TravelMode.DRIVE to before), avoid = emptyList(), avoidNames = emptyList(), beforeAvoid = null, selected = 0) }
        frameRoute()
    }

    private fun loadAllModes() {
        val d = directions ?: return
        val me = d.origin?.location ?: userLatLng
        if (me == null) {
            val why = if (location.denied) LOCATION_OFF_TEXT
                else if (location.systemOff) "Location is off on this phone. Turn it on in Settings to get directions from where you are."
                else "Waiting for your location…"
            // Any routes or trips still on their way are from the old start: they mustn't land now.
            routesRequest++
            transitRequest++
            edit { it.copy(loading = emptySet(), errors = TravelMode.entries.associateWith { why }, tripsError = why, trips = emptyList()) }
            if (!location.denied) {
                location.start()
                scope.launch {
                    repeat(40) { if (userLatLng == null) delay(250) }
                    if (userLatLng != null && directions?.destination?.id == d.destination.id && directions?.routes?.isEmpty() == true) reloadRoutes()
                }
            }
            return
        }
        // No signal: routes are worked out online, so say so at once instead of a spinner that
        // never ends, and look again by itself as soon as the signal is back.
        if (!Connectivity.online) {
            val why = NO_SIGNAL_TEXT
            routesRequest++
            edit { it.copy(loading = emptySet(), errors = TravelMode.entries.associateWith { why }, tripsError = why, trips = emptyList()) }
            val id = d.destination.id
            scope.launch {
                snapshotFlow { Connectivity.online }.first { it }
                if (directions?.destination?.id == id && directions?.routes?.values?.all { it.isEmpty() } != false) reloadRoutes()
            }
            return
        }
        val (from, to) = if (d.reversed) d.destination.location to me else me to d.destination.location
        val via = (if (d.reversed) d.stops.reversed() else d.stops).map { it.location }
        routesRequest++
        val req = routesRequest
        val hw = settings.avoidHighways; val tolls = settings.avoidTolls; val google = !settings.noGoogle
        // Already driving (asked at a red light, say): no route that starts with a U-turn.
        val moving = location.last?.let { l -> if (l.speed >= 4 && l.courseKnown) l.course else null }
        val heading = if (d.previewOnly) null else moving
        // The way of travel that is showing goes first; the others start once it has answered (or
        // after 20 s), so a long trip's three answers are not all worked through at once.
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        // A phone can say it's online with almost no signal (one bar, a dead car park, Wi-Fi with no
        // internet): then the answers just don't come. After 10 s the card says the signal looks weak.
        edit { it.copy(slow = false) }
        // Set once the check below hears the internet answer: a slow route then isn't "No signal".
        var reachable = false
        scope.launch {
            delay(10_000)
            if (routesRequest != req || directions?.mode !in (directions?.loading ?: emptySet())) return@launch
            edit { it.copy(slow = true) }
            // Then a tiny check that the internet answers at all. Nothing within 6 s: say "No signal"
            // now rather than spin on, and look again by itself every 15 s.
            // Two servers Kite uses anyway, asked at once: one slow or busy server alone isn't "No signal".
            val answered = app.kite.core.deadline(8.0) {
                coroutineScope {
                    val ok = CompletableDeferred<Boolean>()
                    val probes = listOf("https://routing.openstreetmap.de/", "https://tiles.openfreemap.org/")
                        .map { u -> launch { if (app.kite.core.Http.getOrNull(u) != null) ok.complete(true) } }
                    launch { probes.joinAll(); ok.complete(false) }
                    ok.await().also { coroutineContext.cancelChildren() }
                }
            } == true
            // The internet answers: only the route server is slow, so the "signal looks weak" hint goes again.
            klog("KiteTrace", "routes: internet check after 10 s: ${if (answered) "answered" else "no answer in 8 s"}")
            if (answered) { reachable = true; if (routesRequest == req) edit { it.copy(slow = false) } }
            val m = directions?.mode ?: return@launch
            if (answered || routesRequest != req || m !in (directions?.loading ?: emptySet())) return@launch
            klog("KiteTrace", "routes: no answer from the internet after 18 s, showing No signal")
            edit { it.copy(loading = it.loading - m, errors = it.errors + (m to NO_SIGNAL_TEXT), slow = false) }
            val id = d.destination.id
            delay(15_000)
            if (routesRequest == req && directions?.destination?.id == id && directions?.routes?.values?.all { it.isEmpty() } != false) reloadRoutes()
        }
        for (m in TravelMode.entries.sortedBy { it != d.mode }) {
            edit { it.copy(loading = it.loading + m) }
            scope.launch {
                if (m != d.mode) kotlinx.coroutines.withTimeoutOrNull(20_000) { first.await() }
                val started = nowMillis()
                // A cap, so a weak or dropped connection can't leave it loading for ever: 30 s for the
                // way of travel on screen (a long UK trip answers in well under 15 s), 60 s for the others.
                var timedOut = false
                // A trip across countries (London to Rome) takes longer to work out: 60 s for that.
                val long = from.distanceTo(to) > 400_000
                val r = kotlinx.coroutines.withTimeoutOrNull(if (m == d.mode && !long) 30_000L else 60_000L) {
                    runCatching {
                        Directions.routes(from, to, m, hw, tolls, google, via, if (m == TravelMode.DRIVE) heading else null, alternatives = true)
                    }.getOrElse { Directions.Result(emptyList(), it.message) }
                } ?: Directions.Result(emptyList(), null).also { timedOut = true }
                val noSignal = r.routes.isEmpty() && r.reason == null && ((timedOut && !reachable) || !Connectivity.online || looksOffline(r.error))
                if (m == d.mode) first.complete(Unit)
                klog("KiteTrace", "routes $m: ${r.routes.size} in ${nowMillis() - started} ms (${Directions.note(m)})")
                if (directions?.destination?.id != d.destination.id || routesRequest != req) return@launch
                edit {
                    var e = it.errors
                    // Why, when Kite can tell (too far, no road all the way, offline); otherwise the plain words.
                    // Routes after all (the "No signal" check gave up first on a slow answer): that word goes.
                    if (r.routes.isNotEmpty()) e = e - m
                    if (r.routes.isEmpty()) e = e + (m to if (noSignal) NO_SIGNAL_TEXT else Connectivity.explain(r.reason
                        ?: if (r.error == "No route found.") "No route found." else "Couldn't get a route just now. Try again in a moment."))
                    // The fastest first, so it's the one picked (a bike route marked "Slower route" was picked
                    // while one 5 min faster sat below it).
                    it.copy(loading = it.loading - m, routes = it.routes + (m to r.routes.sortedBy { x -> x.durationSeconds }), errors = e,
                        slow = if (m == it.mode) false else it.slow)
                }
                // No signal on the way of travel on screen: look again by itself every 15 s while
                // this trip's card is open with nothing on it, until the signal comes back.
                if (noSignal && m == d.mode) {
                    val id = d.destination.id
                    scope.launch {
                        delay(15_000)
                        if (Connectivity.online && routesRequest == req && directions?.destination?.id == id && directions?.routes?.values?.all { it.isEmpty() } != false) reloadRoutes()
                    }
                }
                if (m == directions?.mode) {
                    frameRoute()
                    if (autoStart && r.routes.isNotEmpty()) {
                        autoStart = false
                        startNavigation()
                    }
                }
            }
        }
        loadTransit()
    }

    /** Transit trips for the current trip, leaving now or at the picked time. */
    fun loadTransit() {
        val d = directions ?: return
        val me = d.origin?.location ?: userLatLng ?: return
        transitLoadedAt = nowMillis()
        // A new request either way, so one still loading can't put back trips without the stops.
        transitRequest++
        // The planner can't go via stops: rather say so than show trains for a different trip.
        if (d.stops.isNotEmpty()) {
            edit { it.copy(trips = emptyList(), tripsError = "Public transport can't go via stops. Remove the stops to see trains and buses.") }
            return
        }
        val (from, to) = if (d.reversed) d.destination.location to me else me to d.destination.location
        val destId = d.destination.id
        val req = transitRequest
        edit { it.copy(trips = null, tripsError = null, trip = 0) }
        scope.launch {
            try {
                val trips = Transitous.plan(from, to, d.transitTime, d.arriveBy)
                if (directions?.destination?.id != destId || transitRequest != req) return@launch
                edit { it.copy(trips = trips, tripsError = if (trips.isEmpty()) "No transit trips found here." else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (directions?.destination?.id != destId || transitRequest != req) return@launch
                edit { it.copy(trips = emptyList(), tripsError = Connectivity.explain("Couldn't reach the transit planner.")) }
            }
            if (directions?.transit == true) frameRoute()
        }
    }

    fun frameRoute() {
        directions?.pickedTrip?.let { t ->
            if (t.path.size >= 2) frame(t.path, bottomFraction = 0.42f)
            mapTick++
            return
        }
        val d = directions ?: run { mapTick++; return }
        val r = d.route ?: run { mapTick++; return }
        // Every route in view (the grey ones too), so picking another one doesn't make the map jump.
        val all = if (nav == null) d.current.flatMap { it.polyline } else r.polyline
        // The slim one-row top bar when there are no stops and you start where you are; the full box otherwise.
        val top = if (d.stops.isEmpty() && d.origin == null) 120 else 170 + d.stops.size * 42
        // The pins too (the flag where you are on a swapped trip sits a little off the road's end).
        val pins = listOfNotNull(if (d.reversed) userLatLng else null, d.origin?.location, d.destination.location)
        frame(all.ifEmpty { r.polyline } + pins, bottomFraction = 0.34f, top = top)
    }

    /** Police risk within about a kilometre of you, from remembered and live Waze police reports. */
    fun updateAreaRisk(live: List<WazeAlert>) {
        val fix = location.last
        if (!settings.wazeOn || !settings.policeRisk || !settings.wazePolice || location.reducedAccuracy || fix == null ||
            fix.accuracy > 200 || fix.ageMs > 120_000) { areaRisk = null; return }
        val here = fix.coord
        val d = 0.0096 / max(cos(here.lat * PI / 180), 0.2) * 0.62
        val line = listOf(LatLng(here.lat, here.lng - d), LatLng(here.lat, here.lng + d))
        val near = live.count { it.kind == WazeAlert.Kind.POLICE && it.location.distanceTo(here) < 1_500 }
        areaRisk = PoliceRisk.score(line, WazeHistory.reports, near, radius = 900.0)
    }

    // Navigation

    fun startNavigation() {
        // A quick double tap on Go (the route screen stays tappable while it slides away) mustn't start a second trip.
        if (nav != null) return
        val d = directions ?: return
        val route = d.route ?: return
        if (d.previewOnly) return
        if (!d.transit) lastMode = d.mode
        forgetRoutePlan()
        endCruise()
        val n = Navigator(route, d.destination, d.stops, scope)
        // Roads tapped away on the plan stay avoided when the way is worked out again on the drive.
        if (d.mode == TravelMode.DRIVE) n.avoid = d.avoid
        nav = n
        n.onFinished = { if (nav === n) endNavigation() }
        // In a tunnel the Navigator carries on along the route by itself: move the arrow with it.
        n.onEstimate = { f ->
            if (nav === n) {
                n.handle(f, estimated = true)
                followCamera(n, f, animated = true)
                driveNote(n)
                mapTick++
            }
        }
        resumeOffer = null
        rememberTrip(n)
        location.setNavigating(true)
        DriveSession.start(n.destination.name, quiet = !settings.notifications)
        location.last?.let { n.handle(it); followCamera(n, it, animated = false) }
    }

    /**
     * Kite was closed for good (swiped away, not just left for another app): a trip under way ends
     * by itself, so nothing is left on the lock screen and there's no "carry on?" next time.
     */
    fun appClosed() {
        if (nav != null) endNavigation()
        resumeOffer = null
        settings.trip = null
    }

    fun endNavigation() {
        nav?.stop()
        glide.stop()
        nav = null
        settings.trip = null
        location.setNavigating(false)
        DriveSession.stop()
        directions = null
        showSteps = false
        browseLook = MapLook.NORTH
        browseFollowing = false
        resetCamera(zoomOut = true)
        mapTick++
    }

    /** The trip sheet's Routes button: ask for the other ways from here and pull the map back to show them. */
    fun showRouteChoices() {
        val n = nav ?: return
        n.onChoices = {
            if (nav === n) {
                val left = n.progress?.let { Geo.slice(n.route.polyline, it.alongMeters, Geo.length(n.route.polyline)) } ?: n.route.polyline
                frame(left + (n.choices ?: emptyList()).flatMap { it.polyline }, bottomFraction = 0.25f, top = 250)
                mapTick++
            }
        }
        n.findChoices()
        overviewNav()
    }

    fun takeRouteChoice(i: Int) {
        val n = nav ?: return
        n.takeChoice(i)
        recenterNav()
        mapTick++
    }

    fun closeRouteChoices() {
        nav?.closeChoices()
        recenterNav()
        mapTick++
    }

    fun recenterNav() {
        val n = nav ?: return
        n.closeChoices()
        n.following = true
        location.last?.let { followCamera(n, it, animated = true) }
    }

    /** Show the whole remaining trip; the camera stops following until re-centered. */
    fun overviewNav() {
        val n = nav ?: return
        n.following = false
        val line = n.progress?.let { Geo.slice(n.route.polyline, it.alongMeters, Geo.length(n.route.polyline)) } ?: n.route.polyline
        frame(line, bottomFraction = 0.25f, top = 200)
    }

    private fun locationChanged(f: Fix) {
        if (location.reducedAccuracy || f.accuracy > 200) areaRisk = null
        val n = nav ?: run { cruiseCheck(f); followBrowse(f, entering = false); return }
        // A rough spot the trip set aside (GPS gap): the arrow stays with the trip's own estimate.
        if (!n.handle(f)) return
        followCamera(n, f, animated = true)
        tripCheck(n)
        driveNote(n)
        mapTick++
    }

    /**
     * Driving with no route: after a few seconds above about 15 mph with nothing open, switch to the
     * driving view (speed, limit, cameras, road name). Opening a place or a route, or parking, ends it.
     */
    private fun cruiseCheck(f: Fix) {
        cruise?.let { c ->
            if (directions != null || selected != null || results.isNotEmpty()) { endCruise(); return }
            c.handle(f)
            cruiseCamera(f, jump = false)
            mapTick++
            return
        }
        // After the ✕, wait until the car has stood still a minute before offering it again.
        if (cruiseClosed) {
            if (f.speedKnown && f.speed < 1.5) {
                val t = cruiseClosedStill ?: f.timeMillis.also { cruiseClosedStill = it }
                if (f.timeMillis - t > 60_000) cruiseClosed = false
            } else cruiseClosedStill = null
            return
        }
        // Searching (box open, a search running or voice listening) holds it off too: after
        // ending a trip on the move it used to jump in mid-search (Matteo, 2026-12-29).
        // A box tapped open by mistake and left empty stops counting after 30 s, so it can't keep it away forever.
        val boxBusy = searchFocused && (query.isNotBlank() || f.timeMillis - searchFocusedAt < 30_000 || searchFocusedAt == 0L)
        val searchBusy = boxBusy || dictating || openSearch || searching || OfflineMaps.picking
        if (!settings.autoDrive || tab != AppTab.MAP || directions != null || selected != null || results.isNotEmpty() || picking != null || searchBusy) {
            movingSince = null
            return
        }
        val (go, since) = Cruise.shouldStart(f, movingSince)
        movingSince = since
        if (go) startCruise(f)
    }

    private fun startCruise(f: Fix) {
        val c = Cruise(scope)
        cruise = c
        c.onParked = { if (cruise === c) endCruise() }
        movingSince = null
        location.setNavigating(true)
        // Android stops a while-in-use app's location soon after it leaves the screen unless a drive
        // notification keeps it going: without this, camera warnings went quiet with Kite behind
        // another app (iOS keeps going through setNavigating alone). Quiet: no turns to show.
        DriveSession.start("", quiet = true)
        browseLook = MapLook.TILTED
        browseFollowing = true
        showLayers = false
        c.handle(f)
        cruiseCamera(f, jump = true)
        mapTick++
    }

    /**
     * The driving view with no route: the car low on the screen like on a trip, gliding between fixes.
     * In town the same closeness as always (the glide's 240 m equals the old 190 m, as it zooms in a
     * little on the tilted map); faster than about 30 mph it pulls back with speed the way a trip does,
     * to about 420 m at 70 mph, so more of the road ahead shows (Matteo's pick B, 2026-12-13).
     */
    private fun cruiseCamera(f: Fix, jump: Boolean) {
        // Called even while the map is moved by hand: the car keeps moving, only the camera stays put.
        val trip = NavZoom.view(f.speed, null, null, driving = true).applying(settings.mapZoom, browseLook)
        glide.look = browseLook
        glide.cruise(f, max(240.0 * settings.mapZoom.scale, trip.across * 1.3), trip.pitch, jump)
    }

    /**
     * The driving view's search button: back to the map with the search box open and the keyboard up.
     * Not like the ✕: the driving view comes back by itself if you back out of search and keep driving.
     */
    fun searchFromCruise() {
        if (cruise == null) return
        tab = AppTab.MAP
        // The offline area picker covers the map page: no search box to open under it.
        if (!OfflineMaps.picking) openSearch = true
        endCruise()
    }

    /** Back to the map; [closed] is the ✕, which keeps it away until the next stop. */
    fun endCruise(closed: Boolean = false) {
        val c = cruise ?: return
        c.stop()
        cruise = null
        movingSince = null
        if (closed) { cruiseClosed = true; cruiseClosedStill = null }
        if (nav == null) {
            glide.stop()
            location.setNavigating(false)
            DriveSession.stop()
            browseLook = MapLook.NORTH
            browseFollowing = false
            if (directions == null && selected == null) resetCamera(zoomOut = true)
        }
        mapTick++
    }

    fun recenterCruise() {
        if (cruise == null) return
        val f = location.last ?: return
        browseFollowing = true
        cruiseCamera(f, jump = false)
    }

    /** The next turn and arrival time on the lock screen: Android's drive notification, the iPhone's Live Activity. */
    private fun driveNote(n: Navigator) {
        if (n.progress == null || !settings.notifications) return
        DriveSession.show(TurnStates.of(n))
    }

    private fun tripCheck(n: Navigator) {
        if (n.arrived) {
            if (settings.trip != null) settings.trip = null
        } else if (nowMillis() - tripSavedAt > 60_000 || settings.trip?.stops?.map { it.id } != n.stops.map { it.id } ||
            settings.trip?.destination?.id != n.destination.id) {
            // A stop reached, or the order changed on the way: "Carry on" after a restart keeps the new order.
            if (settings.trip?.destination?.id != n.destination.id) DriveSession.rename(n.destination.name)
            rememberTrip(n)
        }
    }

    private fun followCamera(n: Navigator, f: Fix, animated: Boolean) {
        val p = n.progress
        // Further out on long stretches, closer in and flatter just before a turn (see NavZoom).
        // Then the zoom setting (Closer, Normal, Wider) and the 3D, 2D or north-up button.
        val view = NavZoom.view(f.speed, p?.distanceToNext, n.nextManeuver?.type, n.route.mode == TravelMode.DRIVE)
            .applying(settings.mapZoom, settings.driveLook)
        glide.look = settings.driveLook
        glide.fix(n, f, view.across, view.pitch, jump = !animated)
    }

    /** The map button while driving: 3D, then 2D, then north up. Kept for the next drive. */
    fun cycleDriveLook() {
        settings.driveLook = settings.driveLook.next
        val n = nav ?: return
        n.following = true
        location.last?.let { followCamera(n, it, animated = true) }
    }

    /**
     * The map button off a route. North up with the map turned by hand: face north first, like the
     * compass it replaces. Otherwise on to the next of 3D, 2D and north up.
     */
    fun cycleBrowseLook() {
        if (browseLook == MapLook.NORTH && mapHeading != 0.0) {
            map?.let { m -> MapCam.animate(m, CameraPosition.Builder(m.cameraPosition).bearing(0.0).build(), ms = 300) }
            return
        }
        browseLook = browseLook.next
        if (browseLook == MapLook.NORTH) {
            browseFollowing = false
            resetCamera()
            return
        }
        val loc = location.last
        if (loc == null) {
            if (location.denied) LocationService.openSettings() else location.start()
            return
        }
        browseFollowing = true
        followBrowse(loc, entering = true)
    }

    /**
     * In 3D or 2D off a route, keeps you in the middle with the map facing the way you're going, as you
     * move. Pinching to zoom is kept; dragging the map, or opening a place, stops it until Centre on me.
     */
    private fun followBrowse(f: Fix, entering: Boolean) {
        val m = map ?: return
        if (!browseFollowing || browseLook == MapLook.NORTH || nav != null) return
        if (cruise != null) { if (entering) cruiseCamera(f, jump = false); return }
        if (!entering && (selected != null || results.isNotEmpty() || directions != null)) return
        val course = if (f.courseKnown && f.speed > 2) f.course else m.cameraPosition.bearing
        val tilted = browseLook == MapLook.TILTED
        val zoom = if (entering) MapCam.zoomFor(if (tilted) 190.0 else 240.0, f.lat, mapWidthDp) else m.cameraPosition.zoom
        val tilt = if (tilted) (if (entering) 50.0 else max(m.cameraPosition.tilt, 30.0)) else 0.0
        val pos = CameraPosition.Builder().target(f.coord).zoom(zoom).tilt(tilt).bearing(course).build()
        MapCam.animate(m, pos, ms = if (entering) 600 else 900)
    }

    // Map

    fun centerOnUser() {
        val m = map
        val loc = location.last
        if (m == null || loc == null) {
            if (location.denied) LocationService.openSettings() else location.start()
            return
        }
        // In 3D or 2D, Centre on me picks up following again.
        if (browseLook != MapLook.NORTH && nav == null) {
            browseFollowing = true
            followBrowse(loc, entering = true)
            return
        }
        MapCam.animate(m, CameraPosition.Builder().target(loc.coord).zoom(MapCam.zoomFor(1200.0, loc.lat, mapWidthDp))
            .tilt(0.0).bearing(0.0).build(), ms = 500)
    }

    private fun resetCamera(zoomOut: Boolean = false) {
        val m = map ?: return
        val c = m.cameraPosition
        // Out of the close driving zoom too, onto the place card's place when there is one, so the map
        // doesn't stay at street level after a trip ends.
        val b = CameraPosition.Builder(c).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0)
        if (zoomOut) { b.zoom(minOf(c.zoom, 15.0)); selected?.location?.let { b.target(it) } }
        MapCam.animate(m, b.build(), ms = 600)
    }

    /** A spot on the map, close up (a report along the route). */
    fun showSpot(p: LatLng) {
        val m = map ?: return
        browseFollowing = false
        MapCam.animate(m, CameraPosition.Builder().target(p).zoom(15.0).build(), ms = 500)
    }

    fun frame(points: List<LatLng>, bottomFraction: Float = 0.45f, top: Int = 130) {
        val m = map ?: return
        if (points.isEmpty()) return
        // Showing a place or a route: stop following, or the next fix would pull the map away.
        browseFollowing = false
        if (nav == null) browseLook = MapLook.NORTH
        if (points.size == 1) {
            MapCam.animate(m, CameraPosition.Builder().target(points[0]).zoom(MapCam.zoomFor(1200.0, points[0].lat, mapWidthDp))
                .tilt(0.0).bearing(0.0).build(), ms = 300)
            return
        }
        val b = LatLngBounds.Builder().apply { points.forEach { include(it) } }.build()
        MapCam.fit(m, scope, b, intArrayOf(40, top, 40, (mapHeightDp * bottomFraction + 20).toInt()), ms = 600)
    }

    companion object {
        const val LOCATION_OFF_TEXT = "Location is off for Kite. Turn it on in Settings to get directions from where you are."
    }
}

/** Street View asked for from a place: where, and what to call it. */
data class StreetViewRequest(val name: String, val pano: StreetView.Panorama, val heading: Double)

/** What the trip card says when routes can't be fetched for lack of signal. */
const val NO_SIGNAL_TEXT = "No signal. Routes need the internet; the offline map still shows where you are. Kite will look again when the signal is back."

/** Whether a failed route ask's words mean the phone couldn't reach the internet (no signal, timed out, no such host). */
internal fun looksOffline(error: String?): Boolean {
    val e = error?.lowercase() ?: return false
    return listOf("offline", "timed out", "timeout", "network", "connect", "unable to resolve", "unknownhost", "host", "-1009", "-1001", "-1004", "-1005", "-1020", "not connected", "socket")
        .any { it in e }
}
