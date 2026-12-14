package app.kite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.kite.AlertGlow
import app.kite.LocalDark
import app.kite.Navigator
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The screen's edge glowing in the colour of the camera or police report ahead ([AlertGlow]): a thin
 * bright line along the rounded edge, a soft coloured bloom and a white haze inward, and a deeper
 * glow along the top, where the warning is. It beats like a heart, quicker as you get closer and
 * quickest when you're too fast. Drawn over the map and under the panels; it takes no taps.
 */
@Composable
fun AlertEdgeGlow(nav: Navigator) {
    val dark = LocalDark.current
    var look by remember { mutableStateOf<AlertGlow.Look?>(null) }
    var rgb by remember { mutableStateOf<FloatArray?>(null) }
    var phase by remember { mutableStateOf(0.0) }
    LaunchedEffect(nav) {
        var last = 0L
        var cur: FloatArray? = null
        var ph = 0.0
        while (true) {
            withFrameMillis { ms ->
                val dt = if (last == 0L) 0.0 else ((ms - last) / 1000.0).coerceIn(0.0, 0.2)
                last = ms
                val l = AlertGlow.look(nav)
                if (l == null) {
                    cur = null
                    if (look != null) { look = null; rgb = null }
                } else {
                    val t = floatArrayOf(((l.rgb shr 16) and 0xFF) / 255f, ((l.rgb shr 8) and 0xFF) / 255f, (l.rgb and 0xFF) / 255f)
                    val c = cur
                    // The colour slides (yellow to red and back) over about half a second rather than snapping.
                    val k = min(1.0, dt / 0.45).toFloat()
                    val next = if (c == null) t else FloatArray(3) { c[it] + (t[it] - c[it]) * k }
                    cur = next
                    ph += dt / l.period
                    ph -= floor(ph)
                    look = l; rgb = next; phase = ph
                }
            }
        }
    }
    val l = look ?: return
    val c = rgb ?: return
    val col = Color(c[0], c[1], c[2])
    Canvas(Modifier.fillMaxSize()) { drawEdge(col, l, phase, dark) }
}

private fun DrawScope.drawEdge(col: Color, l: AlertGlow.Look, phase: Double, dark: Boolean) {
    val beat = (0.5 + 0.5 * sin(2 * PI * phase)).toFloat()
    val a = (l.alpha * (0.68f + 0.32f * beat)).coerceIn(0f, 1f)
    if (a < 0.01f) return
    val w = AlertGlow.width(l.near) * (0.85f + 0.3f * beat) * density
    val corner = 50.dp.toPx()
    // Rings stepping inward, fading as they go: a soft glow without a blur.
    fun rings(spanPx: Float, steps: Int, from: Float, color: (Float) -> Color) {
        val band = spanPx / steps
        for (i in 0 until steps) {
            val inset = from + i * band + band / 2
            val k = 1f - i.toFloat() / steps
            val sz = Size(size.width - 2 * inset, size.height - 2 * inset)
            if (sz.width <= 0 || sz.height <= 0) return
            drawRoundRect(color(k * k), Offset(inset, inset), sz, CornerRadius(max(corner - inset, 0f)), style = Stroke(band + 0.5f))
        }
    }
    // The top: the warning is ahead, so the glow comes over the top like light over a hill.
    val topH = 70.dp.toPx() + w * 9
    drawRect(Brush.verticalGradient(0f to col.copy(alpha = 0.5f * a), 0.45f to col.copy(alpha = 0.16f * a), 1f to Color.Transparent, endY = topH),
        size = Size(size.width, topH))
    // The white haze inward (at night only: by day it would just wash the map out).
    if (dark) rings(w * 5f, 14, w * 0.6f) { Color.White.copy(alpha = 0.2f * a * (0.4f + 0.6f * beat) * it) }
    else rings(w * 5f, 14, w * 0.6f) { col.copy(alpha = 0.14f * a * it) }
    // The coloured bloom, then the crisp line right on the edge.
    rings(w * 2.6f, 16, 0f) { col.copy(alpha = 0.9f * a * it) }
    val line = 2.5.dp.toPx()
    drawRoundRect(col.copy(alpha = a), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(corner), style = Stroke(line))
}
