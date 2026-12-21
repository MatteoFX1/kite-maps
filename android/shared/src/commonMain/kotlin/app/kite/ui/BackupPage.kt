package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Bringing places in from another maps app. The file is read at once; places it only names by a
 * Google Maps link are then looked up one at a time (gently: a few a second), and nothing is
 * added to Saved until the person presses Add.
 */
object PlaceImporter {
    /** What a chosen file turned out to be. */
    var fileName by mutableStateOf<String?>(null); private set
    var found by mutableStateOf<List<Place>>(emptyList()); private set
    /** Places still being looked up, and how many could not be found. */
    var looking by mutableStateOf(0); private set
    var missed by mutableStateOf(0); private set
    var total by mutableStateOf(0); private set
    var error by mutableStateOf<String?>(null)
    private var job: Job? = null

    val busy: Boolean get() = looking > 0
    /** Of the places found, the ones not already in Saved. */
    val fresh: List<Place> get() = found.filter { !AppSettings.isSaved(it) }

    fun clear() { job?.cancel(); job = null; fileName = null; found = emptyList(); looking = 0; missed = 0; total = 0; error = null }

    fun open(model: AppModel, name: String, rows: List<PlaceImport.Row>) {
        clear()
        fileName = name
        total = rows.size
        found = rows.mapNotNull { it.place() }
        val pending = rows.filter { it.at == null }
        looking = pending.size
        if (pending.isEmpty()) return
        val near = model.userLatLng ?: AppSettings.home?.location ?: LatLng(51.5074, -0.1278)
        job = model.scope.launch {
            for (row in pending) {
                val place = try { lookUp(row, near) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                if (place != null) found = found + place else missed++
                looking--
                delay(350)
            }
        }
    }

    /** The place a link-only row means: the link itself if it leads to coordinates, else a search for its name that must give back the same Google id. */
    private suspend fun lookUp(row: PlaceImport.Row, near: LatLng): Place? {
        val id = row.featureId
        if (row.name.isNotBlank() && !AppSettings.noGoogle) {
            val hits = PlaceSearch.search(row.name, near, null).places
            val hit = hits.firstOrNull { id != null && it.featureId == id }
                ?: hits.firstOrNull()?.takeIf { id == null && Place.fold(it.name) == Place.fold(row.name) }
            if (hit != null) return hit.copy(distanceMeters = null)
        }
        // With "Use Kite without Google" on, a Takeout link (google.com/maps?cid=…) isn't followed to Google:
        // only a link that holds its own coordinates counts.
        val spot = row.url?.let { MapLinks.resolve(it, offline = AppSettings.noGoogle) } as? MapLinks.Target.Spot ?: return null
        return row.place(spot.at)
    }

    fun add(): Int {
        val n = AppSettings.addSaved(fresh)
        clear()
        return n
    }
}

/** Settings › Backup and import. */
@Composable
fun BackupSettings(model: AppModel) {
    val dark = LocalDark.current
    var restore by remember { mutableStateOf<Backup.Contents?>(null) }
    var guide by remember { mutableStateOf(false) }
    val imp = PlaceImporter
    // Shown on this page: the map's own notice line isn't visible from Settings.
    var message by remember { mutableStateOf<String?>(null) }

    @Composable
    fun next(title: String, detail: String, icon: ImageVector, color: Long, go: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).tap(go).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SettingLabel(title, icon, color)
                Text(detail, fontSize = KType.footnote, color = secondaryText, modifier = Modifier.padding(start = 41.dp))
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
    }

    /** A chosen file is a backup, a places list, or something Kite can't read: say which. */
    fun opened(name: String, bytes: ByteArray, wantBackup: Boolean) {
        // An earlier "Backup put back." mustn't sit next to what this file turns out to be.
        message = null
        // Nothing comes through for a file over the size limit.
        if (bytes.isEmpty()) { imp.error = "That file is empty, or too big for Kite to read."; return }
        val text = bytes.decodeToString()
        val backup = if (Backup.looksLikeBackup(text)) Backup.decode(text) else null
        if (backup != null) { restore = backup; return }
        val rows = if (wantBackup) null else PlaceImport.parse(text)
        when {
            name.endsWith(".zip", ignoreCase = true) -> imp.error = "That's the zipped download. Open it in the Files app first, then pick a file from inside it."
            wantBackup -> imp.error = "That isn't a Kite backup file."
            rows == null -> imp.error = "Kite couldn't find places in that file. Pick Saved Places.json, or one of the list files ending in .csv."
            rows.isEmpty() -> imp.error = "That file has no places in it."
            else -> imp.open(model, name, rows)
        }
    }

    SettingsGroup("Move or keep safe", footer = "One small file with Home, Work, your saved places, your drives and every setting. Keep it anywhere, or send it to your other phone and put it back there.") {
        next("Save a backup file", "Share or save it where you like", Icons.Filled.SaveAlt, 0x0F766E) {
            // In the one folder Kite may share files from (on Android, any other place and the share sheet never opens).
            val path = cacheDir() + "/shared/Kite backup.json"
            val text = Backup.encode(AppSettings.exportValues(), Phone.appVersion.substringBefore(" ("), nowMillis(), DriveLog.all.map { it.toMap() })
            if (Disk.write(path, text.encodeToByteArray())) Phone.shareFile(path, "application/json", "Kite backup") else message = "Couldn't write the backup file."
        }
        HorizontalDivider(Modifier.padding(start = 55.dp))
        next("Put a backup back", "Pick the file on this phone", Icons.Filled.Restore, 0x0284C7) {
            imp.error = null; message = null
            Phone.pickFile { name, bytes -> opened(name, bytes, wantBackup = true) }
        }
    }
    SettingsGroup("Bring your old places", footer = "Kite only reads the file you pick. Nothing is sent to Google except looking up places the file names by link.") {
        next("From Google Maps", "Your starred places and saved lists", Icons.Filled.Place, 0xDC2626) {
            imp.error = null; message = null
            Phone.pickFile { name, bytes -> opened(name, bytes, wantBackup = false) }
        }
        HorizontalDivider(Modifier.padding(start = 55.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { guide = !guide }.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("How to get the file", Icons.Filled.Info, 0x64748B, Modifier.weight(1f))
            Icon(if (guide) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = secondaryText)
        }
        if (guide) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "Open takeout.google.com and sign in.",
                "Press Deselect all, then tick only Saved, and Maps (your places).",
                "Press Next step, then Create export. Google emails you a download link, often within minutes.",
                "Download it and open the zip in the Files app, so you can see what's inside.",
                "Come back here, press From Google Maps and pick Saved Places.json for your starred places, or a .csv file in the Saved folder for a list.",
            ).forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${i + 1}", fontSize = KType.subheadline, fontWeight = FontWeight.ExtraBold, color = Vela.accentText(dark))
                    Text(step, fontSize = KType.subheadline, color = primaryText)
                }
            }
            PillButton("Open Google Takeout", Icons.Filled.Public, modifier = Modifier.fillMaxWidth()) { Phone.open("https://takeout.google.com/settings/takeout") }
        }
    }
    message?.let {
        Text(it, fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = Vela.accentText(dark), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    }
    imp.error?.let {
        Text(it, fontSize = KType.subheadline, color = if (dark) Vela.closedDark else Vela.closed, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    }
    if (imp.fileName != null) {
        val fresh = imp.fresh
        Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Vela.surface(dark)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (imp.busy) "Found ${imp.found.size} of ${imp.total} places so far" else "Found ${imp.found.size} ${if (imp.found.size == 1) "place" else "places"}",
                fontSize = KType.title3, fontWeight = FontWeight.ExtraBold, color = primaryText)
            val already = imp.found.size - fresh.size
            val notes = listOfNotNull(
                if (imp.busy) "Looking up ${imp.looking} more. You can leave this page open." else null,
                if (already > 0) "$already already in Kite." else null,
                if (imp.missed > 0) "${imp.missed} couldn't be found." else null,
            )
            // Each sentence translated on its own: joined first, two of them stayed English.
            if (notes.isNotEmpty()) Text(notes.joinToString(" ") { app.kite.core.tr(it) }, name = true, fontSize = KType.subheadline, color = secondaryText)
            if (imp.busy) LinearProgressIndicator({ if (imp.total == 0) 0f else 1f - imp.looking.toFloat() / imp.total }, Modifier.fillMaxWidth().padding(vertical = 6.dp), color = Vela.accent(dark))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Cancel", Icons.Filled.Close) { imp.clear() }
                if (fresh.isNotEmpty() && !imp.busy) PillButton("Add ${fresh.size} ${if (fresh.size == 1) "place" else "places"}", Icons.Filled.Add, filled = true, modifier = Modifier.weight(1f)) {
                    val n = imp.add()
                    message = "$n ${if (n == 1) "place" else "places"} added to Saved."
                }
            }
        }
    }
    restore?.let { b ->
        val places = (b.settings["saved"] as? String)?.let { PlaceCodec.decodeList(it).size } ?: 0
        AlertDialog(onDismissRequest = { restore = null }, title = { Text("Put this backup back?") },
            // Sentence by sentence, each in the phone's language (built as one English line, it never was).
            text = { Text(listOfNotNull(
                if (b.madeAt > 0) app.kite.core.tr("Made %s.", LocalFormat.dateTime(b.madeAt)) else null,
                app.kite.core.tr("Saved places: %s.", places),
                if (b.drives.isNotEmpty()) app.kite.core.tr("Drives: %s.", b.drives.size) else null,
                app.kite.core.tr("Settings on this phone change to the backup's. Places already saved here are kept."),
            ).joinToString(" "), name = true) },
            confirmButton = { TextButton({
                AppSettings.importValues(b.settings)
                DriveLog.merge(b.drives.mapNotNull { Drive.fromMap(it) })
                restore = null
                message = "Backup put back."
            }) { Text("Put it back") } },
            dismissButton = { TextButton({ restore = null }) { Text("Cancel") } })
    }
}
