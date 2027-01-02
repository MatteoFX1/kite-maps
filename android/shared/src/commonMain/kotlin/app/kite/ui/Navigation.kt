@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import app.kite.AlertGlow
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode

import kotlinx.coroutines.IO

import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight

import kotlinx.coroutines.async

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.text.drawText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

private fun hex(v: Long) = Color(0xFF000000 or v)

/** Turn-by-turn: the see-through turn strip, map buttons, and the slim trip bar. */
@Composable
fun NavigationOverlay(model: AppModel, nav: Navigator) {
    val dark = LocalDark.current
    val ctx = Phone
    var showSteps by remember { mutableStateOf(false) }
    var showAlong by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    LaunchedEffect(model.demoSheet) {
        when (model.demoSheet) { "trip" -> showSteps = true; "end" -> confirmEnd = true }
        model.demoSheet = null
    }
    // Screenshot run: the end trip question.
    if (DemoScript.step == "endtrip") LaunchedEffect(Unit) { kotlinx.coroutines.delay(4000); confirmEnd = true }

    // Every warning that's up, most important first. Only the first gets the big card, like Waze;
    // the rest wait in one small pill. Whatever you'll reach first along the route wins, except a
    // camera while you're over its limit, which always wins (that's the one that costs a fine).
    // An average check and a police aircraft aren't a spot on the road ahead, so they only get the
    // big card when nothing else is up.
    // Traffic jams don't get a big card: they show as a small line under the turn banner instead.
    val alertsUp = buildList {
        if (nav.arrived) return@buildList
        val ahead = listOfNotNull(nav.cameraAhead?.let { NavAlert.CAMERA to it.meters }, nav.wazeAhead?.takeIf { it.alert.kind != WazeAlert.Kind.JAM }?.let { NavAlert.WAZE to it.meters })
        addAll(ahead.sortedBy { it.second }.map { it.first })
        val cam = nav.cameraAhead
        val limit = cam?.limitKmh ?: nav.speedLimitKmh
        if (cam != null && limit != null && nav.speedMps * 3.6 > limit + 3 && indexOf(NavAlert.CAMERA) > 0) {
            remove(NavAlert.CAMERA); add(0, NavAlert.CAMERA)
        }
        if (nav.averageCheck != null) add(NavAlert.AVERAGE)
        if (nav.aircraftNear != null) add(NavAlert.AIRCRAFT)
    }
    // The warning shown for a few seconds after tapping the "also ahead" pill.
    var peek by remember { mutableStateOf<NavAlert?>(null) }
    LaunchedEffect(peek) { if (peek != null) { delay(4000); peek = null } }
    val mainAlert = peek?.takeIf { it in alertsUp } ?: alertsUp.firstOrNull()
    val others = alertsUp.filter { it != mainAlert }
    // The voice or map view just picked, shown by its button for a moment.
    var buttonNote by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(buttonNote) { if (buttonNote != null) { delay(2500); buttonNote = null } }
    val north = AppSettings.driveLook == MapLook.NORTH
    val risk = nav.policeRisk
    val showRiskChip = risk != null && !nav.arrived && PoliceRisk.level(risk) != PoliceRisk.Level.LOW

    fun etaText(): String {
        val left = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
        // In Kite's language (the pattern is in every table); the place's own name as written.
        return app.kite.core.tr("On my way to %s, arriving around %s (%s away).\n%s", nav.destination.name, Fmt.arrival(left), Fmt.duration(left), nav.destination.shareUrl)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight
        val w = maxWidth
        FollowCar(model, h)
        // A camera or police report ahead: the screen's edge glows in its colour, under the panels.
        AlertEdgeGlow(nav)
        // One column, so however many warnings are up, they push the map buttons down rather than cover them.
        Column(Modifier.fillMaxSize().systemBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // The banner and warnings get whatever room is left above the speed and trip bar, and scroll
            // inside it when there's too little (a small phone, very big text): End trip always stays on screen.
            Box(Modifier.weight(1f).fillMaxWidth().fromTop()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 4.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (nav.arrived) {
                    ArrivedCard(nav.destination.name, if (nav.route.mode == TravelMode.DRIVE) ({ model.saveParking() }) else null,
                        note = if (nav.wazeWarned > 0) "Waze drivers warned you about ${nav.wazeWarned} report${if (nav.wazeWarned == 1) "" else "s"} on the way" else null,
                        drive = nav.drive, onDrives = { model.endNavigation(); model.showDrives = true; model.tab = AppTab.SAVED }) {
                        model.endNavigation()
                    }
                } else InstructionBanner(nav)
                // A traffic jam ahead: a small calm line just under the turn, where the eyes already are.
                val jam = nav.wazeAhead?.takeIf { it.alert.kind == WazeAlert.Kind.JAM && !nav.arrived && !confirmEnd }
                // On a short phone with a warning card up, the standstill line gives way like the other notes.
                if (jam != null && !(mainAlert != null && h < 700.dp)) TrafficLine(jam, Modifier.align(Alignment.CenterHorizontally).tap { nav.dismissWaze() })
                // One warning at a time; the others wait in the pill under it.
                // A new warning slides in from the left edge; the old one fades away under it.
                AnimatedContent(mainAlert, label = "alert", transitionSpec = {
                    (slideInHorizontally(tween(300)) { -it / 2 } + fadeIn(tween(220))) togetherWith fadeOut(tween(150)) using SizeTransform(clip = false)
                }) { alert ->
                    when (alert) {
                        NavAlert.CAMERA -> nav.cameraAhead?.let { CameraCard(it, nav.speedMps * 3.6, nav.speedLimitKmh) }
                        NavAlert.WAZE -> nav.wazeAhead?.let { w -> Box(Modifier.tap { nav.dismissWaze() }) { WazeCard(w) } }
                        NavAlert.AVERAGE -> nav.averageCheck?.let { AverageCheckCard(it) }
                        NavAlert.AIRCRAFT -> nav.aircraftNear?.let { AircraftCard(it.aircraft, it.meters) }
                        null -> {}
                    }
                }
                if (others.isNotEmpty()) AlsoAheadPill(nav, others) { peek = others.first() }
                // The police risk sits up here with the other warnings, so it never covers the car, the next
                // turn or the road's name on the map. On a short phone with a warning card or the next limit
                // up there's no room: it gives way, and comes back once they've gone.
                if (showRiskChip && risk != null && !((mainAlert != null || nav.limitDropAhead != null) && h < 700.dp)) PoliceRiskChip(risk)
                // On a short phone with a warning card and lane arrows up there's no room for a third
                // row: the card matters more, and the GPS and rerouting notes come back once it's gone.
                if (Voice.missing && nav.voiceMode != VoiceMode.OFF && !nav.arrived && mainAlert == null) {
                    // No voice on this phone (GrapheneOS can come without one): say so, with the way to fix it.
                    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).tap { Speech.openSettings() }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.AutoMirrored.Filled.VolumeOff, null, tint = Vela.closed, modifier = Modifier.size(30.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("No voice on this phone", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText)
                            Text("Kite can't speak until a text-to-speech app is installed (RHVoice from F-Droid is a free one). Tap to open the phone's voice settings.",
                                fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), lineHeight = 19.sp)
                        }
                    }
                }
                val choices = nav.choices
                // "No other way" clears itself; with routes up it stays until one is tapped or the X.
                LaunchedEffect(choices, nav.choicesLoading) {
                    if (choices != null && choices.isEmpty() && !nav.choicesLoading) { delay(3500); model.closeRouteChoices() }
                }
                if (choices != null && !nav.arrived) {
                    Row(Modifier.align(Alignment.CenterHorizontally).height(46.dp).glass(CircleShape).padding(start = 18.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AltRoute, null, tint = Vela.accentText(dark))
                        Text(if (nav.choicesLoading) "Finding other routes" else if (choices.isEmpty()) "No other way from here" else "Tap a route to switch",
                            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText)
                        Box(Modifier.size(36.dp).clip(CircleShape).tap { model.closeRouteChoices() }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, "Keep my route", tint = primaryText, modifier = Modifier.size(20.dp))
                        }
                    }
                } else if (mainAlert != null && h < 700.dp) {
                } else if (nav.estimating && !nav.arrived) {
                    // In a tunnel Kite carries on along the route at the speed you went in: say it's a best guess.
                    Row(Modifier.align(Alignment.CenterHorizontally).height(38.dp).glass(CircleShape).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.LocationOff, null, tint = primaryText)
                        Text("No GPS · estimated", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                } else if (nav.gpsLost && !nav.arrived) {
                    // In a tunnel the speed and the next turn stop moving: say why, so it doesn't look live.
                    Row(Modifier.align(Alignment.CenterHorizontally).height(38.dp).glass(CircleShape).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.LocationOff, null, tint = primaryText)
                        Text("GPS signal lost", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                } else if (nav.rerouting) {
                    Row(Modifier.align(Alignment.CenterHorizontally).height(38.dp).glass(CircleShape).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Sync, null, tint = primaryText)
                        Text("Rerouting…", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                }
            }
            }
            Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().popIn(), verticalAlignment = Alignment.Bottom) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val limitDrop = nav.limitDropAhead
                    SpeedBadge(nav.speedMps, nav.speedLimitKmh, limitDrop, throb = AlertGlow.look(nav)?.red == true)
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    buttonNote?.let { (title, detail) ->
                        // Says which of the three the speaker (or the map view) is on now, for a moment.
                        Column(Modifier.shadow(6.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(hex(0x0F172A).copy(alpha = 0.95f))
                            .padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Vela.accentText(true))
                            Text(detail, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        }
                    }
                    // 3D, 2D or north up: one tap each, and the drive carries on.
                    MapLookButton(AppSettings.driveLook, size = 52.dp) {
                        model.cycleDriveLook()
                        val look = AppSettings.driveLook
                        buttonNote = look.title to look.detail
                    }
                    val icon = when (nav.voiceMode) {
                        VoiceMode.ALL -> Icons.AutoMirrored.Filled.VolumeUp
                        VoiceMode.ALERTS -> Icons.Filled.Notifications
                        VoiceMode.OFF -> Icons.AutoMirrored.Filled.VolumeOff
                    }
                    MapFab(icon, tint = if (nav.voiceMode == VoiceMode.ALERTS) Vela.accentText(dark) else null, size = 52.dp,
                        modifier = Modifier.semantics { contentDescription = app.kite.core.tr("Voice: ${nav.voiceMode.title}") }) {
                        nav.voiceMode = nav.voiceMode.next
                        buttonNote = nav.voiceMode.title to nav.voiceMode.detail
                    }
                }
            }
            if (!nav.following) {
                Row(Modifier.align(Alignment.CenterHorizontally).height(52.dp).shadow(3.dp, CircleShape).clip(CircleShape).background(Vela.accent(dark))
                    .tap { model.recenterNav() }.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Navigation, null, tint = Vela.onAccent(dark))
                    Text("Re-centre", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Vela.onAccent(dark))
                }
            }
            // A faster way: two big buttons instead of the route just changing under you.
            // Arriving answers the end-trip question: the trip bar's Done takes over.
            val offer = nav.fasterOffer?.takeIf { !nav.arrived }
            // The island while driving: the route card shrinks into this bar when you press Go.
            AnimatedContent(if (offer != null) 2 else if (confirmEnd && !nav.arrived) 1 else 0, Modifier.island(), label = "tripbar") { showing ->
                if (showing == 2) (offer ?: nav.fasterOffer)?.let { FasterRouteCard(it, onKeep = { nav.keepRoute() }, onTake = { nav.takeFaster() }) }
                else if (showing == 1) EndTripCard(nav.destination.name, onKeep = { confirmEnd = false }, onEnd = { model.endNavigation() })
                else TripBar(nav, onEnd = { if (nav.arrived) model.endNavigation() else confirmEnd = true }, onSteps = { showSteps = true })
            }
        }
    }
    androidx.compose.ui.backhandler.BackHandler { if (confirmEnd) confirmEnd = false else if (!nav.arrived) confirmEnd = true else model.endNavigation() }

    if (showAlong) AlongRouteSheet(nav) { showAlong = false }
    if (showSteps) {
        TripSheet("Your trip", "Done", { showSteps = false }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // The things that used to be buttons on the map, out of the way until wanted.
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TripAction(Icons.Filled.Search, "Find on route") { showSteps = false; showAlong = true }
                    TripAction(Icons.Filled.Share, "Share ETA") { ctx.share(etaText()) }
                    TripAction(Icons.Filled.ZoomOutMap, "Overview") { showSteps = false; model.overviewNav() }
                }
                // Another way, any time: the other routes from here go on the map with their times, to tap.
                if (nav.route.mode == TravelMode.DRIVE && !nav.arrived) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TripAction(Icons.Filled.AltRoute, "Other routes") { showSteps = false; model.showRouteChoices() }
                }
                // Stops still ahead: put them in another order on the way (GitHub #110).
                if (nav.stops.isNotEmpty() && !nav.arrived) DriveStopsCard(nav)
                StepsList(nav.route, nav.progress?.nextIndex ?: 0)
            }
        }
    }
}

/** A full-screen sheet with a title and one button on the right (Done or Close). */
@Composable
fun TripSheet(title: String, button: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    FullScreenDialog(close) {
        val dark = LocalDark.current
        Column(Modifier.fillMaxSize().background(Vela.ground(dark)).systemBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(56.dp)) {
                // Each keeps its own part of the bar, so big text can't run the title into "Done".
                Text(title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, fitLine = true,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 112.dp))
                Text(button, fontSize = KType.body, fontWeight = FontWeight.SemiBold, color = Vela.accentText(dark), maxLines = 1, fitLine = true,
                    modifier = Modifier.align(Alignment.CenterEnd)
                    .padding(end = 8.dp).widthIn(max = 104.dp).clip(RoundedCornerShape(8.dp)).tap(close).padding(horizontal = 10.dp, vertical = 8.dp))
            }
            content()
        }
    }
}

@Composable
private fun RowScope.TripAction(icon: ImageVector, title: String, onClick: () -> Unit) {
    val dark = LocalDark.current
    Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 78.dp).clip(RoundedCornerShape(18.dp)).background(Vela.chip(dark)).tap(onClick)
        .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
        Icon(icon, null, tint = primaryText, modifier = Modifier.size(26.dp))
        // Two lines, all three the same height: "Chercher sur le trajet" was cut to "Chercher sur le".
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2, textAlign = TextAlign.Center, fitWords = true)
    }
}

object Banner {
    /** "At the end of the road, turn left onto Burgess Road" is "At the end of the road, turn left" and "Burgess Road". */
    fun split(text: String): Pair<String, String>? = english(text)?.let { app.kite.core.I18n.splitStep(text, it) }

    private fun english(text: String): Pair<String, String>? {
        if (text.length <= 26) return null
        for (word in listOf(" onto ", " towards ", " toward ")) {
            val i = text.lastIndexOf(word)
            if (i < 0) continue
            val place = text.substring(i + word.length).trim()
            // "Take the exit toward" keeps its last word, so it still reads as a sentence.
            val action = if (word == " onto ") text.substring(0, i) else text.substring(0, i + word.length).trim()
            if (place.isEmpty() || action.length < 4) continue
            return action to place
        }
        return null
    }

    /** "6th exit" for a roundabout (the picture says the rest), else the instruction. */
    fun headline(m: Maneuver?): String {
        m ?: return "Follow the route"
        val n = m.exit
        if (m.type == ManeuverType.ROUNDABOUT && n != null) return if (app.kite.core.I18n.lang == "en") "${ordinal(n)} exit" else app.kite.core.tr("%s exit", app.kite.core.tr(ordinal(n)))
        val text = SpokenText.forScreen(m.instruction)
        // A bare "Turn right" when the street is known: name it, like driving does.
        val road = m.road
        // Only for a plain turn: an exit or a slip road's "road" is still the one being left
        // ("Take exit 42 onto M4" was shown where you leave the M4).
        val turns = setOf(ManeuverType.TURN_LEFT, ManeuverType.TURN_RIGHT, ManeuverType.SLIGHT_LEFT, ManeuverType.SLIGHT_RIGHT,
            ManeuverType.SHARP_LEFT, ManeuverType.SHARP_RIGHT)
        if (road != null && m.type in turns && !text.contains("exit", ignoreCase = true) &&
            listOf(" onto ", " on ", " toward", " towards ", " at ", road).none { text.contains(it) }) return "$text onto $road"
        return text
    }

    fun ordinal(n: Int): String {
        if (n % 100 in 11..13) return "${n}th"
        return when (n % 10) { 1 -> "${n}st"; 2 -> "${n}nd"; 3 -> "${n}rd"; else -> "${n}th" }
    }
}

/**
 * The next turn on one see-through strip (the light look): the arrow or the real roundabout in teal,
 * the distance the biggest thing on it, the road, and a second row only when there are lanes to show.
 */
@Composable
fun InstructionBanner(nav: Navigator) {
    val dark = LocalDark.current
    val m = nav.nextManeuver
    val leftTraffic = Geo.drivesOnLeft(m?.location ?: LatLng(0.0, 0.0))
    val refs = RoadRefs.find(m?.instruction ?: "")
    val p = nav.progress
    // A long way to the next turn (over 2 miles, on a motorway say): one slim line, and the map gets
    // the room. It grows back to full size well before the first spoken heads-up.
    if (nav.route.mode == TravelMode.DRIVE && p != null && p.distanceToNext > 3200 && m?.type != ManeuverType.ARRIVE) {
        val head = Banner.headline(m)
        Row(Modifier.fillMaxWidth()) {
            Row(Modifier.height(48.dp).glass(CircleShape).padding(horizontal = 16.dp)
                .clearAndSetSemantics { contentDescription = app.kite.core.tr("In ${Fmt.distance(p.distanceToNext)}, $head") },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (m?.type == ManeuverType.ROUNDABOUT) RoundaboutDiagram(m.roundabout, m.exit ?: 1, Geo.drivesOnLeft(m.location), Modifier.size(32.dp), number = false)
                else Icon(maneuverIcon(m?.type ?: ManeuverType.STRAIGHT), null, tint = Vela.accentText(dark), modifier = Modifier.size(28.dp))
                Text(Fmt.distance(p.distanceToNext), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
                if (refs.isNotEmpty()) refs.take(2).forEach { RoadShield(it) }
                else Text(Banner.split(head)?.second ?: app.kite.core.I18n.places(tr(head)), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
        }
        return
    }
    val lanes = if (m != null && p != null && p.distanceToNext < 1_500) LaneGuide.lanes(m, leftTraffic) else null
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (m?.type == ManeuverType.ROUNDABOUT) RoundaboutDiagram(m.roundabout, m.exit ?: 1, leftTraffic, Modifier.size(76.dp))
            else Box(Modifier.size(64.dp, 72.dp), contentAlignment = Alignment.Center) {
                Icon(maneuverIcon(m?.type ?: ManeuverType.STRAIGHT), null, tint = Vela.accentText(dark), modifier = Modifier.size(58.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (p != null) Text(Fmt.distance(p.distanceToNext), fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, lineHeight = 40.sp)
                val head = Banner.headline(m)
                val parts = Banner.split(head)
                if (parts != null) {
                    // "At the end of the road, turn left" small, the road you turn onto big, like Waze.
                    // Two lines if it must: "Restez à gauche à l'embranchement" was cut on a small phone.
                    Text(parts.first, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Vela.muted(dark), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                    Text(parts.second, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 24.sp)
                } else {
                    Text(app.kite.core.I18n.places(tr(head)), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 24.sp)
                }
                if (refs.isNotEmpty()) Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { refs.forEach { RoadShield(it) } }
                else if (m?.type == ManeuverType.ROUNDABOUT) m.road?.takeUnless { it.contains("roundabout", ignoreCase = true) }?.let {
                    Text(tr("onto %s", it), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // No lanes to show: "Then" gets a row of its own under the turn, so the distance and road
        // keep the full width.
        if (lanes == null && nav.thenManeuver != null) Row(Modifier.padding(start = 4.dp)) { ThenView(nav) }
        if (lanes != null && m != null) BoxWithConstraints(Modifier.fillMaxWidth()) {
          // Room for the lanes, their words and "Then" side by side only on a wide screen.
          val wideBanner = maxWidth >= 440.dp
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LaneStrip(lanes.first, m.type, m.roundabout?.let { it.exits.getOrNull(it.taken) })
                // Words never broken mid-word ("Le / ft"): on a narrow phone "Then" moves to its own line.
                Text(lanes.second, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, modifier = Modifier.weight(1f))
                if (wideBanner) ThenView(nav)
            }
            if (!wideBanner && nav.thenManeuver != null) Row(Modifier.padding(start = 4.dp)) { ThenView(nav) }
          }
        }
    }
}

@Composable
private fun ThenView(nav: Navigator) {
    val then = nav.thenManeuver ?: return
    val dark = LocalDark.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        // Big and bold, in the banner's main colour (white at night), so it reads at a glance.
        Text("Then", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText)
        // A roundabout drawn the way you'll really go round (clockwise in the UK, out at your exit),
        // not one fixed "loop left" picture.
        if (then.type == ManeuverType.ROUNDABOUT) RoundaboutDiagram(then.roundabout, then.exit ?: 1, Geo.drivesOnLeft(then.location), Modifier.size(34.dp), number = false)
        else Icon(maneuverIcon(then.type), null, tint = primaryText, modifier = Modifier.size(32.dp))
        val n = then.exit
        if (then.type == ManeuverType.ROUNDABOUT && n != null) {
            // Which exit, so the next roundabout is known before the banner changes.
            Box(Modifier.defaultMinSize(24.dp, 24.dp).clip(CircleShape).background(hex(0x0F766E)), contentAlignment = Alignment.Center) {
                Text("$n", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            }
        }
        // How soon after this turn it comes, so there's time to pick the lane for it.
        nav.thenGap?.let { Text("after ${Fmt.distance(it)}", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, softWrap = false) }
    }
}

/**
 * The limit as its road sign with your speed in a small see-through tile under it. The tile turns red
 * when you're over, so that's the only loud thing about it.
 */
@Composable
fun SpeedBadge(mps: Double, limitKmh: Double?, coming: LimitDrop? = null, throb: Boolean = false) {
    val dark = LocalDark.current
    val metric = Fmt.metric
    val v = (mps * (if (metric) 3.6 else 2.23694)).roundToInt()
    // Red once more than a little over the limit.
    val over = throb || (limitKmh?.let { mps * 3.6 > it + 5 } ?: false)
    // (Near a camera it goes red at the same point as the road, the edge glow and the "Slow down" card.)
    val tile = RoundedCornerShape(20.dp)
    // Going over the limit, the tile turns red smoothly instead of snapping.
    val red by animateColorAsState(if (over) Vela.closed else Vela.closed.copy(alpha = 0f), tween(350), label = "over")
    val ink by animateColorAsState(if (over) Color.White else primaryText, tween(350), label = "overInk")
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The next limit sits in the same column as the signs, never out toward the arrow.
        AnimatedVisibility(limitKmh != null && coming != null, enter = slideInVertically { it / 2 } + fadeIn(), exit = fadeOut()) {
            var last by remember { mutableStateOf(coming) }
            if (coming != null) last = coming
            last?.let { NextLimitTile(it) }
        }
        if (limitKmh != null) SpeedLimitSign(limitKmh, 66.dp)
        // At least this big; taller and wider when the phone's text size is turned up, so "mph" is never cut.
        // Too fast for a camera or an average check just ahead: the tile beats gently with the screen's glow.
        val beat = if (throb) rememberInfiniteTransition(label = "throb").animateFloat(1f, 1.06f,
            infiniteRepeatable(tween(300), RepeatMode.Reverse), label = "throbScale").value else 1f
        Column(Modifier.scale(beat).defaultMinSize(68.dp, 62.dp).glass(tile).background(red).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("$v", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = ink, lineHeight = 32.sp)
            Text(if (metric) "km/h" else "mph", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = if (over) Color.White.copy(alpha = 0.85f) else Vela.muted(dark), lineHeight = 13.sp)
        }
    }
}

/**
 * The next lower limit, a little sign with how far to go under it, in a small tile the width of the
 * speed tile below. It counts down, and goes once the new limit starts and takes the big sign's place.
 */
@Composable
fun NextLimitTile(drop: LimitDrop) {
    Column(Modifier.width(68.dp).glass(RoundedCornerShape(18.dp)).padding(top = 8.dp, bottom = 6.dp)
        .semantics { contentDescription = app.kite.core.tr("Limit drops to ${if (Fmt.metric) drop.kmh.roundToInt() else Fmt.postedMph(drop.kmh)} in ${Fmt.distance(drop.meters)}") },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SpeedLimitSign(drop.kmh, 40.dp)
        Text(Fmt.distance(drop.meters), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
    }
}

/** Which country's road signs to draw: the country you're in, looked up at most every half kilometre. */
object SignCountry {
    /** Countries whose limits are posted in mph. */
    val mph = setOf("GB", "US", "IM", "JE", "GG", "PR", "VI", "GU", "AS", "MP", "LR", "BS", "BZ", "KY", "VG", "TC", "AI", "MS",
        "AG", "DM", "GD", "KN", "LC", "VC", "WS", "FK")
    /** Countries with the white rectangular US-style sign. */
    val usStyle = setOf("US", "PR", "VI", "GU", "AS", "MP", "LR")
    private var at: LatLng? = null
    private var code: String? = null
    fun now(): String? {
        val p = LocationService.last?.coord ?: return null
        if (!Countries.ready) return null
        val was = at
        if (was == null || was.distanceTo(p) > 500) {
            at = p
            code = runCatching { Countries.at(p) }.getOrNull()
        }
        return code
    }
}

/** The posted limit: drawn like the signs of the country you're in (see [SignCountry]). */
@Composable
fun SpeedLimitSign(kmh: Double, size: Dp = 56.dp) {
    if (kmh >= Overpass.NO_LIMIT_FROM) {
        // No limit (a German Autobahn): the white disc with grey diagonal stripes, as on the road.
        Box(Modifier.size(size).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White)
            .border(size * 0.03f, hex(0x9CA3AF), CircleShape).semantics { contentDescription = app.kite.core.tr("No speed limit") }) {
            Canvas(Modifier.fillMaxSize()) {
                val w = this.size.width
                for (k in -2..2) {
                    val o = k * w * 0.075f
                    drawLine(Color(0xFF6B7280), Offset(w * 0.18f + o, w * 0.82f + o), Offset(w * 0.82f + o, w * 0.18f + o),
                        strokeWidth = w * 0.035f)
                }
            }
        }
        return
    }
    // The sign looks like the ones on the road you're on: round with mph in Britain, round with km/h in
    // France, the white US one in the US, whatever the phone's own region or units say. Out of the
    // outlines (at sea, or far away) it goes by the phone's units as before.
    val road = SignCountry.now()
    val usSign = road?.let { it in SignCountry.usStyle } ?: !(Fmt.metric || Fmt.yards)
    val inMph = road?.let { it in SignCountry.mph } ?: !Fmt.metric
    if (!usSign) {
        val n = if (!inMph) kmh.roundToInt() else Fmt.postedMph(kmh)
        Box(Modifier.size(size).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White)
            .border(size * 0.11f, hex(0xD93025), CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
    } else {
        // OSM limits in the US are mapped in mph; round back to the posted number.
        val mph = if (inMph) Fmt.postedMph(kmh) else kmh.roundToInt()
        Column(Modifier.size(size * 0.86f, size * 1.07f).shadow(5.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp))
            .background(Color.White).padding(2.dp).border(2.dp, Color.Black, RoundedCornerShape(5.dp)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("SPEED\nLIMIT", fontSize = (size.value * 0.14f).sp, fontWeight = FontWeight.Bold, color = Color.Black, textAlign = TextAlign.Center,
                lineHeight = (size.value * 0.15f).sp)
            Text("$mph", fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.ExtraBold, color = Color.Black, lineHeight = (size.value * 0.42f).sp)
        }
    }
}

/** The chips under the faster route's title: further or shorter, and any charge it adds (text, and whether it's amber). */
fun fasterFacts(o: FasterOffer): List<Pair<String, Boolean>> {
    val out = mutableListOf<Pair<String, Boolean>>()
    // Under a quarter of a mile either way isn't worth a word.
    if (abs(o.extraMeters) >= 400) {
        val d = Fmt.distance(abs(o.extraMeters))
        out += if (o.extraMeters > 0) "$d longer" to true else "$d shorter" to false
    }
    o.newCharges.forEach { out += it to true }
    return out
}

/** A faster route found on the way, in place of the trip bar: keep yours or take it. Left alone, it's taken. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FasterRouteCard(offer: FasterOffer, onKeep: () -> Unit, onTake: () -> Unit) {
    val dark = LocalDark.current
    // How much of the wait is left, as the bar under the words.
    val left = remember(offer) { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(offer) {
        left.animateTo(0f, tween(max(100L, offer.untilMillis - nowMillis()).toInt().coerceAtMost(60_000),
            easing = androidx.compose.animation.core.LinearEasing))
    }
    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Faster route · saves ${offer.minutes} min", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1,
                overflow = TextOverflow.Ellipsis, fitLine = true)
            // A countdown, so it's clear how long there is to keep yours.
            var secs by remember(offer) { mutableStateOf(max(0L, (offer.untilMillis - nowMillis() + 999) / 1000)) }
            LaunchedEffect(offer) { while (secs > 0) { delay(1000); secs = max(0L, (offer.untilMillis - nowMillis() + 999) / 1000) } }
            Text((offer.via?.let { tr("via %s", viaText(it)) + " · " } ?: "") + (if (secs > 0) tr("switching in %s s", secs.toString()) else tr("switching now")), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                color = Vela.accentText(dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // What else changes: only shown when something does, so a plain faster way looks as before.
        val facts = fasterFacts(offer)
        if (facts.isNotEmpty()) {
            // Wraps to a second line rather than cutting a price off on a narrow phone.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                facts.forEach { (text, warn) ->
                    Row(Modifier.height(32.dp).clip(CircleShape).background(if (warn) Vela.warnFill(dark) else Vela.chip(dark)).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val c = if (warn) Vela.warnText(dark) else primaryText
                        Icon(if (text.endsWith("longer") || text.endsWith("shorter")) Icons.Filled.SwapHoriz else if (text in offer.newZones) Icons.Filled.Eco else Icons.Filled.CurrencyPound, null,
                            tint = c, modifier = Modifier.size(17.dp))
                        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            Box(Modifier.fillMaxWidth(left.value).fillMaxHeight().clip(CircleShape).background(Vela.accent(dark)))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(Vela.chip(dark)).tap(onKeep), contentAlignment = Alignment.Center) {
                Text("Keep mine", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, fitLine = true,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(Vela.accent(dark)).tap(onTake), contentAlignment = Alignment.Center) {
                Text("Take it", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Vela.onAccent(dark), maxLines = 1, fitLine = true,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

/** Asks before ending a trip, in place of the trip bar: two big buttons, easy to hit in a phone holder. */
@Composable
fun EndTripCard(destination: String, onKeep: () -> Unit, onEnd: () -> Unit) {
    val dark = LocalDark.current
    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("End this trip?", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
            Text(if (app.kite.core.I18n.lang == "en") "to $destination" else app.kite.core.tr("Towards %s", destination), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(Vela.accent(dark)).tap(onKeep), contentAlignment = Alignment.Center) {
                Text("Keep going", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Vela.onAccent(dark), maxLines = 1, fitLine = true,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(Vela.closed).tap(onEnd), contentAlignment = Alignment.Center) {
                Text("End trip", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, fitLine = true,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

/** The bottom bar while driving, one slim see-through pill: end, when you get there, time and miles left, and the trip menu. */
@Composable
fun TripBar(nav: Navigator, onEnd: () -> Unit, onSteps: () -> Unit) {
    val dark = LocalDark.current
    val remaining = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
    val meters = nav.progress?.remainingMeters ?: nav.route.distanceMeters
    Row(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp).fillMaxWidth().height(64.dp).glass(CircleShape).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(56.dp).clip(CircleShape).tap(onEnd), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, "End trip", tint = if (dark) hex(0xFCA5A5) else Vela.closed, modifier = Modifier.size(28.dp))
        }
        // One slim line: when you get there in teal, then the minutes and miles left.
        // The arrival time turns orange (or red) when traffic is making you late.
        // Just the time on this slim line (a "tomorrow" in front pushed the miles off); the full words are spoken.
        val arrive = arrivalParts(remaining, withDay = false)
        val left = timeParts(remaining)
        val dist = distanceParts(meters)
        val spoken = "Arrive at ${Fmt.arrival(remaining)}, ${Fmt.duration(remaining)}, ${Fmt.distance(meters)} to go"
        // There: no "1 min · 20 yd" left over from the last moment of the drive.
        if (nav.arrived) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text("Arrived", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark))
        } else BoxWithConstraints(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
            // The biggest size where the whole line fits, dropping the small "am"/"pm" only when even that won't.
            val measurer = rememberTextMeasurer()
            val avail = with(LocalDensity.current) { maxWidth.toPx() }
            val late = delayColor(nav.route, dark)
            fun line(size: Int, ampm: Boolean) = buildAnnotatedString {
                withStyle(SpanStyle(color = late, fontSize = size.sp, fontWeight = FontWeight.ExtraBold)) { append(arrive.first) }
                if (ampm && arrive.second.isNotEmpty()) withStyle(SpanStyle(color = late, fontSize = (size * 0.58f).sp, fontWeight = FontWeight.Bold)) { append(arrive.second) }
                withStyle(SpanStyle(fontSize = (size * 0.73f).sp, fontWeight = FontWeight.SemiBold)) { append("   ${"${left.first} ${left.second}".trim()} · ${dist.first} ${dist.second}") }
            }
            val candidates = listOf(26 to true, 24 to true, 22 to true, 22 to false, 20 to false, 18 to false)
            val (size, ampm) = candidates.firstOrNull { (s, a) ->
                measurer.measure(line(s, a), TextStyle(fontFamily = Rounded), maxLines = 1, softWrap = false).size.width <= avail
            } ?: candidates.last()
            Text(line(size, ampm), color = primaryText, maxLines = 1, softWrap = false)
        }
        Box(Modifier.size(56.dp).clip(CircleShape).tap(onSteps), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.List, "Trip and steps", tint = primaryText, modifier = Modifier.size(28.dp))
        }
    }
}

/** "9:18" and " pm" (nothing on a 24 hour clock), so the time stays big and the pm small. */
internal fun arrivalParts(s: Double, withDay: Boolean = true): Pair<String, String> {
    val full = if (withDay) Fmt.arrival(s) else Fmt.arrivalTime(s)
    val syms = LocalFormat.amPm
    for (sym in syms) if (sym.isNotEmpty() && full.contains(sym)) {
        return full.replace(sym, "").trim { it.isWhitespace() || it == '\u202F' || it == '\u00A0' } to " " + sym.lowercase()
    }
    return full to ""
}

/** "8" min, or "1:20" hr once it's an hour or more. */
internal fun timeParts(s: Double): Pair<String, String> {
    val mins = maxOf(1, kotlin.math.round(s / 60).toLong().toInt())
    if (mins < 60) return "$mins" to "min"
    // Other languages: "7 h 56" (no English "hr").
    if (app.kite.core.I18n.lang != "en") return "${mins / 60} h ${fmt("%02d", mins % 60)}" to ""
    return fmt("%d:%02d", mins / 60, mins % 60) to "hr"
}

/** "2.1" and "mi" from "2.1 mi". */
internal fun distanceParts(m: Double): Pair<String, String> {
    val s = Fmt.distance(m)
    val i = s.lastIndexOf(' ')
    return if (i < 0) s to "" else s.substring(0, i) to s.substring(i + 1)
}

@Composable
fun ArrivedCard(name: String, onPark: (() -> Unit)?, note: String?, drive: Drive? = null, onDrives: (() -> Unit)? = null, done: () -> Unit) {
    var parked by remember { mutableStateOf(false) }
    val dark = LocalDark.current
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Filled.SportsScore, null, tint = Vela.accentText(dark), modifier = Modifier.size(38.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("You've arrived", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
                Text(name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 3)
                if (note != null) Text(note, fontSize = KType.subheadline, color = Vela.muted(dark), maxLines = 2)
            }
        }
        if (drive != null) DriveSummary(drive)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (drive != null && onDrives != null && AppSettings.driveLog) {
                Row(Modifier.height(56.dp).clip(CircleShape).background(Vela.chip(dark)).tap(onDrives).padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.History, null, tint = primaryText, modifier = Modifier.size(22.dp))
                    Text("My drives", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
            }
            if (onPark != null && !parked) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(Vela.chip(dark)).tap { onPark(); parked = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.LocalParking, "Save parking", tint = primaryText, modifier = Modifier.size(26.dp))
                }
            }
            Box(Modifier.height(56.dp).clip(CircleShape).background(Vela.accent(dark)).tap(done).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                Text("Done", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Vela.onAccent(dark))
            }
        }
    }
}

/** A finished trip in three big figures (time, distance, average speed), with the cameras passed under them. */
@Composable
fun DriveSummary(d: Drive, modifier: Modifier = Modifier) {
    val dark = LocalDark.current
    val dist = distanceParts(d.meters)
    val speed = "${Fmt.speed(d.averageSpeed * 3.6)}" to Fmt.speedUnit
    val mins = (d.seconds + 30) / 60
    val time = if (mins >= 60) "${mins / 60}:${(mins % 60).toString().padStart(2, '0')}" to "hours" else "$mins" to "min"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(time, dist.first to (if (dist.second == "mi") "miles" else dist.second), speed.first to "${speed.second} average").forEach { (big, small) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Vela.chip(dark)).padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(big, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
                    Text(small, fontSize = KType.caption2, fontWeight = FontWeight.SemiBold, color = Vela.muted(dark), maxLines = 1)
                }
            }
        }
        if (d.cameras > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.PhotoCamera, null, tint = Vela.camera, modifier = Modifier.size(20.dp))
            val n = "${d.cameras} camera${if (d.cameras == 1) "" else "s"} passed"
            Text(if (d.camerasOver == 0) "$n, none over the limit" else "$n, ${d.camerasOver} over the limit", fontSize = KType.subheadline, color = Vela.muted(dark))
        }
        if (d.stoppedSeconds >= 120) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Schedule, null, tint = Vela.muted(dark), modifier = Modifier.size(20.dp))
            Text("${(d.stoppedSeconds + 30) / 60} min standing still", fontSize = KType.subheadline, color = Vela.muted(dark))
        }
    }
}

/**
 * The camera warning, the one loud thing on the driving screen: a bright orange pill with the
 * camera, the distance and the limit it checks. It pulses as it appears, and turns red while you're over.
 */
@Composable
fun CameraCard(alert: CameraAlert, speedKmh: Double, roadLimitKmh: Double? = null) {
    val over = alert.limitKmh?.let { speedKmh > it + 3 } ?: false
    val fill by animateColorAsState(if (over) Vela.closed else when (alert.kind) { RoadCamera.Kind.SPEED -> Vela.camera; RoadCamera.Kind.RED_LIGHT -> hex(0xC62828); RoadCamera.Kind.PLATE -> hex(0x8E44AD) }, tween(350), label = "camera")
    // Dark words on the orange, the way a road sign does it; white on the red and the purple.
    val ink = if (!over && alert.kind == RoadCamera.Kind.SPEED) hex(0x1F1300) else Color.White
    // The limit by the speed badge already says it: only shown here when the camera checks a different one.
    val sign = alert.limitKmh?.takeIf { l -> roadLimitKmh?.let { abs(it - l) > 1 } ?: true }
    var pulse by remember { mutableStateOf(false) }
    LaunchedEffect(alert.startMeters) {
        // Two quick pulses when it first shows, so it catches the eye.
        // Not for a red light camera, which is the quieter of the two.
        if (alert.kind != RoadCamera.Kind.RED_LIGHT) repeat(2) { pulse = true; delay(300); pulse = false; delay(300) }
    }
    val scale by animateFloatAsState(if (pulse) 1.04f else 1f, tween(250), label = "pulse")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Row(Modifier.scale(scale).heightIn(min = 62.dp).clip(CircleShape).background(fill)
            .border(3.dp, Color.White.copy(alpha = if (pulse) 0.9f else 0f), CircleShape).padding(start = 10.dp, end = if (sign == null) 18.dp else 8.dp).padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CameraBadge(alert.kind, 40.dp)
            Column {
                Text(Fmt.distance(alert.meters), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = ink, maxLines = 1, lineHeight = 30.sp)
                Text(if (over) "Slow down" else when (alert.kind) { RoadCamera.Kind.SPEED -> "Speed camera"; RoadCamera.Kind.RED_LIGHT -> "Red light camera"; RoadCamera.Kind.PLATE -> "Plate camera" },
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, lineHeight = 16.sp)
            }
            if (sign != null) SpeedLimitSign(sign, 46.dp)
        }
    }
}

@Composable
private fun ProgressStrip(left: Float, height: Dp) {
    Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(Color.White.copy(alpha = 0.3f))) {
        Box(Modifier.fillMaxWidth(left).fillMaxHeight().clip(CircleShape).background(Color.White))
    }
}

/** "Reported 12 min ago". */
val WazeAlert.reportedText: String
    get() {
        val mins = max(((nowMillis() - reportedAtMillis) / 60_000).toInt(), 0)
        val w = when {
            mins < 1 -> "just now"
            mins < 60 -> "$mins min ago"
            mins < 1440 -> "${mins / 60} h ago"
            else -> "${mins / 1440} d ago"
        }
        return "Reported $w"
    }

/** A traffic jam ahead, kept small and calm just under the turn banner: "Standstill traffic in 140 yd". */
@Composable
fun TrafficLine(ahead: WazeAhead, modifier: Modifier = Modifier) {
    val dark = LocalDark.current
    val ink = if (dark) hex(0xFF8A80) else Vela.closed
    Row(modifier.height(34.dp).glass(CircleShape).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WazeBadge(ahead.alert.kind, 20.dp)
        Text("${ahead.alert.title} in ${Fmt.distance(ahead.meters)}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A Waze report on the road ahead, as loud as the camera card, in the report's own color. */
@Composable
fun WazeCard(ahead: WazeAhead) {
    val a = ahead.alert
    // A report first seen right on top of you has no distance to count down from: show the bar empty.
    val left = if (ahead.startMeters > 0) (ahead.meters / ahead.startMeters).coerceIn(0.0, 1.0).toFloat() else 0f
    val detail = listOfNotNull(a.reportedText, if (a.thumbsUp > 0) "${a.thumbsUp} 👍" else null, a.street).joinToString(" · ")
    val fill = hex(MapIcons.wazeColor(a.kind))
    val shape = RoundedCornerShape(26.dp)
    Column(Modifier.fillMaxWidth().shadow(3.dp, shape).clip(shape).background(fill).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            WazeBadge(a.kind, 58.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(Fmt.distance(ahead.meters), fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1, lineHeight = 40.sp)
                Text(a.title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("Waze", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color.White.copy(alpha = 0.8f))
        }
        ProgressStrip(left, 8.dp)
    }
}

/** A Waze report tapped on the map: what, where, how fresh, how many drivers agree. Goes by itself after a while. */
@Composable
fun WazeInfoToast(model: AppModel, info: WazeAlert) {
    LaunchedEffect(info.id) {
        if (DemoScript.active) return@LaunchedEffect
        delay(9_000)
        if (model.wazeInfo?.id == info.id) model.wazeInfo = null
    }
    Box(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 64.dp)) { WazeInfoCard(info) { model.wazeInfo = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WazeInfoCard(alert: WazeAlert, close: () -> Unit) {
    Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth().glass(RoundedCornerShape(18.dp)).padding(14.dp), verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        WazeBadge(alert.kind, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(alert.title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
            Text(listOfNotNull(alert.street, alert.reportedText).joinToString(" · "), fontSize = KType.subheadline, color = secondaryText)
            // Wraps at big text sizes, else "via Waze" got squeezed to one letter a line.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (alert.thumbsUp > 0) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ThumbUp, null, tint = secondaryText, modifier = Modifier.size(12.dp))
                    Text("${alert.thumbsUp} confirmed", fontSize = KType.caption, color = secondaryText)
                }
                // Waze's 0-10 trust in the report, as five dots.
                Row(Modifier.align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(5) { i ->
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (i < (alert.reliability + 1) / 2) hex(MapIcons.wazeColor(alert.kind)) else secondaryText.copy(alpha = 0.25f)))
                    }
                }
                Text("via Waze", fontSize = KType.caption, color = secondaryText)
            }
        }
        Icon(Icons.Filled.Close, "Close", tint = secondaryText, modifier = Modifier.size(28.dp).clip(CircleShape).tap(close).padding(5.dp))
    }
}

/**
 * Before starting a drive: what Waze drivers have reported along this route right now, like
 * "2 police · 1 crash". Quiet when Waze is off or didn't answer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteWazeSummary(route: Route, onShow: ((WazeAlert) -> Unit)? = null, onFound: ((List<WazeAlert>) -> Unit)? = null) {
    val s = AppSettings
    val dark = LocalDark.current
    var found by remember(route.id) { mutableStateOf<List<Pair<WazeAlert, Double>>?>(null) }
    var demo by remember(route.id) { mutableStateOf<List<Pair<WazeAlert.Kind, Int>>?>(null) }
    var picked by remember(route.id) { mutableStateOf<WazeAlert.Kind?>(null) }
    LaunchedEffect(route.id) {
        // For the build's screenshots, since Waze turns away the build's computers.
        if (DemoScript.step == "wazeroute") { demo = listOf(WazeAlert.Kind.POLICE to 2, WazeAlert.Kind.ACCIDENT to 1, WazeAlert.Kind.HAZARD to 3); return@LaunchedEffect }
        found = null
        onFound?.invoke(emptyList())
        if (!s.wazeOn || route.mode != TravelMode.DRIVE) return@LaunchedEffect
        // Closures from the live map, and drivers' reports (crashes, police, hazards) from Waze's
        // app servers for the first 40 km, the same as once you're driving.
        val line = route.polyline
        val (fromMap, live) = withContext(Dispatchers.IO) {
            val closures = async { runCatching { Waze.alongRoute(line) }.getOrNull() }
            val l = runCatching { WazeLive.shared.alongRoute(line, line.first()) }.getOrNull()
            closures.await() to l
        }
        if (fromMap == null && live == null) return@LaunchedEffect
        val merged = LinkedHashMap<String, WazeAlert>()
        for (a in (fromMap ?: emptyList()) + (live ?: emptyList())) merged[a.id] = a
        val on = Waze.project(merged.values.toList(), line).filter { s.shows(it.alert) && it.alert.kind != WazeAlert.Kind.JAM }
        found = on.map { it.alert to it.along }
        onFound?.invoke(on.map { it.alert })
    }
    val c = demo ?: found?.let { list ->
        val grouped = list.groupBy { it.first.kind }
        WazeAlert.Kind.entries.mapNotNull { k -> grouped[k]?.let { k to it.size } }
    } ?: return
    if (c.isEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.VerifiedUser, null, tint = Vela.open, modifier = Modifier.size(18.dp))
            Text("No crashes, roadworks or closures reported on this route", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Vela.open)
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            c.forEach { (k, n) ->
                Row(Modifier.height(38.dp).clip(CircleShape).background(hex(MapIcons.wazeColor(k)).copy(alpha = 0.18f)).tap { picked = k }
                    .padding(start = 6.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WazeBadge(k, 24.dp)
                    Text("$n ${wazeLabel(k, n)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    val kind = picked ?: return
    // Where each one is along the way; tap one to see it on the map.
    ModalBottomSheet(onDismissRequest = { picked = null }, containerColor = Vela.sheet(dark), dragHandle = null) {
        Column(Modifier.padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(wazeLabel(kind, 2).replaceFirstChar { it.uppercase() } + " on this route", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                    color = primaryText, modifier = Modifier.weight(1f))
                CircleIconButton(Icons.Filled.Close) { picked = null }
            }
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items((found ?: emptyList()).filter { it.first.kind == kind }, key = { it.first.id }) { (a, along) ->
                    Row(Modifier.fillMaxWidth().tap { picked = null; onShow?.invoke(a) }, verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WazeBadge(a.kind, 34.dp)
                        Column(Modifier.weight(1f)) {
                            Text("${Fmt.distance(along)} along the way", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = primaryText)
                            Text(listOfNotNull(a.street, a.reportedText).joinToString(" · "), fontSize = 15.sp, color = secondaryText)
                        }
                        Icon(Icons.Filled.Map, null, tint = secondaryText, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

fun wazeLabel(k: WazeAlert.Kind, n: Int) = when (k) {
    WazeAlert.Kind.POLICE -> "police"
    WazeAlert.Kind.ACCIDENT -> if (n == 1) "crash" else "crashes"
    WazeAlert.Kind.HAZARD -> if (n == 1) "hazard" else "hazards"
    WazeAlert.Kind.WEATHER -> "weather"
    WazeAlert.Kind.ROADWORKS -> "roadworks"
    WazeAlert.Kind.CLOSURE -> if (n == 1) "closure" else "closures"
    WazeAlert.Kind.JAM -> if (n == 1) "jam" else "jams"
}

private val aircraftBlue = hex(0x1E88E5)

/** The warnings that can take the big card while driving. */
enum class NavAlert { CAMERA, WAZE, AVERAGE, AIRCRAFT }

/** "Also ahead": the warnings waiting their turn, small, in one pill. Tap to peek at the next one. */
@Composable
fun AlsoAheadPill(nav: Navigator, alerts: List<NavAlert>, onTap: () -> Unit) {
    Row(Modifier.height(40.dp).glass(CircleShape).tap(onTap).padding(horizontal = 14.dp)
        .semantics { contentDescription = app.kite.core.tr("Also ahead. Tap to show the next warning") },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Two at most, with "+1 more" for any more. On a small phone the words "Also ahead" go first,
        // then the second warning, so the pill never runs off the screen.
        val width = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp().value.toInt() }
        // With more waiting than fit, one warning plus "+N more", so the words never get clipped.
        val shown = if (width < 360 || (alerts.size > 2 && width < 440) || (alerts.size == 2 && width < 400)) 1 else 2
        if (width >= 400) Text("Also ahead", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = secondaryText)
        for (a in alerts.take(shown)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val label = when (a) {
                NavAlert.CAMERA -> nav.cameraAhead?.let { CameraBadge(it.kind, 24.dp); Fmt.distance(it.meters) }
                NavAlert.WAZE -> nav.wazeAhead?.let { WazeBadge(it.alert.kind, 24.dp); Fmt.distance(it.meters) }
                NavAlert.AVERAGE -> nav.averageCheck?.let {
                    Icon(Icons.Filled.Speed, null, tint = primaryText, modifier = Modifier.size(20.dp)); app.kite.core.tr("Avg %s %s", Fmt.speed(it.averageKmh), Fmt.speedUnit)
                }
                NavAlert.AIRCRAFT -> nav.aircraftNear?.let {
                    Icon(if (it.aircraft.helicopter) Icons.Filled.Toys else Icons.Filled.Flight, null, tint = primaryText, modifier = Modifier.size(20.dp))
                    Fmt.distance(it.meters)
                }
            }
            if (label != null) Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
        }
        if (alerts.size > shown) Text(if (width >= 360) app.kite.core.tr("+%s more", alerts.size - shown) else "+${alerts.size - shown}", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
    }
}

/** A police plane or helicopter nearby: what, how far, how high. */
@Composable
fun AircraftCard(aircraft: PoliceAircraft, meters: Double) {
    val dark = LocalDark.current
    val detail = listOfNotNull(aircraft.altitudeFeet?.let { if (!Fmt.metric) "${it.toInt()} ft up" else "${(it * 0.3048).toInt()} m up" },
        aircraft.callsign ?: aircraft.registration).joinToString(" · ")
    Row(Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(Vela.sheet(dark)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(aircraftBlue), contentAlignment = Alignment.Center) {
            Icon(if (aircraft.helicopter) Icons.Filled.Toys else Icons.Filled.Flight, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Fmt.distance(meters), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = primaryText)
                Text(aircraft.title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
            }
            if (detail.isNotEmpty()) Text(detail, fontSize = KType.subheadline, color = secondaryText, maxLines = 1)
        }
    }
}

@Composable
fun WazeBadge(kind: WazeAlert.Kind, size: Dp = 28.dp) {
    val bmp = remember(kind) { MapIcons.waze(kind) }
    Image(bmp, null, Modifier.size(size))
}

@Composable
fun CameraBadge(kind: RoadCamera.Kind, size: Dp = 28.dp) {
    val bmp = remember(kind) { when (kind) { RoadCamera.Kind.SPEED -> MapIcons.speedCamera(); RoadCamera.Kind.RED_LIGHT -> MapIcons.redLightCamera(); RoadCamera.Kind.PLATE -> MapIcons.plateCamera() } }
    Image(bmp, null, Modifier.size(size))
}

/** Inside an average speed check: your average so far against the limit, and how much is left. */
@Composable
fun AverageCheckCard(check: AverageCheck) {
    val dark = LocalDark.current
    val over = check.limitKmh?.let { check.averageKmh > it + 2 } ?: false
    val fg = if (over) Color.White else primaryText
    val sub = if (over) Color.White.copy(alpha = 0.9f) else secondaryText
    Row(Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(if (over) Vela.closed else Vela.sheet(dark)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Filled.Speed, null, tint = if (over) Color.White else hex(0xF9AB00), modifier = Modifier.size(30.dp))
        Column(Modifier.weight(1f)) {
            Text("Average speed check", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = fg)
            Text("${Fmt.distance(max(check.metersLeft, 0.0))} left", fontSize = KType.caption, color = sub)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${Fmt.speed(check.averageKmh)}", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = fg, lineHeight = 26.sp)
            Text("avg ${Fmt.speedUnit}", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = sub, lineHeight = 11.sp)
        }
        check.limitKmh?.let { SpeedLimitSign(it) }
    }
}

/** Find a stop ahead without leaving navigation: fuel, food, coffee… near the road still to drive. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlongRouteSheet(nav: Navigator, close: () -> Unit) {
    val s = AppSettings
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<List<Pair<Place, Double>>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    /** How much longer the drive gets with each place as a stop, in seconds (GitHub #60). */
    var detour by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    val y = Fmt.yards
    val kinds = listOf(
        Triple(if (y) "Petrol" else "Gas", Icons.Filled.LocalGasStation, if (y) "petrol station" else "gas station"),
        Triple("EV charging", Icons.Filled.EvStation, "ev charging station"),
        Triple("Coffee", Icons.Filled.LocalCafe, "coffee"), Triple("Food", Icons.Filled.Restaurant, "restaurants"),
        Triple(if (y) "Supermarket" else "Groceries", Icons.Filled.ShoppingCart, if (y) "supermarket" else "grocery store"),
        Triple(if (y) "Toilets" else "Restrooms", Icons.Filled.Wc, if (y) "public toilets" else "public restroom"),
        Triple("Parking", Icons.Filled.LocalParking, "parking"), Triple("Pharmacy", Icons.Filled.LocalPharmacy, "pharmacy"),
    )
    fun run(query: String, label: String) {
        picked = label
        searching = true
        found = emptyList()
        val line = nav.route.polyline
        val cum = Geo.cumulative(line)
        val here = nav.progress?.alongMeters ?: 0.0
        val total = cum.lastOrNull() ?: 0.0
        // The next stretch of road, up to 40 km: search around its middle, wide enough to cover it.
        val end = min(total, here + 40_000)
        val mid = Geo.point(line, (here + end) / 2, cum)
        val span = max(end - here, 3_000.0)
        scope.launch {
            val r = withContext(Dispatchers.IO) { PlaceSearch.search(query, mid, span, !s.noGoogle) }
            // Another chip tapped while this one was searching: its answer isn't shown under the new one.
            if (picked != label) return@launch
            found = r.places.mapNotNull { p ->
                val at = Geo.project(p.location, line, cum)
                // Close to the road (a short detour) and still ahead of you.
                if (at.offset < 800 && at.along > here + 100) p to (at.along - here) else null
            }.sortedBy { it.second }.take(20)
            searching = false
            // "+3 min": to the place and back to the route a little further on, against staying on it.
            detour = emptyMap()
            val list = found
            if (list.isEmpty()) return@launch
            val me = Geo.point(line, here, cum)
            val rejoin = list.map { Geo.point(line, min(here + it.second + 1_500, total), cum) }
            val extra = withContext(Dispatchers.IO) { OSRM.detours(me, list.map { it.first.location }, rejoin) }
            if (extra != null && picked == label) detour = list.zip(extra).mapNotNull { (f, e) -> e?.let { f.first.id to it } }.toMap()
        }
    }
    TripSheet("Search along route", "Close", close) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 2) {
                    kinds.forEach { (label, icon, q) ->
                        Row(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (picked == label) Vela.accent(LocalDark.current).copy(alpha = 0.22f) else secondaryText.copy(alpha = 0.12f))
                            .tap { run(q, label) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(icon, null, tint = primaryText, modifier = Modifier.size(20.dp))
                            Text(label, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                        }
                    }
                }
            }
            if (searching) item {
                Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("Looking along your route…", color = secondaryText)
                }
            } else if (picked != null && found.isEmpty()) item {
                Text("Nothing found close to the road ahead.", color = secondaryText, modifier = Modifier.padding(18.dp))
            }
            if (found.isNotEmpty()) {
                item { SectionTitle("Ahead on your route") }
                items(found, key = { it.first.id }) { (p, ahead) ->
                    Row(Modifier.fillMaxWidth().tap { nav.addStop(p); close() }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
                            // Each part of "Open · Closes 22:00" on its own, as StatusText does: looked up whole with the rating it stayed English.
                            Text(listOfNotNull(p.rating?.let { Fmt.rating(it) + " ★" }, p.statusText?.let { s -> Fmt.clock(s).split(" · ").joinToString(" · ") { app.kite.core.tr(it) } }).joinToString("  "), fontSize = KType.caption,
                                color = secondaryText, maxLines = 1, name = true)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            detour[p.id]?.let { e ->
                                Text(detourShort(e), fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = detourColor(e))
                            }
                            Text("in ${Fmt.distance(ahead)}", fontSize = KType.caption, fontWeight = FontWeight.Medium, color = secondaryText)
                            Text("Add stop", fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = Vela.accentText(LocalDark.current))
                        }
                    }
                }
            }
        }
    }
}

/** Road numbers in an instruction ("I-80", "US 50", "A9", "M4"), for shields in the banner. */
object RoadRefs {
    private val re = Regex("""\b(I|US|CA|SR|State Route|Route|Hwy|Highway|A|B|M|E|N|D|SS)[- ]?(\d{1,4}[A-Z]?)(\(M\)|\b)""")
    fun find(text: String): List<String> {
        val out = mutableListOf<String>()
        for (m in re.findAll(text)) {
            val net = m.groupValues[1]; val num = m.groupValues[2]
            val ref = when (net) {
                "I" -> "I-$num"
                "US" -> "US $num"
                "CA", "SR", "State Route", "Route", "Hwy", "Highway" -> "SR $num"
                // British motorway-standard A roads keep their "(M)": A3(M) gets the blue plate.
                "A" -> net + num + m.groupValues[3]
                else -> net + num
            }
            if (ref !in out) out += ref
        }
        return out.take(3)
    }
}

/** A road number drawn like its sign: British blue or green plates, Interstate blue-and-red, US white, others plain. */
@Composable
fun RoadShield(ref: String) {
    val british = if (!Fmt.yards) null else when {
        Regex("^(M\\d+|A\\d+\\(M\\))$").matches(ref) -> true
        Regex("^A\\d+$").matches(ref) -> false
        else -> null
    }
    when {
        ref.startsWith("I-") -> {
            val n = ref.drop(2)
            Box(Modifier.size(if (n.length > 2) 40.dp else 32.dp, 32.dp).clip(ShieldShape).background(hex(0x003F87)).border(1.5.dp, Color.White, ShieldShape)) {
                Box(Modifier.fillMaxWidth().height(9.dp).background(hex(0xC8102E)))
                Text(n, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 9.dp))
            }
        }
        ref.startsWith("US ") -> Box(Modifier.defaultMinSize(minWidth = 30.dp).height(30.dp).clip(ShieldShape).background(Color.White)
            .border(1.5.dp, Color.Black, ShieldShape).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(ref.drop(3), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
        british != null -> Box(Modifier.height(26.dp).clip(RoundedCornerShape(4.dp)).background(if (british) hex(0x0079C1) else hex(0x00703C))
            .padding(1.5.dp).border(1.dp, Color.White, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            // British plates: blue for motorways, green with yellow numbers for primary A roads.
            Text(ref, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (british) Color.White else hex(0xFFD200))
        }
        else -> Box(Modifier.height(26.dp).clip(RoundedCornerShape(5.dp)).background(Color.White).padding(1.5.dp)
            .border(1.5.dp, Color.Black, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text(if (ref.startsWith("SR ")) ref.drop(3) else ref, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
    }
}

/** A shield outline: flat top with dips, sides curving into a point. */
private val ShieldShape = GenericShape { size, _ ->
    val w = size.width; val h = size.height
    moveTo(0f, h * 0.08f)
    quadraticTo(w * 0.25f, -h * 0.04f, w / 2, h * 0.06f)
    quadraticTo(w * 0.75f, -h * 0.04f, w, h * 0.08f)
    cubicTo(w * 1.05f, h * 0.6f, w * 0.8f, h * 0.95f, w / 2, h)
    cubicTo(w * 0.2f, h * 0.95f, -w * 0.05f, h * 0.6f, 0f, h * 0.08f)
    close()
}

/** Which lanes to be in, the way Waze and Google draw it: the right ones lit up, the rest dim. */
@Composable
fun LaneStrip(lanes: List<Lane>, turn: ManeuverType, exitAngle: Double?) {
    // A lane that goes several ways shows the way this turn goes when it's a good lane.
    fun pick(lane: Lane): String {
        if (!lane.valid || lane.indications.size <= 1) return lane.indications.firstOrNull() ?: "straight"
        var t = turn
        if (t == ManeuverType.ROUNDABOUT && exitAngle != null) {
            t = if (exitAngle > 200 && exitAngle < 340) ManeuverType.TURN_LEFT else if (exitAngle > 20 && exitAngle < 160) ManeuverType.TURN_RIGHT else ManeuverType.STRAIGHT
        }
        val want = when (t) {
            ManeuverType.TURN_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.RAMP_LEFT -> listOf("left", "sharp left", "slight left")
            ManeuverType.SLIGHT_LEFT, ManeuverType.FORK_LEFT, ManeuverType.KEEP_LEFT -> listOf("slight left", "left")
            ManeuverType.TURN_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.RAMP_RIGHT -> listOf("right", "sharp right", "slight right")
            ManeuverType.SLIGHT_RIGHT, ManeuverType.FORK_RIGHT, ManeuverType.KEEP_RIGHT -> listOf("slight right", "right")
            ManeuverType.UTURN -> listOf("uturn")
            else -> listOf("straight")
        }
        return want.firstOrNull { it in lane.indications } ?: lane.indications[0]
    }
    val dark = LocalDark.current
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        lanes.take(6).forEach { lane ->
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(if (lane.valid) Vela.accent(dark) else Vela.primary(dark).copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center) {
                Icon(laneIcon(pick(lane)), null, tint = if (lane.valid) Vela.onAccent(dark) else Vela.muted(dark).copy(alpha = 0.8f), modifier = Modifier.size(28.dp))
            }
        }
    }
}

fun laneIcon(indication: String): ImageVector = when (indication) {
    "left" -> Icons.Filled.TurnLeft
    "sharp left" -> Icons.Filled.TurnSharpLeft
    "slight left" -> Icons.Filled.TurnSlightLeft
    "right" -> Icons.Filled.TurnRight
    "sharp right" -> Icons.Filled.TurnSharpRight
    "slight right" -> Icons.Filled.TurnSlightRight
    "uturn" -> Icons.Filled.UTurnLeft
    else -> Icons.Filled.ArrowUpward
}

/**
 * The roundabout as it really is: the way in at the bottom, every road around the circle, and
 * only your way round and out lit up. Without the real layout, the exits are spread evenly.
 */
@Composable
fun RoundaboutDiagram(shape: RoundaboutShape?, exit: Int, clockwise: Boolean, modifier: Modifier = Modifier, number: Boolean = true) {
    val l = remember(shape, exit, clockwise) {
        if (shape != null && shape.taken in shape.exits.indices) shape.forDrawing() else {
            // Evenly spread up to yours, a little short of the full circle.
            val n = max(exit, 1)
            val step = min(90.0, 300.0 / (n + 1))
            val sign = if (clockwise) 1 else -1
            RoundaboutShape(exits = (1..n).map { k -> ((180 + sign * k * step) + 360) % 360 }, taken = n - 1, clockwise = clockwise, complete = false)
        }
    }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val font = Rounded
    // Your way round in teal, every other road dim, on the see-through strip (dark or light).
    val dark = LocalDark.current
    val lit = Vela.accentText(dark)
    val ink = Vela.primary(dark)
    Canvas(modifier) {
        val w = size.width
        val c = Offset(w / 2, size.height / 2)
        val ring = w * 0.2f
        val edge = w * 0.47f
        // Turned so the way in sits where you meet the circle as you see it (see RoundaboutShape.inAt).
        val rot = l.inAt - 180
        fun pt(deg: Double, r: Float): Offset {
            val a = toRadians(deg + rot)
            return Offset(c.x + (sin(a) * r).toFloat(), c.y - (cos(a) * r).toFloat())
        }
        val faint = ink.copy(alpha = 0.26f)
        val roadW = w * 0.075f
        // Every road and the circle, dim.
        for (a in l.exits + l.entriesOnly + listOf(180.0)) {
            drawLine(faint, pt(a, ring), pt(a, if (a in l.entriesOnly) edge * 0.85f else edge), roadW, StrokeCap.Round)
        }
        drawCircle(faint, ring, c, style = Stroke(roadW))
        // Yours: in from the bottom, round the way traffic goes, and out.
        val out = l.exits[l.taken]
        val sweep = l.turn(l.taken)
        val path = Path().apply {
            val s0 = pt(180.0, edge); moveTo(s0.x, s0.y)
            val s1 = pt(180.0, ring); lineTo(s1.x, s1.y)
            val steps = max((sweep / 6).toInt(), 2)
            val sign = if (l.clockwise) 1 else -1
            for (i in 1..steps) { val p = pt(180 + sign * sweep * i / steps, ring); lineTo(p.x, p.y) }
        }
        // Off the circle where the exit really is, then the way the road actually heads: roads leave
        // at a slant, and slip roads at motorway junctions often bend hard soon after.
        val turnOff = l.outBend
        val bend = turnOff != null && kotlin.math.abs(turnOff) > 25
        // The bend was measured from where the exit really is, not where the picture moved it to.
        val heading = (l.realOut ?: out) + (turnOff ?: 0.0)
        val tip: Offset
        val a: Double
        if (bend) {
            // One smooth curve off the circle into the road's heading, not a kink.
            val knee = pt(out, ring + w * 0.1f)
            a = toRadians(heading + rot)
            tip = knee + Offset(sin(a).toFloat(), -cos(a).toFloat()) * (w * 0.07f)
            path.quadraticTo(knee.x, knee.y, tip.x, tip.y)
        } else {
            a = toRadians(out + rot)
            tip = pt(out, edge - w * 0.07f)
            path.lineTo(tip.x, tip.y)
        }
        drawPath(path, lit, style = Stroke(w * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // The arrowhead on the way out.
        val dir = Offset(sin(a).toFloat(), -cos(a).toFloat())
        val side = Offset(-dir.y, dir.x)
        val hw = w * 0.12f; val len = if (bend) w * 0.12f else w * 0.14f
        val base = tip - dir * 2f
        val head = Path().apply {
            val nose = base + dir * len; moveTo(nose.x, nose.y)
            val left = base + side * hw; lineTo(left.x, left.y)
            val right = base - side * hw; lineTo(right.x, right.y)
            close()
        }
        drawPath(head, lit)
        // The exit number in the middle, as well as "6th exit" beside the picture (not on the small one).
        if (!number) return@Canvas
        val t = measurer.measure("$exit", androidx.compose.ui.text.TextStyle(color = ink, fontWeight = FontWeight.ExtraBold, fontFamily = font,
            fontSize = (w * (if (exit >= 10) 0.17f else 0.22f) / density).sp))
        drawText(t, topLeft = Offset(c.x - t.size.width / 2, c.y - t.size.height / 2))
    }
}

/** "+3 min" for a stop's detour; "On the way" when it costs next to nothing. */
fun detourShort(s: Double): String = if (s < 60) "On the way" else "+${kotlin.math.round(s / 60).toLong()} min"

fun detourColor(s: Double): Color = when {
    s < 180 -> Vela.open
    s < 600 -> hex(0xE37400)
    else -> Vela.closed
}

/**
 * The car, while the camera follows it: always at the same spot, pointing up the screen and lying
 * flat on the tilted map. In 2D it lies round, and north up it moves up to the middle and turns the
 * way you're going. [halo] is the soft teal circle under it on a trip; the driving view with no route
 * leaves it off (Matteo's pick, 2026-12-13).
 */
@Composable
fun FollowCar(model: AppModel, h: androidx.compose.ui.unit.Dp, halo: Boolean = true) {
    if (!model.glide.carOnScreen) return
    val dark = LocalDark.current
    val puck = remember(dark) { MapIcons.puck(dark) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxWidth().offset {
        IntOffset(0, with(density) { (NavGlide.carY(h.value, model.glide.carNorth).dp - 92.dp).roundToPx() })
    }, contentAlignment = Alignment.TopCenter) {
        Box(Modifier.size(184.dp), contentAlignment = Alignment.Center) {
            if (halo) Box(Modifier.fillMaxSize().graphicsLayer { scaleY = model.glide.carSquash }.clip(CircleShape)
                .background((if (dark) Color(0xFF6AD2C0) else Color(0xFF19B5A2)).copy(alpha = 0.13f)))
            Image(puck, null, Modifier.size(80.dp).graphicsLayer {
                scaleY = model.glide.carSquash
                rotationZ = model.glide.carTurn
            })
        }
    }
}
