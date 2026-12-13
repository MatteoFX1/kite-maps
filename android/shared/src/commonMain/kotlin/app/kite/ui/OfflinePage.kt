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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

/** Settings › Offline maps: the areas on the phone, how far each download has got, and a way to add one. */
@Composable
fun OfflineSettings(model: AppModel) {
    val dark = LocalDark.current
    val rows = OfflineMaps.rows
    var message by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<OfflineEntry?>(null) }
    var updating by remember { mutableStateOf(false) }
    var askUk by remember { mutableStateOf(false) }
    var startingUk by remember { mutableStateOf(false) }

    SettingsGroup(footer = "With no signal, Kite still shows the map and the cameras inside the areas you keep. Working out a new route still needs signal.") {
        SettingsNextRow("Download an area", "Choose it on the map", Icons.Filled.Download, 0x0F766E) {
            message = null
            OfflineMaps.picking = true
            model.tab = AppTab.MAP
        }
        if (!OfflineMaps.hasUk) {
            HorizontalDivider(Modifier.padding(start = 16.dp))
            SettingsNextRow(if (startingUk) "Starting the download" else "Download the whole UK",
                "About ${OfflineMath.size(OfflineMath.ukBytes)} · best on Wi-Fi", Icons.Filled.Public, 0x0F766E) {
                if (!startingUk) { message = null; askUk = true }
            }
        }
    }
    (if (OfflineMaps.broken) "Offline maps couldn't start on this phone." else message)?.let { Text(it, fontSize = KType.footnote, color = if (dark) Vela.closedDark else Vela.closed, modifier = Modifier.padding(horizontal = 16.dp)) }

    if (rows.isNotEmpty()) {
        SettingsGroup("On this phone") {
            OfflineEntry.of(rows).forEachIndexed { i, entry ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).tap { entry.rows.filter { it.state == OfflineMaps.State.ERROR }.forEach { OfflineMaps.retry(it) } }
                    .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(entry.name, fontSize = KType.body, fontWeight = FontWeight.Bold, color = primaryText)
                        val status = when (entry.state) {
                            OfflineMaps.State.DONE -> "Ready · ${OfflineMath.size(entry.bytes)}"
                            OfflineMaps.State.DOWNLOADING -> "Downloading · ${entry.percent}%" +
                                (if (entry.rows.size > 1) " · ${OfflineMath.size(entry.bytes)}" else "")
                            OfflineMaps.State.ERROR -> "Stopped. Tap to carry on"
                            else -> "Starting"
                        }
                        Text(status, fontSize = KType.footnote, color = if (entry.state == OfflineMaps.State.ERROR) (if (dark) Vela.closedDark else Vela.closed) else secondaryText)
                        if (entry.state != OfflineMaps.State.DONE) LinearProgressIndicator(progress = { entry.percent / 100f },
                            modifier = Modifier.fillMaxWidth().padding(end = 8.dp).height(6.dp).clip(CircleShape), color = Vela.accent(dark), trackColor = secondaryText.copy(alpha = 0.2f), gapSize = 0.dp, drawStopIndicator = {})
                    }
                    Box(Modifier.size(52.dp).clip(CircleShape).tap { removing = entry }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Delete, "Remove", tint = secondaryText)
                    }
                }
            }
        }
        SettingsGroup(footer = if (OfflineMaps.needsUpdate) "The map has changed since these were downloaded. Update them when you're on Wi-Fi."
            else "The map is refreshed about once a week. Update fetches your areas again, best on Wi-Fi.") {
            SettingsNextRow(if (updating) "Starting the update" else "Update my areas", null, Icons.Filled.Refresh, 0x0284C7) {
                if (updating) return@SettingsNextRow
                updating = true
                model.scope.launch { message = OfflineMaps.updateAll(); updating = false }
            }
        }
    }

    removing?.let { entry ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text("Remove ${entry.name}?") },
            text = { Text("The map of this area will need signal again.") },
            confirmButton = { TextButton({ removing = null; model.scope.launch { OfflineMaps.remove(entry.rows) } }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Keep") } })
    }

    if (askUk) {
        val noRoom = remember { OfflineMaps.ukRoomProblem() }
        AlertDialog(onDismissRequest = { askUk = false },
            title = { Text(if (noRoom != null) "Not enough space" else "Download the whole UK?") },
            text = { Text(noRoom ?: ("About ${OfflineMath.size(OfflineMath.ukBytes)}, so best on Wi-Fi. It can take up to an hour. " +
                "It carries on while you use Kite, and picks up where it left off if it gets cut off.")) },
            confirmButton = {
                if (noRoom != null) TextButton({ askUk = false }) { Text("OK") }
                else TextButton({
                    askUk = false; startingUk = true
                    model.scope.launch { message = OfflineMaps.downloadUk(); startingUk = false }
                }) { Text("Download") }
            },
            dismissButton = { if (noRoom == null) TextButton({ askUk = false }) { Text("Not now") } })
    }
}

/** What the list shows: one download, or every piece of the whole UK as one line. */
class OfflineEntry(val name: String, val rows: List<OfflineMaps.Row>) {
    val state: OfflineMaps.State = when {
        rows.all { it.state == OfflineMaps.State.DONE } -> OfflineMaps.State.DONE
        rows.any { it.state == OfflineMaps.State.ERROR } -> OfflineMaps.State.ERROR
        rows.any { it.state == OfflineMaps.State.DOWNLOADING || it.state == OfflineMaps.State.DONE } -> OfflineMaps.State.DOWNLOADING
        else -> OfflineMaps.State.WAITING
    }
    val percent: Int = if (state == OfflineMaps.State.DONE) 100 else (rows.sumOf { it.percent } / rows.size.coerceAtLeast(1)).coerceAtMost(99)
    val bytes: Long = rows.sumOf { it.bytes }

    companion object {
        /** Single downloads stay as they are; pieces of one bigger download become one line, where its first piece sits. */
        fun of(rows: List<OfflineMaps.Row>): List<OfflineEntry> =
            rows.groupBy { it.area.group ?: "one:" + it.area.id }.map { (key, list) ->
                if (key.startsWith("one:")) OfflineEntry(list[0].area.name, list)
                else OfflineEntry(if (key == OfflineMaps.UK) "Whole UK" else key, list)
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
                tooBig -> "That's too big for one area. Zoom in a little, or use Download the whole UK in Settings, Offline maps."
                else -> "About ${OfflineMath.size(OfflineMath.bytes(a[0], a[1], a[2], a[3]))}. Best on Wi-Fi. It carries on while you use Kite."
            }, fontSize = KType.subheadline, color = if (error != null || tooBig) (if (dark) Vela.closedDark else Vela.closed) else secondaryText)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Cancel", Icons.Filled.Close, modifier = Modifier.weight(1f)) { if (!busy) leave() }
                PillButton("Download", Icons.Filled.Download, filled = true, modifier = Modifier.weight(1.4f)) {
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
