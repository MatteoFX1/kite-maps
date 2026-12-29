package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Rows the trip's places sit in, each with a handle to drag it up or down (GitHub #110). The row
 * being dragged lifts and follows the finger; the others slide out of its way; letting go moves it
 * there ([onMove] from, to). Screen readers get "Move up" and "Move down" on each handle instead.
 */
@Composable
fun ReorderColumn(ids: List<String>, onMove: (Int, Int) -> Unit, modifier: Modifier = Modifier,
                  item: @Composable (index: Int, handle: Modifier, lifted: Boolean) -> Unit) {
    val count = ids.size
    val dark = LocalDark.current
    val haptics = LocalHapticFeedback.current
    val move by rememberUpdatedState(onMove)
    var dragging by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    // The list changed under a drag (a stop reached on the way, an order put back): that drag is over,
    // or letting go would move whichever place now sits where the dragged one was.
    LaunchedEffect(ids) { dragging = -1; offset = 0f; heights.keys.retainAll { it < count } }
    // Where the lifted row would land now: past half of the next row's height, it takes that row's place.
    fun target(): Int {
        val from = dragging
        if (from !in 0 until count) return -1
        var t = from; var off = offset
        if (off > 0) {
            while (t + 1 < count && off > (heights[t + 1] ?: 0) / 2f) { off -= heights[t + 1] ?: 0; t++ }
        } else {
            while (t - 1 >= 0 && -off > (heights[t - 1] ?: 0) / 2f) { off += heights[t - 1] ?: 0; t-- }
        }
        return t
    }
    Column(modifier) {
        val to = target()
        for (i in 0 until count) {
            val lifted = i == dragging
            val h = heights[dragging] ?: 0
            val shift = when {
                dragging < 0 || lifted -> 0
                i in (dragging + 1)..to -> -h
                i in to until dragging -> h
                else -> 0
            }
            // Straight to their place, not animated: a row eased there would jump back a row once it's dropped.
            val slide = shift
            val handle = Modifier
                .semantics {
                    contentDescription = I18n.tr("Drag to change the order")
                    customActions = listOfNotNull(
                        if (i > 0) CustomAccessibilityAction(I18n.tr("Move up")) { move(i, i - 1); true } else null,
                        if (i < count - 1) CustomAccessibilityAction(I18n.tr("Move down")) { move(i, i + 1); true } else null,
                    )
                }
                .pointerInput(i, ids) {
                    try {
                        detectVerticalDragGestures(
                            onDragStart = { dragging = i; offset = 0f; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragEnd = {
                                val from = dragging; val end = target()
                                dragging = -1; offset = 0f
                                if (from >= 0 && end >= 0 && end != from) move(from, end)
                            },
                            onDragCancel = { dragging = -1; offset = 0f },
                        ) { change, dy -> change.consume(); offset += dy }
                    } finally {
                        // Stopped mid-drag (the list changed): nothing stays lifted.
                        if (dragging == i) { dragging = -1; offset = 0f }
                    }
                }
            key(ids[i]) { Box(Modifier.fillMaxWidth().onSizeChanged { heights[i] = it.height }.zIndex(if (lifted) 1f else 0f)
                .offset { IntOffset(0, if (lifted) offset.roundToInt() else slide) }
                .then(if (lifted) Modifier.shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(Vela.surface(dark)) else Modifier)) {
                item(i, handle, lifted)
            } }
        }
    }
}

/** The grip on the right of a row: big enough to find with a thumb, and only for dragging. */
@Composable
fun DragGrip(handle: Modifier) {
    Box(handle.size(48.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.DragHandle, null, tint = secondaryText, modifier = Modifier.size(26.dp))
    }
}

/** Where a place comes in the trip: its number for a stop, the red pin for where it ends. */
@Composable
fun StopMarker(index: Int, last: Boolean) {
    if (last) Icon(Icons.Filled.Place, null, tint = Vela.closed, modifier = Modifier.size(18.dp))
    else Box(Modifier.size(18.dp).clip(CircleShape).background(secondaryText), contentAlignment = Alignment.Center) {
        Text("${index + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** "Best order": the stops in the quickest order, with the answer said for a moment after. */
@Composable
fun BestOrderButton(busy: Boolean, onClick: () -> Unit) {
    val dark = LocalDark.current
    Row(Modifier.heightIn(min = 44.dp).clip(CircleShape).tap { if (!busy) onClick() }.padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Vela.accentText(dark))
        else Icon(Icons.Filled.Route, null, tint = Vela.accentText(dark), modifier = Modifier.size(20.dp))
        Text("Best order", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Vela.accentText(dark), maxLines = 1)
    }
}

/**
 * While driving, in "Your trip": the stops still ahead and where the trip ends, to put in another
 * order (Matteo 2026-12-29: on the way too). Each move asks for the route in the new order at once.
 * Bigger than the route screen's rows, with a one-tap "up" arrow too, for a phone in a holder.
 */
@Composable
fun DriveStopsCard(nav: Navigator) {
    val dark = LocalDark.current
    val scope = rememberCoroutineScope()
    val places = nav.stops + nav.destination
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(note) { if (note != null) { delay(6000); note = null } }
    fun apply(list: List<Place>) { note = null; nav.reorder(list) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Vela.surface(dark)).padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Your stops", fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText, modifier = Modifier.weight(1f))
            if (nav.stops.size >= 2) BestOrderButton(busy) {
                busy = true
                scope.launch {
                    val best = nav.quickestOrder()
                    busy = false
                    note = when {
                        best == null -> "Couldn't work out the quickest order just now"
                        best.map { it.id } == (nav.stops + nav.destination).map { it.id } -> "Your stops are already in the quickest order"
                        else -> { apply(best); null }
                    }
                }
            }
        }
        ReorderColumn(places.map { it.id }, { from, to -> apply(StopOrder.move(places, from, to)) }) { i, handle, _ ->
            Column {
                if (i > 0) HorizontalDivider(Modifier.padding(start = 46.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StopMarker(i, i == places.size - 1)
                    Text(places[i].name, fontSize = KType.body, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), name = true)
                    if (i > 0) Box(Modifier.size(48.dp).clip(CircleShape).background(Vela.chip(dark)).tap { apply(StopOrder.move(places, i, i - 1)) },
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.ArrowUpward, I18n.tr("Move up"), tint = primaryText, modifier = Modifier.size(22.dp))
                    }
                    DragGrip(handle)
                }
            }
        }
        // "No signal" and the like go after a while: the signal may be back, and the order is as shown.
        val failed = nav.reorderFailed
        LaunchedEffect(failed) { if (failed != null) { delay(8000); if (nav.reorderFailed == failed) nav.reorderFailed = null } }
        val status = when {
            nav.reordering -> "Finding the route in this order…"
            else -> nav.reorderFailed ?: note
        }
        if (status != null) Text(status, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = secondaryText,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    }
}
