@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import app.kite.core.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

@Composable
fun PlaceHeader(model: AppModel, place: Place) {
    val dark = LocalDark.current
    val ctx = Phone
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Copyable(place.name) {
                    Text(place.name, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, lineHeight = 30.sp, name = true)
                }
            }
            // Saving asks which folder, once there are folders to pick from (0.9.4); unsaving is one tap, as before.
            LaunchedEffect(model.demoSheet) { if (model.demoSheet == "savesheet") { model.demoSheet = null; if (!AppSettings.isSaved(place)) AppSettings.toggleSaved(place); model.folderPickFor = place } }
            CircleIconButton(if (AppSettings.isSaved(place)) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder) {
                val was = AppSettings.isSaved(place)
                AppSettings.toggleSaved(place)
                if (!was && AppSettings.folders.isNotEmpty()) model.folderPickFor = place
            }
            CircleIconButton(Icons.Filled.Share) { ctx.share(place.shareUrl) }
            CircleIconButton(Icons.Filled.Close) { model.closePlace() }
        }
        // Tapping the stars opens the reviews (GitHub #70).
        Box(Modifier.clickable(enabled = place.rating != null) { model.showReviews = place.id; model.detent = SheetDetent.FULL }) {
            PlaceMetaLine(place, here = model.userLatLng)
        }
        StatusText(place)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f).heightIn(min = 56.dp).clip(CircleShape).background(Vela.accent(dark))
                .clickable { model.openDirections(place) }, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Directions, null, tint = Vela.onAccent(dark), modifier = Modifier.size(24.dp))
                Text("Directions", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Vela.onAccent(dark))
            }
            Row(Modifier.heightIn(min = 56.dp).clip(CircleShape).background(Vela.tonal(dark))
                .clickable { model.openDirections(place); model.autoStart = true }.padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Navigation, null, tint = Vela.onTonal(dark), modifier = Modifier.size(22.dp))
                Text("Go", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Vela.onTonal(dark))
            }
        }
    }
}

@Composable
fun PlaceBody(model: AppModel, place: Place) {
    val ctx = Phone
    var tab by remember(place.id) { mutableIntStateOf(0) }
    // The time on the card is for the way you last travelled (drive, bike or walk), not always driving.
    val mode = model.lastMode ?: model.settings.defaultMode
    var driveSeconds by remember(place.id, mode) { mutableStateOf<Double?>(null) }
    LaunchedEffect(place.id, mode) {
        val from = model.userLatLng ?: return@LaunchedEffect
        val d = from.distanceTo(place.location)
        val far = when (mode) { TravelMode.DRIVE -> 300_000.0; TravelMode.BIKE -> 80_000.0; TravelMode.WALK -> 25_000.0 }
        if (d <= 300 || d >= far) return@LaunchedEffect
        val s = model.settings
        var r: List<Route>? = null
        if (!s.noGoogle) r = runCatching { GoogleClient.shared.directions(from, place.location, mode, s.avoidHighways, s.avoidTolls) }.getOrNull()
        if (r.isNullOrEmpty()) r = runCatching { OSRM.route(from, place.location, mode) }.getOrNull()
        driveSeconds = r?.minOfOrNull { it.durationSeconds }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PlaceActions(model, place, driveSeconds, mode)
        PhotoStrip(place.photoUrls, 140.dp, opensViewer = true, streetView = place, model = model)
        // Google's places have reviews to read; open map data has none.
        val hasReviews = place.source == "google" && place.rating != null && !AppSettings.noGoogle
        LaunchedEffect(model.showReviews) {
            if (model.showReviews == place.id && hasReviews) { tab = 2; model.showReviews = null }
        }
        val tabs = listOfNotNull(0 to "Overview", if (hasReviews) 2 to "Reviews" else null, if (place.about.isNotEmpty()) 1 to "About" else null)
        if (tabs.size > 1) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { i, (id, label) ->
                    // No tick: with it "Rezensionen" broke over two lines.
                    SegmentedButton(tab == id, { tab = id }, SegmentedButtonDefaults.itemShape(i, tabs.size), icon = {}) {
                        // Shrunk a little when it doesn't fit: the iPhone cut "Rezensionen" to "Rezensioner".
                        var scale by remember(label) { mutableStateOf(1f) }
                        Text(label, maxLines = 1, softWrap = false, fontSize = LocalTextStyle.current.fontSize.let { if (it.isSpecified) it * scale else it },
                            onTextLayout = { if (it.hasVisualOverflow && scale > 0.7f) scale -= 0.05f })
                    }
                }
            }
        }
        when (tab) {
            1 -> PlaceAbout(place)
            2 -> ReviewsList(place)
            else -> PlaceOverview(place)
        }
        Text(if (place.source == "google") "Place details from Google Maps" else "Map data © OpenStreetMap contributors",
            fontSize = KType.caption, color = secondaryText)
    }
}

@Composable
private fun PlaceActions(model: AppModel, place: Place, driveSeconds: Double?, mode: TravelMode) {
    val ctx = Phone
    val dark = LocalDark.current
    var more by remember { mutableStateOf(false) }
    // On to a second line when they don't fit: in a row that slides sideways, "More" was cut off at the edge
    // with large text, and nothing showed there was more to slide to.
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        driveSeconds?.let {
            Row(Modifier.height(52.dp).border(1.dp, secondaryText.copy(alpha = 0.35f), CircleShape).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(when (mode) { TravelMode.DRIVE -> Icons.Filled.DirectionsCar; TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
                    TravelMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk }, null, tint = primaryText, modifier = Modifier.size(20.dp))
                Text(app.kite.core.tr(when (mode) { TravelMode.DRIVE -> "%s drive"; TravelMode.BIKE -> "%s cycle"; TravelMode.WALK -> "%s walk" }, app.kite.core.tr(Fmt.duration(it))),
                    fontWeight = FontWeight.Bold, color = primaryText)
            }
        }
        telUrl(place.phone)?.let { PillButton("Call", Icons.Filled.Phone) { ctx.open(it) } }
        webUrl(place.website)?.let { PillButton("Website", Icons.Filled.Language) { ctx.open(it) } }
        if (place.id == model.settings.parking?.id) PillButton("Clear spot", Icons.Outlined.Cancel) { model.clearParking() }
        Box {
            Row(Modifier.height(40.dp).clip(CircleShape).background(Vela.tonal(dark)).clickable { more = true }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.MoreHoriz, null, tint = Vela.onTonal(dark), modifier = Modifier.size(18.dp))
                Text("More", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = Vela.onTonal(dark))
            }
            DropdownMenu(more, { more = false }) {
                fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, f: () -> Unit) = @Composable {
                    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { more = false; f() })
                }
                if (model.settings.home?.id == place.id) item("Remove home", Icons.Filled.Home) { model.setHome(null) }()
                else item("Set as home", Icons.Outlined.Home) { model.setHome(place) }()
                if (model.settings.work?.id == place.id) item("Remove work", Icons.Filled.Work) { model.setWork(null) }()
                else item("Set as work", Icons.Outlined.WorkOutline) { model.setWork(place) }()
                item("Copy coordinates", Icons.Filled.ContentCopy) {
                    ctx.copy(fmt("%.6f, %.6f", place.location.lat, place.location.lng))
                }()
                place.address?.let { a -> item("Copy address", Icons.Filled.ContentPaste) { ctx.copy("${place.name}, $a") }() }
                HorizontalDivider()
                Text("Open in", fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                for (app in OtherApp.entries.filter { isIos || it != OtherApp.APPLE }) item(app.label, Icons.Filled.Map) { ctx.open(app.url(place)) }()
            }
        }
    }
}

/** A bus stop or a station, which gets a live departure board. */
private fun isStop(p: Place): Boolean {
    val text = ((p.category ?: "") + " " + p.name).lowercase()
    return listOf("station", "bus stop", "stop ", "transit", "subway", "metro", "tram", "light rail", "terminal", "depot").any { text.contains(it) }
}

@Composable
private fun PlaceOverview(place: Place) {
    val ctx = Phone
    var hoursOpen by remember(place.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        place.editorialSummary?.let { s -> Copyable(s) { Text(s, color = primaryText) } }
        place.address?.let { a -> Copyable(a) { InfoRow(Icons.Outlined.Place, a) } }
        if (isStop(place)) DepartureBoard(place)
        if (place.hours.isNotEmpty()) Copyable(place.hours.joinToString("\n"), onClick = { hoursOpen = !hoursOpen }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.Schedule, null, tint = secondaryText, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f)) {
                        StatusText(place)
                        if (!hoursOpen) place.hours.firstOrNull()?.let { Text(Fmt.clock(it), fontSize = KType.subheadline, color = secondaryText) }
                    }
                    Icon(if (hoursOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = secondaryText)
                }
                if (hoursOpen) for (h in place.hours) {
                    val parts = h.split(":", limit = 2)
                    Row(Modifier.padding(start = 36.dp)) {
                        Text(parts.first(), fontSize = KType.subheadline, color = primaryText, modifier = Modifier.width(110.dp))
                        // In the phone's own clock style, the same as "Closes 23:00" above.
                        Text(if (parts.size > 1) Fmt.clock(parts[1].trim()) else "", fontSize = KType.subheadline, color = primaryText)
                    }
                }
            }
        }
        place.phone?.let { phone -> Copyable(phone, onClick = { telUrl(phone)?.let { ctx.open(it) } }) { InfoRow(Icons.Outlined.Phone, phone) } }
        place.website?.let { site ->
            Copyable(site, onClick = { webUrl(site)?.let { ctx.open(it) } }) {
                InfoRow(Icons.Filled.Language, siteName(site))
            }
        }
        val coords = fmt("%.6f, %.6f", place.location.lat, place.location.lng)
        Copyable(coords) { InfoRow(Icons.Filled.GpsFixed, coords) }
        place.featuredReview?.let { r ->
            var translated by remember(r) { mutableStateOf<String?>(null) }
            LaunchedEffect(r) { translated = PhoneTranslate.translate(listOf(r)).firstOrNull() }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Review", fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.AccountCircle, null, tint = secondaryText, modifier = Modifier.size(28.dp))
                    ReviewText(r, translated, quoted = true)
                }
            }
        }
    }
}

@Composable
private fun PlaceAbout(place: Place) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (section in place.about) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(section.title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
                for (item in section.items) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, null, tint = secondaryText, modifier = Modifier.size(14.dp))
                    Text(item, fontSize = KType.subheadline, color = primaryText)
                }
            }
        }
    }
}

@Composable
fun InfoRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = secondaryText, modifier = Modifier.size(22.dp))
        Text(text, fontSize = KType.subheadline, color = primaryText, modifier = Modifier.weight(1f))
    }
}

/** Next departures at a stop from Transitous, refreshed every 30 seconds while it's open. */
@Composable
fun DepartureBoard(place: Place) {
    var board by remember(place.id) { mutableStateOf<Transitous.Board?>(null) }
    var loaded by remember(place.id) { mutableStateOf(false) }
    /** When the times shown last came in, and whether the newest ask for them failed. */
    var freshAt by remember(place.id) { mutableStateOf(0L) }
    var failed by remember(place.id) { mutableStateOf(false) }
    var now by remember(place.id) { mutableStateOf(nowMillis()) }
    LaunchedEffect(place.id) {
        while (true) {
            val (b, silent) = try { Transitous.departuresOrFail(place.location) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null to true }
            // No answer: the times already here stay, counting down, and the board says how old they are.
            if (!silent) { board = b; freshAt = nowMillis() }
            failed = silent
            loaded = true
            now = nowMillis()
            delay(30_000)
        }
    }
    // The countdown goes on by itself, whether or not new times come in.
    LaunchedEffect(place.id) { while (true) { delay(10_000); now = nowMillis() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Departures", fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
        val left = board?.left(now).orEmpty()
        when {
            left.isNotEmpty() -> {
                for (d in left.take(8)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LineChip(TransitLeg(isWalk = false, mode = d.mode, line = d.line, color = d.color, textColor = d.textColor))
                    Text(d.headsign, fontSize = KType.subheadline, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(countdown(d.time, now), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold,
                            color = if (d.delayMinutes != null) Vela.open else primaryText)
                        d.delayMinutes?.takeIf { it != 0 }?.let { late ->
                            Text(if (late > 0) "$late min late" else "${-late} min early", fontSize = KType.caption2,
                                color = if (late > 0) Vela.closed else Vela.open)
                        }
                    }
                }
                // One missed refresh is nothing; a couple of minutes without is worth saying.
                if (failed && now - freshAt > 100_000) Text(app.kite.core.tr("These times may have changed: not updated since %s.", Fmt.time(freshAt)), fontSize = KType.caption, color = Vela.closed)
                else Text("Live times in green · from Transitous", fontSize = KType.caption, color = secondaryText)
            }
            loaded && failed -> Text("Couldn't load departures. Trying again soon.", fontSize = KType.subheadline, color = secondaryText)
            loaded -> Text("No departures found here.", fontSize = KType.subheadline, color = secondaryText)
            else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Loading departures…", color = secondaryText)
            }
        }
    }
}

private fun countdown(t: Long, now: Long): String {
    val mins = ((t - now) / 60_000.0).roundToInt()
    if (mins <= 0) return "Now"
    if (mins < 60) return "$mins min"
    return Fmt.time(t)
}

@Composable
fun PhotoStrip(all: List<String>, height: Dp = 130.dp, opensViewer: Boolean = false, streetView: Place? = null, model: AppModel? = null) {
    // "Use Kite without Google": a place saved earlier still has Google's photo links; don't load them.
    val urls = if (AppSettings.noGoogle) all.filterNot(::isGooglePhoto) else all
    var viewing by remember { mutableStateOf<Int?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (streetView != null && model != null) StreetViewTile(model, streetView, height)
        urls.forEachIndexed { i, u ->
            AsyncImage(u, null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(height * 1.4f, height).clip(RoundedCornerShape(10.dp)).background(secondaryText.copy(alpha = 0.15f))
                    .then(if (opensViewer) Modifier.clickable { viewing = i } else Modifier))
        }
    }
    viewing?.let { start -> PhotoViewer(urls, start) { viewing = null } }
}

fun isGooglePhoto(u: String): Boolean {
    val host = u.substringAfter("://", "").substringBefore("/").substringBefore("?").substringAfter("@").substringBefore(":").lowercase().ifEmpty { return false }
    return "google" in host || "gstatic" in host || "ggpht" in host
}

/** Google photo links carry their size ("=w408-h306-k-no"): ask for a bigger one. */
fun largePhoto(u: String): String = u.replace(Regex("=w\\d+-h\\d+"), "=w1600-h1200")

/** Photos full screen, swiped through. */
@Composable
fun PhotoViewer(urls: List<String>, start: Int, close: () -> Unit) {
    FullScreenDialog(close) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val pager = rememberPagerState(start) { urls.size }
            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                AsyncImage(largePhoto(urls[i]), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp).size(40.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = 0.2f)).clickable(onClick = close), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Close", tint = Color.White)
            }
        }
    }
}

/** The first tile of a place's photos: Google Street View looking at the place. */
@Composable
fun StreetViewTile(model: AppModel, place: Place, height: Dp) {
    var pano by remember(place.id) { mutableStateOf<StreetView.Panorama?>(null) }
    var loaded by remember(place.id) { mutableStateOf(false) }
    LaunchedEffect(place.id) {
        if (!AppSettings.noGoogle) pano = runCatching { StreetView.find(place.location) }.getOrNull()
        loaded = true
        // Screenshot run only: open the viewer straight away.
        val p = pano
        if (p != null && DemoScript.step == "streetview") model.streetView = StreetViewRequest(place.name, p, Geo.bearing(p.location, place.location))
    }
    val p = pano
    if (p != null) {
        val heading = Geo.bearing(p.location, place.location)
        Box(Modifier.size(height * 1.4f, height).clip(RoundedCornerShape(10.dp))
            .clickable { model.streetView = StreetViewRequest(place.name, p, heading) }) {
            AsyncImage(StreetView.thumbnailUrl(p, heading), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().background(secondaryText.copy(alpha = 0.15f)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
            Row(Modifier.align(Alignment.BottomStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Streetview, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text("Street View", fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
    } else if (!loaded) {
        Box(Modifier.size(height * 1.4f, height).clip(RoundedCornerShape(10.dp)).background(secondaryText.copy(alpha = 0.15f)))
    }
}

/** A transit line's badge in its own colors. */
@Composable
fun LineChip(leg: TransitLeg) {
    val bg = leg.color?.let { Color(0xFF000000 or it) } ?: Vela.routeBlue
    val fg = leg.textColor?.let { Color(0xFF000000 or it) } ?: Color.White
    Row(Modifier.height(22.dp).clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(vehicleIcon(leg.vehicle), null, tint = fg, modifier = Modifier.size(12.dp))
        Text(leg.line.ifEmpty { leg.mode.lowercase().replaceFirstChar { it.uppercase() } }, fontSize = KType.caption, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
    }
}

fun vehicleIcon(v: TransitLeg.Vehicle) = when (v) {
    TransitLeg.Vehicle.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    TransitLeg.Vehicle.BUS -> Icons.Filled.DirectionsBus
    TransitLeg.Vehicle.METRO -> Icons.Filled.Subway
    TransitLeg.Vehicle.TRAM -> Icons.Filled.Tram
    TransitLeg.Vehicle.TRAIN -> Icons.Filled.Train
    TransitLeg.Vehicle.FERRY -> Icons.Filled.DirectionsBoat
    TransitLeg.Vehicle.OTHER -> Icons.Filled.DirectionsTransit
}

/**
 * A place's Google reviews inside Kite (GitHub #70; option A, 0.9.0): the score, the 5-to-1 star
 * bars and the top reviews, read off Google's own place page out of sight ([ReviewsWeb]). "See all"
 * opens Google's page in a browser window over Kite. With no signal, or if Google's page changes,
 * it falls back to the one review that comes with the place.
 */
@Composable
fun ReviewsList(place: Place) {
    val ctx = Phone
    val dark = LocalDark.current
    val fid = place.featureId
    var result by remember(fid) { mutableStateOf(fid?.let { ReviewsWeb.cached(it) }) }
    var loading by remember(fid) { mutableStateOf(fid != null && result == null) }
    LaunchedEffect(fid) {
        if (fid != null && result == null) {
            result = ReviewsWeb.fetch(place)
            loading = false
        }
    }
    val reviews = result?.reviews.orEmpty()
    val stars = result?.stars
    // Reviews in another language, in Kite's language: translated on the phone, never sent anywhere.
    var translations by remember(fid) { mutableStateOf<List<String?>>(emptyList()) }
    var featured by remember(fid) { mutableStateOf<String?>(null) }
    LaunchedEffect(reviews) {
        if (reviews.isNotEmpty()) translations = PhoneTranslate.translate(reviews.map { it.text })
        else place.featuredReview?.let { featured = PhoneTranslate.translate(listOf(it)).firstOrNull() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        place.rating?.let { rating ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Fmt.rating(rating), fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
                    // The same stars as the top of the card, halves and all, so 3.4 looks the same in both places.
                    Stars(rating, 16.dp)
                    place.reviewCount?.let { Text(if (it == 1) tr("1 review") else tr("%s reviews", LocalFormat.count(it)), fontSize = KType.caption, color = secondaryText) }
                }
                if (stars != null) StarBars(stars, Modifier.weight(1f))
            }
        }
        if (reviews.isNotEmpty()) {
            reviews.forEachIndexed { i, r ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AccountCircle, null, tint = secondaryText, modifier = Modifier.size(30.dp))
                        Column {
                            Text(r.author, fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
                            Text(listOfNotNull(r.rating?.let { starsText(it.toDouble()) }, r.whenText?.let { reviewWhen(it) }).joinToString("  "), fontSize = KType.caption, color = secondaryText)
                        }
                    }
                    ReviewText(r.text, translations.getOrNull(i), maxLines = 8)
                }
                HorizontalDivider()
            }
        } else if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(tr("Loading reviews…"), color = secondaryText)
            }
        } else if (place.featuredReview != null) {
            // Google's page couldn't be read (no signal, or it changed): the one review that comes with the place.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.AccountCircle, null, tint = secondaryText, modifier = Modifier.size(30.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Top review on Google"), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = secondaryText)
                    ReviewText(place.featuredReview.orEmpty(), featured, quoted = true)
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(Vela.tonal(dark))
            .clickable { ctx.openInApp(fid?.let { ReviewsWeb.cid(it) }?.let { "https://www.google.com/maps?cid=$it" } ?: GoogleReviews.webUrl(place)) },
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.RateReview, null, tint = Vela.onTonal(dark), modifier = Modifier.size(20.dp))
            Text(tr("See all reviews on Google"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Vela.onTonal(dark))
        }
    }
}

/**
 * A review's words: translated into Kite's language when it was written in another one (his pick:
 * translated straight away), with a tap under it to see what the reviewer actually wrote.
 */
@Composable
private fun ReviewText(text: String, translated: String?, quoted: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    val dark = LocalDark.current
    var original by remember(text) { mutableStateOf(false) }
    val shown = if (translated != null && !original) translated else text
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (quoted) "“$shown”" else shown, fontSize = KType.subheadline, color = primaryText, maxLines = maxLines, overflow = TextOverflow.Ellipsis, name = true)
        if (translated != null) {
            Row(Modifier.heightIn(min = 32.dp).clickable { original = !original }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Translate, null, tint = secondaryText, modifier = Modifier.size(14.dp))
                if (!original) Text(tr("Translated on your phone"), fontSize = KType.caption, color = secondaryText)
                Text(tr(if (original) "Show translation" else "Show original"), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = Vela.onTonal(dark))
            }
        }
    }
}

/** Google's five rows: how many 5-star, 4-star… reviews, as bars against the biggest. */
@Composable
private fun StarBars(counts: List<Int>, modifier: Modifier = Modifier) {
    val dark = LocalDark.current
    val most = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        counts.forEachIndexed { i, n ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${5 - i}", fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = secondaryText, modifier = Modifier.width(10.dp))
                Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(Vela.tonal(dark))) {
                    Box(Modifier.fillMaxWidth(n.toFloat() / most).fillMaxHeight().clip(CircleShape).background(Color(0xFFFBBC04)))
                }
            }
        }
    }
}

private fun starsText(rating: Double): String = (0 until 5).joinToString("") { if (rating - it >= 0.5) "★" else "☆" }

/** "tesco.com" from "https://www.tesco.com/store-locator/...?utm_source=google": the site's name, no tracking. */
fun siteName(url: String): String {
    val host = url.trim().substringAfter("://").substringBefore("/").substringBefore("?").substringBefore("#").substringAfter("@").substringBefore(":")
    return host.lowercase().removePrefix("www.").ifEmpty { url }
}

/** "Edited 3 months ago": the "Edited" goes round the translated time, never inside it. */
fun reviewWhen(s: String): String =
    if (s.startsWith("Edited ")) tr("Edited %s", tr(s.removePrefix("Edited "))) else tr(s)
