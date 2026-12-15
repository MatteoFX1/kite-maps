package app.kite

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color as CColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import app.kite.core.Place
import app.kite.core.WazeAlert
import app.kite.map.Color
import app.kite.map.RectF
import app.kite.map.Style

/** Drawing onto an icon, with Android Canvas's names so the icon code reads as before. */
class IconCanvas internal constructor(private val c: androidx.compose.ui.graphics.Canvas) {
    fun save() = c.save()
    fun restore() = c.restore()
    fun translate(x: Float, y: Float) = c.translate(x, y)
    fun scale(x: Float, y: Float) = c.scale(x, y)
    fun drawRoundRect(r: RectF, rx: Float, ry: Float, p: Paint) = c.drawRoundRect(r.left, r.top, r.right, r.bottom, rx, ry, p)
    fun drawCircle(x: Float, y: Float, radius: Float, p: Paint) = c.drawCircle(Offset(x, y), radius, p)
    fun drawOval(r: RectF, p: Paint) = c.drawOval(r.left, r.top, r.right, r.bottom, p)
    fun drawRect(r: RectF, p: Paint) = c.drawRect(r.left, r.top, r.right, r.bottom, p)
    fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, p: Paint) = c.drawLine(Offset(x0, y0), Offset(x1, y1), p)
    fun drawPath(path: Path, p: Paint) = c.drawPath(path, p)
}

fun Path.arcTo(r: RectF, start: Float, sweep: Float, forceMoveTo: Boolean) = arcTo(r.rect(), start, sweep, forceMoveTo)

/** The images Kite's map layers draw: category pins, the red picked pin, the puck, route bubbles. */
object MapIcons {
    data class Kind(val name: String, val icon: ImageVector, val color: Int, val words: List<String>)

    private fun c(hex: Long, a: Float = 1f) = Color.argb((a * 255).toInt(), ((hex shr 16) and 0xFF).toInt(), ((hex shr 8) and 0xFF).toInt(), (hex and 0xFF).toInt())

    val kinds = listOf(
        Kind("cat-coffee", Icons.Filled.LocalCafe, c(0xE8710A), listOf("coffee", "cafe", "café", "bakery", "tea", "donut")),
        Kind("cat-food", Icons.Filled.Restaurant, c(0xE8453C), listOf("restaurant", "food", "pizza", "sushi", "burger", "grill", "bar", "pub", "diner", "taco", "bistro", "steak", "ramen", "noodle", "kitchen", "eatery", "sandwich", "chicken")),
        Kind("cat-gas", Icons.Filled.LocalGasStation, c(0x1A73E8), listOf("gas", "fuel", "petrol", "charging")),
        Kind("cat-shop", Icons.Filled.ShoppingCart, c(0x1A73E8), listOf("grocery", "supermarket", "store", "shop", "market", "mall", "pharmacy", "drugstore")),
        Kind("cat-hotel", Icons.Filled.Hotel, c(0xD01884), listOf("hotel", "motel", "inn", "lodging", "hostel", "resort")),
        Kind("cat-park", Icons.Filled.Park, c(0x188038), listOf("park", "garden", "trail", "playground", "beach")),
        Kind("cat-health", Icons.Filled.MedicalServices, c(0xC5221F), listOf("hospital", "clinic", "doctor", "dentist", "medical", "urgent")),
        Kind("cat-transit", Icons.Filled.Tram, c(0x12B5A5), listOf("station", "bus", "subway", "metro", "train", "airport")),
        Kind("cat-money", Icons.Filled.Payments, c(0x5F6368), listOf("atm", "bank")),
        Kind("cat-parking", Icons.Filled.LocalParking, c(0x1A73E8), listOf("parking", "garage")),
    )

    fun iconName(p: Place): String {
        val cat = (p.category ?: "").lowercase()
        // Stations first: a railway station's list of types can include a café or restaurant inside it.
        if (listOf("train", "railway", "rail station", "bus station", "bus_station", "subway", "transit", "transport", "airport", "tram", "ferry").any { cat.contains(it) }) return "cat-transit"
        // Short words only as whole words: "pub" was found inside "Public Transport" (stations got a
        // fork and knife), "bar" inside "barber", "inn" inside "dinner".
        return kinds.firstOrNull { k -> k.words.any { w -> if (w.length <= 4) Regex("\\b$w(s|es)?\\b").containsMatchIn(cat) else cat.contains(w) } }?.name ?: "cat-default"
    }

    /** The screen's density (pixels per dp), set by the map when it starts. */
    var density = 2.75f

    /** A bitmap [w] x [h] dp, drawn in dp units, at the screen's density. */
    private fun image(w: Float, h: Float, draw: (IconCanvas) -> Unit): ImageBitmap {
        val d = density
        val b = ImageBitmap((w * d).toInt().coerceAtLeast(1), (h * d).toInt().coerceAtLeast(1))
        val cv = IconCanvas(androidx.compose.ui.graphics.Canvas(b))
        cv.scale(d, d)
        draw(cv)
        return b
    }

    private enum class Fill { FILL, STROKE }

    private fun paint(color: Int, style: Fill = Fill.FILL, width: Float = 0f) = Paint().apply {
        isAntiAlias = true
        this.color = CColor(color); this.style = if (style == Fill.STROKE) PaintingStyle.Stroke else PaintingStyle.Fill
        strokeWidth = width; strokeJoin = StrokeJoin.Round; strokeCap = StrokeCap.Round
    }

    /** Draws a Material icon (24-unit art) filling [r]. */
    fun drawIcon(cv: IconCanvas, icon: ImageVector, r: RectF, color: Int) {
        val p = paint(color)
        cv.save()
        cv.translate(r.left, r.top)
        cv.scale(r.width() / icon.viewportWidth, r.height() / icon.viewportHeight)
        fun walk(g: VectorGroup) {
            for (n in g) when (n) {
                is VectorPath -> {
                    val path = PathParser().addPathNodes(n.pathData).toPath()
                    path.fillType = n.pathFillType
                    cv.drawPath(path, p)
                }
                is VectorGroup -> walk(n)
            }
        }
        walk(icon.root)
        cv.restore()
    }

    /** The dark edge round Kite's own map marks: near-black by night, deep teal by day. */
    private fun ink(dark: Boolean) = if (dark) c(0x0E1522) else c(0x0B5E55)
    private fun teal(dark: Boolean) = if (dark) c(0x6AD2C0) else c(0x19B5A2)
    private val markerInk = c(0x0E1522)

    fun register(style: Style, dark: Boolean) {
        for (k in kinds) style.addImage(k.name, smallMarker(k.icon, soft(k.color)))
        style.addImage("cat-default", smallMarker(Icons.Filled.Place, c(0xFF7A6B)))
        style.addImage("pin-selected", bigMarker(teal(dark)) { cv -> cv.drawCircle(22f, 21f, 5.5f, paint(markerInk)) })
        style.addImage("pin-dest", bigMarker(teal(dark)) { cv -> drawIcon(cv, Icons.Filled.SportsScore, RectF(12f, 11f, 32f, 31f), markerInk) })
        style.addImage("pin-origin", originDot(dark))
        style.addImage("puck", puck(dark))
        style.addImage("route-arrow", routeArrow(dark))
        style.addImage("me-dot", meDot())
        style.addImage("me-cone", meCone(26f))
        style.addImage("me-cone-wide", meCone(46f))
        style.addImage("me-heading", meHeading())
        // The picked route's time in a teal pill with a dark edge, like the street-name pill; the
        // others dark by night and white by day, with a quiet edge.
        style.addImage("bubble-sel", bubble(teal(dark), ink(dark), 2.5f))
        style.addImage("bubble-alt", if (dark) bubble(c(0x0E1522), c(0x5A6684), 2f) else bubble(Color.WHITE, c(0x8E98AA), 2f))
        style.addImage("road-pill", bubble(teal(dark), ink(dark), 2.5f))
        style.addImage("cam-speed", marker(c(0xFF9F1C), 1.12f) { cv -> speedCameraGlyph(cv, markerInk, Color.WHITE) })
        style.addImage("cam-red", marker(c(0xE5484D)) { cv -> redLightCameraGlyph(cv, markerInk, Color.WHITE) })
        style.addImage("cam-plate", marker(c(0xB79CFF)) { cv -> plateCameraGlyph(cv, markerInk, Color.WHITE) })
        style.addImage("cam-surveillance", marker(c(0x5FD08A)) { cv -> drawIcon(cv, Icons.Filled.Videocam, RectF(12f, 12f, 34f, 34f), markerInk) })
        style.addImage("traffic-light", trafficLight())
        style.addImage("level-crossing", levelCrossing())
        // Live camera photos: sky blue for road cameras, violet for Windy's scenic webcams.
        style.addImage("livecam-road", smallMarker(Icons.Filled.Videocam, c(0x6FA8FF)))
        style.addImage("livecam-web", smallMarker(Icons.Filled.Landscape, c(0xB79CFF)))
        for (k in WazeAlert.Kind.entries) style.addImage("waze-${k.key}", marker(c(wazeMarkerColor(k))) { cv -> drawIcon(cv, wazeIcon(k), RectF(12f, 12f, 34f, 34f), markerInk) })
        style.addImage("pin-stop", smallMarker(Icons.Filled.RadioButtonChecked, c(0x9AA6C4)))
        style.addImage("mine-home", smallMarker(Icons.Filled.Home, c(0x6FA8FF)))
        style.addImage("mine-work", smallMarker(Icons.Filled.Work, c(0xD9A68C)))
        style.addImage("mine-parking", smallMarker(Icons.Filled.LocalParking, c(0x6FA8FF)))
        style.addImage("mine-saved", smallMarker(Icons.Filled.Bookmark, c(0x5FD08A)))
    }

    /** The softer colour a place kind gets on the map (its marker's ring). */
    private fun soft(color: Int): Int = when (color) {
        c(0xE8710A) -> c(0xFFB067); c(0xE8453C) -> c(0xFF7A6B); c(0x1A73E8) -> c(0x6FA8FF); c(0xD01884) -> c(0xFF7AC0)
        c(0x188038) -> c(0x5FD08A); c(0xC5221F) -> c(0xFF5D5D); c(0x12B5A5) -> c(0x6AD2C0); c(0x5F6368) -> c(0x9AA6C4)
        else -> color
    }

    /** A report's colour on the map: the same family as on the panels, a little softer for the dark map. */
    fun wazeMarkerColor(k: WazeAlert.Kind): Long = when (k) {
        WazeAlert.Kind.POLICE -> 0x5B9DFF
        WazeAlert.Kind.ACCIDENT, WazeAlert.Kind.JAM -> 0xFF5D5D
        WazeAlert.Kind.HAZARD -> 0xFFB547
        WazeAlert.Kind.WEATHER -> 0x4CC9B8
        WazeAlert.Kind.ROADWORKS -> 0xFF8A3D
        WazeAlert.Kind.CLOSURE -> 0xE8476A
    }

    /**
     * A small marker standing on its spot (the image's bottom middle): a dark teardrop, a ring in
     * [color], white inside, and a dark glyph drawn in the same 46-unit space as the panel badges.
     */
    private fun marker(color: Int, k: Float = 1f, glyph: (IconCanvas) -> Unit) = image(44f * k, 56f * k) { cv ->
        cv.scale(k, k)
        markerBody(cv, color)
        cv.save(); cv.translate(22f - 23f * 0.82f, 21f - 23f * 0.82f); cv.scale(0.82f, 0.82f)
        glyph(cv)
        cv.restore()
    }

    private fun markerBody(cv: IconCanvas, color: Int) {
        val tail = Path().apply { moveTo(22f, 54f); lineTo(12f, 37f); lineTo(32f, 37f); close() }
        cv.drawPath(tail, paint(markerInk))
        cv.drawCircle(22f, 21f, 20f, paint(markerInk))
        cv.drawCircle(22f, 21f, 17.3f, paint(color))
        cv.drawCircle(22f, 21f, 13.2f, paint(Color.WHITE))
    }

    /** A place's marker: the same build, a little smaller than a report's. */
    private fun smallMarker(icon: ImageVector, color: Int) = image(44f * 0.8f, 56f * 0.8f) { cv ->
        cv.scale(0.8f, 0.8f)
        markerBody(cv, color)
        drawIcon(cv, icon, RectF(13f, 12f, 31f, 30f), markerInk)
    }

    /** The picked place or the end of the route: the biggest marker, in Kite's teal. Its glyph is drawn in the marker's own 44 x 56 space. */
    private fun bigMarker(color: Int, glyph: (IconCanvas) -> Unit) = image(44f * 1.15f, 56f * 1.15f) { cv ->
        cv.scale(1.15f, 1.15f)
        markerBody(cv, color)
        glyph(cv)
    }

    private fun speedCameraGlyph(cv: IconCanvas, fg: Int, bg: Int) {
        cv.drawRoundRect(RectF(15f, 12f, 31f, 32f), 3f, 3f, paint(fg))
        cv.drawCircle(23f, 20f, 4.6f, paint(bg))
        cv.drawCircle(23f, 20f, 2f, paint(fg))
        cv.drawRect(RectF(18f, 26.5f, 28f, 29.5f), paint(bg))
    }

    /** A red light camera: a small set of traffic lights. */
    private fun redLightCameraGlyph(cv: IconCanvas, fg: Int, bg: Int) {
        cv.drawRoundRect(RectF(16.5f, 9.5f, 29.5f, 36.5f), 5f, 5f, paint(fg))
        for (y in listOf(15.5f, 23f, 30.5f)) cv.drawCircle(23f, y, 2.7f, paint(bg))
    }

    private fun plateCameraGlyph(cv: IconCanvas, fg: Int, bg: Int) {
        val w = paint(fg)
        cv.drawRoundRect(RectF(12f, 18f, 30f, 27f), 2f, 2f, w)
        cv.drawCircle(31f, 22.5f, 4.2f, w)
        cv.drawCircle(31f, 22.5f, 2f, paint(bg))
        val arm = paint(fg, Fill.STROKE, 2.4f).apply { strokeCap = StrokeCap.Butt }
        cv.drawLine(17f, 18f, 17f, 12f, arm)
        cv.drawLine(12f, 12f, 24f, 12f, arm)
    }

    /** The speed camera badge on the panels (the map uses a marker). */
    fun speedCamera() = badge(c(0xEF6C00)) { cv, amber -> speedCameraGlyph(cv, Color.WHITE, amber) }

    fun trafficLight() = image(14f, 30f) { cv ->
        cv.drawRoundRect(RectF(0f, 0f, 14f, 30f), 5f, 5f, paint(Color.WHITE))
        cv.drawRoundRect(RectF(1.5f, 1.5f, 12.5f, 28.5f), 4f, 4f, paint(c(0x263238)))
        listOf(0xFF3B30L, 0xFFB300L, 0x34C759L).forEachIndexed { i, col -> cv.drawOval(RectF(3.5f, 3.5f + i * 8, 10.5f, 10.5f + i * 8), paint(c(col))) }
    }

    /** A railway level crossing: the red cross of the UK's warning sign, on a white tile. */
    fun levelCrossing() = image(26f, 26f) { cv ->
        cv.drawRoundRect(RectF(1f, 2f, 25f, 26f), 7f, 7f, paint(c(0x000000, 0.18f)))
        cv.drawRoundRect(RectF(1f, 1f, 25f, 25f), 7f, 7f, paint(Color.WHITE))
        val red = paint(c(0xC62828), Fill.STROKE, 3.4f)
        cv.drawLine(7f, 7f, 19f, 19f, red)
        cv.drawLine(19f, 7f, 7f, 19f, red)
    }

    fun redLightCamera() = badge(c(0xD32F2F)) { cv, red -> redLightCameraGlyph(cv, Color.WHITE, red) }

    fun plateCamera() = badge(c(0x7B1FA2)) { cv, purple -> plateCameraGlyph(cv, Color.WHITE, purple) }

    fun wazeIcon(k: WazeAlert.Kind): ImageVector = when (k) {
        WazeAlert.Kind.POLICE -> Icons.Filled.Shield
        WazeAlert.Kind.ACCIDENT -> Icons.Filled.CarCrash
        WazeAlert.Kind.HAZARD -> Icons.Filled.Warning
        WazeAlert.Kind.WEATHER -> Icons.Filled.Cloud
        WazeAlert.Kind.ROADWORKS -> Icons.Filled.Construction
        WazeAlert.Kind.CLOSURE -> Icons.Filled.Block
        WazeAlert.Kind.JAM -> Icons.Filled.Traffic
    }

    fun wazeColor(k: WazeAlert.Kind): Long = when (k) {
        WazeAlert.Kind.POLICE -> 0x1E88E5
        WazeAlert.Kind.ACCIDENT, WazeAlert.Kind.JAM -> 0xD93025
        WazeAlert.Kind.HAZARD -> 0xF29900
        WazeAlert.Kind.WEATHER -> 0x00897B
        WazeAlert.Kind.ROADWORKS -> 0xE8710A
        WazeAlert.Kind.CLOSURE -> 0xB71C1C
    }

    fun waze(k: WazeAlert.Kind) = badge(c(wazeColor(k))) { cv, _ -> drawIcon(cv, wazeIcon(k), RectF(12f, 12f, 34f, 34f), Color.WHITE) }

    /** A 46-unit badge drawn at 34.5 dp: white rim, colored field, then the glyph. */
    private fun badge(color: Int, glyph: (IconCanvas, Int) -> Unit) = image(34.5f, 34.5f) { cv ->
        cv.scale(0.75f, 0.75f)
        cv.drawRoundRect(RectF(2f, 2f, 44f, 44f), 11f, 11f, paint(Color.WHITE))
        cv.drawRoundRect(RectF(4.5f, 4.5f, 41.5f, 41.5f), 9f, 9f, paint(color))
        glyph(cv, color)
    }

    /** Where a route starts: a small white disc with a teal heart and a dark edge. */
    private fun originDot(dark: Boolean) = image(26f, 26f) { cv ->
        cv.drawCircle(13f, 13f, 12.5f, paint(ink(dark)))
        cv.drawCircle(13f, 13f, 9.8f, paint(Color.WHITE))
        cv.drawCircle(13f, 13f, 4.6f, paint(teal(dark)))
    }

    /** The car while navigating: a round disc with a dark edge, a teal ring and a dark arrow on white, pointing up. */
    fun puck(dark: Boolean) = image(80f, 80f) { cv ->
        cv.drawCircle(40f, 40f, 36f, paint(ink(dark)))
        cv.drawCircle(40f, 40f, 32f, paint(teal(dark)))
        cv.drawCircle(40f, 40f, 26f, paint(Color.WHITE))
        val arrow = Path().apply { moveTo(40f, 21f); lineTo(55f, 54f); lineTo(40f, 46f); lineTo(25f, 54f); close() }
        cv.drawPath(arrow, paint(ink(dark)))
    }

    /** The small arrow printed along the route line (drawn pointing up, the map turns it): teal on the white night line, white on the navy day line. */
    fun routeArrow(dark: Boolean) = image(20f, 20f) { cv ->
        val p = Path().apply { moveTo(4.5f, 13.5f); lineTo(10f, 7f); lineTo(15.5f, 13.5f) }
        cv.drawPath(p, paint(if (dark) c(0x16A593) else Color.WHITE, Fill.STROKE, 3.2f))
    }

    /** You, off a route: Kite's teal dot in a white ring, with a soft shadow. */
    fun meDot() = image(26f, 26f) { cv ->
        cv.drawOval(RectF(2f, 3f, 24f, 25f), paint(c(0x000000, 0.18f)))
        cv.drawOval(RectF(2f, 2f, 24f, 24f), paint(Color.WHITE))
        cv.drawOval(RectF(5.5f, 5.5f, 20.5f, 20.5f), paint(c(0x14B8A6)))
    }

    /** The pointer round your dot, the way you're going (drawn pointing up, the map turns it). */
    fun meHeading() = image(48f, 48f) { cv ->
        val p = Path().apply { moveTo(24f, 2f); lineTo(32f, 14f); quadraticTo(24f, 10f, 16f, 14f); close() }
        cv.drawPath(p, paint(c(0x14B8A6)))
    }

    /**
     * The soft beam from your dot the way the phone points (drawn pointing up, the map turns it),
     * [half] degrees either side: wider when the compass is unsure. Its tip is the image's middle,
     * so it sits on the dot.
     */
    fun meCone(half: Float) = image(120f, 120f) { cv ->
        val r = 58f
        val p = Path().apply {
            moveTo(60f, 60f)
            arcTo(RectF(60f - r, 60f - r, 60f + r, 60f + r), -90f - half, half * 2, false)
            close()
        }
        val teal = CColor(c(0x14B8A6))
        val shade = Paint().apply {
            isAntiAlias = true
            shader = RadialGradientShader(Offset(60f, 60f), r, listOf(teal.copy(alpha = 0.5f), teal.copy(alpha = 0.22f), teal.copy(alpha = 0f)), listOf(0f, 0.55f, 1f))
        }
        cv.drawPath(p, shade)
    }

    /** A pill for the route time bubbles and the next road's name; MapLibre stretches it to fit the text. */
    private fun bubble(fill: Int, stroke: Int, edge: Float) = image(30f, 26f) { cv ->
        val r = RectF(1.5f, 1.5f, 28.5f, 24.5f)
        cv.drawRoundRect(r, 11.5f, 11.5f, paint(fill))
        cv.drawRoundRect(r, 11.5f, 11.5f, paint(stroke, Fill.STROKE, edge))
    }

    /** The puck again, for after a light/dark switch. */
    fun swapPuck(style: Style, dark: Boolean) { style.addImage("puck", puck(dark)) }
}
