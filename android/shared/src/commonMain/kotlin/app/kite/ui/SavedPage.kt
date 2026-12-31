@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.delay

private fun hex(v: Long) = Color(0xFF000000 or v)

/** A folder's colour. */
fun folderColor(f: SavedFolder): Color = Color(0xFF000000 or SavedFolders.colors[f.color.coerceIn(0, SavedFolders.colors.size - 1)].toLong())

/** The pictures folders and saved places are drawn with. */
fun folderIcon(name: String?): ImageVector = when (name) {
    "sun" -> Icons.Filled.WbSunny
    "food" -> Icons.Filled.Restaurant
    "drink" -> Icons.Filled.LocalBar
    "tree" -> Icons.Filled.Park
    "bed" -> Icons.Filled.Hotel
    "fuel" -> Icons.Filled.LocalGasStation
    "star" -> Icons.Filled.Star
    "heart" -> Icons.Filled.Favorite
    "car" -> Icons.Filled.DirectionsCar
    "shop" -> Icons.Filled.ShoppingCart
    "folder" -> Icons.Filled.Folder
    else -> Icons.Filled.Bookmark
}

private val placeAmber = hex(0xF59E0B)

/** A folder's name exactly as the person typed it: never translated, even one called "Work". */
@Composable
private fun FolderName(name: String, size: androidx.compose.ui.unit.TextUnit, color: Color, maxLines: Int, lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified) =
    androidx.compose.material3.Text(name, color = color, fontSize = size, fontWeight = FontWeight.ExtraBold, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, lineHeight = lineHeight)

private val colorNames = listOf("Amber", "Blue", "Red", "Green", "Purple", "Pink")
private val iconNames = mapOf("sun" to "Sunshine", "food" to "Food", "drink" to "Drinks", "tree" to "Outdoors", "bed" to "Hotel",
    "fuel" to "Fuel", "star" to "Star", "heart" to "Heart", "car" to "Car", "folder" to "Folder")

private enum class FolderSort(val label: String) { NEAREST("Nearest"), AZ("A to Z"), NEWEST("Newest") }

/**
 * The Saved page of the dock (0.9.4, "folder tiles"): Home and Work, the parked car and My drives as
 * slim tiles, then the person's own folders as big tiles, then the places in no folder.
 */
@Composable
fun SavedPage(model: AppModel) {
    val dark = LocalDark.current
    val s = AppSettings
    var undo by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    LaunchedEffect(undo) { if (undo != null) { delay(5_000); undo = null } }
    var editing by remember { mutableStateOf<SavedFolder?>(null) }
    var making by remember { mutableStateOf(false) }
    var filing by remember { mutableStateOf<Place?>(null) }
    var renaming by remember { mutableStateOf<Place?>(null) }
    // Test runs only: open a sheet as if tapped.
    LaunchedEffect(model.demoSheet) {
        when (model.demoSheet) {
            "newfolder" -> { making = true; model.demoSheet = null }
            "filefolder" -> { filing = s.saved.firstOrNull(); model.demoSheet = null }
        }
    }
    fun go(p: Place) { model.tab = AppTab.MAP; model.openDirections(p) }
    fun show(p: Place) { model.tab = AppTab.MAP; model.openSaved(p) }
    fun distance(p: Place) = model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) }
    fun removePlace(p: Place) {
        val i = s.saved.indexOfFirst { it.id == p.id }
        // Just this entry (by id); its folders are kept, so Undo puts it back where it was and in them.
        s.unsaveId(p.id)
        undo = "Removed" to { if (s.saved.none { it.id == p.id }) s.saved = s.saved.toMutableList().apply { add(i.coerceIn(0, size), p) } }
    }
    fun deleteFolder(f: SavedFolder) {
        val gone = s.removeFolder(f.id) ?: return
        if (model.openFolder == f.id) model.openFolder = null
        undo = tr("Deleted %s", f.name) to { s.restoreFolder(gone.first, gone.second, gone.third) }
    }

    if (model.showDrives) { DrivesPage(model); return }
    val open = model.openFolder?.let { id -> s.folders.firstOrNull { it.id == id } }
    // A folder that's gone (deleted, or replaced by a backup) just isn't open.
    LaunchedEffect(open == null) { if (open == null) model.openFolder = null }

    Box(Modifier.fillMaxSize().background(Vela.ground(dark))) {
        if (open != null) {
            FolderPage(model, open, ::distance, ::show, ::go, rename = { renaming = it }, file = { filing = it }, remove = ::removePlace,
                edit = { editing = open }, delete = { deleteFolder(open) })
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 140.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Saved", fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, modifier = Modifier.padding(horizontal = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MineTile(model, Icons.Filled.Home, Vela.routeBlue, "Home", s.home, PickKind.HOME, ::go, ::distance) {
                    val was = s.home ?: return@MineTile
                    model.setHome(null); undo = "Home removed" to { model.setHome(was); model.notice = null }
                }
                MineTile(model, Icons.Filled.Work, hex(0x8B5CF6), "Work", s.work, PickKind.WORK, ::go, ::distance) {
                    val was = s.work ?: return@MineTile
                    model.setWork(null); undo = "Work removed" to { model.setWork(was); model.notice = null }
                }
            }
            // The parked car and My drives side by side, each only when there is one.
            val car = s.parking
            val drives = DriveLog.all
            if (car != null || drives.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (car != null) SlimTile(Icons.Filled.LocalParking, Vela.routeBlue, Color.White, "Parked car", distance(car) ?: car.statusText) { show(car) }
                if (drives.isNotEmpty()) SlimTile(Icons.Filled.History, Vela.tonal(dark), Vela.onTonal(dark), "My drives",
                    tr(if (drives.size == 1) "1 trip" else "%s trips", drives.size)) { model.showDrives = true }
            }
            val folders = s.folders
            if (s.saved.isEmpty() && folders.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.BookmarkBorder, null, tint = Vela.muted(dark), modifier = Modifier.size(44.dp))
                    Text("No saved places yet", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    Text("Open any place and tap Save to keep it here.", fontSize = KType.body, color = Vela.muted(dark), textAlign = TextAlign.Center)
                }
            } else {
                SectionHead("Folders") { NewFolderButton { making = true } }
                if (folders.isEmpty()) {
                    // No folders yet: one wide tile that says what they're for.
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(2.dp, Vela.muted(dark).copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                        .tap { making = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(Vela.chip(dark)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.CreateNewFolder, null, tint = Vela.accentText(dark), modifier = Modifier.size(24.dp))
                        }
                        Text("Make folders like Food or Holiday to keep your places tidy.", fontSize = KType.subheadline, color = Vela.muted(dark), modifier = Modifier.weight(1f))
                    }
                } else {
                    // Two tiles a row; with big text one a row, so a name like "Holiday" never breaks.
                    val perRow = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
                    folders.chunked(perRow).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { f -> FolderTile(f, s.placesIn(f.id).size, open = { model.openFolder = f.id }, edit = { editing = f }, delete = { deleteFolder(f) }) }
                            repeat(perRow - pair.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                val loose = s.unfiled
                if (loose.isNotEmpty()) {
                    if (folders.isNotEmpty()) SectionHead("Not in a folder")
                    else SectionHead("Places")
                    Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Vela.surface(dark))) {
                        loose.forEachIndexed { i, p ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 76.dp))
                            SavedRow(p, placeAmber, distance(p), ::show, ::go, rename = { renaming = p }, file = { filing = p }, remove = { removePlace(p) })
                        }
                    }
                }
                if (loose.isNotEmpty()) Text("Hold a place to rename it, put it in a folder or remove it.", fontSize = KType.subheadline, color = Vela.muted(dark), modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        undo?.let { (text, restore) -> UndoPill(text, Modifier.align(Alignment.BottomCenter)) { restore(); undo = null } }
        PageBottomFade(Modifier.align(Alignment.BottomCenter))
        KiteDock(model, Modifier.align(Alignment.BottomCenter))
    }
    if (making || editing != null) FolderEditSheet(editing, close = { making = false; editing = null })
    filing?.let { p -> FolderPickSheet(p, firstSave = false, close = { filing = null }) }
    renaming?.let { p ->
        var newName by remember(p.id) { mutableStateOf(TextFieldValue(p.name, TextRange(p.name.length))) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Rename") },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton({ s.renameSaved(p.id, newName.text); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } })
    }
    BackHandler { if (model.openFolder != null) model.openFolder = null else model.tab = AppTab.MAP }
}

/** Inside one folder: its places, nearest first (or A to Z, or newest). */
@Composable
private fun FolderPage(model: AppModel, f: SavedFolder, distance: (Place) -> String?, show: (Place) -> Unit, go: (Place) -> Unit,
                       rename: (Place) -> Unit, file: (Place) -> Unit, remove: (Place) -> Unit, edit: () -> Unit, delete: () -> Unit) {
    val dark = LocalDark.current
    // Nearest is worked out from where you were when it was picked, so rows don't swap under your
    // thumb as you move; picking it again (or opening the folder) takes a fresh reading.
    var here by remember { mutableStateOf(model.userLatLng) }
    var sort by remember { mutableStateOf(if (here != null) FolderSort.NEAREST else FolderSort.NEWEST) }
    val canNearest = here != null || model.userLatLng != null
    var menu by remember { mutableStateOf(false) }
    val all = AppSettings.placesIn(f.id)
    val places = when (sort) {
        FolderSort.NEAREST -> here.let { h -> if (h == null) all else all.sortedBy { h.distanceTo(it.location) } }
        FolderSort.AZ -> all.sortedBy { Place.fold(it.name) }
        FolderSort.NEWEST -> all
    }
    val color = folderColor(f)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(8.dp)).tap { model.openFolder = null }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Vela.accentText(dark), modifier = Modifier.size(26.dp))
                Text("Saved", fontSize = KType.body, color = Vela.accentText(dark), modifier = Modifier.padding(start = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            Box {
                Box(Modifier.size(48.dp).clip(CircleShape).tap { menu = true }.semantics { contentDescription = tr("Folder options") }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MoreHoriz, null, tint = primaryText, modifier = Modifier.size(28.dp))
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit folder") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; edit() })
                    DropdownMenuItem(text = { Text("Delete folder") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; delete() })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
            Box(Modifier.size(58.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                Icon(folderIcon(f.icon), null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Column(Modifier.weight(1f)) {
                FolderName(f.name, 32.sp, primaryText, maxLines = 2, lineHeight = 34.sp)
                Text(tr(if (all.size == 1) "1 place" else "%s places", all.size), fontSize = KType.subheadline, color = Vela.muted(dark))
            }
        }
        if (all.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FolderSort.entries.filter { it != FolderSort.NEAREST || canNearest }.forEach { o ->
                val on = o == sort
                Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).background(if (on) Vela.accent(dark) else Vela.surface(dark))
                    .selectable(selected = on, role = Role.Tab) { if (o == FolderSort.NEAREST) here = model.userLatLng ?: here; sort = o }
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(o.label, fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = if (on) Vela.onAccent(dark) else primaryText, maxLines = 1)
                }
            }
        }
        if (all.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nothing in this folder yet", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText, textAlign = TextAlign.Center)
                Text("Open a place and tap Save, or hold a saved place, to put it here.", fontSize = KType.body, color = Vela.muted(dark), textAlign = TextAlign.Center)
            }
        } else {
            Column(Modifier.clip(RoundedCornerShape(24.dp)).background(Vela.surface(dark))) {
                places.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 76.dp))
                    SavedRow(p, color, distance(p), show, go, rename = { rename(p) }, file = { file(p) }, remove = { remove(p) },
                        takeOut = { AppSettings.setFolders(p.id, AppSettings.foldersOf(p.id) - f.id) })
                }
            }
            Text("Hold a place to rename it, move it to another folder or remove it.", fontSize = KType.subheadline, color = Vela.muted(dark), modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun SectionHead(title: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun NewFolderButton(onClick: () -> Unit) {
    val dark = LocalDark.current
    Row(Modifier.clip(CircleShape).tap(onClick).heightIn(min = 44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Filled.Add, null, tint = Vela.accentText(dark), modifier = Modifier.size(22.dp))
        Text("New folder", fontSize = KType.subheadline, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark), maxLines = 1)
    }
}

@Composable
private fun RowScope.FolderTile(f: SavedFolder, count: Int, open: () -> Unit, edit: () -> Unit, delete: () -> Unit) {
    val dark = LocalDark.current
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 116.dp).clip(RoundedCornerShape(22.dp)).background(Vela.surface(dark))
            .combinedClickable(onClick = open, onLongClick = { menu = true }).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(folderColor(f)), contentAlignment = Alignment.Center) {
                Icon(folderIcon(f.icon), null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Column {
                FolderName(f.name, 19.sp, primaryText, maxLines = 2)
                Text(tr(if (count == 1) "1 place" else "%s places", count), fontSize = KType.footnote, color = Vela.muted(dark), maxLines = 1)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Edit folder") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; edit() })
            DropdownMenuItem(text = { Text("Delete folder") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; delete() })
        }
    }
}

/** Home and Work: tap to go, hold to change or remove; an empty one sets it. */
@Composable
private fun RowScope.MineTile(model: AppModel, icon: ImageVector, color: Color, title: String, place: Place?, kind: PickKind,
                              go: (Place) -> Unit, distance: (Place) -> String?, remove: () -> Unit) {
    val dark = LocalDark.current
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(22.dp)).background(Vela.surface(dark))
            .combinedClickable(onClick = { if (place != null) go(place) else model.picking = kind }, onLongClick = { if (place != null) menu = true })
            .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(if (place == null) Color.Gray else color), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, fitWords = true)
                val dist = place?.let(distance) ?: (if (place == null) "Set" else null)
                if (dist != null) Text(dist, fontSize = KType.footnote, fontWeight = FontWeight.Medium, color = Vela.muted(dark), maxLines = 1)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Change ${title.lowercase()}") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { menu = false; model.picking = kind })
            DropdownMenuItem(text = { Text("Remove ${title.lowercase()}") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = { menu = false; remove() })
        }
    }
}

@Composable
private fun RowScope.SlimTile(icon: ImageVector, circle: Color, tint: Color, title: String, sub: String?, onClick: () -> Unit) {
    val dark = LocalDark.current
    Row(Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).background(Vela.surface(dark)).tap(onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(circle), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = KType.subheadline, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrEmpty()) Text(sub, fontSize = KType.caption, color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** One saved place: tap to see it, Go to drive there, hold for rename, folders and remove. */
@Composable
private fun SavedRow(p: Place, color: Color, distance: String?, show: (Place) -> Unit, go: (Place) -> Unit,
                     rename: () -> Unit, file: () -> Unit, remove: () -> Unit, takeOut: (() -> Unit)? = null) {
    val dark = LocalDark.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(start = 14.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1f).combinedClickable(onClick = { show(p) }, onLongClick = { menu = true }).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(46.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                    Icon(folderIcon(SavedFolders.kindIcon(p.category)), null, tint = Color.White, modifier = Modifier.size(23.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(p.name, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis, name = true)
                    val sub = listOfNotNull(distance, p.category?.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { p.address.orEmpty() }
                    if (sub.isNotEmpty()) Text(sub, fontSize = KType.footnote, color = Vela.muted(dark), maxLines = 1, overflow = TextOverflow.Ellipsis, name = true)
                }
            }
            Box(Modifier.size(56.dp).clip(CircleShape).background(Vela.accent(dark)).tap { go(p) }.semantics { contentDescription = tr("Go to %s", p.name) },
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Navigation, null, tint = Vela.onAccent(dark), modifier = Modifier.size(26.dp))
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; rename() })
            DropdownMenuItem(text = { Text("Folders") }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { menu = false; file() })
            if (takeOut != null) DropdownMenuItem(text = { Text("Take out of this folder") }, leadingIcon = { Icon(Icons.Filled.FolderOff, null) }, onClick = { menu = false; takeOut() })
            DropdownMenuItem(text = { Text("Remove") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; remove() })
        }
    }
}

@Composable
private fun UndoPill(text: String, modifier: Modifier, restore: () -> Unit) {
    val dark = LocalDark.current
    Row(modifier.navigationBarsPadding().padding(bottom = 92.dp).padding(horizontal = 16.dp)
        .clip(CircleShape).background(if (dark) Color(0xFFE2E8F0) else Color(0xFF1E293B)).padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (dark) Color(0xFF0F172A) else Color.White, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        TextButton(restore) {
            Text("Undo", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = if (dark) Vela.teal else Vela.tealLight)
        }
    }
}

/**
 * Which folders a place is in. [firstSave]: it was just saved from its card, so the sheet offers
 * "Just save" (no folder) beside Done. Closing it any way keeps what's ticked.
 */
@Composable
fun FolderPickSheet(place: Place, firstSave: Boolean, close: () -> Unit) {
    val dark = LocalDark.current
    val s = AppSettings
    val p = s.savedCopy(place) ?: place
    var picked by remember(p.id) { mutableStateOf(s.foldersOf(p.id).toSet()) }
    var making by remember { mutableStateOf(false) }
    fun done() { if (s.savedCopy(p) != null) s.setFolders(p.id, s.folders.map { it.id }.filter { it in picked }); close() }
    ModalBottomSheet(onDismissRequest = ::done, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Vela.sheet(dark)) {
        if (making) {
            FolderEditor(null, onDone = { id -> if (id != null) picked = picked + id; making = false }, onCancel = { making = false })
        } else Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (firstSave) tr("Save %s", p.name) else tr("Folders for %s", p.name), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("Pick a folder, or more than one.", fontSize = KType.subheadline, color = Vela.muted(dark), modifier = Modifier.padding(bottom = 6.dp))
            s.folders.forEach { f ->
                val on = f.id in picked
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(14.dp))
                    .toggleable(value = on, role = Role.Checkbox) { picked = if (on) picked - f.id else picked + f.id }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(folderColor(f)), contentAlignment = Alignment.Center) {
                        Icon(folderIcon(f.icon), null, tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        FolderName(f.name, 19.sp, primaryText, maxLines = 1)
                        val n = s.placesIn(f.id).count { it.id != p.id } + if (on) 1 else 0
                        Text(tr(if (n == 1) "1 place" else "%s places", n), fontSize = KType.footnote, color = Vela.muted(dark))
                    }
                    Box(Modifier.size(30.dp).clip(CircleShape).then(if (on) Modifier.background(Vela.accent(dark)) else Modifier.border(2.dp, Vela.muted(dark), CircleShape)),
                        contentAlignment = Alignment.Center) {
                        if (on) Icon(Icons.Filled.Check, null, tint = Vela.onAccent(dark), modifier = Modifier.size(20.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(14.dp)).tap { making = true }.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(42.dp).clip(CircleShape).border(2.dp, Vela.accentText(dark), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Add, null, tint = Vela.accentText(dark), modifier = Modifier.size(22.dp))
                }
                Text("New folder", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark))
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (firstSave) Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(CircleShape).background(Vela.chip(dark)).tap { picked = emptySet(); done() },
                    contentAlignment = Alignment.Center) {
                    Text("Just save", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, fitLine = true)
                }
                Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(CircleShape).background(Vela.accent(dark)).tap { done() }, contentAlignment = Alignment.Center) {
                    Text("Done", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Vela.onAccent(dark), maxLines = 1)
                }
            }
        }
    }
}

/** Making a folder, or changing one: [folder] null makes a new one. */
@Composable
fun FolderEditSheet(folder: SavedFolder?, close: () -> Unit) {
    val dark = LocalDark.current
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Vela.sheet(dark)) {
        FolderEditor(folder, onDone = { close() }, onCancel = close)
    }
}

/** The folder form: name, colour and picture. [onDone] gets the folder's id (null if nothing was made). */
@Composable
private fun FolderEditor(folder: SavedFolder?, onDone: (String?) -> Unit, onCancel: () -> Unit) {
    val dark = LocalDark.current
    val s = AppSettings
    var name by remember { mutableStateOf(TextFieldValue(folder?.name ?: "", TextRange(folder?.name?.length ?: 0))) }
    // A new folder starts on the next colour along, so a few in a row don't all come out amber.
    var color by remember { mutableStateOf(folder?.color ?: (s.folders.size % SavedFolders.colors.size)) }
    var icon by remember { mutableStateOf(folder?.icon ?: "folder") }
    val ok = SavedFolders.cleanName(name.text).isNotEmpty()
    val swatch = Color(0xFF000000 or SavedFolders.colors[color].toLong())
    // The keyboard can cover "Make folder" (iPhone): its Done key, or a tap anywhere else on the sheet, puts it away.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding().padding(bottom = 16.dp)
        .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } },
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(58.dp).clip(CircleShape).background(swatch), contentAlignment = Alignment.Center) {
                Icon(folderIcon(icon), null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Text(if (folder == null) "New folder" else "Edit folder", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, modifier = Modifier.weight(1f))
            CircleIconButton(Icons.Filled.Close, Modifier.semantics { contentDescription = tr("Close") }, onClick = onCancel)
        }
        OutlinedTextField(name, { name = if (it.text.length <= SavedFolders.MAX_NAME) it else SavedFolders.cut(it.text).let { t -> it.copy(text = t, selection = TextRange(t.length)) } }, singleLine = true, label = { Text("Name") },
            placeholder = { Text("Like Food or Holiday") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focus.clearFocus() }),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText, fontFamily = Rounded))
        Text("Colour", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SavedFolders.colors.forEachIndexed { i, c ->
                val on = i == color
                // The whole cell is the target (at least 44 dp), whatever the screen's width.
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                    .selectable(selected = on, role = Role.RadioButton) { color = i }.semantics { contentDescription = tr(colorNames[i]) },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(44.dp).clip(CircleShape).then(if (on) Modifier.border(3.dp, primaryText, CircleShape) else Modifier).padding(if (on) 6.dp else 0.dp)
                        .clip(CircleShape).background(Color(0xFF000000 or c.toLong())))
                }
            }
        }
        Text("Picture", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText)
        SavedFolders.icons.chunked(5).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                row.forEach { k ->
                    val on = k == icon
                    Box(Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(if (on) swatch else Vela.chip(dark))
                        .selectable(selected = on, role = Role.RadioButton) { icon = k }, contentAlignment = Alignment.Center) {
                        Icon(folderIcon(k), tr(iconNames[k] ?: "Folder"), tint = if (on) Color.White else primaryText, modifier = Modifier.size(26.dp))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CircleShape).background(if (ok) Vela.accent(dark) else Vela.chip(dark))
            .clickable(enabled = ok, role = Role.Button) {
                if (folder == null) onDone(s.addFolder(name.text, color, icon))
                else { s.editFolder(folder.id, name.text, color, icon); onDone(folder.id) }
            }, contentAlignment = Alignment.Center) {
            Text(if (folder == null) "Make folder" else "Save", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold,
                color = if (ok) Vela.onAccent(dark) else Vela.muted(dark))
        }
    }
}
