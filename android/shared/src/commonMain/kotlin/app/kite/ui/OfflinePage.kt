package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import app.kite.map.ScreenPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A settings row that leads somewhere: a name, a line under it, and an arrow. */
@Composable
fun SettingsNextRow(title: String, detail: String?, icon: ImageVector, color: Long, go: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).tap(go).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingLabel(title, icon, color)
            if (detail != null) Text(detail, fontSize = KType.footnote, color = secondaryText, modifier = Modifier.padding(start = 41.dp))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
    }
}

/** A clear note first: offline areas hold the map and cameras, not routes (people expected routes to work too). */
@Composable
internal fun OfflineRoutesNote(dark: Boolean) {
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth()
        .background(Color(if (dark) 0x33FFC400 else 0x26FFB000), RoundedCornerShape(14.dp))
        .border(1.dp, Color(if (dark) 0x66FFC400 else 0x66E0A000), RoundedCornerShape(14.dp))
        .padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.SignalCellularOff, null, Modifier.size(26.dp), tint = Color(if (dark) 0xFFFFC400 else 0xFFB07800))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Routes are not included", fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
            Text("Offline maps show the map, where you are and the cameras. Finding a new route still needs signal.", fontSize = KType.footnote, color = secondaryText)
        }
    }
}

/** Settings › Offline maps: the areas on the phone, each in one steady row that says what it's doing. */
@Composable
fun OfflineSettings(model: AppModel) {
    var removingNow by remember { mutableStateOf(emptySet<String>()) }
    val page = offlinePageState(removingNow)
    OfflineSettingsView(model, page) { v ->
        removingNow = removingNow + v.key
        model.scope.launch { OfflineMaps.remove(v.rows); removingNow = removingNow - v.key }
    }
}

@Composable
fun OfflineSettingsView(model: AppModel, page: OfflinePageState, remove: (OfflineView) -> Unit = {}) {
    val dark = LocalDark.current
    var message by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<OfflineView?>(null) }
    var starting by remember { mutableStateOf(false) }

    OfflineRoutesNote(dark)
    SettingsGroup {
        SettingsNextRow("Download an area", "Choose it on the map", Icons.Filled.Download, 0x0F766E) {
            message = null
            OfflineMaps.picking = true
            model.tab = AppTab.MAP
        }
    }
    (if (OfflineMaps.broken) "Offline maps couldn't start on this phone." else message)?.let { Text(it, fontSize = KType.footnote, color = if (dark) Vela.closedDark else Vela.closed, modifier = Modifier.padding(horizontal = 16.dp)) }

    // The first launch after a big download tidies the store for a minute before it can list anything.
    if (page.areas.isEmpty() && !MapStoreIndex.ready && !OfflineMaps.broken)
        Text("Getting the map ready", fontSize = KType.footnote, color = secondaryText, modifier = Modifier.padding(horizontal = 16.dp))
    if (page.areas.isNotEmpty()) {
        SettingsGroup("On this phone", footer = offlineFooter(page)) {
            page.areas.forEachIndexed { i, v ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
                SteadyRow(v, dark) { asking = v }
            }
        }
        // Only when there's really something to fetch, and nothing else is going on.
        if (page.updateOffered && !page.busy) SettingsGroup {
            SettingsNextRow(if (starting) "Starting…" else "Update my areas", "A newer map is ready. Best on Wi-Fi.", Icons.Filled.Refresh, 0x0284C7) {
                if (starting) return@SettingsNextRow
                starting = true
                model.scope.launch { message = OfflineMaps.updateAll(); starting = false }
            }
        }
    }

    asking?.let { v ->
        AlertDialog(onDismissRequest = { asking = null },
            title = { Text("Remove ${v.name}?") },
            text = { Text("The map of this area will need signal again.") },
            confirmButton = { TextButton({ asking = null; remove(v) }) { Text("Remove") } },
            dismissButton = { TextButton({ asking = null }) { Text("Keep") } })
    }
}

/** One area: the same height and place whatever it's doing. */
@Composable
private fun SteadyRow(v: OfflineView, dark: Boolean, askRemove: () -> Unit) {
    val amber = Vela.warnText(dark)
    val size = OfflineMath.size(v.total)
    val (status, color) = when (v.phase) {
        OfflinePhase.STARTING -> "Starting…" to secondaryText
        OfflinePhase.DOWNLOADING -> tr("Downloading · %s% · %s", v.percent, ofTotal(v.have, v.total)) to secondaryText
        OfflinePhase.UPDATING -> tr("Updating · %s% · map still works offline", v.percent) to secondaryText
        OfflinePhase.REMOVING -> "Removing…" to secondaryText
        OfflinePhase.WAITING -> "Waiting for signal · carries on by itself" to amber
        OfflinePhase.READY -> (v.mapDate?.let { tr("Ready · %s · map from %s", size, it) } ?: tr("Ready · %s", size)) to secondaryText
    }
    Row(Modifier.fillMaxWidth().height(76.dp).alpha(if (v.phase == OfflinePhase.REMOVING) 0.5f else 1f)
        .padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(v.name, fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, name = true, modifier = Modifier.weight(1f, fill = false))
                // The size stays in view while the line under it is busy saying something else.
                if (v.phase != OfflinePhase.READY && v.phase != OfflinePhase.DOWNLOADING)
                    Text("  $size", fontSize = KType.footnote, color = secondaryText, maxLines = 1)
            }
            // One line always (rows keep their height): the translations are kept short to fit, "…" if one still doesn't.
            Text(status, fontSize = KType.footnote, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // The bar's room is kept even when there's no bar, so rows never change height.
            Box(Modifier.fillMaxWidth().padding(end = 8.dp).height(4.dp)) {
                val bar = when (v.phase) { OfflinePhase.DOWNLOADING, OfflinePhase.UPDATING -> Vela.accent(dark); OfflinePhase.WAITING -> amber; else -> null }
                if (bar != null) LinearProgressIndicator(progress = { v.percent / 100f }, modifier = Modifier.fillMaxSize().clip(CircleShape),
                    color = bar, trackColor = secondaryText.copy(alpha = 0.2f), gapSize = 0.dp, drawStopIndicator = {})
            }
        }
        Box(Modifier.size(52.dp).clip(CircleShape).then(if (v.phase == OfflinePhase.REMOVING) Modifier else Modifier.tap(askRemove)), contentAlignment = Alignment.Center) {
            if (v.phase != OfflinePhase.REMOVING) Icon(Icons.Filled.Delete, "Remove", tint = secondaryText)
        }
    }
}

/** One plain line under the list about what's going on. */
private fun offlineFooter(page: OfflinePageState): String {
    val phases = page.areas.map { it.phase }.toSet()
    return when {
        OfflinePhase.WAITING in phases -> "No signal at the moment. Kite carries on by itself when it's back."
        OfflinePhase.REMOVING in phases -> "The space it took is given back once it's gone."
        OfflinePhase.UPDATING in phases -> "Your current map keeps working offline until the update is done."
        OfflinePhase.DOWNLOADING in phases || OfflinePhase.STARTING in phases -> "It carries on while you use Kite and with the phone locked. Best on Wi-Fi."
        page.updateOffered -> "The map has changed since these were downloaded."
        else -> "With no signal, Kite still shows the map and the cameras inside these areas."
    }
}

/** What one area is doing, as the Offline maps page tells it. */
enum class OfflinePhase { STARTING, DOWNLOADING, UPDATING, REMOVING, WAITING, READY }

/** One area on the Offline maps page: always in the same place, with its size known. */
class OfflineView(
    val key: String, val name: String, val phase: OfflinePhase,
    /** The download's (or, while updating, the new copy's) percent: it never goes backwards. */
    val percent: Int,
    /** On the phone so far, and the whole area once done. */
    val have: Long, val total: Long,
    /** The day the map it holds was made, as "14 Dec" (null if unknown). */
    val mapDate: String?,
    /** How many pieces it is, for "Updating 46 areas". */
    val pieces: Int = 1,
    internal val rows: List<OfflineMaps.Row> = emptyList(),
) { val busy get() = phase != OfflinePhase.READY }

/** Everything the Offline maps page shows. */
class OfflinePageState(val areas: List<OfflineView>, val updateOffered: Boolean) {
    val busy get() = areas.any { it.busy }
}

private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
/** "20261214_190122_pt" → "14 Dec" (the month in the phone's language). */
internal fun mapDay(issue: String?): String? {
    val d = issue?.takeIf { it.length >= 8 && it.take(8).all(Char::isDigit) } ?: return null
    val m = d.substring(4, 6).toIntOrNull() ?: return null
    val month = months.getOrNull(m - 1) ?: return null
    val day = d.substring(6, 8).trimStart('0')
    // No "%s %s" pattern in the tables: it would match any two words. German writes "14. Dez".
    return if (I18n.lang == "de") "$day. ${tr(month)}" else "$day ${tr(month)}"
}

/** "0.9 / 2.2 GB", or "34 / 68 MB" (decimal comma and "Go" where the language uses them; no words to translate). */
internal fun ofTotal(have: Long, total: Long): String {
    val whole = OfflineMath.size(total)
    val part = if (total >= 1_000_000_000) fmt("%.1f", have / 1e9).let { if (I18n.lang == "en") it else it.replace('.', ',') }
        else "${have / 1_000_000}"
    return "$part / $whole"
}

/** The highest percent each area has shown, so a bar never steps back when pieces are counted again, or after a relaunch. */
private val shownPercent: MutableMap<String, Int> by lazy {
    // Read without the page subscribing to it: the page itself writes it while it draws.
    androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { AppSettings.offlineShown }.mapNotNull { e -> e.substringBeforeLast("=").takeIf { it != e }?.let { k -> e.substringAfterLast("=").toIntOrNull()?.let { k to it } } }
        .toMap(LinkedHashMap())
}
private fun showPercent(pk: String, raw: Int): Int {
    val was = shownPercent[pk] ?: 0
    if (raw <= was) return was
    shownPercent[pk] = raw
    AppSettings.offlineShown = shownPercent.entries.toList().takeLast(50).map { (k, v) -> "$k=$v" }
    return raw
}

/** Percent of [rows] when the whole is [parts] pieces: the ones still to come count as nought, sized like the average piece. */
private fun partPercent(rows: List<OfflineMaps.Row>, parts: Int): Int {
    if (rows.isEmpty()) return 0
    val weights = rows.map { it.need.coerceAtLeast(1) }
    val missing = (parts - rows.size).coerceAtLeast(0) * (weights.sum() / weights.size)
    val done = rows.indices.sumOf { i -> (if (rows[i].state == OfflineMaps.State.DONE) 100 else rows[i].percent) * weights[i] }
    return (done / (weights.sum() + missing)).toInt().coerceIn(0, 99)
}

/** Since when every piece of an area still to finish has been in error (a short blip isn't "no signal" either). */
private val erroredSince = mutableMapOf<String, Long>()
private fun stuck(key: String, error: Boolean): Boolean {
    if (!error) { erroredSince.remove(key); return false }
    return nowMillis() - erroredSince.getOrPut(key) { nowMillis() } > 30_000
}

/** The page's state from the downloads on the phone. */
internal fun offlinePageState(removingNow: Set<String>): OfflinePageState {
    val rows = OfflineMaps.rows
    val removing = AppSettings.offlineRemoving.toSet()
    val groups = rows.groupBy { it.area.group ?: ("one:" + it.area.id) }
        // In the order they were first downloaded: an update's newer copy (and clearing the old one) doesn't move the area.
        .entries.sortedBy { (_, list) -> list.minOf { it.area.since } }
    val areas = groups.map { (key, list) ->
        val entry = OfflineEntry(list[0].area.name, list)
        val newest = OfflineMaps.newest(list)
        val updating = list.size > newest.size
        val whole = newest.firstNotNullOfOrNull { it.area.whole }?.takeIf { it.size == 4 }
        val estimate = if (whole != null) OfflineMath.bytes(whole[0], whole[1], whole[2], whole[3])
            else newest.sumOf { OfflineMath.bytes(it.area.south, it.area.west, it.area.north, it.area.east) }
        // The map issue being fetched: an update makes its new copies one piece at a time, each with its
        // own time, so the bar is tied to the issue (a new update starts again from nought), not the time.
        val issue = newest.maxBy { it.area.madeAt }.area.tiles
        val fresh = if (updating) newest.filter { it.area.tiles == issue } else newest
        // Pieces not made yet count as nought: the old copies at 100% made the bar drop as each new one appeared.
        val parts = maxOf(newest.size, newest.maxOf { it.area.parts })
        val phase = when {
            key in removingNow || list.any { it.area.group != null && it.area.group in removing } -> OfflinePhase.REMOVING
            // Mid-update every new copy made so far can be done before the next one is made: still updating.
            entry.state == OfflineMaps.State.DONE && (!updating || fresh.size == newest.size) -> OfflinePhase.READY
            // A piece timing out while the others carry on isn't "no signal": only when none is getting anywhere.
            !Connectivity.online || stuck(key, newest.filter { it.state != OfflineMaps.State.DONE }
                .let { going -> going.isNotEmpty() && going.all { it.state == OfflineMaps.State.ERROR } }) -> OfflinePhase.WAITING
            updating -> OfflinePhase.UPDATING
            entry.bytes == 0L && entry.percent == 0 -> OfflinePhase.STARTING
            else -> OfflinePhase.DOWNLOADING
        }
        val pk = "$key/$issue"
        val raw = if (fresh.size == parts && !updating) entry.percent else partPercent(fresh, parts)
        val percent = if (phase == OfflinePhase.READY) 100 else showPercent(pk, raw)
        val have = if (updating) OfflineMaps.bytesOf(fresh) else entry.bytes
        OfflineView(key, entry.name, phase, percent, have,
            // The size an area has on the phone stays the same while it's updated or removed; only a first download is estimated.
            total = when {
                phase == OfflinePhase.READY || phase == OfflinePhase.REMOVING -> entry.bytes
                updating -> maxOf(OfflineMaps.bytesOf(list.filter { it !in fresh }), have)
                else -> maxOf(estimate, entry.bytes)
            },
            mapDate = mapDay(newest.firstNotNullOfOrNull { it.area.tiles }), pieces = newest.size, rows = list)
    }
    return OfflinePageState(areas, OfflineMaps.needsUpdate)
}

/** What the list shows: one download, with every piece of a big one as one line. */
class OfflineEntry(val name: String, val rows: List<OfflineMaps.Row>) {
    /** The newest copy of each piece (an update holds the old one until it's done); [rows] keeps both, for removing. */
    private val shown = OfflineMaps.newest(rows)
    val state: OfflineMaps.State = when {
        shown.all { it.state == OfflineMaps.State.DONE } -> OfflineMaps.State.DONE
        shown.any { it.state == OfflineMaps.State.ERROR } -> OfflineMaps.State.ERROR
        shown.any { it.state == OfflineMaps.State.DOWNLOADING || it.state == OfflineMaps.State.DONE } -> OfflineMaps.State.DOWNLOADING
        else -> OfflineMaps.State.WAITING
    }
    /** Weighted by each piece's size: the small sea-edge pieces of the UK made the bar jump ahead. */
    val percent: Int = if (state == OfflineMaps.State.DONE) 100 else OfflineMaps.percentOf(shown)
    val bytes: Long = OfflineMaps.bytesOf(shown)

    companion object {
        /** Single downloads stay as they are; pieces of one bigger download become one line, where its first piece sits. */
        fun of(rows: List<OfflineMaps.Row>): List<OfflineEntry> =
            rows.groupBy { it.area.group ?: "one:" + it.area.id }.map { (key, list) ->
                if (key.startsWith("one:")) OfflineEntry(list[0].area.name, list)
                else OfflineEntry(list[0].area.name, list)
            }
    }
}

/**
 * Choosing the area to keep: a frame over the live map. Whatever is inside it when Download is
 * pressed is what's fetched, so moving and zooming the map is the whole choice.
 */
@Composable
fun OfflinePicker(model: AppModel) {
    val dark = LocalDark.current
    var box by remember { mutableStateOf<DoubleArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // What was wrong was about the old frame.
    LaunchedEffect(box?.toList()?.map { (it * 1000).toInt() }) { error = null }
    val statusTop = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
    val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }

    fun leave() {
        OfflineMaps.picking = false
        model.settingsOpen = "offline"
        model.tab = AppTab.SETTINGS
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = 18.dp
        val top = statusTop + 84.dp
        val bottom = navBottom + 232.dp
        val shade = Color.Black.copy(alpha = if (dark) 0.5f else 0.35f)
        // The shade around the frame. Nothing here takes touches, so the map underneath still moves.
        Box(Modifier.fillMaxWidth().height(top).background(shade))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(bottom).background(shade))
        Box(Modifier.padding(top = top, bottom = bottom).width(side).fillMaxHeight().background(shade))
        Box(Modifier.align(Alignment.TopEnd).padding(top = top, bottom = bottom).width(side).fillMaxHeight().background(shade))
        Box(Modifier.fillMaxSize().padding(start = side, end = side, top = top, bottom = bottom).border(3.dp, Vela.accent(dark), RoundedCornerShape(6.dp)))

        Text("Move and zoom the map until the area you want is inside the frame", fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold,
            color = primaryText, textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = statusTop + 8.dp).padding(horizontal = 14.dp).glass(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp))

        // What the frame covers, read from the map a few times a second while it's being moved.
        val l = side.value; val t = top.value; val r = maxWidth.value - side.value; val b = maxHeight.value - bottom.value
        LaunchedEffect(l, t, r, b) {
            while (true) {
                val m = model.map
                val corners = listOf(ScreenPoint(l, t), ScreenPoint(r, t), ScreenPoint(l, b), ScreenPoint(r, b)).mapNotNull { m?.fromScreenLocation(it) }
                if (corners.size == 4 && !busy) box = doubleArrayOf(corners.minOf { it.lat }, corners.minOf { it.lng }, corners.maxOf { it.lat }, corners.maxOf { it.lng })
                delay(300)
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).padding(bottom = navBottom + 12.dp).fillMaxWidth()
            .glass(RoundedCornerShape(24.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val a = box
            val tooBig = a != null && OfflineMath.tooBig(a[0], a[1], a[2], a[3])
            Text("Offline map", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
            Text(error ?: when {
                busy -> "Starting the download"
                a == null -> "Getting the map ready"
                tooBig -> "That's bigger than Kite can keep. Zoom in a little."
                else -> OfflineMath.bytes(a[0], a[1], a[2], a[3]).let { b ->
                    if (b < 1_000_000_000L) "About ${OfflineMath.size(b)}. Best on Wi-Fi. It carries on while you use Kite."
                    else "About ${OfflineMath.size(b)}, so use Wi-Fi. It can take an hour or more, and keeps going with the phone locked."
                }
            }, fontSize = KType.subheadline, color = if (error != null || tooBig) (if (dark) Vela.closedDark else Vela.closed) else secondaryText)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Cancel", Icons.Filled.Close, modifier = Modifier.weight(1f)) { if (!busy) leave() }
                PillButton("Download", Icons.Filled.Download, filled = true, modifier = Modifier.weight(1.2f)) {
                    if (busy || a == null || tooBig) return@PillButton
                    busy = true; error = null
                    model.scope.launch {
                        val width = LatLng(a[0], a[1]).distanceTo(LatLng(a[0], a[3]))
                        val name = OfflineMaps.nameFor(LatLng((a[0] + a[2]) / 2, (a[1] + a[3]) / 2), width)
                        val failed = OfflineMaps.download(name, a[0], a[1], a[2], a[3])
                        busy = false
                        if (failed == null) leave() else error = failed
                    }
                }
            }
        }
    }
    BackHandler { if (!busy) leave() }
}
