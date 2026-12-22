@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import kotlinx.coroutines.IO

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun hex(v: Long) = Color(0xFF000000 or v)

/** The Saved page of the dock: Home and Work as big tiles, then every saved place with its own Go. */
@Composable
fun SavedPage(model: AppModel) {
    val dark = LocalDark.current
    val s = AppSettings
    var renaming by remember { mutableStateOf<Place?>(null) }
    // The cursor starts at the end of the name, ready to type (Android put it at the start).
    var newName by remember { mutableStateOf(TextFieldValue("")) }
    // Just removed: "Removed · Undo" for a few seconds, then it's gone for good.
    var undo by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    LaunchedEffect(undo) { if (undo != null) { delay(5_000); undo = null } }
    fun go(p: Place) { model.tab = AppTab.MAP; model.openDirections(p) }
    fun show(p: Place) { model.tab = AppTab.MAP; model.openSaved(p) }
    fun distance(p: Place) = model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) }

    if (model.showDrives) { DrivesPage(model); return }
    Box(Modifier.fillMaxSize().background(Vela.ground(dark))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 140.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Saved", fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, modifier = Modifier.padding(horizontal = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MineTile(model, Icons.Filled.Home, Vela.routeBlue, "Home", s.home, PickKind.HOME, ::go, ::distance) {
                    val was = s.home ?: return@MineTile
                    model.setHome(null); undo = "Home removed" to { model.setHome(was); model.notice = null }
                }
                MineTile(model, Icons.Filled.Work, hex(0x8B5CF6), "Work", s.work, PickKind.WORK, ::go, ::distance) {
                    val was = s.work ?: return@MineTile
                    model.setWork(null); undo = "Work removed" to { model.setWork(was); model.notice = null }
                }
            }
            s.parking?.let { car ->
                Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Vela.surface(dark))) {
                    SavedRow(car, Icons.Filled.LocalParking, Vela.routeBlue, distance(car), null, ::show, ::go)
                }
            }
            // My drives: only once there is one, so a new Kite's Saved page stays as clean as before.
            val drives = DriveLog.all
            if (drives.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Vela.surface(dark)).tap { model.showDrives = true }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(46.dp).clip(CircleShape).background(Vela.tonal(dark)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.History, null, tint = Vela.onTonal(dark), modifier = Modifier.size(24.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("My drives", fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
                        Text("${drives.size} ${if (drives.size == 1) "trip" else "trips"}, ${Fmt.distance(drives.sumOf { it.meters })} in all", fontSize = KType.subheadline, color = Vela.muted(dark))
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Vela.muted(dark))
                }
            }
            if (s.saved.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.BookmarkBorder, null, tint = Vela.muted(dark), modifier = Modifier.size(44.dp))
                    Text("No saved places yet", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    Text("Open any place and tap Save to keep it here.", fontSize = KType.body, color = Vela.muted(dark), textAlign = TextAlign.Center)
                }
            } else {
                Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Vela.surface(dark))) {
                    s.saved.forEachIndexed { i, p ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 78.dp))
                        SavedRow(p, Icons.Filled.Bookmark, hex(0xF59E0B), distance(p), { action ->
                            if (action == 0) { newName = TextFieldValue(p.name, TextRange(p.name.length)); renaming = p } else {
                                s.saved = s.saved.filter { it.id != p.id }
                                // Back where it was in the list.
                                undo = "Removed" to { if (s.saved.none { it.id == p.id }) s.saved = s.saved.toMutableList().apply { add(minOf(i, size), p) } }
                            }
                        }, ::show, ::go)
                    }
                }
                Text("Hold a place to rename or remove it.", fontSize = KType.subheadline, color = Vela.muted(dark), modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        undo?.let { (text, restore) ->
            Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp).padding(horizontal = 16.dp)
                .clip(CircleShape).background(if (dark) Color(0xFFE2E8F0) else Color(0xFF1E293B)).padding(start = 20.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (dark) Color(0xFF0F172A) else Color.White)
                TextButton({ restore(); undo = null }) {
                    Text("Undo", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = if (dark) Vela.teal else Vela.tealLight)
                }
            }
        }
        PageBottomFade(Modifier.align(Alignment.BottomCenter))
        KiteDock(model, Modifier.align(Alignment.BottomCenter))
    }
    renaming?.let { p ->
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Rename") },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton({ s.renameSaved(p.id, newName.text); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } })
    }
    BackHandler { model.tab = AppTab.MAP }
}

/** Saved › My drives: every finished trip, newest first. Tap one for its figures; all of it stays on the phone. */
@Composable
private fun DrivesPage(model: AppModel) {
    val dark = LocalDark.current
    val drives = DriveLog.all
    var open by remember { mutableStateOf<Drive?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Vela.ground(dark))) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(56.dp)) {
                Row(Modifier.align(Alignment.CenterStart).padding(start = 4.dp).clip(RoundedCornerShape(8.dp)).tap { model.showDrives = false }
                    .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Vela.accentText(dark))
                    val short = app.kite.core.tr("Saved").length <= 8 && LocalDensity.current.fontScale <= 1.15f
                    if (short) Text("Saved", fontSize = KType.body, color = Vela.accentText(dark), modifier = Modifier.padding(start = 4.dp))
                }
                Text("My drives", fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp))
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (drives.isEmpty()) item {
                    Text(if (AppSettings.driveLog) "No drives yet. Each trip you finish with Kite shows here." else "Kite isn't keeping your drives.",
                        fontSize = KType.body, color = Vela.muted(dark), modifier = Modifier.padding(vertical = 30.dp, horizontal = 4.dp))
                }
                items(drives, key = { it.startMillis }) { d ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Vela.surface(dark)).tap { open = if (open == d) null else d }.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // At big text sizes the time and miles go under the date, so the place's name keeps the width.
                        val stacked = LocalDensity.current.fontScale > 1.15f
                        val length = "${tr(Fmt.duration(d.seconds.toDouble()))} · ${Fmt.distance(d.meters)}"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(d.to.ifBlank { "Drive" }, fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText, maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
                                Text(LocalFormat.dateTime(d.startMillis) + (if (d.arrived) "" else tr(" · ended early")), name = true, fontSize = KType.subheadline, color = Vela.muted(dark))
                                if (stacked) Text(length, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText)
                            }
                            if (!stacked) Text(length, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText)
                        }
                        if (open == d) {
                            DriveSummary(d)
                            Text("Remove this drive", fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = if (dark) Vela.closedDark else Vela.closed,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).tap { DriveLog.remove(d); open = null }.padding(vertical = 6.dp))
                        }
                    }
                }
                item {
                    SettingsGroup(footer = "Your drives stay on this phone. They are only ever in a backup file you make yourself.") {
                        ToggleRow("Keep my drives", Icons.Filled.History, 0x0F766E, AppSettings.driveLog) { AppSettings.driveLog = it }
                        if (drives.isNotEmpty()) {
                            HorizontalDivider(Modifier.padding(start = 55.dp))
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { confirmClear = true }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                SettingLabel("Remove all drives", Icons.Filled.Delete, 0xDC2626)
                            }
                        }
                    }
                }
            }
        }
        PageBottomFade(Modifier.align(Alignment.BottomCenter))
        KiteDock(model, Modifier.align(Alignment.BottomCenter))
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Remove all drives?") },
        text = { Text("This can't be undone.") },
        confirmButton = { TextButton({ DriveLog.clear(); confirmClear = false }) { Text("Remove all") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } })
    BackHandler { model.showDrives = false }
}

@Composable
private fun RowScope.MineTile(model: AppModel, icon: ImageVector, color: Color, title: String, place: Place?, kind: PickKind,
                              go: (Place) -> Unit, distance: (Place) -> String?, remove: () -> Unit) {
    val dark = LocalDark.current
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 118.dp).clip(RoundedCornerShape(24.dp)).background(Vela.surface(dark))
            .combinedClickable(onClick = { if (place != null) go(place) else model.picking = kind }, onLongClick = { if (place != null) menu = true })
            .padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (place == null) Color.Gray else color), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(8.dp))
            val dist = place?.let(distance) ?: (if (place == null) "Set" else "")
            // With big text the distance goes under the name, so "Home" never breaks into "Hom / e".
            if (LocalDensity.current.fontScale > 1.15f) {
                Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                if (dist.isNotEmpty()) Text(dist, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark))
            } else Row(verticalAlignment = Alignment.Bottom) {
                Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = primaryText, modifier = Modifier.weight(1f))
                Text(dist, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Vela.muted(dark))
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Change ${title.lowercase()}") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { menu = false; model.picking = kind })
            // Remove straight from the hold menu, like a saved place.
            DropdownMenuItem(text = { Text("Remove ${title.lowercase()}") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = { menu = false; remove() })
        }
    }
}

/** [edit]: 0 rename, 1 remove; null when the row can't be changed. */
@Composable
private fun SavedRow(p: Place, icon: ImageVector, color: Color, distance: String?, edit: ((Int) -> Unit)?, show: (Place) -> Unit, go: (Place) -> Unit) {
    val dark = LocalDark.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(start = 14.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.weight(1f).combinedClickable(onClick = { show(p) }, onLongClick = { if (edit != null) menu = true }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(p.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis, name = true)
                    (distance ?: p.address ?: p.category)?.let { Text(it, fontSize = 16.sp, color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            Box(Modifier.size(60.dp).clip(CircleShape).background(Vela.accent(dark)).tap { go(p) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Navigation, "Go to ${p.name}", tint = Vela.onAccent(dark), modifier = Modifier.size(28.dp))
            }
        }
        if (edit != null) DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; edit(0) })
            DropdownMenuItem(text = { Text("Remove") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; edit(1) })
        }
    }
}

// Settings

private enum class SettingsScreen(val title: String) {
    MENU("Settings"), DRIVING("Driving"), CAMERAS("Cameras"), WAZE("Road alerts"), LIVECAMS("Live cameras"), MAP("Map"),
    PLACES("Home and work"), OFFLINE("Offline maps"), SMART("Smart search"), BACKUP("Backup and import"), PRIVACY("Privacy"), ABOUT("About"), DIAGNOSTICS("Diagnostics"), CREDITS("Credits and licences"), VOICE("Voice");

    /** Where the back button goes. */
    val parent: SettingsScreen get() = when (this) { DIAGNOSTICS, CREDITS -> ABOUT; VOICE -> DRIVING; else -> MENU }
}

/** The Settings page of the dock: a short menu like Waze's, each row opening a page with its switches. */
@Composable
fun SettingsPage(model: AppModel) {
    val dark = LocalDark.current
    var screen by rememberSaveable { mutableStateOf(when (DemoScript.step) {
        "wazesettings" -> SettingsScreen.WAZE
        "diagnostics" -> SettingsScreen.DIAGNOSTICS
        "mapsettings" -> SettingsScreen.MAP
        "offlinesettings", "offlinedl", "offlinerm" -> SettingsScreen.OFFLINE
        "smartsettings" -> SettingsScreen.SMART
        "backupsettings" -> SettingsScreen.BACKUP
        "credits" -> SettingsScreen.CREDITS
        "voicesettings" -> SettingsScreen.VOICE
        "drivingsettings" -> SettingsScreen.DRIVING
        else -> SettingsScreen.MENU
    }) }
    var homeSeen by remember { mutableStateOf(model.settingsHome) }
    if (model.settingsHome != homeSeen) { homeSeen = model.settingsHome; screen = SettingsScreen.MENU }
    // Opened straight onto one page (coming back from choosing an offline area on the map).
    LaunchedEffect(model.settingsOpen) {
        when (model.settingsOpen) { "offline" -> screen = SettingsScreen.OFFLINE; "smart" -> screen = SettingsScreen.SMART }
        model.settingsOpen = null
    }
    Box(Modifier.fillMaxSize().background(Vela.ground(dark))) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (screen == SettingsScreen.MENU) {
                Text("Settings", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp))
            } else {
                // With big text the back label is just the arrow, and the title shrinks to fit between,
                // so "Settings" never runs into a long title like "Backup and import".
                // A long word for the page behind ("Einstellungen") also leaves just the arrow.
                // So does a long pair ("À propos" behind "Crédits et licences"), so the two never touch.
                val back = app.kite.core.tr(screen.parent.title)
                val bigText = LocalDensity.current.fontScale > 1.15f || back.length > 8 || back.length + app.kite.core.tr(screen.title).length > 26
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Row(Modifier.align(Alignment.CenterStart).padding(start = 4.dp).clip(RoundedCornerShape(8.dp)).tap { screen = screen.parent }
                        .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to ${screen.parent.title}", tint = Vela.accentText(dark), modifier = Modifier.size(28.dp))
                        if (!bigText) Text(screen.parent.title, fontSize = KType.body, color = Vela.accentText(dark), maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                    }
                    Text(screen.title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, fitLine = true,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = if (bigText) 56.dp else 108.dp))
                }
            }
            AnimatedContent(screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "settings") { sc ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()
                    // Room for the floating tab bar, which grows with the text size: the last row (Which voice) sat under it on a small phone.
                    .padding(bottom = 140.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (sc) {
                        SettingsScreen.MENU -> SettingsMenu { screen = it }
                        SettingsScreen.DRIVING -> DrivingSettings { screen = SettingsScreen.VOICE }
                        SettingsScreen.CAMERAS -> CameraSettings()
                        SettingsScreen.WAZE -> WazeSettings()
                        SettingsScreen.LIVECAMS -> LiveCamSettings()
                        SettingsScreen.MAP -> MapSettings()
                        SettingsScreen.PLACES -> PlacesSettings(model)
                        SettingsScreen.OFFLINE -> OfflineSettings(model)
                        SettingsScreen.SMART -> SmartSettings(model)
                        SettingsScreen.BACKUP -> BackupSettings(model)
                        SettingsScreen.PRIVACY -> PrivacySettings()
                        SettingsScreen.ABOUT -> AboutSettings({ screen = SettingsScreen.DIAGNOSTICS }, { screen = SettingsScreen.CREDITS })
                        SettingsScreen.CREDITS -> CreditsSettings()
                        SettingsScreen.DIAGNOSTICS -> DiagnosticsSettings(model)
                        SettingsScreen.VOICE -> VoiceSettings()
                    }
                }
            }
        }
        PageBottomFade(Modifier.align(Alignment.BottomCenter))
        KiteDock(model, Modifier.align(Alignment.BottomCenter))
    }
    BackHandler { if (screen != SettingsScreen.MENU) screen = screen.parent else { model.reloadRoutes(); model.tab = AppTab.MAP } }
}

/** A rounded group of rows, like the iPhone's Settings. */
@Composable
fun SettingsGroup(header: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val dark = LocalDark.current
    Column(Modifier.padding(top = 10.dp)) {
        if (header != null) Text(app.kite.core.tr(header).uppercase(), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = secondaryText,
            modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Vela.surface(dark))) { content() }
        if (footer != null) Text(footer, fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
    }
}

/** A settings row's name with a small coloured icon in front. */
@Composable
fun SettingLabel(title: String, icon: ImageVector?, color: Long, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Box(Modifier.size(29.dp).clip(RoundedCornerShape(7.dp)).background(hex(color)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Text(title, fontSize = KType.body, color = primaryText, fitWords = true)
    }
}

@Composable
fun ToggleRow(title: String, icon: ImageVector?, color: Long, on: Boolean, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null, set: (Boolean) -> Unit) {
    val dark = LocalDark.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { if (enabled) set(!on) }.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { leading(); Spacer(Modifier.width(10.dp)); Text(title, fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f)) }
        else SettingLabel(title, icon, color, Modifier.weight(1f))
        Switch(on, { if (enabled) set(it) }, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Vela.accent(dark), checkedThumbColor = Color.White))
    }
}

@Composable
fun <T> PickRow(title: String, icon: ImageVector?, color: Long, value: T, options: List<T>, label: (T) -> String, set: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // The menu hangs off the value on the right, where the finger is, not the far left.
    val picker: @Composable (Modifier) -> Unit = { m ->
        Box(m) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label(value), fontSize = KType.body, color = secondaryText, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.End)
                Icon(Icons.Filled.UnfoldMore, null, tint = secondaryText, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(open, { open = false }) {
                options.forEach { o ->
                    DropdownMenuItem(text = { Text(label(o)) }, trailingIcon = { if (o == value) Icon(Icons.Filled.Check, null) }, onClick = { set(o); open = false })
                }
            }
        }
    }
    // With big text the name and the value don't both fit on one line (it broke "Distance units"
    // letter by letter), so the value goes on its own line under the name.
    if (LocalDensity.current.fontScale > 1.15f) {
        Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { open = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SettingLabel(title, icon, color)
            picker(Modifier.padding(start = if (icon != null) 41.dp else 0.dp))
        }
    } else {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { open = true }.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // The name keeps at least half the row; a long value ("Millas y yardas (Reino Unido)") wraps instead.
            SettingLabel(title, icon, color, Modifier.weight(1f))
            picker(Modifier.weight(1f, fill = false).padding(start = 8.dp))
        }
    }
}

@Composable
private fun RowDivider() = HorizontalDivider(Modifier.padding(start = 55.dp))

@Composable
private fun SettingsMenu(open: (SettingsScreen) -> Unit) {
    val s = AppSettings
    @Composable
    fun item(sc: SettingsScreen, detail: String?, value: String?, icon: ImageVector, color: Long, last: Boolean = false) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).tap { open(sc) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(hex(color)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(sc.title, fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
                if (detail != null) Text(detail, fontSize = KType.subheadline, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) Text(value, fontSize = KType.subheadline, color = secondaryText)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 64.dp))
    }
    // Things for the drive first, the app's own bits after.
    SettingsGroup("While driving") {
        item(SettingsScreen.DRIVING, "Routes, tolls, clean air", null, Icons.Filled.DirectionsCar, 0x0F766E)
        item(SettingsScreen.CAMERAS, "Warnings and map", null, Icons.Filled.PhotoCamera, 0xDC2626)
        item(SettingsScreen.WAZE, if (WazeAlert.Kind.POLICE in Waze.shares) "Police, crashes" else "Closures, aircraft",
            if (s.wazeOn) "On" else "Off", Icons.Filled.Warning, 0x7C3AED)
        item(SettingsScreen.LIVECAMS, "Road photos", if (s.liveCams) "On" else "Off", Icons.Filled.Videocam, 0x0284C7, last = true)
    }
    SettingsGroup("The app") {
        item(SettingsScreen.MAP, "Theme, units, zoom", null, Icons.Filled.Map, 0x334155)
        item(SettingsScreen.PLACES, null, null, Icons.Filled.Home, 0x16A34A)
        item(SettingsScreen.OFFLINE, "The map with no signal", OfflineMaps.rows.size.takeIf { it > 0 }?.toString(), Icons.Filled.Download, 0x0F766E)
        item(SettingsScreen.SMART, "Ask in your own words", if (s.smartFind) "On" else "Off", Icons.Filled.AutoAwesome, 0x7C3AED)
        item(SettingsScreen.BACKUP, "Move phones, bring old places", null, Icons.Filled.SaveAlt, 0x0891B2)
        item(SettingsScreen.PRIVACY, null, if (s.noGoogle) "No Google" else null, Icons.Filled.Lock, 0x475569)
        item(SettingsScreen.ABOUT, Phone.appVersion.substringBefore(" ("), null, Icons.Filled.Info, 0x64748B, last = true)
    }
}

@Composable
private fun DrivingSettings(openVoice: () -> Unit) {
    val s = AppSettings
    SettingsGroup {
        PickRow("Default travel mode", Icons.Filled.DirectionsCar, 0x2563EB, s.defaultMode, TravelMode.entries.toList(), { it.label }) { s.defaultMode = it }
    }
    SettingsGroup("Routes") {
        ToggleRow("Avoid tolls", Icons.Filled.Toll, 0xF59E0B, s.avoidTolls) { s.avoidTolls = it }
        RowDivider()
        ToggleRow("Avoid ${Fmt.motorways}", Icons.Filled.AddRoad, 0x1D4ED8, s.avoidHighways) { s.avoidHighways = it }
        RowDivider()
        ToggleRow("Avoid ferries", Icons.Filled.DirectionsBoat, 0x0891B2, s.avoidFerries) { s.avoidFerries = it }
        RowDivider()
        ToggleRow("My car meets clean air zone rules", Icons.Filled.Eco, 0x16A34A, s.cleanCar) { s.cleanCar = it }
    }
    SettingsGroup(footer = if (isIos) "The next turn on the lock screen and in the Dynamic Island while you drive."
        else "The next turn in a notification while you drive. Turned off, Android still shows one small silent line while Kite is guiding you.") {
        ToggleRow("Notifications", Icons.Filled.Notifications, 0x7C3AED, s.notifications) { s.notifications = it }
    }
    SettingsGroup(footer = ("With Kite open and no route, the driving view comes up by itself once you're going faster than about 15 mph, " +
        "with cameras, the speed limit and the road's name. It goes back to the map after a couple of minutes parked. " +
        "Turn this off if you're often a passenger.").let { en ->
            // The other languages already say 25 km/h; English on kilometres gets it too.
            if (app.kite.core.I18n.lang == "en" && Fmt.metric) en.replace("15 mph", "25 km/h") else en }) {
        ToggleRow("Driving view when I set off", Icons.Filled.DirectionsCar, 0x0F766E, s.autoDrive) { s.autoDrive = it }
    }
    SettingsGroup("Voice") {
        ToggleRow("Voice guidance", Icons.AutoMirrored.Filled.VolumeUp, 0x0F766E, s.voice) {
            // Switched here it means everything or nothing: "Alerts only" is the drive screen's button.
            s.voice = it; s.voiceAlertsOnly = false
        }
        RowDivider()
        // Which of the phone's voices speaks (0.9.1, GitHub #103). The row shows the one picked, from
        // Settings: opening this page doesn't start the phone's speech app.
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap(openVoice).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Which voice", Icons.Filled.RecordVoiceOver, 0x0284C7, Modifier.weight(1f))
            // A picked voice that's gone from the phone (or came from another phone in a backup) is
            // spoken as Automatic, so the row says Automatic too.
            // The phone may not have said yet (Android's speech app still starting): asked again for a while.
            var there by remember(s.voiceId) { mutableStateOf(Voice.installed(s.voiceId)) }
            LaunchedEffect(s.voiceId) { var n = 0; while (there == null && s.voiceId.isNotEmpty() && n++ < 60) { delay(500); there = Voice.installed(s.voiceId) } }
            val shown = s.voiceName.takeIf { s.voiceId.isNotEmpty() && it.startsWith("${I18n.lang}|") && there != false }?.substringAfter('|')
            if (shown != null)
                Text(shown, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp).padding(start = 8.dp), name = true)
            else Text("Automatic", color = secondaryText, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
    }
}

/**
 * Settings › Driving › Voice (0.9.1, GitHub #103): which of the phone's own voices Kite speaks with.
 * Only voices for the language Kite speaks in are listed. Tapping one picks it and plays a short sample.
 */
@Composable
private fun VoiceSettings() {
    val s = AppSettings
    val dark = LocalDark.current
    var loaded by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf<List<VoiceOption>?>(null) }
    // Asked again each time Kite comes back on screen ("Get more voices", or the phone's Settings on the
    // iPhone, then back here: the new voice shows), and every few seconds while the list couldn't be had.
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(Kite.foregrounds, attempt) { Voice.voices { voices = it; loaded = true } }
    LaunchedEffect(voices, loaded) { if (loaded && voices == null) { delay(5_000); attempt++ } }
    val list = voices
    // A picked voice that's gone from the phone (or speaks another language now) counts as Automatic.
    // Nothing is ticked until the list is in, so a picked voice never shows as Automatic for a moment.
    val current = if (!loaded) null else s.voiceId.takeIf { id -> list?.any { it.id == id } == true } ?: ""
    @Composable
    fun row(id: String, name: String, detail: String?, isName: Boolean, label: String = name) {
        val on = id == current
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).tap { Voice.pick(id, label) }.semantics { selected = on }
            .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, fontSize = KType.body, color = primaryText, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, name = isName)
                if (detail != null) Text(detail, fontSize = KType.subheadline, color = secondaryText, name = true)
            }
            if (on) Icon(Icons.Filled.Check, null, tint = Vela.accentText(dark), modifier = Modifier.padding(start = 8.dp).size(24.dp))
        }
    }
    SettingsGroup(footer = "Tap a voice to hear it. Automatic picks the best-sounding voice on this phone.") {
        row("", app.kite.core.tr("Automatic"), app.kite.core.tr("The best-sounding voice"), false)
        when {
            !loaded -> { HorizontalDivider(Modifier.padding(start = 14.dp)); Text("Loading voices…", fontSize = KType.body, color = secondaryText, modifier = Modifier.padding(14.dp)) }
            list == null -> { HorizontalDivider(Modifier.padding(start = 14.dp)); Text("Couldn't load the phone's voices. Try again in a moment.", fontSize = KType.body, color = secondaryText, modifier = Modifier.padding(14.dp)) }
            list.isEmpty() -> { HorizontalDivider(Modifier.padding(start = 14.dp)); Text("No other voices on this phone for the language Kite speaks.", fontSize = KType.body, color = secondaryText, modifier = Modifier.padding(14.dp)) }
            else -> list.forEach { v ->
                HorizontalDivider(Modifier.padding(start = 14.dp))
                // "English (United Kingdom) · Premium": the country comes from the phone, already in its language.
                val q = when (v.quality) { 2 -> app.kite.core.tr("Premium"); 1 -> app.kite.core.tr("Enhanced"); else -> null }
                row(v.id, v.name, listOfNotNull(v.accent, q).joinToString(" · "), true, v.label)
            }
        }
    }
    // The iPhone has no link straight to its voice downloads, so it says where they are.
    if (isIos) Text("To download more voices, search for “Voices” in the iPhone's Settings (under General › Read & Speak, or Accessibility › Spoken Content on older iPhones), then come back here.",
        fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
    else SettingsGroup(footer = "Opens the phone's text-to-speech settings, where you can download more voices.") {
        Text("Get more voices", fontSize = KType.body, color = Vela.accentText(dark),
            modifier = Modifier.fillMaxWidth().tap { Voice.openSettings() }.padding(horizontal = 14.dp, vertical = 14.dp))
    }
}

@Composable
private fun CameraSettings() {
    val s = AppSettings
    SettingsGroup("Warnings") {
        ToggleRow("Say when a speed camera is ahead", Icons.Filled.RecordVoiceOver, 0xDC2626, s.cameraWarnings) { s.cameraWarnings = it }
        RowDivider()
        ToggleRow("Say when I'm over the speed limit", Icons.Filled.Speed, 0xEA580C, s.speedingAlert) { s.speedingAlert = it }
    }
    SettingsGroup("Show on the map and route", "Camera locations come from OpenStreetMap, and speed and red light cameras from Waze's map too. General surveillance cameras are not necessarily plate readers and are shown only on the map.") {
        ToggleRow("Speed cameras", Icons.Filled.PhotoCamera, 0xDC2626, s.speedCameras) { s.speedCameras = it }
        RowDivider()
        ToggleRow("Red light cameras", Icons.Filled.Traffic, 0xC62828, s.redLightCameras) { s.redLightCameras = it }
        RowDivider()
        ToggleRow("Surveillance cameras", Icons.Filled.Videocam, 0x16A34A, s.surveillanceCameras) { s.surveillanceCameras = it }
        RowDivider()
        ToggleRow(if (Fmt.yards) "Number plate cameras" else "License plate cameras", Icons.Filled.Pin, 0x6B7280, s.plateCameras) { s.plateCameras = it }
    }
}

/** Settings › Live cameras: the camera dots on the map, which kinds, and the row on a route. */
@Composable
private fun LiveCamSettings() {
    val s = AppSettings
    SettingsGroup(footer = "See the latest photo from traffic cameras and webcams: tap a camera on the map, or look at the ones on your route before you go. Never shown while you're driving.") {
        ToggleRow("Live cameras", Icons.Filled.Videocam, 0x0284C7, s.liveCams) { s.liveCams = it }
    }
    if (s.liveCams) {
        SettingsGroup("Show", if (WindyKey.present)
            "Road cameras: National Highways, Transport for London, Traffic Scotland, Traffic Wales and TrafficWatch NI, listed by OpenHighways, plus California (Caltrans) and New York City (NYC DOT). Webcams: Windy.com, worldwide."
        else "Road cameras: National Highways, Transport for London, Traffic Scotland, Traffic Wales and TrafficWatch NI, listed by OpenHighways, plus California (Caltrans) and New York City (NYC DOT). Scenic webcams aren't set up in this version of Kite yet.") {
            ToggleRow("Road cameras (UK and US)", Icons.Filled.DirectionsCar, 0x0284C7, s.liveRoadCams) { s.liveRoadCams = it }
            RowDivider()
            ToggleRow("Scenic webcams", Icons.Filled.Landscape, 0x7C3AED, s.liveWebcams && WindyKey.present, enabled = WindyKey.present) { s.liveWebcams = it }
            RowDivider()
            ToggleRow("Cameras on your route", Icons.Filled.Directions, 0x0F766E, s.liveCamsOnRoute) { s.liveCamsOnRoute = it }
        }
        LiveCamStore.status?.let { st ->
            SettingsGroup {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Camera list", fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f))
                    Text(st, fontSize = KType.body, color = secondaryText)
                }
            }
        }
    }
}

@Composable
private fun MapSettings() {
    val s = AppSettings
    SettingsGroup {
        PickRow("Theme", Icons.Filled.Contrast, 0x334155, s.theme, ThemeMode.entries.toList(), { it.label }) { s.theme = it }
        RowDivider()
        PickRow("Distance units", Icons.Filled.Straighten, 0x0891B2, s.units, UnitsMode.entries.toList(), { it.label }) { s.units = it }
        RowDivider()
        ToggleRow("Parking button on the map", Icons.Filled.LocalParking, 0x2563EB, s.parkingButton) { s.parkingButton = it }
    }
    SettingsGroup(header = "While driving",
        footer = "Kite still zooms in for turns and out on long roads. Closer shows the streets bigger; Wider shows more road ahead. Normal is how Kite has always been.") {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingLabel("Map zoom while driving", Icons.Filled.ZoomIn, 0x0F766E)
            Segmented(MapZoom.entries.toList(), s.mapZoom, { it.title }) { s.mapZoom = it }
        }
    }
}

/** A row of choices like the iPhone's segmented control: the picked one lifted on a white tile. */
@Composable
fun <T> Segmented(options: List<T>, value: T, label: (T) -> String, set: (T) -> Unit) {
    val dark = LocalDark.current
    Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).background(Vela.chip(dark)).padding(2.dp)) {
        options.forEach { o ->
            val on = o == value
            Box(Modifier.weight(1f).fillMaxHeight().then(if (on) Modifier.shadow(1.dp, RoundedCornerShape(8.dp)) else Modifier)
                .clip(RoundedCornerShape(8.dp)).background(if (on) Vela.surface(dark) else Color.Transparent).tap { set(o) }
                .semantics { selected = on; contentDescription = label(o) },
                contentAlignment = Alignment.Center) {
                Text(label(o), fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = primaryText)
            }
        }
    }
}

@Composable
private fun PlacesSettings(model: AppModel) {
    val s = AppSettings
    SettingsGroup {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { model.picking = PickKind.HOME }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Home", Icons.Filled.Home, 0x16A34A, Modifier.weight(1f))
            Text(s.home?.name ?: "Set", color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp), name = true)
        }
        RowDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { model.picking = PickKind.WORK }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Work", Icons.Filled.Work, 0x9333EA, Modifier.weight(1f))
            Text(s.work?.name ?: "Set", color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp), name = true)
        }
    }
}

@Composable
private fun PrivacySettings() {
    val s = AppSettings
    SettingsGroup(footer = "Off (the usual): search, place details, routes and live traffic come from Google, asked anonymously with no account. On: everything comes from free open-data services instead and nothing goes to Google, but search and routes are less complete.") {
        ToggleRow("Use Kite without Google", Icons.Filled.Lock, 0x475569, s.noGoogle) { s.noGoogle = it }
    }
}

@Composable
private fun AboutSettings(openDiagnostics: () -> Unit, openCredits: () -> Unit) {
    val dark = LocalDark.current
    @Composable
    fun next(title: String, icon: ImageVector, color: Long, go: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap(go).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel(title, icon, color, Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
    }
    SettingsGroup {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
            Text("Version", fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f))
            Text(Phone.appVersion.substringBefore(" ("), color = secondaryText)
        }
        HorizontalDivider()
        Text("Kite Maps on GitHub", fontSize = KType.body, color = Vela.accentText(dark),
            modifier = Modifier.fillMaxWidth().tap { Phone.open("https://github.com/matteofx1/kite-maps") }.padding(horizontal = 14.dp, vertical = 14.dp))
    }
    SettingsGroup(footer = "Diagnostics makes a small file to send with a bug report.") {
        next("Share diagnostics", Icons.Filled.BugReport, 0x64748B, openDiagnostics)
        RowDivider()
        next("Credits and licences", Icons.Filled.Info, 0x475569, openCredits)
    }
}

/** Settings › About › Credits and licences: who Kite's maps, data and code come from. */
@Composable
private fun CreditsSettings() {
    val dark = LocalDark.current
    @Composable
    fun link(text: String, url: String) {
        Text(text, fontSize = KType.body, color = Vela.accentText(dark), modifier = Modifier.fillMaxWidth().tap { Phone.open(url) }.padding(horizontal = 14.dp, vertical = 14.dp))
    }
    SettingsGroup(footer = "Free software under the GPL-3.0. Copies must stay open source and keep this notice.") {
        link("Kite Maps \u00A9 2026 MatteoFX1, GPL-3.0", "https://github.com/MatteoFX1/kite-maps")
    }
    SettingsGroup("Maps and data") {
        Text("Map \u00A9 OpenFreeMap, OpenMapTiles, OpenStreetMap contributors. Routing \u00A9 FOSSGIS OSRM. Imagery \u00A9 Esri.",
            fontSize = KType.subheadline, color = primaryText, modifier = Modifier.padding(14.dp))
        HorizontalDivider()
        link("UK road camera list from OpenHighways (MIT)", "https://github.com/JamesDillonDev/openhighways")
        HorizontalDivider()
        link("Webcams provided by Windy.com", "https://www.windy.com/webcams")
        HorizontalDivider()
        link("Spain's fixed cameras from the DGT (CC BY 4.0)", "https://nap.dgt.es")
        HorizontalDivider()
        link("US traffic cameras from Caltrans and NYC DOT", "https://cwwp2.dot.ca.gov")
        HorizontalDivider()
        link("Country borders from Natural Earth (public domain)", "https://www.naturalearthdata.com")
    }
    SettingsGroup("Code", footer = "Kite is free software under the GPL-3.0.") {
        link("Live Waze reports the way SABRE Plus gets them (MIT)", "https://github.com/nicglazkov/highway-radar-sabre-plus")
        HorizontalDivider()
        link("Ideas from Ausbloke's Kite fork", "https://github.com/NotDiscordOfficial/kite-maps")
        HorizontalDivider()
        link("Google search and route reading built on Vela Maps (GPL-3.0)", "https://github.com/PimpinPumpkin/Vela")
        if (!isIos) {
            // Android's review translator: built in (slimt, CLD2) and downloaded on first use (Mozilla's models).
            HorizontalDivider()
            link("Review translation: Firefox's models from Mozilla (MPL-2.0), run by slimt (GPL-2.0+) with CLD2 (Apache-2.0)", "https://github.com/mozilla/translations")
        }
    }
}

/** Is Waze answering? Two coloured lines, shown on Settings › About › Diagnostics. */
@Composable
fun WazeConnectionGroup() {
    fun whenText(at: Long): String { val m = ((nowMillis() - at) / 60_000).toInt(); return if (m < 1) "just now" else "$m min ago" }
    val connection: Pair<String, Color> = Waze.lastStatus?.let { st ->
        val w = whenText(st.atMillis)
        when (st.code) {
            200 -> "Closures working: ${st.count} reports, $w" to hex(0x188038)
            0 -> "Closures: no connection ($w)" to hex(0xF59E0B)
            401, 403 -> "Closures: Waze turned Kite away ($w). It may work again later." to Color.Red
            -1 -> "Closures: Waze sent something Kite can't read ($w)" to Color.Red
            else -> "Closures: Waze error ${st.code} ($w)" to hex(0xF59E0B)
        }
    } ?: ("Closures: checked once you open the map at city zoom" to Color.Gray)
    val live: Pair<String, Color> = WazeLive.lastStatus?.let { st ->
        val w = whenText(st.atMillis)
        when (st.code) {
            200 -> "Driver reports working: ${st.summary}, $w" to hex(0x188038)
            0 -> "Driver reports: no connection ($w)" to hex(0xF59E0B)
            401 -> "Driver reports: Waze turned Kite away ($w). It may work again later." to Color.Red
            440 -> "Driver reports: reconnecting to Waze ($w)" to hex(0xF59E0B)
            -1 -> "Driver reports: Waze sent something Kite can't read ($w)" to Color.Red
            else -> "Driver reports: Waze error ${st.code} ($w)" to hex(0xF59E0B)
        }
    } ?: ("Driver reports: checked once you open the map at city zoom" to Color.Gray)
    // What the hidden live map page saw, to send to whoever looks into it.
    SettingsGroup("Waze connection", footer = Waze.lastStatus?.takeIf { it.code != 200 }?.let { "Details: " + WazeWeb.note }) {
        for ((text, color) in listOf(connection, live)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Text(text, fontSize = KType.subheadline, color = primaryText)
            }
        }
        Waze.lastStatus?.takeIf { it.code == 200 }?.let { st ->
            // What Waze actually sent, so it's easy to see if a kind has gone missing.
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text("Closures, last answer", fontSize = KType.subheadline, color = primaryText, modifier = Modifier.weight(1f))
                Text(st.summary, fontSize = KType.subheadline, color = secondaryText)
            }
        }
    }
}

/** Settings › Road alerts: which live Waze reports to show and warn about, the police heat map and police aircraft. */
@Composable
private fun WazeSettings() {
    val s = AppSettings
    var remembered by remember { mutableIntStateOf(WazeHistory.all.size) }
    var confirmClear by remember { mutableStateOf(false) }
    val kinds = listOf(
        WazeAlert.Kind.POLICE to "Police and mobile speed traps", WazeAlert.Kind.ACCIDENT to "Crashes",
        WazeAlert.Kind.HAZARD to "Hazards (stopped cars, objects, potholes)", WazeAlert.Kind.WEATHER to "Weather (fog, ice, flooding)",
        WazeAlert.Kind.ROADWORKS to "Roadworks", WazeAlert.Kind.CLOSURE to "Road closures", WazeAlert.Kind.JAM to "Traffic jams reported by drivers",
    )
    val ages = listOf(30 to "30 minutes", 60 to "1 hour", 120 to "2 hours", 240 to "4 hours", 0 to "Keep them all")
    SettingsGroup(footer = if (s.noGoogle) "Off while \"Use Kite without Google\" is on, since Waze belongs to Google."
        else "Kite asks Waze for drivers' reports the way the Waze app does, for the map on screen and along your route, with an anonymous account Waze makes for it (no name, email or phone). Closures also come from the Waze live map. Waze sees roughly where you are, anonymously. It doesn't allow other apps to do this, so it may stop working one day.") {
        ToggleRow("Use Waze reports", null, 0, s.waze, enabled = !s.noGoogle) { s.waze = it }
    }
    if (s.wazeOn) {
        SettingsGroup("Show and warn about") {
            // Only what Waze still shares: no switches that can't do anything.
            kinds.filter { it.first in Waze.shares }.forEachIndexed { i, (k, label) ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 50.dp))
                ToggleRow(label, null, 0, k in s.wazeKinds, leading = { WazeBadge(k, 26.dp) }) { on ->
                    s.wazeKinds = if (on) s.wazeKinds + k else s.wazeKinds - k
                }
            }
        }
        SettingsGroup("Alerts", "While navigating, a card pops up for reports on your route, only ones made by drivers going your way.") {
            ToggleRow("Show reports on the map", null, 0, s.wazeOnMap) { s.wazeOnMap = it }
            HorizontalDivider()
            ToggleRow("Chime and say them while navigating", null, 0, s.wazeVoice) { s.wazeVoice = it }
            HorizontalDivider()
            PickRow("Ignore reports older than", null, 0, s.wazeMaxAge, ages.map { it.first }, { v -> ages.first { it.first == v }.second }) { s.wazeMaxAge = it }
        }
        if (WazeAlert.Kind.POLICE in Waze.shares) {
            SettingsGroup(footer = "Heat map: where police get reported most, in Britain, Europe, the US and beyond, from Highway Radar's own map (built from its drivers' reports; it may stop working one day). Risk score: low, medium or high for the road ahead (counting reports made at this time of day most), from the Waze reports Kite remembers on this phone, for 90 days and never anywhere else.") {
                ToggleRow("Police heat map", null, 0, s.wazeHeatmap) { s.wazeHeatmap = it }
                HorizontalDivider()
                ToggleRow("Police risk score while driving", null, 0, s.policeRisk) { s.policeRisk = it }
                HorizontalDivider()
                Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                    Text("Police reports remembered", fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f))
                    Text("$remembered", color = secondaryText)
                }
                if (remembered > 0) {
                    HorizontalDivider()
                    Text("Forget them all", fontSize = KType.body, color = Vela.closed, modifier = Modifier.fillMaxWidth().tap { confirmClear = true }.padding(14.dp))
                }
            }
        }
    }
    SettingsGroup("Aircraft", "While navigating, warns when a police aircraft is within about 10 km, from open flight tracking (adsb.lol), not Waze. It spots them by their police callsign (like NPAS in the UK), and some don't broadcast at all, so no warning doesn't mean the sky is clear.") {
        ToggleRow("Police planes and helicopters", null, 0, s.policeAircraft) { s.policeAircraft = it }
    }
    if (confirmClear) {
        AlertDialog(onDismissRequest = { confirmClear = false },
            text = { Text("Forget the $remembered police reports Kite remembered? The risk score starts again from nothing.") },
            confirmButton = { TextButton({ WazeHistory.clear(); remembered = 0; confirmClear = false }) { Text("Forget them", color = Vela.closed) } },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } })
    }
}

// Layers

@Composable
fun LayersSheet(liveCount: Int? = null, close: () -> Unit) {
    val s = AppSettings
    val dark = LocalDark.current
    // Opens fully, so its second row of buttons is never left under the gesture bar.
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Vela.sheet(dark), dragHandle = null) {
        // Scrolls: in Spanish the tile names take two lines and the last row ran off a small screen.
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Layers", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, modifier = Modifier.weight(1f))
                CircleIconButton(Icons.Filled.Close, onClick = close)
            }
            Text("Map type", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LayerTile("Default", !s.satellite, { Icon(Icons.Outlined.Map, null, tint = primaryText, modifier = Modifier.size(28.dp)) }) { s.satellite = false }
                LayerTile("Satellite", s.satellite, { Icon(Icons.Filled.Public, null, tint = primaryText, modifier = Modifier.size(28.dp)) }) { s.satellite = true }
            }
            Text("Map details", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText)
            val tiles = mutableListOf<@Composable () -> Unit>()
            @Composable fun ic(v: ImageVector) = Icon(v, null, tint = primaryText, modifier = Modifier.size(28.dp))
            tiles += { LayerTile("Traffic", s.traffic, { ic(Icons.Filled.Traffic) }) { s.traffic = !s.traffic } }
            tiles += { LayerTile("Transit", s.transitLines, { ic(Icons.Filled.Tram) }) { s.transitLines = !s.transitLines } }
            tiles += { LayerTile("Terrain", s.terrain, { ic(Icons.Filled.Terrain) }) { s.terrain = !s.terrain } }
            tiles += { LayerTile("Speed cameras", s.speedCameras, { CameraBadge(RoadCamera.Kind.SPEED, 34.dp) }) { s.speedCameras = !s.speedCameras } }
            tiles += { LayerTile("Red light cameras", s.redLightCameras, { CameraBadge(RoadCamera.Kind.RED_LIGHT, 34.dp) }) { s.redLightCameras = !s.redLightCameras } }
            tiles += { LayerTile("Plate cameras", s.plateCameras, { CameraBadge(RoadCamera.Kind.PLATE, 34.dp) }) { s.plateCameras = !s.plateCameras } }
            tiles += { LayerTile("Surveillance", s.surveillanceCameras, { ic(Icons.Filled.Videocam) }) { s.surveillanceCameras = !s.surveillanceCameras } }
            tiles += {
                LayerTile("Live cameras", s.liveCams && (s.liveRoadCams || s.showsWebcams), { ic(Icons.Filled.Videocam) }) {
                    // On turns road cameras and webcams both back on, even if one was switched off in Settings.
                    if (s.liveCams && (s.liveRoadCams || s.showsWebcams)) s.liveCams = false
                    else { s.liveCams = true; s.liveRoadCams = true; s.liveWebcams = true }
                }
            }
            // Waze belongs to Google: with "Use Kite without Google" on, its tiles would do nothing, so they're left out.
            if (!s.noGoogle) tiles += {
                LayerTile("Road alerts", s.wazeOn && s.wazeOnMap, { WazeBadge(if (WazeAlert.Kind.POLICE in Waze.shares) WazeAlert.Kind.POLICE else WazeAlert.Kind.CLOSURE, 34.dp) }) {
                    if (s.waze && s.wazeOnMap) s.wazeOnMap = false else { s.waze = true; s.wazeOnMap = true }
                }
            }
            if (!s.noGoogle && WazeAlert.Kind.POLICE in Waze.shares) tiles += {
                LayerTile("Police heat map", s.wazeOn && s.wazeHeatmap, { ic(Icons.Filled.LocalFireDepartment) }) {
                    if (s.waze && s.wazeHeatmap) s.wazeHeatmap = false else { s.waze = true; s.wazeHeatmap = true }
                }
            }
            tiles.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth()) { row.forEach { t -> Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { t() } }; repeat(3 - row.size) { Spacer(Modifier.weight(1f)) } }
            }
            // How many live Waze reports are on the map now (it used to be a label on the map itself).
            if (liveCount != null && s.wazeOn && (s.wazeOnMap || s.wazeHeatmap)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF22C55E)))
                    Text("Live from Waze · $liveCount report${if (liveCount == 1) "" else "s"} on the map", fontSize = KType.subheadline,
                        fontWeight = FontWeight.SemiBold, color = secondaryText)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun LayerTile(title: String, on: Boolean, icon: @Composable () -> Unit, onClick: () -> Unit) {
    val dark = LocalDark.current
    // The whole cell wide, so a two-word name has room and every tile lines up with the ones above.
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).tap(onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(74.dp, 64.dp).clip(RoundedCornerShape(14.dp)).background(Vela.chip(dark))
            .border(3.dp, if (on) Vela.accent(dark) else Color.Transparent, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { icon() }
        // One long word ("Verkehrsmeldungen") can't break: a size smaller so it isn't cut at the edge.
        val longest = app.kite.core.tr(title).split(' ').maxOf { it.length }
        Text(title, fontSize = if (longest > 13) 11.sp else KType.caption, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) Vela.accent(dark) else primaryText,
            textAlign = TextAlign.Center, maxLines = 2, fitWords = true)
    }
}

// Choosing home or work

/** Choosing home or work: type an address or postcode, or use where you are now. */
@Composable
fun PlacePicker(model: AppModel, kind: PickKind) {
    val s = AppSettings
    val title = if (kind == PickKind.HOME) "Home" else "Work"
    val current = if (kind == PickKind.HOME) s.home else s.work
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<Job?>(null) }
    fun close() { model.picking = null }
    fun pick(p: Place) { if (kind == PickKind.HOME) model.setHome(p) else model.setWork(p); close() }

    /** As you type: quick suggestions. On Search: a full search, postcodes included. */
    fun lookUp(text: String, full: Boolean) {
        task?.cancel()
        val q = text.trim()
        if (q.length < 2) { found = emptyList(); searching = false; return }
        searching = true
        val center = model.userLatLng ?: model.viewport.first
        val useGoogle = !s.noGoogle
        task = scope.launch {
            if (!full) delay(300)
            val places = withContext(Dispatchers.IO) {
                if (full) PlaceSearch.search(q, center, 50_000.0, useGoogle).places
                else {
                    var out = listOfNotNull(runCatching { Postcodes.lookup(q) }.getOrNull())
                    if (out.isEmpty() && useGoogle) out = runCatching { GoogleClient.shared.suggest(q, center, 50_000.0).places }.getOrDefault(emptyList())
                    if (out.isEmpty()) out = runCatching { Photon.search(q, center, 10) }.getOrDefault(emptyList())
                    out
                }
            }
            found = places.take(20)
            searching = false
        }
    }

    @Composable
    fun row(p: Place) {
        Row(Modifier.fillMaxWidth().tap { pick(p) }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Filled.Place, null, tint = Vela.closed, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2, name = true)
                p.address?.takeIf { it != p.name }?.let { Text(it, fontSize = 15.sp, color = secondaryText, maxLines = 2) }
            }
            model.userLatLng?.let { Text(Fmt.distance(it.distanceTo(p.location)), fontSize = 15.sp, color = secondaryText) }
        }
    }

    PickerPage("Set ${title.lowercase()}", ::close) {
        PickerSearchField(query, { query = it; lookUp(it, false) }, "Address or postcode") { lookUp(query, true) }
        LazyColumn(Modifier.fillMaxSize()) {
            if (query.isBlank()) {
                item {
                    val can = model.userLatLng != null && !locating
                    Row(Modifier.fillMaxWidth().tap {
                        val me = model.userLatLng ?: return@tap
                        if (locating) return@tap
                        locating = true
                        scope.launch {
                            val near = withContext(Dispatchers.IO) { runCatching { Photon.reverse(me) }.getOrNull() }
                            val p = Place(id = "${kind.name.lowercase()}:${me.lat},${me.lng}", name = near?.name ?: title, location = me, source = "osm", address = near?.address)
                            locating = false
                            pick(p)
                        }
                    }.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Vela.routeBlue.copy(alpha = if (can) 1f else 0.4f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.MyLocation, null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Text("Use where I am now", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText.copy(alpha = if (can) 1f else 0.4f), modifier = Modifier.weight(1f))
                        if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    Text(if (model.location.denied) "Location is off for Kite, so type the address instead." else "Or type the address or postcode above.",
                        fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(horizontal = 18.dp))
                }
                if (current != null) {
                    item { SectionTitle("Now set to") }
                    item { row(current) }
                    item {
                        Row(Modifier.fillMaxWidth().tap { if (kind == PickKind.HOME) model.setHome(null) else model.setWork(null); close() }
                            .padding(horizontal = 18.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.Delete, null, tint = Vela.closed)
                            Text("Remove ${title.lowercase()}", color = Vela.closed)
                        }
                    }
                }
            } else if (found.isNotEmpty()) {
                items(found, key = { it.id }) { row(it) }
            } else if (searching) {
                item {
                    Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("Searching…", color = secondaryText)
                    }
                }
            } else item {
                Text(Connectivity.explain("Nothing found yet. Keep typing, or try the postcode."), color = secondaryText, modifier = Modifier.padding(18.dp))
            }
        }
    }
}
