@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import kotlin.math.abs
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * The island (look "C · Island", Matteo 2026-12-09): one shape at the bottom of the map that is the
 * search bar, then grows into the place card, the route card, and shrinks into the trip bar while
 * driving. Each of those marks its box with [island]; when one takes over from another, the box
 * glides and resizes from the old one's place to the new one's instead of the screen cutting.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
class IslandHost(val shared: SharedTransitionScope, val screen: AnimatedVisibilityScope)

val LocalIsland = compositionLocalOf<IslandHost?> { null }

/** Calm, with no bounce: the island settles into its new shape in about a third of a second. */
private val islandMove = spring<androidx.compose.ui.geometry.Rect>(dampingRatio = 0.9f, stiffness = 260f)

/** Marks this box as the island. [showing] is false for a box that's on its way out. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.island(showing: Boolean = true): Modifier {
    val host = LocalIsland.current ?: return this
    val here = host.screen.transition.targetState == EnterExitState.Visible
    return with(host.shared) {
        this@island.sharedElementWithCallerManagedVisibility(rememberSharedContentState("island"), showing && here,
            boundsTransform = { _, _ -> islandMove })
    }
}

/** Cards that aren't the island (the turn banner, the from/to box): they slide in from the top and fade, and leave the same way. */
@Composable
fun Modifier.fromTop(): Modifier {
    val host = LocalIsland.current ?: return this
    return with(host.screen) {
        this@fromTop.animateEnterExit(enter = slideInVertically(tween(320)) { -it / 2 } + fadeIn(tween(240)),
            exit = slideOutVertically(tween(200)) { -it / 2 } + fadeOut(tween(160)))
    }
}

/** Buttons and badges at the sides: they fade and grow in a touch, and fade out. */
@Composable
fun Modifier.popIn(): Modifier {
    val host = LocalIsland.current ?: return this
    return with(host.screen) {
        this@popIn.animateEnterExit(enter = fadeIn(tween(260, delayMillis = 80)) + scaleIn(tween(260, delayMillis = 80), initialScale = 0.85f),
            exit = fadeOut(tween(140)))
    }
}

/**
 * The main buttons (Go, Directions, the island's): they press in a touch under the finger, with a
 * small tap you can feel, in place of the grey flash. Put it before the button's shape and colour.
 */
@Composable
fun Modifier.press(onClick: () -> Unit): Modifier {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) 0.96f else 1f, tween(110), label = "press")
    return this.graphicsLayer { scaleX = k; scaleY = k }.clickable(source, null) { haptic(); onClick() }
}

/** A tap target with no ripple flash, for rows that change color themselves. */
fun Modifier.tap(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)

/**
 * Kite's draggable bottom sheet: peek, half and full heights, like the iPhone app's. Drag it from
 * anywhere: below full height the whole sheet moves; at full height its list scrolls, and
 * pulling down from the top of the list brings the sheet down.
 */
@Composable
fun BottomSheet(
    detent: SheetDetent,
    onDetent: (SheetDetent) -> Unit,
    containerHeight: Dp,
    peekHeight: Dp = 230.dp,
    /** Room kept clear above the sheet at full height (the directions from/to card). */
    topClearance: Dp = 0.dp,
    /** Whether this sheet is the island right now (false while it's sliding away). */
    showing: Boolean = true,
    header: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = LocalDark.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    // Never up over the card kept clear above it (a route with stops, or big text, made that card tall
    // enough to hide the trip's time under it).
    val ceiling = with(density) { if (topClearance > 0.dp) containerHeight.toPx() - topClearance.toPx() else containerHeight.toPx() * 0.96f }
    fun height(d: SheetDetent): Float = with(density) {
        minOf(ceiling, when (d) {
            SheetDetent.PEEK -> peekHeight.toPx()
            SheetDetent.HALF -> containerHeight.toPx() * 0.46f
            SheetDetent.FULL -> if (topClearance > 0.dp) containerHeight.toPx() - topClearance.toPx() else containerHeight.toPx() * 0.94f
        })
    }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val target = height(detent) - drag
    val animated by animateFloatAsState(target, if (dragging) spring(stiffness = Spring.StiffnessHigh * 4) else
        spring(dampingRatio = 0.85f, stiffness = 380f), label = "sheet")
    val top = minOf(ceiling, with(density) { containerHeight.toPx() * 0.96f })
    val current = animated.coerceIn(minOf(top, with(density) { peekHeight.toPx() } * 0.8f), top)

    fun settle(velocity: Float) {
        val end = height(detent) - drag - velocity * 0.18f
        val best = SheetDetent.entries.minBy { abs(height(it) - end) }
        if (best != detent) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        dragging = false
        drag = 0f
        onDetent(best)
    }

    val connection = remember(detent) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Below full height a drag on the list moves the sheet, not the list.
                if (detent != SheetDetent.FULL || drag != 0f) {
                    dragging = true
                    drag += available.y
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // At full height, a pull down past the top of the list brings the sheet down.
                if (available.y > 0 && source == NestedScrollSource.UserInput) {
                    dragging = true
                    drag += available.y
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragging) { settle(available.y); return available }
                return Velocity.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dragging) settle(available.y)
                return Velocity.Zero
            }
        }
    }

    val floating = detent != SheetDetent.FULL
    val shape = RoundedCornerShape(if (floating) 34.dp else 28.dp)
    Column(
        Modifier
            .padding(horizontal = if (floating) 8.dp else 0.dp)
            .padding(bottom = if (floating) 8.dp else 0.dp)
            .fillMaxWidth()
            .height(with(density) { current.toDp() })
            .island(showing)
            .shadow(14.dp, shape)
            .clip(shape)
            .background(Vela.sheet(dark).copy(alpha = 0.97f))
            .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.12f else 0.5f), shape)
            .nestedScroll(connection)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .draggable(rememberDraggableState { dragging = true; drag += it }, Orientation.Vertical,
                    onDragStarted = { dragging = true }, onDragStopped = { v -> settle(v) })
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                    if (detent == SheetDetent.PEEK) onDetent(SheetDetent.HALF)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.padding(top = 8.dp, bottom = 6.dp).size(36.dp, 4.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.45f)))
            Column(Modifier.fillMaxWidth()) { header() }
        }
        Column(Modifier.fillMaxWidth().weight(1f)) { content() }
    }
}

/**
 * The tabs along the bottom: Map, Saved and Settings. On the map this pill is the island, so it
 * still glides into the place and route cards.
 */
@Composable
fun KiteDock(model: AppModel, modifier: Modifier = Modifier, showing: Boolean = true) {
    val dark = LocalDark.current
    Box(modifier.navigationBarsPadding().padding(bottom = 10.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.height(60.dp).island(showing).glass(CircleShape).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            @Composable
            fun item(tab: AppTab, icon: ImageVector, title: String) {
                val on = model.tab == tab
                // Tabs you're not on in a softer grey, so the one you're on stands out.
                val c = if (on) Vela.accentText(dark) else if (dark) Color(0xFF7B8798) else Color(0xFF9AA5B4)
                Column(
                    // At least 72 wide, wider for a long word ("Einstellungen") so it isn't cut off.
                    Modifier.height(60.dp).widthIn(min = 72.dp).clip(CircleShape).clickable {
                        if (tab != model.tab && model.tab == AppTab.SETTINGS) model.reloadRoutes()
                        // Settings tapped again from inside a settings page: back to the main list.
                        if (tab == model.tab && tab == AppTab.SETTINGS) model.settingsHome++
                        model.tab = tab
                    },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(icon, null, tint = c, modifier = Modifier.size(24.dp))
                    Text(title, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, color = c,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
            item(AppTab.MAP, Icons.Filled.Map, "Map")
            item(AppTab.SAVED, Icons.Filled.Bookmark, "Saved")
            item(AppTab.SETTINGS, Icons.Filled.Settings, "Settings")
        }
    }
}

/** Behind the floating tab bar on the full pages: the page colour fades in, so list text doesn't show through the bar. */
@Composable
fun PageBottomFade(modifier: Modifier = Modifier) {
    val g = Vela.ground(LocalDark.current)
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(g.copy(alpha = 0f), g.copy(alpha = 0.92f), g)))
        .navigationBarsPadding().height(96.dp))
}

@Composable
fun HeatLegend() {
    Row(Modifier.height(28.dp).glass(CircleShape).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Filled.LocalFireDepartment, null, tint = Color(0xFF8B5CF6), modifier = Modifier.size(13.dp))
        Text("Police", fontSize = KType.caption2, fontWeight = FontWeight.SemiBold, color = primaryText)
        Box(Modifier.size(54.dp, 6.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(Color(0xFF3B82F6), Color(0xFF8B5CF6), Color(0xFFE879F9)))))
        Text("often", fontSize = KType.caption2, color = secondaryText)
    }
}

object PoliceRiskColors {
    fun color(l: PoliceRisk.Level) = when (l) {
        PoliceRisk.Level.HIGH -> Color(0xFFDC2626)
        PoliceRisk.Level.MEDIUM -> Color(0xFFF59E0B)
        PoliceRisk.Level.LOW -> Color(0xFF16A34A)
    }
}

fun PoliceRisk.Level.word() = name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
fun PoliceRiskChip(score: Int, label: String = "Police risk") {
    val level = PoliceRisk.level(score)
    val fg = if (level == PoliceRisk.Level.MEDIUM) Color(0xFF1F1300) else Color.White
    Row(Modifier.height(36.dp).clip(CircleShape).background(PoliceRiskColors.color(level)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Shield, null, tint = fg, modifier = Modifier.size(17.dp))
        Text(app.kite.core.tr(label) + ": " + app.kite.core.tr(level.word()), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Bottom left of the map, with Waze on. One label at most, so the map stays clear: the police risk
 * here, and only when it isn't low. The heat map's key shows for a few seconds after the heat map
 * is switched on, then goes; the count of live reports is on the Layers screen.
 */
@Composable
fun WazeMapChips(model: AppModel) {
    val s = AppSettings
    // Both Waze layers off in Layers: nothing from Waze on the plain map, the risk pill included (Matteo, 2026-11-23).
    if (!s.wazeOn || !(s.wazeOnMap || s.wazeHeatmap)) return
    // The heat map was just switched on: its key is showing.
    var legend by remember { mutableStateOf(false) }
    var heatWas by remember { mutableStateOf(s.wazeHeatmap) }
    if (heatWas != s.wazeHeatmap) { heatWas = s.wazeHeatmap; legend = s.wazeHeatmap }
    // Six seconds once the Layers screen is out of the way, so the key is actually seen.
    LaunchedEffect(legend, model.showLayers) {
        if (legend && !model.showLayers) { kotlinx.coroutines.delay(6000); legend = false }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (legend && s.wazeHeatmap && s.wazePolice) HeatLegend()
        val risk = model.areaRisk
        if (s.policeRisk && risk != null && PoliceRisk.level(risk) != PoliceRisk.Level.LOW) PoliceRiskChip(risk)
    }
}

/** "Carry on to Tesco Portswood?": the trip that was going when Kite closed, back in one tap. */
@Composable
fun ResumeCard(trip: SavedTrip, onGo: () -> Unit, onClose: () -> Unit) {
    val dark = LocalDark.current
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Carry on to", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Vela.muted(dark))
                Text(trip.destination.name + "?", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, lineHeight = 26.sp, name = true)
                if (trip.stops.isNotEmpty()) Text(tr("via %s", trip.stops.joinToString(", ") { placeName(it.name) }), fontSize = 15.sp, color = Vela.muted(dark),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
            }
            CircleIconButton(Icons.Filled.Close, Modifier.semantics { contentDescription = app.kite.core.tr("Not now") }, onClick = onClose)
        }
        Row(Modifier.fillMaxWidth().height(60.dp).clip(CircleShape).background(Vela.accent(dark)).clickable(onClick = onGo),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            Icon(Icons.Filled.Navigation, null, tint = Vela.onAccent(dark), modifier = Modifier.size(26.dp))
            Text("Carry on", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Vela.onAccent(dark))
        }
    }
}

@Composable
fun NoticeBanner(text: String, dismiss: () -> Unit) {
    // The close button gets a full finger-sized spot; the row keeps its old look around the text.
    Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth().glass(RoundedCornerShape(14.dp)).padding(start = 12.dp, end = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Outlined.Info, null, tint = secondaryText, modifier = Modifier.padding(top = 12.dp).size(18.dp))
        Text(text, fontSize = KType.footnote, color = primaryText, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = dismiss), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, "Dismiss", tint = primaryText, modifier = Modifier.size(18.dp))
        }
    }
}

/** Why the map can't do its job right now: location turned off, or no internet. */
@Composable
fun StatusCards(offlineShown: Boolean = false) {
    val loc = LocationService
    val fix = loc.last
    when {
        loc.denied || DemoScript.step == "locationoff" -> StatusCard(Icons.Filled.LocationOff, Vela.closed, "Location is off",
            "Kite needs it to show where you are and to guide you.", "Turn on") { LocationService.openSettings() }
        loc.authorized && loc.systemOff -> StatusCard(Icons.Filled.LocationOff, Vela.closed, "Location is off",
            "Turn on Location on this phone to see where you are and get directions.", "Turn on") {
            Phone.openLocationSettings()
        }
        loc.authorized && loc.reducedAccuracy && !StatusCardsState.preciseClosed -> StatusCard(Icons.Filled.MyLocation, Color(0xFFF59E0B),
            "Precise location is off", "Allow precise location for Kite in Settings to improve your position.", "Settings",
            close = { StatusCardsState.preciseClosed = true }) { LocationService.openSettings() }
        loc.authorized && !loc.reducedAccuracy && fix != null && fix.accuracy > 200 -> StatusCard(Icons.Filled.MyLocation, Color(0xFFF59E0B), "Location is uncertain",
            "GPS accuracy is about ${fix.accuracy.toInt()} m. Move outdoors for a better fix.", null) {}
        !Connectivity.online && !offlineShown -> StatusCard(Icons.Filled.WifiOff, Color(0xFFF59E0B), "No internet connection",
            "Search, routes and live traffic need one. The map you've already seen still works.", null) {}
    }
}

/** The "Precise location is off" card can be closed; it comes back on the next launch. */
object StatusCardsState { var preciseClosed by androidx.compose.runtime.mutableStateOf(false) }

@Composable
private fun StatusCard(icon: ImageVector, color: Color, title: String, detail: String, button: String?,
                       close: (() -> Unit)? = null, action: () -> Unit) {
    val dark = LocalDark.current
    // At big text sizes too, else the text beside the button wraps to six short lines.
    val under = close != null || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = primaryText)
            Text(detail, fontSize = 15.sp, color = Vela.muted(dark))
            // With a close button the action button goes under the text, so the text keeps its width.
            if (button != null && under) {
                Box(Modifier.padding(top = 10.dp).height(44.dp).clip(CircleShape).background(Vela.accent(dark)).clickable(onClick = action)
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(button, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Vela.onAccent(dark))
                }
            }
        }
        if (button != null && !under) {
            Box(Modifier.height(44.dp).clip(CircleShape).background(Vela.accent(dark)).clickable(onClick = action).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center) {
                Text(button, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Vela.onAccent(dark))
            }
        }
        if (close != null) {
            Box(Modifier.align(Alignment.Top).size(48.dp).clip(CircleShape).clickable(onClickLabel = "Dismiss", onClick = close),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Dismiss", tint = primaryText, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Red-and-gray needle pointing north. */
@Composable
fun CompassNeedle(heading: Double, onClick: () -> Unit) {
    val gray = secondaryText
    Box(Modifier.size(48.dp).glass(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(9.dp, 25.dp).rotate(-heading.toFloat())) {
            val w = size.width; val h = size.height
            drawPath(Path().apply { moveTo(w / 2, 0f); lineTo(w, h / 2); lineTo(0f, h / 2); close() }, Color(0xFFEA4335))
            drawPath(Path().apply { moveTo(0f, h / 2); lineTo(w, h / 2); lineTo(w / 2, h); close() }, gray)
        }
    }
}

/**
 * The map's view button: "3D", "2D", or a compass needle for north up. It shows the view the map is in
 * now, and a tap goes on to the next one. The needle turns with the map, so it always points north.
 */
@Composable
fun MapLookButton(look: MapLook, heading: Double = 0.0, size: Dp = 52.dp, onClick: () -> Unit) {
    val gray = secondaryText
    Box(Modifier.size(size).glass(CircleShape).clickable(onClick = onClick)
        .semantics { contentDescription = app.kite.core.tr("Map view: ${look.title}") }, contentAlignment = Alignment.Center) {
        when (look) {
            MapLook.TILTED, MapLook.FLAT -> Text(if (look == MapLook.TILTED) "3D" else "2D", fontSize = (size.value * 0.34f).sp,
                fontWeight = FontWeight.Black, color = primaryText)
            MapLook.NORTH -> Box(Modifier.size(size).rotate(-heading.toFloat()), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(9.dp, 25.dp)) {
                    val w = this.size.width; val h = this.size.height
                    drawPath(Path().apply { moveTo(w / 2, 0f); lineTo(w, h / 2); lineTo(0f, h / 2); close() }, Color(0xFFEA4335))
                    drawPath(Path().apply { moveTo(0f, h / 2); lineTo(w, h / 2); lineTo(w / 2, h); close() }, gray)
                }
                Text("N", fontSize = (size.value * 0.2f).sp, fontWeight = FontWeight.Black, color = Color(0xFFEA4335),
                    modifier = Modifier.offset(y = -size * 0.33f))
            }
        }
    }
}

/** Home or Work: one tap for directions, or to set it. */
@Composable
fun PlaceTile(model: AppModel, icon: ImageVector, color: Color, title: String, place: Place?, modifier: Modifier = Modifier,
              unset: () -> Unit, go: () -> Unit = {}) {
    val dark = LocalDark.current
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 74.dp).glass(RoundedCornerShape(22.dp))
                .combinedClickable(onClick = { if (place != null) { go(); model.openDirections(place) } else unset() },
                    onLongClick = { if (place != null) menu = true })
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(if (place == null) Color.Gray else color), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                val d = place?.let { p -> model.userLatLng?.distanceTo(p.location) }
                Text(d?.let { Fmt.distance(it) } ?: if (place == null) "Tap to set" else "Tap to go",
                    fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1, fitLine = true)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Change ${title.lowercase()}") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { menu = false; model.picking = if (title == "Home") PickKind.HOME else PickKind.WORK })
        }
    }
}

/** Home and Work at the top of the search panel. */
@Composable
fun Shortcuts(model: AppModel, done: () -> Unit) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PlaceTile(model, Icons.Filled.Home, Vela.routeBlue, "Home", AppSettings.home, Modifier.weight(1f),
            unset = { done(); model.picking = PickKind.HOME }, go = done)
        PlaceTile(model, Icons.Filled.Work, Color(0xFF8B5CF6), "Work", AppSettings.work, Modifier.weight(1f),
            unset = { done(); model.picking = PickKind.WORK }, go = done)
    }
}

/** A simple row with an icon and text, for lists in panels. */
@Composable
fun IconRow(icon: ImageVector, text: String, sub: String? = null, trailing: String? = null, height: Dp = 52.dp,
            name: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = height).combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, tint = secondaryText, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            // A place's name and address, or what you typed, stay as they are ("Next" the shop isn't "Siguiente").
            Text(text, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = name)
            if (sub != null) Text(sub, fontSize = KType.caption, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = name)
        }
        if (trailing != null) Text(trailing, fontSize = KType.caption, color = secondaryText)
    }
}

/**
 * A Dialog that really covers the whole screen. Without this, on phones with a camera hole (Pixel),
 * Android starts the dialog's window below the hole, so its bottom (and any button there) ends up
 * off the screen.
 */
@Composable
expect fun FullScreenDialog(onDismiss: () -> Unit, dismissOnBack: Boolean = true, content: @Composable () -> Unit)

/** Pick a day, then a time, in the phone's own style (12 or 24 hour clock). Gives back the moment picked. */
@Composable
fun DateTimePicker(initial: Long, dismiss: () -> Unit, picked: (Long) -> Unit) {
    val zone = kotlinx.datetime.TimeZone.currentSystemDefault()
    val start = kotlin.time.Instant.fromEpochMilliseconds(initial).toLocalDateTime(zone)
    // The date picker works in UTC days: hand it the local day as a UTC midnight.
    val dayState = rememberDatePickerState(initialSelectedDateMillis = start.date.atStartOfDayIn(kotlinx.datetime.TimeZone.UTC).toEpochMilliseconds())
    val timeState = rememberTimePickerState(start.hour, start.minute, LocalFormat.is24Hour)
    var step by remember { mutableIntStateOf(0) }
    if (step == 0) {
        DatePickerDialog(dismiss, confirmButton = { TextButton({ step = 1 }) { Text("Next") } },
            dismissButton = { TextButton(dismiss) { Text("Cancel") } }) { DatePicker(dayState) }
    } else {
        AlertDialog(dismiss,
            confirmButton = {
                TextButton({
                    val day = dayState.selectedDateMillis?.let { kotlin.time.Instant.fromEpochMilliseconds(it).toLocalDateTime(kotlinx.datetime.TimeZone.UTC).date } ?: start.date
                    picked(kotlinx.datetime.LocalDateTime(day, kotlinx.datetime.LocalTime(timeState.hour, timeState.minute)).toInstant(zone).toEpochMilliseconds())
                }) { Text("Done") }
            },
            dismissButton = { TextButton(dismiss) { Text("Cancel") } },
            text = { TimePicker(timeState) })
    }
}
