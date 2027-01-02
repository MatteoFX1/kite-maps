package app.kite

import androidx.compose.animation.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import org.jetbrains.compose.resources.painterResource
import app.kite.resources.Res
import app.kite.resources.kite_logo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import app.kite.ui.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.kite.core.KeyValue
import app.kite.core.LatLng
import app.kite.core.OfficialCameras
import app.kite.core.RoadCache
import app.kite.core.WazeCameraStore
import org.maplibre.compose.map.DefaultMapRuntime
import app.kite.ui.*
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.AttributionDefaults
import org.maplibre.compose.overlay.AttributionLinks
import org.maplibre.compose.overlay.attributions
import org.maplibre.compose.map.LocalMapState
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.spatialk.geojson.Position
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Kite's start-up, the same on both phones; each phone's own shell calls [start] first thing. */
object Kite {
    /** One model for the app's life, so turning the phone or switching apps keeps everything as it was. */
    val model by lazy { AppModel() }
    private var started = false

    /** Hands the engine its storage and starts the background helpers, once per launch. */
    fun start() {
        if (started) return
        started = true
        KeyValue.store = SavedValues
        RoadCache.defaultFile = cacheDir() + "/roads.json"
        WazeCameraStore.defaultFile = cacheDir() + "/waze-cameras.json"
        // Which of Waze's kind 3 markers are railway crossings (GitHub #109), asked of OpenStreetMap once per spot.
        app.kite.core.WazeRail.file = cacheDir() + "/waze-rail.json"
        OfficialCameras.file = cacheDir() + "/official-cameras.json"
        val budget = runCatching { OfflineMaps.cacheBudget() }.getOrNull()
        if (budget != null) { OfflineMaps.budgetRaised(); klog("KiteTrace", "offline: starting with room for leftovers (${budget / 1048576} MB)") }
        // The heat map's tiles come from Kite itself (see HighwayHeat), so the map must know before it starts.
        runCatching {
            DefaultMapRuntime.configure {
                // Also the style each offline download is made from (OfflineMaps.styleProvider).
                resourceProvider = org.maplibre.compose.resource.MapResourceProvider(
                    accepts = { HighwayHeat.provider.accepts(it) || OfflineMaps.styleProvider.accepts(it) },
                    load = { if (it.url.startsWith("${OfflineMaps.STYLE_SCHEME}://")) OfflineMaps.styleProvider.load(it) else HighwayHeat.provider.load(it) })
                // Offline maps live with the map's own store: kept where the phone won't clear it.
                runCatching { keepMapStore(this, OfflineMaps.storePath, budget) }
            }
        }
        // Before the map engine opens a big store: the index that keeps it quick to start, made off the
        // main thread while the map waits behind its cover (MapStoreIndex.ready).
        // The iPhone's map clean-up waits for Kite to go into the background (OfflineMaps.onHidden).
        watchAppHidden { OfflineMaps.hidden = it }
        OfflineMaps.busy = { model.nav != null || LocationService.last?.let { it.ageMs < 30_000 && it.speed > 3.0 } == true }
        val labelled = AppSettings.offlineIssue
        if (runCatching { MapStoreIndex.worthChecking(OfflineMaps.storePath, labelled) }.getOrDefault(false)) {
            MapStoreIndex.holdMap()
            model.scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { MapStoreIndex.prepare(OfflineMaps.storePath, labelled) }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    runCatching { MapStoreIndex.applyHeld() }
                    MapStoreIndex.releaseMap()
                    OfflineMaps.start(model.scope)
                }
            }
        } else OfflineMaps.start(model.scope)
        Connectivity.start()
        LocationService.refreshPermission()
        Voice.warmUp()
        WazeWeb.install()
    }

    /** Kite is on screen again. */
    fun foreground() {
        visible = true
        foregrounds++
        LocationService.visible = true
        LocationService.refreshPermission()
        // iPhone "Allow Once" runs out while Kite is in the background (or "Ask Next Time" was picked in
        // Settings): the phone says "not decided" again, so ask again on coming back, or the blue dot is
        // gone with no card and no question. (Only asks when the iPhone itself would: never decided yet.)
        if (isIos && AppSettings.welcomed && !AppSettings.needsWazeChoice && !LocationService.authorized && !LocationService.denied) LocationService.ask()
        Fmt.h24 = LocalFormat.is24Hour
    }

    /** The one map object, made the first time the phone or a car's screen needs it. */
    fun mapFor(model: AppModel): KiteMap = model.kiteMap ?: KiteMap(model).also { DemoScript.kite = it; model.kiteMap = it }

    /**
     * Counts each time Kite comes back on screen, for pages that read something from the phone that may have
     * changed meanwhile (the Voice page: a voice downloaded in the phone's settings).
     */
    var foregrounds by mutableStateOf(0)
        private set

    /** Whether the phone's own screen is showing Kite. */
    var visible = false
        private set

    /** A car's screen (Android Auto) has started or stopped showing Kite. */
    fun carConnected(on: Boolean) {
        model.onCar = on
        model.glide.carInsets = null
        if (on) { LocationService.visible = true; LocationService.refreshPermission(); LocationService.start() }
        else if (!visible) background()
    }

    /** Out of sight and not driving: GPS off to save the battery (back on when Kite is opened again). */
    fun background() {
        visible = false
        // Still on the car's screen: the map there needs the GPS.
        if (model.onCar) return
        LocationService.visible = false
        LocationService.stop()
    }
}

/** The engine's small saved values, kept with the app's settings under "core.". */
object SavedValues : KeyValue {
    private val store by lazy { PrefStore("kite") }
    override fun getString(key: String): String? = store.getString("core.$key")
    override fun putString(key: String, value: String?) = store.putString("core.$key", value)
}

/** The screens that sit over the map. */
private enum class Over(val page: Boolean = false) { MAP, ROUTE, DRIVE, CRUISE, SAVED(true), SETTINGS(true) }

/** The whole app: the map, and whichever screen is over it. The same on both phones. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun KiteScreen(model: AppModel = Kite.model) {
    val s = AppSettings
    // On the car's screen (Android Auto): the map is drawn there, so the phone shows a simple card instead.
    if (model.onCar) {
        // The drive moved to the car: the phone's own screen may sleep again (it was kept on for the drive).
        LaunchedEffect(Unit) { keepScreenOn(false) }
        OnCarScreen(model); return
    }
    val kiteMap = remember { Kite.mapFor(model) }
    val dark = LocalDark.current

    KiteMapEffects(model, kiteMap)
    // Kept on while driving; once arrived the phone goes in a pocket, so the screen may sleep.
    val screenOn = model.nav?.let { !it.arrived } ?: (model.cruise != null)
    LaunchedEffect(screenOn) { keepScreenOn(screenOn) }
    // The iPhone keyboard and clock follow Kite's theme, so dark mode gets a dark keyboard.
    val darkLook = LocalDark.current
    val followPhone = AppSettings.theme == ThemeMode.SYSTEM
    LaunchedEffect(darkLook, followPhone) { matchSystemLook(if (followPhone) null else darkLook) }
    LaunchedEffect(s.wazeOn) { if (!s.wazeOn) WazeWeb.shutDown() }

    val ready = s.welcomed && !s.needsWazeChoice
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        LocationService.refreshPermission()
        if (!LocationService.authorized) LocationService.ask()
    }

    // While the welcome is up, screen readers can't wander into the app underneath it.
    val welcomeUp = !s.welcomed || s.needsWazeChoice
    BoxWithConstraints(Modifier.fillMaxSize().then(if (welcomeUp) Modifier.clearAndSetSemantics { } else Modifier)) {
        model.mapWidthDp = maxWidth.value
        model.mapHeightDp = maxHeight.value
        model.glide.heightDp = maxHeight.value
        KiteMapView(model, kiteMap, Modifier.fillMaxSize())
        // Satellite: a soft band at the very top, so the phone's clock and battery stay readable over
        // bright fields. Dark behind white icons, light behind dark ones.
        if (s.satellite && (model.tab == AppTab.MAP || model.nav != null || model.directions != null || model.cruise != null)) {
            val top = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
            if (top > 0.dp) Box(Modifier.fillMaxWidth().height(top + 18.dp).background(Brush.verticalGradient(
                if (darkLook) listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.3f), Color.Transparent)
                else listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0.4f), Color.Transparent))))
        }

        val nav = model.nav
        // Which screen is over the map. Going from one to the next, the island at the bottom glides
        // into its new shape and the other cards slide and fade, so nothing just cuts.
        val over = when {
            nav != null -> Over.DRIVE
            model.cruise != null -> Over.CRUISE
            model.directions != null -> Over.ROUTE
            else -> when (model.tab) {
                AppTab.MAP -> Over.MAP
                AppTab.SAVED -> Over.SAVED
                AppTab.SETTINGS -> Over.SETTINGS
            }
        }
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            AnimatedContent(over, Modifier.fillMaxSize(), label = "over", transitionSpec = {
                // The full pages (Saved, Settings) fade over the map; map screens keep until their own cards have gone.
                if (targetState.page || initialState.page) fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                else EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished
            }) { showing ->
                CompositionLocalProvider(LocalIsland provides IslandHost(this@SharedTransitionLayout, this)) {
                    when (showing) {
                        // On its way out the trip may already be gone: then there's nothing left to draw.
                        // The driving screen's words are big already: the phone's largest text sizes grow them at most a
                        // third more, so the turn, the ETA's units and the warnings still fit a small phone.
                        Over.DRIVE -> model.nav?.let { n -> CappedText { NavigationOverlay(model, n) } }
                        Over.CRUISE -> model.cruise?.let { c -> CappedText { CruiseOverlay(model, c) } }
                        // The route and place cards too (their Go and Directions buttons must stay whole on a small phone).
                        Over.ROUTE -> CappedText { DirectionsOverlay(model) }
                        Over.MAP -> if (OfflineMaps.picking) OfflinePicker(model) else CappedText { BrowseOverlay(model) }
                        Over.SAVED -> SavedPage(model)
                        Over.SETTINGS -> SettingsPage(model)
                    }
                }
            }
        }
        val info = model.wazeInfo
        if (info != null && nav == null && model.tab == AppTab.MAP) {
            WazeInfoToast(model, info)
        }
        val cam = model.liveCam
        if (cam != null && nav == null && model.tab == AppTab.MAP) {
            LiveCamCard(model, cam)
        }
    }

    // "Which folders?" after saving a place from its card (0.9.4).
    model.folderPickFor?.let { p -> app.kite.ui.FolderPickSheet(p, firstSave = true, close = { model.folderPickFor = null }) }

    model.surveillanceInfo?.let { cam ->
        // Each line translated on its own: joined first, two or more lines were looked up as one and stayed English.
        val tr = { p: String, v: String -> app.kite.core.tr(p, v) }
        val details = listOfNotNull(cam.operatorName?.let { tr("Operator: %s", it) }, cam.manufacturer?.let { tr("Manufacturer: %s", it) },
            cam.surveillance?.let { tr("Watches: %s", it) }, cam.mount?.let { tr("Mount: %s", it) }, cam.direction?.let { tr("Direction: %s", it) }).joinToString("\n")
        AlertDialog(onDismissRequest = { model.surveillanceInfo = null },
            confirmButton = { TextButton({ model.surveillanceInfo = null }) { Text("OK") } },
            title = { Text(if (cam.isALPR) "Plate reader" else "Surveillance camera") },
            text = { Text(details.ifEmpty { app.kite.core.tr("Details not mapped in OpenStreetMap.") }, name = true) })
    }
    if (model.showLayers) LayersSheet(model.wazeLiveCount) { model.showLayers = false }
    if (model.addingStop) StopPicker(model)
    if (model.pickingOrigin) StopPicker(model, origin = true)
    model.picking?.let { PlacePicker(model, it) }
    model.streetView?.let { sv -> StreetViewScreen(sv) { model.streetView = null } }
    if (!s.welcomed || s.needsWazeChoice) {
        if (s.welcomed) WazeIntroScreen() else WelcomeScreen()
    }
    if (DemoScript.step == "icons") DemoIcons()
}

private object MapFixLink {
    var users = 0
    var base: ((Fix) -> Unit)? = null
}

/** What keeps the map up to date wherever it is drawn (the phone, or a car's screen): the location dot, the theme, and a redraw whenever anything it shows changes. */
@Composable
fun KiteMapEffects(model: AppModel, kiteMap: KiteMap) {
    val s = AppSettings
    val dark = LocalDark.current
    // The map's own location dot follows the same fixes the drive uses.
    DisposableEffect(Unit) {
        // Counted, not stacked: when the map moves between the phone and a car's screen, both are here for a moment.
        if (MapFixLink.users++ == 0) {
            val modelUpdate = LocationService.onUpdate
            MapFixLink.base = modelUpdate
            LocationService.onUpdate = { f -> modelUpdate?.invoke(f); kiteMap.pushFix(f) }
            // The compass cone turns with the phone between GPS fixes.
            LocationService.onHeading = { LocationService.last?.let { kiteMap.pushFix(it) } }
        }
        onDispose {
            if (--MapFixLink.users == 0) { LocationService.onUpdate = MapFixLink.base; LocationService.onHeading = null; MapFixLink.base = null }
        }
    }
    LaunchedEffect(dark) { kiteMap.applyDark(dark) }

    // Redraw the map's layers whenever anything they show changes.
    LaunchedEffect(Unit) {
        snapshotFlow {
            listOf(model.mapTick, model.results, model.selected?.id, model.directions, model.nav, model.openNowOnly, model.rating4Only,
                s.traffic, s.satellite, s.terrain, s.transitLines, s.speedCameras, s.plateCameras, s.wazeOnMap, s.wazeHeatmap,
                s.home, s.work, s.parking, s.saved, LocationService.authorized, model.tab,
                s.welcomed, s.noGoogle, s.surveillanceCameras,
                s.liveCams, s.liveRoadCams, s.liveWebcams, LiveCamStore.version, model.cruise, model.routeReports, OfflineMaps.cameraVersion)
        }.collect { kiteMap.render() }
    }
    // The welcome page's choice made: the cameras it was waiting for, without having to move the map first.
    LaunchedEffect(Unit) { 
        if (!s.welcomed) { snapshotFlow { s.welcomed }.first { it }; kiteMap.cameraIdle(); model.openHeldLink() }
    }
}

/** The map itself: Kite's style on MapLibre, with taps, long presses and camera moves handed to [kiteMap]. */
@Composable
fun KiteMapView(model: AppModel, kiteMap: KiteMap, modifier: Modifier) {
    // The store's index is still being made (once, for a big offline store): the map engine mustn't
    // open the store yet, so the map's cover shows until it's done.
    if (!MapStoreIndex.ready) { Box(modifier) { MapCover(visible = true) }; return }
    val density = LocalDensity.current.density
    remember(density) { MapIcons.density = density; 0 }
    LaunchedEffect(Unit) { kiteMap.buildStyle() }
    val state = rememberMapState(baseStyle = kiteMap.baseStyle,
        initialCameraPosition = CameraPosition(center = Position(-0.1278, 51.5074), zoom = 11.0))
    val scope = rememberCoroutineScope()
    DisposableEffect(state) {
        kiteMap.attach(state, scope)
        // Only if this is still the map in use: the car's screen may have taken over already.
        onDispose { kiteMap.detach(state) }
    }
    // Kite's own style has loaded (not the empty one shown while it's fetched): go live.
    LaunchedEffect(state) {
        snapshotFlow { state.style.loadState to state.style.baseStyle }.collect { (load, base) ->
            if (load == StyleLoadState.Ready && kiteMap.isKiteStyle(base)) kiteMap.styleLoaded()
        }
    }
    LaunchedEffect(state) {
        state.events.collect { e ->
            when (e) {
                is MapEvent.CameraMoveStarted -> if (state.cameraMoveReason == CameraMoveReason.Gesture) kiteMap.gestureMove()
                is MapEvent.CameraMoved -> kiteMap.cameraMoved()
                is MapEvent.CameraMoveEnded -> kiteMap.cameraIdle()
                else -> {}
            }
        }
    }
    val interactions = remember(kiteMap) {
        MapInteractions {
            callbacks {
                click { onEvent { e -> e.position?.let { kiteMap.tapped(LatLng(it.latitude, it.longitude)) }; ClickResult.Consume } }
                longClick { onEvent { e -> e.position?.let { kiteMap.pressed(LatLng(it.latitude, it.longitude)) }; ClickResult.Consume } }
            }
            camera {
                pan { onStart { kiteMap.gestureStarted(pan = true) } }
                rotate { onStart { kiteMap.gestureStarted(pan = false) } }
            }
        }
    }
    MaplibreMap(modifier, state, interactions = interactions, overlay = {
        Box(Modifier.fillMaxSize().navigationBarsPadding()) {
            MapCredits(Modifier.align(Alignment.BottomStart).padding(start = 8.dp), dock = model.nav == null && model.tab == AppTab.MAP)
        }
        MapCover(visible = !kiteMap.drawn)
    })
}

/**
 * Shown while the map starts, in the map's own land colour with a faint Kite, so the first
 * seconds look like the map loading rather than a black screen. (With a big offline download the
 * map engine needs a few seconds to open its store.) It fades away once the map has drawn.
 */
@Composable
private fun MapCover(visible: Boolean) {
    val dark = LocalDark.current
    AnimatedVisibility(visible, enter = EnterTransition.None, exit = fadeOut(tween(350))) {
        // The faint Kite breathes slowly (a calm fade up and down) so it is clear the map is on its way.
        val breath by rememberInfiniteTransition().animateFloat(0.15f, 0.55f,
            infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse))
        Box(Modifier.fillMaxSize().background(Color(if (dark) 0xFF1A1F2E else 0xFFEEF0F4)), contentAlignment = Alignment.Center) {
            Image(painterResource(Res.drawable.kite_logo), null,
                Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).alpha(if (dark) breath else breath + 0.15f))
        }
    }
}

/**
 * The map's small "i" with its data credits (OpenStreetMap, Esri...). It starts folded, as the old apps
 * did, so the credits never sit over the tabs at the bottom; a tap opens them, moving the map folds them.
 */
@Composable
private fun MapCredits(modifier: Modifier, dock: Boolean) {
    val map = LocalMapState.current ?: return
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(map) {
        snapshotFlow { map.isCameraMoving && map.cameraMoveReason == CameraMoveReason.Gesture }.collect { if (it) open = false }
    }
    val credits by remember(map.style) { derivedStateOf { map.style.attributions() } }
    if (credits.isEmpty()) return
    // Opened on the map tab, the credits lift above the tab bar so they can be read.
    Row(modifier.padding(bottom = if (open && dock) 80.dp else 8.dp).background(if (open) AttributionDefaults.ContainerColor else Color.Transparent, RoundedCornerShape(24.dp))
        .pointerInput(Unit) {}, verticalAlignment = Alignment.CenterVertically) {
        AttributionDefaults.button { open = !open }
        if (open) AttributionLinks(credits, Modifier.padding(end = 16.dp, top = 8.dp, bottom = 8.dp))
    }
}

/** The phone's text size, but at most about a third bigger than normal: for the map's cards, which have to fit round the map. */
@androidx.compose.runtime.Composable
fun CappedText(content: @androidx.compose.runtime.Composable () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    if (density.fontScale <= 1.35f) { content(); return }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
        androidx.compose.ui.unit.Density(density.density, 1.35f), content = content)
}
