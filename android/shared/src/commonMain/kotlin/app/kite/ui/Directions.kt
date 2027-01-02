@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import kotlinx.coroutines.IO
import kotlinx.datetime.toLocalDateTime

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/** Route preview: the from/to card on top, routes on the map, the trip sheet below. */
@Composable
fun DirectionsOverlay(model: AppModel) {
    val density = LocalDensity.current
    var cardHeight by remember { mutableStateOf(130.dp) }
    val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = model.directions
        val full = maxHeight
        Box(Modifier.align(Alignment.BottomCenter)) {
            BottomSheet(model.detent, { model.detent = it }, full, tripPeek(d),
                topClearance = statusTop + 6.dp + (if (d != null && slimTrip(d)) 0.dp else cardHeight + 16.dp),
                header = {
                    // The route card's time and Go stay readable at the phone's biggest text sizes: words grow up to
                    // about a third bigger here, so the time, "min" and Go keep their room on a small phone.
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale.coerceAtMost(1.35f))) {
                        TripHeader(model)
                    }
                }, content = { TripBody(model) })
        }
        if (d != null) {
            // The plain trip keeps the top of the map clear: its from/to row is in the island (see TripHeader).
            // With stops or another start, the full box is back at the top so each can be changed.
            val top = if (slimTrip(d)) 0.dp else cardHeight
            if (!slimTrip(d)) Box(Modifier.statusBarsPadding().padding(top = 6.dp).fromTop().onSizeChanged { cardHeight = with(density) { it.height.toDp() } }) {
                EndpointsCard(model, d)
            }
            Box(Modifier.statusBarsPadding().padding(top = 6.dp + top + (if (slimTrip(d)) 0.dp else 14.dp)).padding(horizontal = 16.dp).fillMaxWidth(),
                contentAlignment = Alignment.TopCenter) {
                AvoidRoadCard(model, d)
            }
        }
    }
    androidx.compose.ui.backhandler.BackHandler { model.closeDirections() }
}

@Composable
fun EndpointsCard(model: AppModel, state: DirectionsState) {
    val dark = LocalDark.current
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).tap { model.closeDirections() }, contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = primaryText, modifier = Modifier.size(26.dp))
        }
        // At most about two fifths of the screen, scrolling past that: four stops on a small phone hid
        // the trip's time and Go under it.
        val maxH = with(LocalDensity.current) { (androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height * 0.4f).toDp() }
        Column(Modifier.weight(1f).heightIn(max = maxH.coerceAtLeast(200.dp)).verticalScroll(rememberScrollState())) {
            if (state.reversed || state.transit) {
                // From the place back to you (or trains and buses): the stops as they are, no reordering.
                if (state.reversed) Endpoint(Icons.Outlined.Circle, Vela.tealLight, state.destination.name) else OriginRow(model, state)
                // Swapped, the stops are visited last to first (the route goes through them reversed).
                val order = if (state.reversed) state.stops.indices.reversed() else state.stops.indices
                order.forEachIndexed { n, i ->
                    HorizontalDivider(Modifier.padding(start = 30.dp))
                    StopRow(n, state.stops[i].name, last = false, remove = { model.removeStop(i) }, handle = null)
                }
                HorizontalDivider(Modifier.padding(start = 30.dp))
                if (state.reversed) OriginRow(model, state) else Endpoint(Icons.Filled.Place, Vela.closed, state.destination.name)
            } else {
                OriginRow(model, state)
                // The stops and where the trip ends, in visiting order: drag any of them by its grip,
                // the destination too, so a stop can become where the trip ends (GitHub #110).
                val places = model.tripPlaces(state)
                ReorderColumn(places.map { it.id }, { from, to -> model.moveStop(from, to) }) { i, handle, _ ->
                    Column {
                        HorizontalDivider(Modifier.padding(start = 30.dp))
                        val last = i == places.size - 1
                        // The end keeps the name it's shown by (its entrance or car park, when picked).
                        StopRow(i, if (last) state.destination.name else places[i].name, last = last,
                            remove = if (last) null else ({ model.removeStop(i) }), handle = if (places.size > 1) handle else null)
                    }
                }
            }
            if (!state.transit && state.stops.size < 8) {
                HorizontalDivider(Modifier.padding(start = 30.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).height(44.dp).tap { model.addingStop = true }, verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Filled.Add, null, tint = Vela.accentText(dark), modifier = Modifier.size(18.dp))
                        Text("Add stop", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Vela.accentText(dark), maxLines = 1)
                    }
                    if (!state.reversed && state.stops.size >= 2) BestOrderButton(model.stopOrderBusy) { model.bestStopOrder() }
                }
            } else if (!state.transit && !state.reversed && state.stops.size >= 2) {
                HorizontalDivider(Modifier.padding(start = 30.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { BestOrderButton(model.stopOrderBusy) { model.bestStopOrder() } }
            }
            model.stopOrderNote?.let { note ->
                LaunchedEffect(note) { kotlinx.coroutines.delay(6000); if (model.stopOrderNote == note) model.stopOrderNote = null }
                Text(note, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = secondaryText, modifier = Modifier.padding(start = 30.dp, bottom = 4.dp))
            }
        }
        Box(Modifier.size(48.dp).clip(CircleShape).background(Vela.chip(dark)).tap { model.reverseDirections() }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.SwapVert, "Swap start and end", tint = primaryText, modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * The plain trip (from where you are, no stops) in one slim row, so most of the screen is map
 * (route screen "A · Map first", Matteo 2026-11-22). Tap the names to start from somewhere else;
 * with a stop or another start, the full box comes back so each can be changed or removed.
 */
@Composable
private fun SlimEndpoints(model: AppModel, state: DirectionsState) {
    val dark = LocalDark.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 6.dp, end = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).tap { model.closeDirections() }, contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = primaryText, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f).tap { model.pickingOrigin = true }, verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(if (state.reversed) tr("From %s", placeName(state.destination.name)) else tr("From your location"), fontSize = 14.sp,
                fontWeight = FontWeight.Medium, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
            Text(if (state.reversed) tr("Your location") else placeName(state.destination.name), fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
        }
        if (!state.transit) {
            Box(Modifier.size(48.dp).clip(CircleShape).tap { model.addingStop = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, "Add stop", tint = Vela.accentText(dark), modifier = Modifier.size(26.dp))
            }
        }
        Box(Modifier.size(48.dp).clip(CircleShape).background(Vela.chip(dark)).tap { model.reverseDirections() }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.SwapVert, "Swap start and end", tint = primaryText, modifier = Modifier.size(24.dp))
        }
    }
}

/**
 * "Your location", or the place picked to start from instead: tap to pick one (GitHub #55),
 * ✕ to go back to where you are.
 */
@Composable
private fun OriginRow(model: AppModel, state: DirectionsState) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (state.origin == null) Icons.Filled.MyLocation else Icons.Outlined.Circle, null,
            tint = if (state.reversed) Vela.closed else Vela.tealLight, modifier = Modifier.size(18.dp))
        Text(state.origin?.name ?: "Your location", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).tap { model.pickingOrigin = true }, name = true)
        if (state.origin != null) {
            Box(Modifier.size(46.dp).clip(CircleShape).tap { model.setOrigin(null) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Start from your location", tint = secondaryText, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Tap the route to avoid a road (GitHub idea, 0.7.17): "Avoid Bassett Avenue?", then while it looks
 * for a way round, then "Avoiding Bassett Avenue" with Undo. Small, under the from/to box.
 */
@Composable
fun AvoidRoadCard(model: AppModel, state: DirectionsState) {
    val dark = LocalDark.current
    val ask = model.avoidAsk
    when {
        ask != null -> Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).glass(RoundedCornerShape(27.dp)).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Block, null, tint = Vela.closed, modifier = Modifier.size(22.dp))
            // Two lines rather than a cut-off name ("Avoid Russell Boule…").
            Text(tr("Avoid %s?", ask.road ?: tr("that road")), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, lineHeight = 20.sp,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("Cancel", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = secondaryText, modifier = Modifier.heightIn(min = 46.dp).tap { model.avoidAsk = null }.padding(horizontal = 8.dp, vertical = 12.dp))
            Box(Modifier.height(40.dp).clip(CircleShape).background(Vela.accent(dark)).tap { model.avoidRoad() }.padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center) {
                Text("Avoid", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Vela.onAccent(dark))
            }
        }
        model.avoidFailed != null && state.mode == TravelMode.DRIVE && !state.transit -> Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).glass(RoundedCornerShape(27.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Block, null, tint = Vela.closed, modifier = Modifier.size(22.dp))
            Text(model.avoidFailed ?: "", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2, lineHeight = 20.sp,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box(Modifier.size(46.dp).clip(CircleShape).tap { model.avoidFailed = null }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Close", tint = secondaryText, modifier = Modifier.size(20.dp))
            }
        }
        model.avoidBusy -> Row(Modifier.height(46.dp).glass(CircleShape).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("Finding a way round…", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
        }
        state.avoidNames.isNotEmpty() && state.mode == TravelMode.DRIVE && !state.transit -> Row(Modifier.height(44.dp).glass(CircleShape).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Block, null, tint = Vela.closed, modifier = Modifier.size(18.dp))
            Text("Avoiding ${avoidNames(state.avoidNames)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text("Undo", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark), modifier = Modifier.tap { model.undoAvoid() }.padding(horizontal = 6.dp, vertical = 10.dp))
        }
    }
}

/** Google's "A8 and A10" with the "and" in Kite's language. */
fun viaText(s: String): String = if (I18n.lang == "en") s else s.replace(" and ", tr(" and "))

fun avoidNames(list: List<String>): String {
    val seen = list.distinct()
    return if (seen.size <= 2) seen.joinToString(tr(" and ")) else tr("%s and %s more", seen[0], seen.size - 1)
}

/** One stop (numbered) or the trip's end (the red pin) in the from/to box, with ✕ to remove a stop and the grip to move it. */
@Composable
private fun StopRow(i: Int, name: String, last: Boolean, remove: (() -> Unit)?, handle: Modifier?) {
    // Two lines for a long name: with the ✕ and the grip beside it, one line cut "Twyford Station" to "Twyford ...".
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StopMarker(i, last)
        Text(name, fontSize = if (last) 18.sp else 17.sp, fontWeight = if (last) FontWeight.SemiBold else FontWeight.Medium, color = primaryText, maxLines = 2,
            lineHeight = 20.sp, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 4.dp), name = true)
        if (remove != null) Box(Modifier.size(width = 40.dp, height = 46.dp).clip(CircleShape).tap(remove), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, "Remove stop", tint = secondaryText, modifier = Modifier.size(20.dp))
        }
        if (handle != null) DragGrip(handle)
    }
}

@Composable
private fun Endpoint(icon: ImageVector, color: Color, text: String) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Text(text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
    }
}

fun delayColor(r: Route, dark: Boolean): Color = when (r.delayLevel) {
    2 -> if (dark) Vela.closedDark else Vela.closed
    1 -> Color(0xFFE37400)
    else -> Vela.accentText(dark)
}


/** The place shuts before, or just as, this trip gets there. */
fun closingWarning(d: DirectionsState): ClosingCheck.Warning? {
    val r = d.route ?: return null
    if (d.transit || d.previewOnly) return null
    // The place's hours are in its own time: a shop in Paris shuts at its 6 pm, not a UK phone's.
    // Where Kite doesn't know the place's zone, the phone's is only trusted for a place nearby (same zone,
    // almost surely); a far one gets no warning rather than one hours out.
    val zone = PlaceZone.known(d.destination.location) ?: run {
        val here = LocationService.last ?: return null
        if (app.kite.core.LatLng(here.lat, here.lng).distanceTo(d.destination.location) > 250_000) return null
        kotlinx.datetime.TimeZone.currentSystemDefault()
    }
    val now = kotlin.time.Clock.System.now().toLocalDateTime(zone)
    return ClosingCheck.warning(d.destination.statusText, now.hour * 60 + now.minute, r.durationSeconds)
}

/** A plain trip: from where you are, no stops. Its from/to row lives in the island, not in a box at the top. */
fun slimTrip(d: DirectionsState): Boolean = d.stops.isEmpty() && d.origin == null

/** How tall the sheet sits at rest, so everything above the fold (cards, Go, modes) is in view. */
fun tripPeek(d: DirectionsState?): androidx.compose.ui.unit.Dp {
    if (d == null) return 300.dp
    val row = if (slimTrip(d)) 62 else 0
    if (d.transit) return (200 + row).dp
    val r = d.route
    // One small card for the picked route, then the mode button and Go: the rest of the screen is map.
    val base = if (r == null) 300 else 222 + if (slowNow(r)) 24 else 0
    val notes = if (chargesHeight > 0.dp) chargesHeight + 12.dp else 0.dp
    return (base + row + if (closingWarning(d) != null) 36 else 0).dp + notes
}

/** How tall the charge and clean air notes under the picked route are right now (0 when there are none). */
private var chargesHeight by mutableStateOf(0.dp)

@Composable
private fun RouteOptionsButton(model: AppModel) {
    val dark = LocalDark.current
    val s = AppSettings
    var menu by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Vela.chip(dark)).tap { menu = true }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Tune, "Route options", tint = primaryText, modifier = Modifier.size(22.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Avoid tolls") }, trailingIcon = { Checkbox(s.avoidTolls, null) },
                onClick = { s.avoidTolls = !s.avoidTolls; model.reloadRoutes() })
            DropdownMenuItem(text = { Text("Avoid ${Fmt.motorways}") }, trailingIcon = { Checkbox(s.avoidHighways, null) },
                onClick = { s.avoidHighways = !s.avoidHighways; model.reloadRoutes() })
            DropdownMenuItem(text = { Text("Avoid ferries") }, trailingIcon = { Checkbox(s.avoidFerries, null) },
                onClick = { s.avoidFerries = !s.avoidFerries; model.reloadRoutes() })
        }
    }
}

@Composable
private fun GoButton(model: AppModel) {
    val dark = LocalDark.current
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).press { model.startNavigation() }.clip(CircleShape).background(Vela.accent(dark)),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Navigation, null, tint = Vela.onAccent(dark), modifier = Modifier.size(28.dp))
        Text("Go", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Vela.onAccent(dark))
    }
}

@Composable
private fun ClosingLine(d: DirectionsState) {
    val w = closingWarning(d) ?: return
    val dark = LocalDark.current
    val red = if (dark) Vela.closedDark else Vela.closed
    Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Schedule, null, tint = red, modifier = Modifier.size(20.dp))
        // A place in another time zone: its closing time is its own, beside an arrival time on the phone's clock.
        val time = if (w.minutes >= 0) clockAt(w.minutes) else w.closes
        val closes = if (otherZone(d)) "$time local time" else time
        Text(if (w.before) "Closes at $closes, before you arrive" else "Closes at $closes, just after you arrive",
            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = red, maxLines = 1, overflow = TextOverflow.Ellipsis, fitLine = true)
    }
}

private fun otherZone(d: DirectionsState): Boolean = runCatching {
    val zone = PlaceZone.known(d.destination.location) ?: return false
    val at = kotlin.time.Clock.System.now()
    at.toLocalDateTime(zone) != at.toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault())
}.getOrDefault(false)

/** A time of day on the phone's 12 or 24 hour clock, in Kite's language ("17:30", "5:30 pm", "5:30 p. m."). */
private fun clockAt(minutes: Int): String {
    val h = (minutes / 60) % 24; val m = minutes % 60
    if (LocalFormat.is24Hour) return "$h:${m.toString().padStart(2, '0')}"
    val marks = LocalFormat.amPm
    val h12 = if (h % 12 == 0) 12 else h % 12
    return "$h12:${m.toString().padStart(2, '0')} " + (marks.getOrNull(if (h < 12) 0 else 1) ?: if (h < 12) "am" else "pm")
}

/** Traffic is worth a mention only when it's slowing this route down. */
fun slowNow(r: Route): Boolean = r.mode == TravelMode.DRIVE && r.trafficSeconds != null && r.delayLevel > 0

/** A trip time in big type, smaller when the words are long ("1 Std. 9 Min." in German), so it's never cut off. */
internal fun bigTimeSize(text: String, base: Int) = when {
    text.length <= 9 -> base.sp
    text.length <= 12 -> (base * 0.72).sp
    else -> (base * 0.62).sp
}

/** The big trip time, which is huge already: kept at its own size with the phone's biggest text, so "37 min" keeps its "min". */
@Composable
internal fun bigTimeSizeFit(text: String, base: Int): androidx.compose.ui.unit.TextUnit {
    val scale = LocalDensity.current.fontScale
    val s = bigTimeSize(text, base)
    return if (scale > 1f) (s.value / scale).sp else s
}

/** The picked route, small: its time big, the road it takes, when you'd arrive and how far. */
@Composable
private fun PickedRoute(r: Route) {
    val dark = LocalDark.current
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            val time = tr(Fmt.duration(r.durationSeconds))
            Text(time, fontSize = bigTimeSizeFit(time, 40), fontWeight = FontWeight.ExtraBold, color = delayColor(r, dark),
                maxLines = 1, lineHeight = 44.sp)
            Text(r.summary?.let { tr("via %s", viaText(it)) } ?: Fmt.distance(r.distanceMeters), fontSize = 17.sp, fontWeight = FontWeight.Medium,
                color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (slowNow(r)) Text("+${Fmt.duration(r.durationSeconds - r.typicalSeconds)} traffic", fontSize = 16.sp,
                fontWeight = FontWeight.Bold, color = delayColor(r, dark), maxLines = 1)
        }
        Column(Modifier.widthIn(max = 150.dp), horizontalAlignment = Alignment.End) {
            val day = Fmt.arrivalDay(r.durationSeconds)
            // With big text the time and "arrive" go on two lines rather than "10:47 pm arri…".
            if (day.isEmpty() && LocalDensity.current.fontScale <= 1.15f) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(Fmt.arrivalTime(r.durationSeconds), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                Text(tr("arrive"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1)
            } else {
                // "arrive tomorrow" on a trip that runs past midnight: on its own line, so with a
                // 12-hour clock ("12:22 AM") and a long word ("Ankunft morgen") the trip time keeps its room.
                Text(Fmt.arrivalTime(r.durationSeconds), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                Text(if (day.isEmpty()) tr("arrive") else tr("arrive %s", day), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1)
            }
            if (r.summary != null) Text(Fmt.distance(r.distanceMeters), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                color = Vela.muted(dark), maxLines = 1)
        }
    }
}

/** How you travel, behind one button next to Go: drive, cycle, walk or public transport, plus the route options. */
@Composable
private fun ModeButton(model: AppModel, d: DirectionsState) {
    val dark = LocalDark.current
    val s = AppSettings
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.heightIn(min = 68.dp).clip(CircleShape).background(Vela.chip(dark)).tap { menu = true }.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(if (d.transit) Icons.Filled.Tram else modeIcon(d.mode), "How you travel", tint = primaryText, modifier = Modifier.size(28.dp))
            Icon(Icons.Filled.ExpandMore, null, tint = secondaryText, modifier = Modifier.size(22.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            fun time(m: TravelMode) = if (m in d.loading) "…" else d.routes[m]?.firstOrNull()?.let { Fmt.shortDuration(it.durationSeconds) } ?: "–"
            TravelMode.entries.forEach { m ->
                DropdownMenuItem(text = { Text(tr(modeName(m)) + " · " + tr(time(m)), name = true) }, leadingIcon = { Icon(modeIcon(m), null) },
                    trailingIcon = { if (!d.transit && m == d.mode) Icon(Icons.Filled.Check, null) },
                    onClick = { menu = false; model.setMode(m) })
            }
            DropdownMenuItem(text = { Text(tr("Public transport") + ((d.pickedTrip ?: d.trips?.firstOrNull())?.let { " · " + tr(Fmt.shortDuration(it.durationSeconds)) } ?: ""), name = true) },
                leadingIcon = { Icon(Icons.Filled.Tram, null) }, trailingIcon = { if (d.transit) Icon(Icons.Filled.Check, null) },
                onClick = { menu = false; model.showTransit() })
            if (!d.transit) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Avoid tolls") }, trailingIcon = { Checkbox(s.avoidTolls, null) },
                    onClick = { s.avoidTolls = !s.avoidTolls; model.reloadRoutes() })
                DropdownMenuItem(text = { Text("Avoid ${Fmt.motorways}") }, trailingIcon = { Checkbox(s.avoidHighways, null) },
                    onClick = { s.avoidHighways = !s.avoidHighways; model.reloadRoutes() })
                DropdownMenuItem(text = { Text("Avoid ferries") }, trailingIcon = { Checkbox(s.avoidFerries, null) },
                    onClick = { s.avoidFerries = !s.avoidFerries; model.reloadRoutes() })
            }
        }
    }
}

fun modeName(m: TravelMode): String = when (m) {
    TravelMode.DRIVE -> "Drive"
    TravelMode.BIKE -> "Cycle"
    TravelMode.WALK -> "Walk"
}

/** The part of the trip sheet always in view: how long, how you go, and a giant Go. */
@Composable
fun TripHeader(model: AppModel) {
    val d = model.directions ?: return
    val dark = LocalDark.current
    val ctx = Phone
    val picked = d.route
    if (slimTrip(d)) SlimEndpoints(model, d)
    if (!d.transit && picked != null) {
        // "A · Map first" (Matteo, 2026-11-22): only the picked route here, small. The others are the grey
        // lines on the map; tap one or its time bubble to switch. All of them are listed further down too.
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PickedRoute(picked)
            ClosingLine(d)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ModeButton(model, d)
                Box(Modifier.weight(1f)) { if (!d.previewOnly) GoButton(model) else PreviewLine(d) }
            }
        }
        return
    }
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.weight(1f)) {
                val r = d.route
                when {
                    d.transit -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(d.pickedTrip?.let { Fmt.duration(it.durationSeconds) } ?: "Transit", fontSize = 40.sp, fontWeight = FontWeight.ExtraBold,
                            color = Vela.accentText(dark))
                        Text("By public transport", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark))
                    }
                    r != null -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val time = tr(Fmt.duration(r.durationSeconds))
                        Text(time, fontSize = bigTimeSizeFit(time, 44), fontWeight = FontWeight.ExtraBold, color = delayColor(r, dark),
                            maxLines = 1, lineHeight = 48.sp)
                        Text("${Fmt.distance(r.distanceMeters)} · arrive ${Fmt.arrival(r.durationSeconds)}", fontSize = 17.sp,
                            fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    d.mode in d.loading -> Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp, color = Vela.accent(dark))
                        Column(Modifier.weight(1f)) {
                            Text("Finding routes…", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                            if (d.slow) Text("The signal looks weak. Routes need the internet.", fontSize = 15.sp, lineHeight = 19.sp, color = Vela.muted(dark))
                        }
                    }
                    else -> Column(Modifier.heightIn(min = 52.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(d.errors[d.mode] ?: "No route found.", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Vela.muted(dark))
                        if (model.location.denied) PillButton("Open Settings", Icons.Filled.MyLocation, filled = true) { LocationService.openSettings() }
                        // Not when it says why (too far, sea in the way): trying again wouldn't change that.
                        else if (d.errors[d.mode]?.let { it == "No route found." || it.startsWith("Couldn't") || it.startsWith("No internet") || it.startsWith("No signal") } == true)
                            PillButton("Try again", Icons.Filled.Refresh) { model.reloadRoutes() }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (!d.transit) RouteOptionsButton(model)
        }
        ModeTabs(model, d)
        ClosingLine(d)
        if (!d.transit && !d.previewOnly && d.route != null) GoButton(model) else if (d.route != null) PreviewLine(d)
    }
}

/** Instead of Go when the trip doesn't start where you are. */
@Composable
private fun PreviewLine(d: DirectionsState) {
    if (d.origin == null || d.transit) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Visibility, null, tint = secondaryText, modifier = Modifier.size(18.dp))
        Text("Just a preview: to drive it, start from your location", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
    }
}

fun modeIcon(m: TravelMode): ImageVector = when (m) {
    TravelMode.DRIVE -> Icons.Filled.DirectionsCar
    TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
    TravelMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
}

@Composable
fun ModeTabs(model: AppModel, state: DirectionsState) {
    // Four equal tiles, always all in view, so the right one is easy to hit.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TravelMode.entries.forEach { m ->
            ModeTile(modeIcon(m), !state.transit && m == state.mode, m in state.loading,
                state.routes[m]?.firstOrNull()?.let { Fmt.shortDuration(it.durationSeconds) }) { model.setMode(m) }
        }
        ModeTile(Icons.Filled.Tram, state.transit, state.trips == null,
            // The same trip the header shows (the picked one, else the first), so the two never disagree.
            (state.pickedTrip ?: state.trips?.firstOrNull())?.let { Fmt.shortDuration(it.durationSeconds) }) { model.showTransit() }
    }
}

@Composable
private fun RowScope.ModeTile(icon: ImageVector, on: Boolean, loading: Boolean, time: String?, onClick: () -> Unit) {
    val dark = LocalDark.current
    val fg = if (on) Vela.onAccent(dark) else primaryText
    Column(Modifier.weight(1f).heightIn(min = 62.dp).clip(RoundedCornerShape(18.dp)).background(if (on) Vela.accent(dark) else Vela.chip(dark))
        .tap(onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp))
        if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = fg)
        // "1 Std. 1 Min." doesn't fit a quarter of the row on one line: two lines, a touch smaller, rather than cut.
        else {
            val t = tr(time ?: "–")
            Text(t, fontSize = if (t.length > 8) 14.sp else 16.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 2, lineHeight = 16.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp), name = true)
        }
    }
}

@Composable
fun TripBody(model: AppModel) {
    val d = model.directions ?: return
    val dark = LocalDark.current
    val ctx = Phone
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val r = d.route
        when {
            d.transit -> TransitBody(model, d)
            r != null -> {
                if (r.mode == TravelMode.DRIVE) RouteCharges(r)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val best = d.current.minOfOrNull { it.durationSeconds } ?: r.durationSeconds
                    val lead = if (r.durationSeconds <= best + 30) (if (r.trafficSeconds != null) "Fastest route now" else "Best route") else "Slower route"
                    // The road and any traffic hold-up are on the card above; this just says how it compares.
                    Text(lead, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                    if (r.mode == TravelMode.DRIVE) Box(Modifier.padding(top = 2.dp)) { RouteTolls(r) }
                    if (r.mode == TravelMode.DRIVE) Box(Modifier.padding(top = 2.dp)) { ArrivalRows(model, d) }
                    if (r.mode == TravelMode.DRIVE && d.avoidNames.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.TouchApp, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                            Text("Tap a road on the route to avoid it", fontSize = 15.sp, color = secondaryText)
                        }
                    }
                    if (r.mode == TravelMode.DRIVE) Box(Modifier.padding(top = 4.dp)) {
                        RouteWazeSummary(r, onShow = { model.showSpot(it.location) }, onFound = { model.routeReports = it })
                    }
                    if (r.mode == TravelMode.DRIVE) Box(Modifier.padding(top = 6.dp)) { RouteLiveCams(model, r) }
                }
                // The other routes as a list too, for anyone who'd rather not tap the map.
                if (d.current.size > 1) {
                    Column {
                        Text("Other routes", fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
                        d.current.forEachIndexed { i, alt ->
                            if (alt.id != r.id) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).tap { model.selectRoute(i) }, verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.AutoMirrored.Filled.CallSplit, null, tint = secondaryText, modifier = Modifier.width(22.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("${tr(Fmt.duration(alt.durationSeconds))} · ${Fmt.distance(alt.distanceMeters)}", fontSize = KType.subheadline,
                                            fontWeight = FontWeight.Medium, color = primaryText)
                                        alt.summary?.let { Text(tr("via %s", viaText(it)), fontSize = KType.caption, color = secondaryText) }
                                    }
                                    val diff = alt.durationSeconds - r.durationSeconds
                                    // Under half a minute apart would round to "+1 min": call it the same.
                                    Text(if (abs(diff) < 30) "Same time" else if (diff > 0) "+${Fmt.duration(diff)}" else "−${Fmt.duration(-diff)}",
                                        fontSize = KType.caption, color = secondaryText)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Text("Steps", fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
                StepsList(r)
                Row(Modifier.height(52.dp).clip(CircleShape).background(Vela.tonal(dark)).tap { ctx.share(d.destination.shareUrl) }.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Share, null, tint = Vela.onTonal(dark), modifier = Modifier.size(20.dp))
                    Text("Share place", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Vela.onTonal(dark))
                }
            }
            d.mode in d.loading -> Row(Modifier.padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("Finding routes…", color = secondaryText)
            }
            // No route: the card at the top already says so (with Try again), so nothing is repeated here.
            else -> {}
        }
    }
}

/** Pay-later charges on this route (Dartford, the Mersey bridges, London's zone): there's no barrier to remind you. */
@Composable
fun RouteCharges(route: Route) {
    val dark = LocalDark.current
    val clean = AppSettings.cleanCar
    var charges by remember(route.id, clean) { mutableStateOf(RouteChargesDemo.charges) }
    // Abroad, when the map servers never answered: say so quietly rather than look like "no zones".
    var unchecked by remember(route.id, clean) { mutableStateOf(false) }
    LaunchedEffect(route.id, clean) {
        val countries = withContext(Dispatchers.Default) { Abroad.countries(route.polyline) }
        var home = withContext(Dispatchers.Default) {
            (if (takesFerry(route)) listOf(FERRY_NOTE) else emptyList()) +
                RoadCharges.on(route.polyline) + CleanAirZones.on(route.polyline, clean) + Abroad.vignettes(countries) + EuroZones.on(route.polyline)
        }
        if (home.isNotEmpty() || RouteChargesDemo.charges.isEmpty()) charges = home
        // With Avoid tolls on, the route may keep off a country's motorways altogether (Munich to Venice
        // over the Brenner pass road): then that country's vignette isn't needed. Kept if the map doesn't answer.
        // Also checked, Avoid tolls or not, when the route spends under 40 km in the country: a drive across
        // Vienna or Zurich on town streets needs no vignette, and the simplified outlines put border towns
        // like Konstanz or Freilassing a little inside Switzerland or Austria.
        if (home.any { it.vignette } && RouteChargesDemo.charges.isEmpty()) {
            val codeOf = Abroad.vignetteCodes()
            val notNeeded = home.filter { it.vignette }.filter { v ->
                val code = codeOf[v.name] ?: return@filter false
                val parts = withContext(Dispatchers.Default) { Abroad.stretchesIn(route.polyline, setOf(code)) }
                val km = parts.sumOf { p -> p.zipWithNext { a, b -> a.distanceTo(b) }.sum() } / 1000
                if (!AppSettings.avoidTolls && km >= 40) return@filter false
                var uses: Boolean? = false
                for (part in parts.take(6)) {
                    val u = withContext(Dispatchers.IO) { Valhalla.usesMotorwayOrToll(part) }
                    if (u != false) { uses = u; break }
                }
                if (DemoScript.active) klog("KiteTrace", "vignette ${v.name} (${km.toInt()} km in it, Avoid tolls ${AppSettings.avoidTolls}): motorways ${uses ?: "no answer"}")
                uses == false
            }.map { it.name }
            if (notNeeded.isNotEmpty()) { home = home.filter { it.name !in notNeeded }; charges = home }
        }
        // Zones abroad come from the road map: asked once for this route, added when they arrive.
        // The map servers are often busy: no answer is asked again a few times, later each time.
        var abroad: List<RoadCharge>? = null
        for (attempt in 0 until 5) {
            if (attempt > 0) kotlinx.coroutines.delay(20_000L * attempt)
            val t0 = nowMillis()
            var whole = true
            abroad = withContext(Dispatchers.IO) { EuroZones.load(route.polyline, countries, complete = { whole = it }) }
            if (DemoScript.active) klog("KiteTrace", "zones on route (try ${attempt + 1}, ${(nowMillis() - t0) / 1000} s): " +
                (abroad?.let { z -> if (z.isEmpty()) "none" else z.joinToString { it.name } } ?: "no answer from the map servers") + if (abroad != null && !whole) " (only part of the route answered)" else "")
            if (abroad != null) {
                // Show what came in now. Part of a long route left unchecked: say so (a half-done check
                // mustn't read as "no zones") and ask again a little later; a whole answer ends it.
                val got = abroad.filter { a -> home.none { it.name == a.name } }
                if (got.isNotEmpty() && RouteChargesDemo.charges.isEmpty()) charges = home + got
                if (whole) { unchecked = false; break }
                if (RouteChargesDemo.charges.isEmpty()) unchecked = true
            } else if (attempt == 2 && charges.size == home.size) unchecked = RouteChargesDemo.charges.isEmpty() && countries.any { it !in setOf("GB", "US", "CA", "MX") }
        }
        if (abroad == null && charges.size == home.size)
            unchecked = RouteChargesDemo.charges.isEmpty() && countries.any { it !in setOf("GB", "US", "CA", "MX") }
    }
    // The sheet at rest grows by the height of these notes, so one is never cut in half at the bottom of the screen.
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { chargesHeight = 0.dp } }
    if (charges.isEmpty() && !unchecked) { SideEffect { chargesHeight = 0.dp }; return }
    Column(Modifier.onSizeChanged { chargesHeight = with(density) { it.height.toDp() } }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    charges.forEach { c ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Vela.chip(dark)).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(when { c.ferry -> Icons.Filled.DirectionsBoat; c.zone -> Icons.Filled.Eco; c.price?.startsWith("£") != false && !c.vignette && c.note != AUSTRIA_SECTION_TOLL -> Icons.Filled.CurrencyPound; else -> Icons.Filled.Toll }, null,
                tint = if (c.zone) Color(0xFF15803D) else if (c.ferry) Vela.routeBlue else Color(0xFFE37400), modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // The price in heavier type, so "£3.50 a car" stands out on the line.
                Text(buildAnnotatedString {
                    if (c.ferry) append(tr("Ferry crossing on this route")) else
                    append(tr(when { c.ztl -> "Limited traffic zone on this route: %s"; c.zone -> "Clean air zone on this route: %s"; c.vignette -> "Vignette needed: %s"; else -> "Charge on this route: %s" }, tr(c.name)))
                    if (!c.zone) c.price?.let { append("\u00A0· "); withStyle(SpanStyle(fontWeight = FontWeight.Black)) { append(tr(if (c.vignette) "from %s" else "%s a car", I18n.price(it))) } }
                }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                // The note in the phone's language first: its translation already says the times the local way
                // ("de 6 h à 22 h"). Only an untranslated (English) note gets the phone's clock, "06:00 to 22:00".
                val note = tr(c.note)
                Text(if (note != c.note) note else Fmt.clock(c.note), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), lineHeight = 19.sp)
            }
        }
    }
    if (unchecked) Text("Couldn't check this route for clean air zones just now.", fontSize = 15.sp, fontWeight = FontWeight.Medium,
        color = Vela.muted(dark), lineHeight = 19.sp)
    }
}

/**
 * Toll roads. With "Avoid tolls" on: a quiet "No tolls" when the route is clear, or a plain warning
 * naming the toll road when there was no way round it. With it off, abroad: the toll motorways the
 * route uses in countries with toll booths (France, Italy, Spain…), so the cost is no surprise.
 * Checked against the road map's own toll marks; nothing at all when the map server doesn't answer.
 */
@Composable
fun RouteTolls(route: Route) {
    val avoid = AppSettings.avoidTolls
    var tolls by remember(route.id, avoid) { mutableStateOf(RouteTollsDemo.tolls) }
    var tollLands by remember(route.id) { mutableStateOf(emptyList<String>()) }
    var plateLands by remember(route.id) { mutableStateOf(emptyList<String>()) }
    // Whether the road matcher found a toll in a number-plate country: null until it answers (or never).
    var plateTolls by remember(route.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(route.id, avoid) {
        if (RouteTollsDemo.tolls != null || route.mode != TravelMode.DRIVE) return@LaunchedEffect
        if (!avoid) {
            val codes = withContext(Dispatchers.Default) { Abroad.countries(route.polyline) }
            tollLands = Abroad.tollCountriesOn(codes)
            plateLands = Abroad.plateTollCountriesOn(codes)
            // Plate tolls (US, Ireland, Norway, Portugal): only said when the road matcher finds a toll
            // on the stretches in those countries, so a short drive in Davis isn't warned about tolls.
            if (plateLands.isNotEmpty() && route.distanceMeters <= 500_000) {
                val plateCodes = Abroad.plateTollCountries.keys.filter { Abroad.plateTollCountries[it] in plateLands }.toSet()
                val parts = withContext(Dispatchers.Default) { Abroad.stretchesIn(route.polyline, plateCodes) }
                val found = mutableListOf<String>()
                var answered = true
                for (part in parts.take(4)) {
                    val got = withContext(Dispatchers.IO) { Valhalla.tolls(part) }
                    if (got == null) { answered = false; break }
                    found += got
                }
                if (answered) plateTolls = found.isNotEmpty()
            }
            if (tollLands.isEmpty()) return@LaunchedEffect
            // A long trip abroad would take dozens of map questions: just name the countries.
            if (route.distanceMeters > 500_000) return@LaunchedEffect
            // Only the stretches inside booth countries, so a UK pay-later road isn't called a booth.
            val stretches = withContext(Dispatchers.Default) { Abroad.stretchesIn(route.polyline, Abroad.tollCountries.keys) }
            if (stretches.isEmpty()) return@LaunchedEffect
            val found = mutableListOf<String>()
            for (part in stretches.take(4)) {
                val got = withContext(Dispatchers.IO) { Valhalla.tolls(part) } ?: return@LaunchedEffect
                got.forEach { if (it !in found) found += it }
            }
            tolls = found
            return@LaunchedEffect
        }
        tolls = withContext(Dispatchers.IO) { Valhalla.tolls(route.polyline) }
        klog("KiteTrace", "tolls with Avoid tolls on: ${tolls ?: "no answer"} (${route.polyline.size} points, ${(route.distanceMeters / 1000).toInt()} km)")
    }
    val t = tolls
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            when {
                avoid && t == null -> return@Row
                avoid && t!!.isEmpty() -> {
                    Icon(Icons.Filled.CheckCircle, null, tint = Vela.open, modifier = Modifier.size(18.dp))
                    Text("No tolls on this route", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Vela.open)
                }
                avoid -> {
                    Icon(Icons.Filled.Warning, null, tint = Color(0xFFE37400), modifier = Modifier.size(18.dp))
                    Text(tr("No toll-free way found. This route uses %s.", tollList(t!!)), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE37400))
                }
                tollLands.isEmpty() -> return@Row
                t != null && t.isEmpty() -> return@Row
                else -> {
                    Icon(Icons.Filled.Toll, null, tint = Color(0xFFE37400), modifier = Modifier.size(18.dp))
                    Text(if (t != null) tr("Tolls on this route: %s. Pay at the booths by card.", tollList(t))
                        else tr("Toll motorways likely in %s. Pay at the booths by card, or turn on Avoid tolls.", andList(tollLands.map { tr(it) })),
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE37400))
                }
            }
        }
        if (!avoid && plateLands.isNotEmpty() && (plateTolls == true || route.distanceMeters > 500_000)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Toll, null, tint = Color(0xFFE37400), modifier = Modifier.size(18.dp))
            Text(tr("Some roads in %s have tolls with no booths: cameras read your number plate. Pay online, or turn on Avoid tolls.", andList(plateLands.map { tr(it) })),
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE37400))
        }
    }
}

/** "France", "France and Italy", "France, Italy and Spain". */
fun andList(items: List<String>): String =
    if (items.size <= 1) items.firstOrNull().orEmpty() else items.dropLast(1).joinToString(", ") + tr(" and ") + items.last()

/** "the M6 Toll", "the M6 Toll and the Dartford Crossing". */
fun tollList(names: List<String>): String {
    // Other languages: no English "the", and their own "and" ("la AP-7 y la AP-2" reads oddly, "AP-7 y AP-2" doesn't).
    if (I18n.lang != "en") {
        val n = names.take(3).map { if (it == "A toll road") tr("a toll road") else it }
        return if (n.size <= 1) n.firstOrNull() ?: tr("a toll road") else andList(n)
    }
    val n = names.take(3).map { if (it == "A toll road") "a toll road" else "the $it" }
    return if (n.size <= 1) n.firstOrNull() ?: "a toll road" else n.dropLast(1).joinToString(", ") + " and " + n.last()
}

object RouteTollsDemo { var tolls: List<String>? = null }

/** Made-up charges for the build's screenshots. */
object RouteChargesDemo { var charges: List<RoadCharge> = emptyList() }

/** The steps worth saying, each with the length of the quiet name changes after it added on. */
@Composable
fun StepsList(route: Route, from: Int = 0) {
    val shown = remember(route.id, from) {
        val out = mutableListOf<Maneuver>()
        for (m in route.maneuvers.drop(from.coerceIn(0, route.maneuvers.size))) {
            if (m.silent && out.isNotEmpty()) out[out.size - 1] = out.last().copy(distanceMeters = out.last().distanceMeters + m.distanceMeters)
            else if (!m.silent) out += m
        }
        out
    }
    Column {
        shown.forEach { m ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(maneuverIcon(m.type), null, tint = primaryText, modifier = Modifier.size(30.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(I18n.places(tr(SpokenText.forScreen(m.instruction))), fontSize = 18.sp, fontWeight = FontWeight.Medium, color = primaryText)
                    m.laneHint?.let { Text(it, fontSize = KType.subheadline, color = secondaryText) }
                    if (m.distanceMeters > 0) Text(Fmt.distance(m.distanceMeters), fontSize = KType.subheadline, color = secondaryText)
                }
            }
            HorizontalDivider(Modifier.padding(start = 44.dp))
        }
    }
}

private fun clock(t: Long) = Fmt.time(t)

/** The Transit tab: each trip as a row of line chips with its times, the picked one's legs below. */
@Composable
fun TransitBody(model: AppModel, state: DirectionsState) {
    // Follows the trip's own setting, so a time set elsewhere (or kept from before) shows picked here.
    var kind by remember(state.transitTime == null, state.arriveBy) { mutableIntStateOf(if (state.transitTime == null) 0 else if (state.arriveBy) 2 else 1) }
    var whenAt by remember(state.transitTime) { mutableLongStateOf(state.transitTime ?: nowMillis()) }
    var picking by remember { mutableStateOf(false) }
    if (picking) DateTimePicker(whenAt, { picking = false }) { t ->
        picking = false
        whenAt = max(t, nowMillis() - 3_600_000)
        model.setTransitTime(kind, whenAt)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("Leave now", "Depart at", "Arrive by").forEachIndexed { i, label ->
                SegmentedButton(kind == i, { kind = i; model.setTransitTime(i, whenAt) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) {
                    // No tick, and room for two lines: "Partir maintenant" and "Jetzt losfahren" don't fit on one.
                    Text(label, maxLines = 2, fontSize = KType.footnote, lineHeight = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
        if (kind != 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Time", fontSize = KType.subheadline, color = primaryText, modifier = Modifier.weight(1f))
                Text(LocalFormat.dateTime(whenAt),
                    fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Vela.chip(LocalDark.current)).tap { picking = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
    val trips = state.trips
    when {
        trips != null && trips.isNotEmpty() -> {
            Column {
                trips.forEachIndexed { i, t ->
                    Box(Modifier.tap { model.selectTrip(i) }) { TripRow(t, t.id == state.pickedTrip?.id) }
                    HorizontalDivider()
                }
            }
            state.pickedTrip?.let { t ->
                Text("Steps", fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, modifier = Modifier.padding(top = 6.dp))
                TransitSteps(t)
            }
            Text("Timetables from Transitous", fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(top = 4.dp))
        }
        trips == null -> Row(Modifier.padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("Finding transit…", color = secondaryText)
        }
        else -> Text(state.tripsError ?: "No transit trips found.", color = secondaryText, modifier = Modifier.padding(vertical = 20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TripRow(trip: TransitTrip, picked: Boolean) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (picked) secondaryText.copy(alpha = 0.14f) else Color.Transparent)
        .padding(vertical = 10.dp, horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val a = trip.depart; val b = trip.arrive
            if (a != null && b != null) Text("${clock(a)} – ${clock(b)}", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText)
            Spacer(Modifier.weight(1f))
            Text(Fmt.duration(trip.durationSeconds), fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
        }
        // Wraps onto more lines for trips with many changes, like Google Maps does.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            trip.legs.forEachIndexed { i, leg ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (i > 0) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(12.dp))
                    if (leg.isWalk) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                        if (leg.durationSeconds >= 60) Text("${kotlin.math.round(leg.durationSeconds / 60).toLong()}", fontSize = KType.caption2, color = secondaryText)
                    } else LineChip(leg)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val first = trip.rides.firstOrNull()
            first?.depart?.let { Text(tr("%s from %s", clock(it), first.fromName), fontSize = KType.caption, color = secondaryText, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
            first?.delayMinutes?.let { late ->
                Text(if (late > 0) "$late min late" else if (late < 0) "${-late} min early" else "On time", fontSize = KType.caption,
                    color = if (late > 1) Vela.closed else Vela.open)
            }
        }
    }
}

@Composable
fun TransitSteps(trip: TransitTrip) {
    fun times(t: Long?, text: String) = t?.let { "${clock(it)}  $text" } ?: text
    Column {
        trip.legs.forEach { leg ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(vehicleIcon(leg.vehicle), null, modifier = Modifier.size(26.dp),
                    tint = if (leg.isWalk) secondaryText else leg.color?.let { Color(0xFF000000 or it) } ?: Vela.routeBlue)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (leg.isWalk) {
                        Text(if (leg.toName.isEmpty() || leg.toName == "END") "Walk to the destination" else "Walk to ${leg.toName}", fontSize = KType.subheadline, color = primaryText)
                        Text("${tr(Fmt.duration(leg.durationSeconds))} · ${Fmt.distance(leg.distanceMeters)}", fontSize = KType.caption, color = secondaryText)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            LineChip(leg)
                            leg.headsign?.let { Text(if (I18n.lang == "en") "to $it" else tr("Towards %s", it), fontSize = KType.subheadline, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        Text(times(leg.depart, leg.fromName), fontSize = KType.subheadline, color = primaryText)
                        Text("Ride ${leg.stops} stop${if (leg.stops == 1) "" else "s"} · ${Fmt.duration(leg.durationSeconds)}", fontSize = KType.caption, color = secondaryText)
                        Text(times(leg.arrive, tr("Get off at %s", leg.toName)), fontSize = KType.caption, color = secondaryText)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(start = 40.dp))
        }
    }
}

/** A full-screen page with a title bar and Cancel, used for the pickers. */
@Composable
fun PickerPage(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    FullScreenDialog(close) {
        val dark = LocalDark.current
        Column(Modifier.fillMaxSize().background(Vela.ground(dark)).systemBarsPadding().imePadding()) {
            Box(Modifier.fillMaxWidth().height(56.dp)) {
                // Each keeps its own part of the bar, so big text can't run "Cancel" into the title.
                Text("Cancel", fontSize = KType.body, color = Vela.accentText(dark), modifier = Modifier.align(Alignment.CenterStart)
                    .padding(start = 8.dp).widthIn(max = 104.dp).clip(RoundedCornerShape(8.dp)).tap(close).padding(horizontal = 10.dp, vertical = 8.dp),
                    maxLines = 1, fitLine = true)
                Text(title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, fitLine = true,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 112.dp))
            }
            content()
        }
    }
}

/** The search box at the top of a picker. */
@Composable
fun PickerSearchField(query: String, onQuery: (String) -> Unit, prompt: String, onSearch: () -> Unit) {
    val dark = LocalDark.current
    val requester = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
        .background(Vela.chip(dark)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Search, null, tint = secondaryText, modifier = Modifier.size(22.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text(prompt, fontSize = KType.body, color = secondaryText)
            BasicTextField(query, onQuery, Modifier.fillMaxWidth().focusRequester(requester), singleLine = true,
                textStyle = TextStyle(fontSize = KType.body, color = primaryText, fontFamily = Rounded), cursorBrush = SolidColor(Vela.accent(dark)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }))
        }
        if (query.isNotEmpty()) Icon(Icons.Filled.Cancel, "Clear", tint = secondaryText, modifier = Modifier.size(20.dp).tap { onQuery("") })
    }
}

/** A section title in a picker list. */
@Composable
fun SectionTitle(text: String) {
    Text(text, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText,
        modifier = Modifier.padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 4.dp))
}

/**
 * At the other end (GitHub #63): a big place's main entrance, to drive to the door instead of the
 * middle of the building, and the car parks near it. Two slim rows, only when there's something to say.
 */
@Composable
fun ArrivalRows(model: AppModel, state: DirectionsState) {
    val dark = LocalDark.current
    val place = state.original ?: state.destination
    var door by remember(place.id) { mutableStateOf<LatLng?>(null) }
    var parks by remember(place.id) { mutableStateOf<List<CarPark>>(emptyList()) }
    var showParks by remember { mutableStateOf(false) }
    LaunchedEffect(place.id) {
        val found = async(Dispatchers.IO) { ArrivalHelp.parking(place.location) }
        if (ArrivalHelp.isBigPlace(place.category)) door = withContext(Dispatchers.IO) { ArrivalHelp.mainEntrance(place.location, place.name) }
        // In the order ArrivalHelp ranks them: nearest first, but a tiny unnamed lot doesn't beat a real car park.
        parks = found.await() ?: emptyList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val note = state.endNote
        if (note != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (note == "Main entrance") Icons.Filled.DoorFront else Icons.Filled.LocalParking, null, tint = Vela.routeBlue, modifier = Modifier.size(20.dp))
                Text(if (note == "Main entrance") "Going to the main entrance" else "Parking at $note", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text("Undo", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark), modifier = Modifier.tap { model.endAt(null, null) }.padding(horizontal = 6.dp, vertical = 10.dp))
            }
        } else {
            door?.let { dr ->
                Row(Modifier.fillMaxWidth().tap { model.endAt(dr, "Main entrance") }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.DoorFront, null, tint = Vela.routeBlue, modifier = Modifier.size(20.dp))
                    Text("Drive to the main entrance", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                    Text("${Fmt.distance(dr.distanceTo(place.location))} from the pin", fontSize = 14.sp, color = secondaryText)
                }
            }
            if (parks.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().tap { showParks = true }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // The nearest one straight away ("Car park · 3 min walk · Free"); the whole list is a tap away.
                    val near = parks.first()
                    Icon(Icons.Filled.LocalParking, null, tint = Vela.routeBlue, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(listOfNotNull(near.name ?: tr("Car park"), tr("%s walk", Fmt.walkMinutes(near.meters)), near.fee?.let { tr(if (it) "Paid" else "Free") })
                            .joinToString(" · "), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (parks.size > 1) Text("Nearest of ${parks.size} near there", fontSize = 14.sp, color = secondaryText, maxLines = 1)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
    if (showParks) {
        ModalBottomSheet(onDismissRequest = { showParks = false }, containerColor = Vela.sheet(dark), dragHandle = null) {
            Column(Modifier.padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Parking near ${place.name}", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = primaryText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    CircleIconButton(Icons.Filled.Close) { showParks = false }
                }
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(parks, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().tap { showParks = false; model.endAt(c.location, c.name ?: "a car park") },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Filled.LocalParking, null, tint = Vela.routeBlue, modifier = Modifier.size(28.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name ?: "Car park", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
                                Text(listOfNotNull(c.kind?.let { tr(it) }, c.spaces?.let { tr("%s spaces", it) }, c.fee?.let { tr(if (it) "Paid" else "Free") }).joinToString(" · "),
                                    fontSize = KType.caption, color = secondaryText)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${Fmt.walkMinutes(c.meters)} walk", fontSize = KType.subheadline, fontWeight = FontWeight.Medium, color = primaryText)
                                Text("Park here", fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = Vela.accentText(LocalDark.current))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Search for a place to stop at on the way. Home, work and saved places are one tap. */
@Composable
fun StopPicker(model: AppModel, origin: Boolean = false) {
    val s = AppSettings
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun close() { if (origin) model.pickingOrigin = false else model.addingStop = false }
    fun run() {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = true
        found = emptyList()
        // Look between you and where you're going, so stops fall along the way.
        val a = model.userLatLng ?: model.viewport.first
        val b = model.directions?.destination?.location ?: a
        val mid = LatLng((a.lat + b.lat) / 2, (a.lng + b.lng) / 2)
        val span = max(a.distanceTo(b) * 1.2, 5_000.0)
        job?.cancel()
        job = scope.launch {
            val r = withContext(Dispatchers.IO) { PlaceSearch.search(q, mid, span, !s.noGoogle) }
            if (query.trim() != q) return@launch
            found = r.places.distinctBy { it.id }.take(30)
            searching = false
        }
    }
    // Results come while typing, like the main search box (a short pause first, so not every letter searches).
    LaunchedEffect(query) {
        if (query.trim().length < 3) { job?.cancel(); found = emptyList(); searching = false; return@LaunchedEffect }
        kotlinx.coroutines.delay(450)
        run()
    }
    PickerPage(if (origin) "Start from" else "Add stop", ::close) {
        PickerSearchField(query, { query = it }, if (origin) "Search for a place to start from" else "Search for a stop", ::run)
        LazyColumn(Modifier.fillMaxSize()) {
            fun pick(p: Place) { if (origin) model.setOrigin(p) else model.addStop(p); close() }
            if (found.isNotEmpty()) {
                item { SectionTitle("Results") }
                items(found, key = { it.id }) { p ->
                    IconRow(Icons.Filled.Place, p.name, p.address, model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) }, name = true) { pick(p) }
                }
            } else if (searching) {
                item {
                    Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("Searching…", color = secondaryText)
                    }
                }
            }
            val mine0 = listOfNotNull(s.home?.let { it to Icons.Filled.Home }, s.work?.let { it to Icons.Filled.Work }) +
                s.saved.take(12).map { it to Icons.Filled.Bookmark }
            // The same place can be home, work and saved at once: list it once (a repeated key crashes the list).
            // ...and not the place the trip already goes to.
            val mine = mine0.distinctBy { it.first.id }.filter { it.first.id != model.directions?.destination?.id }
            if (mine.isNotEmpty() && found.isEmpty()) {
                item { SectionTitle("Your places") }
                items(mine, key = { "mine-" + it.first.id }) { (p, icon) ->
                    IconRow(icon, p.name, p.address, model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) }, name = true) { pick(p) }
                }
            }
            if (found.isEmpty() && !searching && !origin) {
                item { SectionTitle("Along the way") }
                items(listOf(if (Fmt.yards) "Petrol stations" else "Gas stations", "Coffee", "Restaurants", "EV charging")) { c ->
                    IconRow(Icons.Filled.Search, c) { query = c; run() }
                }
            }
        }
    }
}
