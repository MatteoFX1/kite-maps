@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*

/**
 * The map page: the "Where to?" bar on top, the Map, Saved and Settings tabs at the bottom, and the
 * results or place sheet. (The bottom island that held all of this in 0.8.4 went back to this
 * layout: Matteo, 2026-12-09. The rest of that look stays.)
 */
@Composable
fun BrowseOverlay(model: AppModel) {
    val dark = LocalDark.current
    val ctx = Phone
    val s = AppSettings
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val hasSheet = model.selected != null || model.results.isNotEmpty()
    val idle = !hasSheet && !focused
    // Tell the model while the search box is open, so the driving view waits; and open it when asked
    // (the driving view's search button).
    LaunchedEffect(focused) { model.searchFocused = focused; if (focused) model.searchFocusedAt = nowMillis() }
    LaunchedEffect(model.openSearch) { if (model.openSearch) { focused = true; model.openSearch = false } }
    LaunchedEffect(model.closeSearch) { if (model.closeSearch) { focus.clearFocus(); focused = false; model.closeSearch = false } }
    DisposableEffect(Unit) { onDispose { model.searchFocused = false } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = maxHeight
        val statusTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
        // Room kept above the full-height sheet: the status bar and the search bar.
        val sheetClearance = maxOf(full * 0.06f, statusTop + 72.dp)
        val sheetH = if (!hasSheet) 0.dp else when (model.detent) {
            SheetDetent.PEEK -> 230.dp
            SheetDetent.HALF -> full * 0.46f
            // Full height stops under the search bar, so the bar never covers the place's name.
            SheetDetent.FULL -> full - sheetClearance
        }
        val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
        // Turned sideways: the search and its cards keep to the left, so the map buttons can sit at
        // the top right and the locate button still fits above the tab bar.
        val wide = maxWidth > maxHeight && maxHeight < 560.dp
        val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

        // Map buttons: layers, parking and the 3D/2D/north-up button on the right, under the top cards.
        Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(sides).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = if (wide) 12.dp else if (idle) (if (model.resumeOffer != null) 266.dp else 166.dp) else 76.dp)) {
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MapFab(Icons.Outlined.Layers, label = "Map layers") { model.showLayers = true }
                    if (s.parkingButton || s.parking != null) {
                        MapFab(Icons.Filled.LocalParking, tint = if (s.parking != null) Vela.routeBlue else null,
                            label = if (s.parking != null) "Where I parked" else "Save where I parked") {
                            val p = s.parking
                            if (p != null) model.select(p) else model.saveParking()
                        }
                    }
                    // 3D, 2D or north up, always there. On north up with the map turned by hand,
                    // the needle shows which way north is and a tap faces north again.
                    MapLookButton(model.browseLook, model.mapHeading, 48.dp) { model.cycleBrowseLook() }
                }
            }
            Spacer(Modifier.weight(1f))
            if (sheetH < full * 0.6f) {
                Row(Modifier.fillMaxWidth().padding(bottom = if (hasSheet) (sheetH - navBottom).coerceAtLeast(0.dp) + 14.dp else navBottom + 80.dp),
                    verticalAlignment = Alignment.Bottom) {
                    if (idle) WazeMapChips(model)
                    Spacer(Modifier.weight(1f))
                    LocateButton(model)
                }
            }
        }

        // The island grows into the card (and back), so the card fades in on top of it; with the
        // search open there's no island, and the card comes up from the bottom as before.
        AnimatedVisibility(hasSheet, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(160)) + slideInVertically(tween(320)) { it / 5 }, exit = fadeOut(tween(140)) + slideOutVertically(tween(220)) { it / 3 }) {
            val place = model.selected
            if (place != null) {
                key(place.id) {
                    BottomSheet(model.detent, { model.detent = it }, full, 230.dp, topClearance = sheetClearance, showing = hasSheet,
                        header = { PlaceHeader(model, place) }, content = { PlaceBody(model, place) })
                }
            } else {
                BottomSheet(model.detent, { model.detent = it }, full, 230.dp, topClearance = sheetClearance, showing = hasSheet,
                    header = { ResultsHeader(model) }, content = { ResultsList(model) })
            }
        }

        AnimatedVisibility(idle, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(220)), exit = fadeOut(tween(120))) {
            KiteDock(model, showing = idle)
        }

        Column((if (wide) Modifier.width(minOf(460.dp, maxWidth * 0.6f)) else Modifier.fillMaxWidth()).statusBarsPadding().windowInsetsPadding(sides)
            .padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SearchBar(model, focused, { focused = it }, unfocus = { focus.clearFocus(); focused = false })
            if (focused) SuggestionsPanel(model) { focus.clearFocus(); focused = false }
            // Leaving the search box ends Smart mode; the next tap on the bar is an ordinary search.
            LaunchedEffect(focused) { if (!focused) model.smartMode = false }
            val n = model.notice
            if (n != null && !focused) NoticeBanner(n) { model.notice = null }
            // Moved the map away from the results: one tap searches where you're looking now.
            AnimatedVisibility(model.searchHere && !focused && model.selected == null && model.results.isNotEmpty() && !model.searching,
                Modifier.align(Alignment.CenterHorizontally), enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut()) {
                SearchHereButton { model.searchThisArea() }
            }
            // Messages don't stay forever: a "saved" note goes after a few seconds, others a bit
            // later, and "No internet" as soon as the phone is back online.
            if (n != null) LaunchedEffect(n, Connectivity.online) {
                if (n.startsWith("No internet") && Connectivity.online) { model.notice = null; return@LaunchedEffect }
                kotlinx.coroutines.delay(if (n.startsWith("Saved") || n.startsWith("Parking spot saved")) 5_000 else 10_000)
                if (model.notice == n && !n.startsWith("No internet")) model.notice = null
            }
            // Offline after a search: the one "No internet" message above is enough, not a second card.
            if (!focused) StatusCards(offlineShown = n != null && n.startsWith("No internet"))
            // Kite closed in the middle of a drive: one big button to carry on.
            val trip = model.resumeOffer
            if (idle && trip != null) ResumeCard(trip, onGo = { model.resumeTrip() }, onClose = { model.dismissResume() })
        }
    }
    // The back button closes things one at a time, like the iPhone's back arrows.
    // Screenshot run only: the search box open, to check nothing sits on its panel.
    if (DemoScript.step == "searchfocus" || DemoScript.step == "huntrecents" || DemoScript.step == "smartask" || DemoScript.step == "smartbutton") LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8000); if (DemoScript.step == "smartbutton") model.smartMode = true; focused = true
    }
    androidx.compose.ui.backhandler.BackHandler(enabled = focused || hasSheet) {
        if (focused) {
            focus.clearFocus(); focused = false
            // Backed out before searching: nothing is shown, so the words go too.
            if (model.results.isEmpty() && model.selected == null && !model.searching) model.query = ""
        } else if (model.selected != null && model.results.isNotEmpty()) model.closePlace()   // a place opened from a list: back to the list
        else model.clearSearch()
    }
}

/** "Search this area", under the search bar once the map has moved away from the results. */
@Composable
private fun SearchHereButton(onClick: () -> Unit) {
    val dark = LocalDark.current
    Row(Modifier.height(46.dp).glass(CircleShape).tap(onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Refresh, null, tint = Vela.accentText(dark), modifier = Modifier.size(20.dp))
        Text("Search this area", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
    }
}

/** "Centre on me", with sharing and parking on a long press. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocateButton(model: AppModel) {
    val dark = LocalDark.current
    val ctx = Phone
    var menu by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.size(52.dp).glass(CircleShape).combinedClickable(onClick = { model.centerOnUser() }, onLongClick = { menu = true }),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MyLocation, "Centre on me", tint = Vela.accentText(dark), modifier = Modifier.size(24.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            model.userLatLng?.let { u ->
                DropdownMenuItem(text = { Text("Share my location") }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                    onClick = { menu = false; ctx.share("https://maps.google.com/?q=${u.lat.plain()},${u.lng.plain()}") })
                DropdownMenuItem(text = { Text("Copy my coordinates") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                    onClick = { menu = false; ctx.copy(fmt("%.6f, %.6f", u.lat, u.lng)) })
            }
            DropdownMenuItem(text = { Text("I parked here") }, leadingIcon = { Icon(Icons.Filled.LocalParking, null) },
                onClick = { menu = false; model.saveParking() })
        }
    }
}

/** "Where to?": the one way into search, big enough to hit from a phone holder. */
@Composable
fun SearchBar(model: AppModel, focused: Boolean, onFocus: (Boolean) -> Unit, unfocus: () -> Unit) {
    val dark = LocalDark.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(focused) { if (focused) runCatching { requester.requestFocus() } }
    var listening by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { Dictation.stop(); model.dictating = false } }
    LaunchedEffect(listening) { model.dictating = listening }
    // With very big text, the bar's words stop growing at 1.2x so "Where to?" still fits beside the buttons.
    val scale = LocalDensity.current.fontScale
    val barText = 19.sp * (minOf(scale, 1.2f) / scale)
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(54.dp).glass(CircleShape).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (focused || model.results.isNotEmpty() || model.selected != null) {
            Box(Modifier.size(44.dp).clip(CircleShape).tap { if (focused) unfocus() else model.clearSearch() }, contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = primaryText, modifier = Modifier.size(26.dp))
            }
        } else {
            Icon(Icons.Filled.Search, null, tint = Vela.muted(dark), modifier = Modifier.padding(start = 8.dp).size(24.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (model.query.isEmpty()) Text(when {
                listening -> "Listening\u2026"
                model.smartMode -> "Ask in your words\u2026"
                else -> "Where to?"
            }, fontSize = barText, fontWeight = FontWeight.Medium, color = if (model.smartMode) Vela.accentText(dark) else Vela.muted(dark),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(model.query, { q -> model.query = q; if (focused) model.typed(q) },
                Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { if (it.isFocused != focused) onFocus(it.isFocused) }
                    .semantics { contentDescription = app.kite.core.tr("Search for a place") },
                singleLine = true,
                textStyle = TextStyle(fontSize = barText, fontWeight = FontWeight.Medium, color = primaryText, fontFamily = Rounded),
                cursorBrush = SolidColor(Vela.accent(dark)),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    val q = model.query
                    unfocus()
                    if (model.smartMode && q.isNotBlank()) model.smartSearch(q) else model.search()
                }))
        }
        when {
            model.searching -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 3.dp, color = Vela.accent(dark))
            model.query.isNotEmpty() || model.results.isNotEmpty() || model.selected != null ->
                Box(Modifier.size(48.dp).clip(CircleShape).tap { model.clearSearch(); unfocus() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Clear search", tint = primaryText, modifier = Modifier.size(22.dp))
                }
            // Smart mode: the words get the room, so the microphone steps aside.
            model.smartMode -> {}
            else -> Box(Modifier.size(48.dp).clip(CircleShape).tap {
                unfocus()
                // Phones without Google (like GrapheneOS) may have no speech service at all: say so plainly.
                if (listening) { Dictation.stop(); listening = false }
                else if (!Dictation.available()) {
                    model.notice = if (isIos) "Voice search isn't available right now. Type where you're going instead."
                        else "Voice search needs a speech app on this phone. Type where you're going instead."
                } else {
                    listening = true
                    Dictation.listen { text ->
                        listening = false
                        if (!text.isNullOrBlank()) { model.query = text; model.search(text) }
                    }
                }
            }, contentAlignment = Alignment.Center) {
                Icon(if (listening) Icons.Filled.Stop else Icons.Filled.Mic, if (listening) "Stop listening" else "Search by voice",
                    tint = if (listening) Vela.accent(dark) else primaryText, modifier = Modifier.size(24.dp))
            }
        }
        // Smart search's own button, so it's easy to find (like Google Maps' Ask). Hidden while a search is showing.
        val bare = model.results.isEmpty() && model.selected == null && !model.searching
        if (AppSettings.smartFind && bare && (model.query.isEmpty() || model.smartMode)) SmartPill(model.smartMode) {
            when {
                !model.smartMode -> { model.smartMode = true; onFocus(true) }
                model.query.isNotBlank() -> { val q = model.query; unfocus(); model.smartSearch(q) }
                else -> { model.smartMode = false }
            }
        }
    }
}

/** The Smart button: a soft teal pill with a sparkle. Brighter while Smart mode is on. */
@Composable
fun SmartPill(on: Boolean, tap: () -> Unit) {
    val dark = LocalDark.current
    val bg = if (on) Vela.accent(dark) else Vela.tonal(dark)
    val fg = if (on) Vela.onAccent(dark) else Vela.accentText(dark)
    val bigText = LocalDensity.current.fontScale > 1.15f
    Row(Modifier.height(44.dp).clip(CircleShape).background(bg).tap(tap).padding(start = 12.dp, end = if (bigText) 12.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // With big text just the sparkle, so the search bar keeps room for "Where to?".
        val big = LocalDensity.current.fontScale > 1.15f
        Icon(Icons.Filled.AutoAwesome, if (big) "Smart search" else null, tint = fg, modifier = Modifier.size(20.dp))
        if (!big) Text("Smart", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = fg, maxLines = 1)
    }
}

/** Wishes the Smart panel offers to tap; each one works with the phone's own word rules too. */
private val smartExamples = listOf("good pub with food open now", "quiet cafe with parking", "petrol station open now", "best rated curry near me")

@Composable
fun SuggestionsPanel(model: AppModel, done: () -> Unit) {
    val s = AppSettings
    // Only checks whether the clipboard looks like a link (its type), without reading it.
    val copiedLink = remember { Phone.hasCopiedText() }
    Column(Modifier.padding(horizontal = 12.dp).heightIn(max = 460.dp).glass(RoundedCornerShape(20.dp))
        .verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        val sug = model.suggestions
        // Smart mode with nothing typed yet: a few wishes to tap, to show what it understands.
        if (model.smartMode && model.query.isBlank()) {
            Text("Try something like", fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = secondaryText, modifier = Modifier.padding(start = 18.dp, top = 6.dp, bottom = 4.dp))
            FlowRow(Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (wish in smartExamples) Text(wish, fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = primaryText,
                    modifier = Modifier.clip(CircleShape).background(Vela.tonal(LocalDark.current)).tap { model.query = wish; done(); model.smartSearch(wish) }
                        .padding(horizontal = 14.dp, vertical = 10.dp))
            }
            return@Column
        }
        // A wish in your own words: Smart search answers it (Settings, Smart search).
        if (s.smartFind && (Wish.looksLikeWish(model.query) || (model.smartMode && model.query.isNotBlank()))) {
            val wish = model.query.trim()
            IconRow(Icons.Filled.AutoAwesome, app.kite.core.tr("Ask: %s", wish), "Smart search", height = 56.dp) { done(); model.smartSearch(wish) }
            HorizontalDivider(Modifier.padding(horizontal = 18.dp))
        }
        if (model.query.isNotEmpty() && !(sug.places.isEmpty() && sug.queries.isEmpty())) {
            sug.places.take(6).forEach { p ->
                IconRow(Icons.Filled.Place, p.name, p.address, p.distanceMeters?.let { Fmt.distance(it) }, height = 54.dp, name = true) { done(); model.openSuggestion(p) }
            }
            sug.queries.take(5).forEach { q -> IconRow(Icons.Filled.Search, q, name = true) { done(); model.search(q) } }
        } else {
            if (copiedLink) {
                Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(Icons.Filled.Link, null, tint = secondaryText, modifier = Modifier.size(22.dp))
                    Text("Open a copied map link", color = primaryText, modifier = Modifier.weight(1f))
                    Text("Paste", color = Vela.onAccent(LocalDark.current), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(CircleShape).background(Vela.accent(LocalDark.current)).tap {
                            val text = Phone.paste()
                            if (!text.isNullOrBlank()) { done(); model.openLink(text) }
                        }.padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
            Shortcuts(model, done)
            if (s.recentPlaces.isNotEmpty() || s.recents.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 4.dp)) {
                    Text("Recent", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText, modifier = Modifier.weight(1f))
                    Text("Clear", fontSize = KType.subheadline, color = Vela.accentText(LocalDark.current), modifier = Modifier.tap { s.recents = emptyList(); s.recentPlaces = emptyList() })
                }
                val shown = s.recentPlaces.take(5)
                shown.forEach { p ->
                    var menu by remember(p.id) { mutableStateOf(false) }
                    Box {
                        IconRow(Icons.Filled.Schedule, p.name, p.address ?: p.category,
                            model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) }, name = true,
                            onLongClick = { menu = true }) { done(); model.openSuggestion(p) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Remove from recents") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                onClick = { menu = false; s.recentPlaces = s.recentPlaces.filter { it.id != p.id } })
                        }
                    }
                }
                s.recents.filter { q -> shown.none { it.name == q } }.take(6).forEach { q ->
                    var menu by remember(q) { mutableStateOf(false) }
                    Box {
                        // A category tap is kept by its (English) label: shown translated, searched as the category.
                        val cat = (Category.all + Category.british + Category.american).firstOrNull { it.label == q }
                        IconRow(Icons.Filled.Search, q, name = cat == null, onLongClick = { menu = true }) {
                            done()
                            when {
                                cat != null -> model.search(cat.query, title = cat.label)
                                q in s.smartRecents -> model.smartSearch(q)
                                else -> model.search(q)
                            }
                        }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Remove from recents") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                onClick = { menu = false; s.recents = s.recents.filter { it != q } })
                        }
                    }
                }
            }
            // Recents first, like every maps app: most searches are for somewhere you've been.
            Text("Nearby", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText,
                modifier = Modifier.padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 4.dp))
            Category.all.forEach { c -> IconRow(c.icon, c.label) { done(); model.search(c.query, title = c.label) } }
        }
    }
}
