package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

enum class UnitsMode(val label: String) {
    AUTO("Automatic"), METRIC("Kilometers"), IMPERIAL("Miles and feet"), YARDS("Miles and yards (UK)")
}

/** Everything in Settings, kept between launches. Each value is Compose state, so screens redraw when it changes. */
object AppSettings {
    private val d: PrefStore by lazy { PrefStore("settings") }

    private class Pref<T>(val key: String, val read: (PrefStore) -> T, val write: (PrefStore, T) -> Unit) :
        ReadWriteProperty<Any?, T> {
        private var state: androidx.compose.runtime.MutableState<T>? = null
        private fun s() = state ?: mutableStateOf(read(d)).also { state = it }
        init { all.add(this) }
        /** Read again from the store (after a backup was put back). */
        fun reload() { state?.value = read(d) }
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = s().value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            s().value = value
            write(d, value)
        }
    }

    private val all = mutableListOf<Pref<*>>()
    /** Not part of a backup: the half-driven trip belongs to this phone and this moment. */
    private val notBackedUp = setOf("trip", "geminiKey", "smartGoogle", "offlineIssue", "offlineIssueGone", "offlineAreas", "offlineRemoving", "offlineTidiedDay", "offlineKeptMb", "offlineRelabelled", "offlineCompleted", "offlineShown")

    /**
     * Kept when a backup leaves them out: places, history, the one-time welcome and Waze questions, and
     * the answers to those (a restore must not quietly bring Google back, or drop Waze and never ask again).
     */
    private val keptIfMissing = setOf("home", "work", "parking", "saved", "folders", "folderMembers", "recents", "smartRecents", "recentPlaces", "welcomed", "wazeAsked", "noGoogle", "waze")

    /** Every saved setting as it is stored (Boolean, Int, String or a Set of Strings), for the backup file. */
    fun exportValues(): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        for (key in all.map { it.key }.distinct().filter { it !in notBackedUp && d.contains(it) }) {
            // The store doesn't say what kind a value is, and reading it as the wrong kind fails on Android.
            out[key] = when (kinds[key]) {
                'b' -> d.getBoolean(key, false)
                'i' -> d.getInt(key, 0)
                'S' -> d.getStringSet(key)
                else -> d.getString(key)
            }
        }
        return out
    }

    /** Settings stored as a Boolean ('b'), an Int ('i') or a set of Strings ('S'); the rest are Strings. */
    private val kinds = mutableMapOf<String, Char>()

    /**
     * Puts a backup's settings in place. Saved places are added to the ones already here, never
     * swapped for them; everything else takes the backup's value. Unknown names (a newer Kite) are skipped.
     */
    fun importValues(values: Map<String, Any>) {
        val mine = saved
        val mineFolders = folders
        val mineMembers = folderMembers
        val known = all.map { it.key }.toSet()
        for ((key, v) in values) {
            if (key !in known || key in notBackedUp) continue
            when {
                v is Boolean && kinds[key] == 'b' -> d.putBoolean(key, v)
                v is Int && kinds[key] == 'i' -> d.putInt(key, v)
                v is String && kinds[key] == null -> d.putString(key, v)
                v is Set<*> && kinds[key] == 'S' -> d.putStringSet(key, v.filterIsInstance<String>().toSet())
            }
        }
        // A setting the backup's phone never changed isn't in the file: it was at its default there, so
        // it goes back to the default here too ("Settings on this phone change to the backup's").
        // Places, history and "already asked" marks are this phone's own and stay.
        if (values.keys.any { it in known && it !in notBackedUp }) {
            for (key in known) if (key !in values && key !in notBackedUp && key !in keptIfMissing) d.remove(key)
        }
        all.forEach { it.reload() }
        val theirs = saved
        saved = theirs + mine.filter { m -> theirs.none { it.matchesNearby(m) } }
        // Folders join up the same way: theirs and mine, never one swapped for the other.
        val (f, m) = SavedFolders.merge(mineFolders, mineMembers, mine, folders, folderMembers, saved)
        folders = f; folderMembers = m
    }

    /** Adds [places] to Saved, skipping any already there. Says how many were new. */
    fun addSaved(places: List<Place>): Int {
        val fresh = mutableListOf<Place>()
        for (p in places) if (saved.none { it.matchesNearby(p) } && fresh.none { it.matchesNearby(p) }) fresh.add(p)
        if (fresh.isNotEmpty()) saved = saved + fresh
        return fresh.size
    }

    private fun bool(key: String, def: () -> Boolean) =
        Pref(key, { if (it.contains(key)) it.getBoolean(key, false) else def() }, { e, v -> e.putBoolean(key, v) }).also { kinds[key] = 'b' }
    private fun bool(key: String, def: Boolean = false) = bool(key) { def }
    private fun int(key: String, def: Int) = Pref(key, { it.getInt(key, def) }, { e, v -> e.putInt(key, v) }).also { kinds[key] = 'i' }
    private fun place(key: String) = Pref(key, { p -> p.getString(key)?.let { PlaceCodec.decode(it) } },
        { e, v -> if (v == null) e.remove(key) else e.putString(key, PlaceCodec.encode(v)) })
    private fun places(key: String) = Pref(key, { p -> p.getString(key)?.let { PlaceCodec.decodeList(it) } ?: emptyList() },
        { e, v -> e.putString(key, PlaceCodec.encodeList(v)) })

    var theme: ThemeMode by Pref("theme", { p -> ThemeMode.entries.firstOrNull { it.name == p.getString("theme") } ?: ThemeMode.SYSTEM },
        { e, v -> e.putString("theme", v.name) })
    var units: UnitsMode by Pref("units", { p -> UnitsMode.entries.firstOrNull { it.name == p.getString("units") } ?: UnitsMode.AUTO },
        { e, v -> e.putString("units", v.name) })
    var voice by bool("voice", true)
    /** The voice button's middle setting, "Alerts only": remembered with `voice`, so the next drive starts the same. */
    var voiceAlertsOnly by bool("voiceAlertsOnly")
    /**
     * The voice picked in Settings › Driving › Voice (0.9.1): Apple's voice identifier, or the Android speech
     * app's voice name. Empty = Automatic, the best-sounding one. A voice that is gone, or speaks another
     * language than the one Kite speaks in now, counts as Automatic.
     */
    var voiceId: String by Pref("voiceId", { p -> p.getString("voiceId") ?: "" }, { e, v -> if (v.isEmpty()) e.remove("voiceId") else e.putString("voiceId", v) })
    /** The picked voice's name for the Driving page's row, so that page needn't ask the phone for its voices. */
    var voiceName: String by Pref("voiceName", { p -> p.getString("voiceName") ?: "" }, { e, v -> if (v.isEmpty()) e.remove("voiceName") else e.putString("voiceName", v) })
    var traffic by bool("traffic", true)
    /** The next turn on the lock screen while driving (the iPhone's Live Activity, Android's notification). */
    var notifications by bool("notifications", true)
    var satellite by bool("satellite")
    /** Hill shading, and metro/rail lines in their colors. */
    var terrain by bool("terrain")
    var transitLines by bool("transitLines")
    var avoidTolls by bool("avoidTolls")
    var avoidHighways by bool("avoidHighways")
    var avoidFerries by bool("avoidFerries")
    /** "Use Kite without Google": search and routes from open data only. */
    var noGoogle by bool("noGoogle")
    var speedCameras by bool("speedCameras", true)
    var surveillanceCameras by bool("surveillanceCameras")
    var plateCameras by bool("plateCameras", true)
    /** Cameras at traffic lights, from Waze's map: shown with their own marker and a card, never spoken. */
    var redLightCameras by bool("redLightCameras", true)
    /** Say "Speed camera ahead" while navigating. On for everyone, in every country (Matteo's call, 0.9.0). */
    var cameraWarnings by bool("cameraWarnings", true)
    /** Say so when driving over the posted limit. Off by default, like Vela. */
    var speedingAlert by bool("speedingAlert")
    /** How close the driving map sits: Closer, Normal (as Kite always was) or Wider. */
    var mapZoom: MapZoom by Pref("mapZoom", { p -> MapZoom.of(p.getString("mapZoom")) }, { e, v -> e.putString("mapZoom", v.name) })
    /** The driving map's 3D, 2D or north-up choice from the map button, kept for the next drive. */
    var driveLook: MapLook by Pref("driveLook", { p -> MapLook.of(p.getString("driveLook")) }, { e, v -> e.putString("driveLook", v.name) })
    /** Live reports from Waze drivers. Off until the person says yes on the Waze screen. */
    var waze by bool("waze")
    var wazeAsked by bool("wazeAsked")
    var wazeKinds: Set<WazeAlert.Kind> by Pref("wazeKinds",
        { p -> p.getStringSet("wazeKinds")?.mapNotNull { k -> WazeAlert.Kind.entries.firstOrNull { it.key == k } }?.toSet()
            ?: setOf(WazeAlert.Kind.POLICE, WazeAlert.Kind.ACCIDENT, WazeAlert.Kind.HAZARD, WazeAlert.Kind.WEATHER) },
        { e, v -> e.putStringSet("wazeKinds", v.map { it.key }.toSet()) }).also { kinds["wazeKinds"] = 'S' }
    var wazeOnMap by bool("wazeOnMap", true)
    var wazeVoice by bool("wazeVoice", true)
    /** Reports older than this are ignored, in minutes; 0 keeps everything Waze still lists. */
    var wazeMaxAge by int("wazeMaxAge", 120)
    /** The police heat map: on from the start, browsing and driving (Matteo: "heat map always on"). */
    var wazeHeatmap by bool("wazeHeatmap", true)
    var policeRisk by bool("policeRisk", true)
    var policeAircraft by bool("policeAircraft")
    var parkingButton by bool("parkingButton", true)
    /** Switch to the driving view by itself when you set off with no route (and back once parked). */
    var autoDrive by bool("autoDrive", true)
    /** "My car meets the rules": clean air zones on a route aren't flagged. */
    var cleanCar by bool("cleanCar")
    /** The drive in progress, kept so it can be offered again if the app closes halfway. */
    var trip: SavedTrip? by Pref("trip", { p -> p.getString("trip")?.let { SavedTrip.decode(it) } },
        { e, v -> if (v == null) e.remove("trip") else e.putString("trip", v.encode()) })
    /** Live camera photos (GitHub #15): camera dots on the map, and the cameras along a route before you go. */
    var liveCams by bool("liveCams", true)
    /** UK road traffic cameras (National Highways, TfL, Traffic Scotland, Traffic Wales, TrafficWatch NI). */
    var liveRoadCams by bool("liveRoadCams", true)
    /** Windy's scenic webcams, worldwide. */
    var liveWebcams by bool("liveWebcams", true)
    /** The row of camera photos along the route, before pressing Go. */
    var liveCamsOnRoute by bool("liveCamsOnRoute", true)
    /** Keep finished trips in "My drives" (on the phone only). */
    var driveLog by bool("driveLog", true)
    /** Smart search: the "Ask" row for a wish typed in your own words. */
    var smartFind by bool("smartFind", true)
    /**
     * Google's AI for Smart search is gone (0.8.12): Google stopped letting new free keys use it.
     * A key saved by 0.8.8 to 0.8.11 is wiped from the phone, once, at launch.
     */
    fun forgetGoogleAiKey() {
        d.remove("geminiKey")
        if (Secrets.get("geminiKey") != null) Secrets.set("geminiKey", null)
        d.remove("smartGoogle")
    }
    /** Which issue of the map's tiles the offline downloads hold ("" with none), and the downloads' ids. */
    var offlineIssue: String by Pref("offlineIssue", { it.getString("offlineIssue") ?: "" }, { e, v -> e.putString("offlineIssue", v) })
    /** An issue of the map's tiles the server was found to have dropped (the map then uses the newest). */
    var offlineIssueGone: String by Pref("offlineIssueGone", { it.getString("offlineIssueGone") ?: "" }, { e, v -> e.putString("offlineIssueGone", v) })
    /**
     * Big downloads being removed (0.9.1): kept so a removal cut short by closing Kite is finished next
     * time, instead of the missing pieces being fetched again.
     */
    var offlineRemoving: List<String> by Pref("offlineRemoving", { p -> p.getString("offlineRemoving")?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("offlineRemoving", Json.write(v)) })
    /** When the map's store last had its leftover space given back (0.9.1), so it's done at most weekly. */
    var offlineTidied by int("offlineTidiedDay", 0)
    /** What the downloads take, in MB, as last seen: lets the next launch tell leftovers from downloads before they're listed. */
    var offlineKeptMb by int("offlineKeptMb", 0)
    /** Downloads were found holding an older issue than they said (0.9.1 repair): keep offering the update until one is made. */
    var offlineRelabelled by bool("offlineRelabelled")
    /**
     * Download copies the map engine has said are complete, as "id@madeAt=bytes/tileBytes" (0.9.1). On
     * Android its first word after a relaunch can be a part count: without this a finished area went
     * back to "Updating 0%" and was fetched over again.
     */
    var offlineDone: List<String> by Pref("offlineCompleted", { p -> p.getString("offlineCompleted")?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("offlineCompleted", Json.write(v)) })
    /** The highest percent each area's bar has shown for the issue it's fetching, "key/issue=percent", so it never steps back across launches. */
    var offlineShown: List<String> by Pref("offlineShown", { p -> p.getString("offlineShown")?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("offlineShown", Json.write(v)) })
    var offlineAreas: List<String> by Pref("offlineAreas", { p -> p.getString("offlineAreas")?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("offlineAreas", Json.write(v)) })
    var home: Place? by place("home")
    var work: Place? by place("work")
    /** Where the car is parked, with when in `statusText`. */
    var parking: Place? by place("parking")
    var welcomed by bool("welcomed")
    var defaultMode: TravelMode by Pref("defaultMode", { p -> TravelMode.entries.firstOrNull { it.raw == p.getInt("defaultMode", 0) } ?: TravelMode.DRIVE },
        { e, v -> e.putInt("defaultMode", v.raw) }).also { kinds["defaultMode"] = 'i' }
    var saved: List<Place> by places("saved")
    /** The person's own folders for saved places (0.9.4), in the order they show. */
    var folders: List<SavedFolder> by Pref("folders", { p -> SavedFolders.decode(p.getString("folders")) },
        { e, v -> e.putString("folders", SavedFolders.encode(v)) })
    /** Which folders each saved place is in: place id to folder ids. */
    var folderMembers: Map<String, List<String>> by Pref("folderMembers", { p -> SavedFolders.decodeMembers(p.getString("folderMembers")) },
        { e, v -> e.putString("folderMembers", SavedFolders.encodeMembers(v)) })
    var recents: List<String> by Pref("recents", { p -> p.getString("recents")?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("recents", Json.write(v)) })
    /** Which of [recents] were Smart searches (a wish, replayed as one). */
    var smartRecents: List<String> by Pref("smartRecents", { p -> p.getString("smartRecents")?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("smartRecents", Json.write(v)) })
    /** Places you opened lately, newest first. */
    var recentPlaces: List<Place> by places("recentPlaces")

    /** Waze belongs to Google, so "Use Kite without Google" turns it off too. */
    val wazeOn: Boolean get() = waze && !noGoogle
    /**
     * Waze's map of fixed cameras, for everyone: OpenStreetMap alone holds about a third of Britain's
     * (34% of the official lists for London, Wales and Kent against 94% with Waze's, December 2026).
     * Not tied to the Road alerts switch, which is about live reports; off only when Kite runs without Google.
     */
    val wazeCamerasOn: Boolean get() = !noGoogle
    /** Ask about Waze once: not to someone who chose no Google, since Waze is Google's. */
    val needsWazeChoice: Boolean get() = !wazeAsked && !noGoogle
    val wazePolice: Boolean get() = Waze.shares.contains(WazeAlert.Kind.POLICE)

    /** Live camera dots on the map: road cameras, and Windy's webcams when Kite has a key. */
    val showsRoadCams: Boolean get() = liveCams && liveRoadCams
    val showsWebcams: Boolean get() = liveCams && liveWebcams && WindyKey.present

    fun wants(k: WazeAlert.Kind) = wazeOn && wazeKinds.contains(k)

    /** Whether this report should show and warn: a wanted kind, and not too old. */
    fun shows(a: WazeAlert): Boolean =
        wants(a.kind) && (wazeMaxAge == 0 || (nowMillis() - a.reportedAtMillis) <= wazeMaxAge * 60_000L)

    fun isSaved(p: Place) = saved.any { it.matchesNearby(p) }

    fun toggleSaved(p: Place) {
        if (isSaved(p)) unsave(p) else saved = listOf(p) + saved
    }

    /** The saved copy of [p] (its id can differ from a fresh search's). */
    fun savedCopy(p: Place): Place? = saved.firstOrNull { it.id == p.id } ?: saved.firstOrNull { it.matchesNearby(p) }

    /**
     * Takes [p] out of Saved (from its card: the same place by name and spot). Which folders it was in is
     * kept, so saving it again by mistake-and-back puts it straight back in them; nothing shows a place
     * that isn't saved.
     */
    fun unsave(p: Place) {
        saved = saved.filterNot { it.matchesNearby(p) }
    }

    /** Takes exactly this saved entry out (the Saved page's Remove), keeping its folders for Undo. */
    fun unsaveId(id: String) {
        saved = saved.filter { it.id != id }
    }

    fun foldersOf(placeId: String): List<String> = folderMembers[placeId].orEmpty()

    /** The saved places in a folder, in the order they were saved (newest first). */
    fun placesIn(folderId: String): List<Place> = saved.filter { folderId in foldersOf(it.id) }

    /** Saved places in no folder. */
    val unfiled: List<Place> get() = saved.filter { foldersOf(it.id).none { f -> folders.any { it.id == f } } }

    fun setFolders(placeId: String, ids: List<String>) {
        val keep = ids.filter { f -> folders.any { it.id == f } }.distinct()
        folderMembers = if (keep.isEmpty()) folderMembers - placeId else folderMembers + (placeId to keep)
    }

    /** Makes a folder and says its id. */
    fun addFolder(name: String, color: Int, icon: String): String? {
        val n = SavedFolders.cleanName(name)
        if (n.isEmpty()) return null
        val id = SavedFolders.newId(folders, nowMillis())
        folders = folders + SavedFolder(id, n, color.coerceIn(0, SavedFolders.colors.size - 1), icon)
        return id
    }

    fun editFolder(id: String, name: String, color: Int, icon: String) {
        val n = SavedFolders.cleanName(name)
        if (n.isEmpty()) return
        folders = folders.map { if (it.id == id) it.copy(name = n, color = color, icon = icon) else it }
    }

    /** Deletes a folder; its places stay saved. Gives back what Undo needs: the folder, where it was, and its places. */
    fun removeFolder(id: String): Triple<SavedFolder, Int, List<String>>? {
        val i = folders.indexOfFirst { it.id == id }
        if (i < 0) return null
        val f = folders[i]
        val had = folderMembers.filterValues { id in it }.keys.toList()
        folders = folders.filter { it.id != id }
        folderMembers = folderMembers.mapValues { (_, v) -> v - id }.filterValues { it.isNotEmpty() }
        return Triple(f, i, had)
    }

    /** Undo for [removeFolder]: only that folder comes back, leaving any change made since. */
    fun restoreFolder(f: SavedFolder, index: Int, places: List<String>) {
        if (folders.any { it.id == f.id }) return
        folders = folders.toMutableList().apply { add(index.coerceIn(0, size), f) }
        folderMembers = folderMembers.toMutableMap().apply { for (p in places) this[p] = (this[p].orEmpty() + f.id).distinct() }
    }

    fun renameSaved(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        saved = saved.map { if (it.id == id) it.copy(name = n) else it }
    }

    fun addRecentPlace(p: Place) {
        if (listOf("pin:", "link:", "parking", "tap:", "demo").any { p.id.startsWith(it) }) return
        val slim = p.copy(distanceMeters = null, photoUrls = p.photoUrls.take(1), about = emptyList(), featuredReview = null)
        recentPlaces = (listOf(slim) + recentPlaces.filter { it.id != p.id && it.name != p.name }).take(15)
    }

    fun addRecent(q: String, smart: Boolean = false) {
        recents = (listOf(q) + recents.filterNot { it.equals(q, ignoreCase = true) }).take(12)
        val wishes = smartRecents.filterNot { it.equals(q, ignoreCase = true) } + (if (smart) listOf(q) else emptyList())
        smartRecents = wishes.filter { w -> recents.any { it == w } }
    }
}

/** A drive in progress: where to, by way of where, and when it was last being driven. */
data class SavedTrip(val destination: Place, val stops: List<Place>, val mode: Int, val atMillis: Long) {
    fun encode() = Json.write(mapOf("destination" to PlaceCodec.toMap(destination), "stops" to stops.map { PlaceCodec.toMap(it) },
        "mode" to mode, "at" to atMillis))

    companion object {
        fun decode(s: String): SavedTrip? {
            val m = Json.obj(s) ?: return null
            val to = (m["destination"] as? Map<*, *>)?.let { d -> PlaceCodec.fromMap(d.entries.associate { it.key.toString() to it.value }) } ?: return null
            return SavedTrip(to, m["stops"].asMaps()?.mapNotNull { PlaceCodec.fromMap(it) } ?: emptyList(),
                m["mode"].int() ?: 0, m["at"].num()?.toLong() ?: 0)
        }
    }
}

/** Places to and from JSON for saving. */
object PlaceCodec {
    fun toMap(p: Place): Map<String, Any?> = linkedMapOf(
        "id" to p.id, "name" to p.name, "lat" to p.location.lat, "lng" to p.location.lng, "source" to p.source,
        "category" to p.category, "address" to p.address, "rating" to p.rating, "reviewCount" to p.reviewCount,
        "priceText" to p.priceText, "website" to p.website, "phone" to p.phone, "statusText" to p.statusText,
        "openNow" to p.openNow, "permanentlyClosed" to p.permanentlyClosed, "hours" to p.hours, "photoUrls" to p.photoUrls,
        "featuredReview" to p.featuredReview, "editorialSummary" to p.editorialSummary,
        "about" to p.about.map { mapOf("title" to it.title, "items" to it.items) },
        "featureId" to p.featureId, "placeId" to p.placeId, "distanceMeters" to p.distanceMeters,
    ).filterValues { it != null }

    fun fromMap(m: Map<String, Any?>): Place? {
        val lat = m["lat"].num() ?: return null
        val lng = m["lng"].num() ?: return null
        // A damaged or hand-edited backup: a spot off the globe would upset the map at every launch.
        if (app.kite.core.MapLinks.valid(lat, lng) == null) return null
        return Place(
            id = m["id"].text() ?: return null, name = m["name"].text() ?: "", location = LatLng(lat, lng),
            source = m["source"].text() ?: "osm", category = m["category"].text(), address = m["address"].text(),
            rating = m["rating"].num(), reviewCount = m["reviewCount"].int(), priceText = m["priceText"].text(),
            website = m["website"].text(), phone = m["phone"].text(), statusText = m["statusText"].text(),
            openNow = m["openNow"] as? Boolean, permanentlyClosed = m["permanentlyClosed"] as? Boolean ?: false,
            hours = m["hours"].asList()?.filterIsInstance<String>() ?: emptyList(),
            photoUrls = m["photoUrls"].asList()?.filterIsInstance<String>() ?: emptyList(),
            featuredReview = m["featuredReview"].text(), editorialSummary = m["editorialSummary"].text(),
            about = m["about"].asMaps()?.map { AboutSection(it["title"].text() ?: "", it["items"].asList()?.filterIsInstance<String>() ?: emptyList()) } ?: emptyList(),
            featureId = m["featureId"].text(), placeId = m["placeId"].text(), distanceMeters = m["distanceMeters"].num(),
        )
    }

    fun encode(p: Place) = Json.write(toMap(p))
    fun decode(s: String) = Json.obj(s)?.let { fromMap(it) }
    fun encodeList(l: List<Place>) = Json.write(l.map { toMap(it) })
    fun decodeList(s: String) = Json.parse(s).asMaps()?.mapNotNull { fromMap(it) } ?: emptyList()
}
