package app.kite.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.max
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.material3.LocalTextStyle
import app.kite.core.I18n

/**
 * Every plain bit of text Kite shows goes through here (it stands in for Material's Text, same
 * settings), so the screens come out in the phone's language without each one asking ([I18n]).
 * Names of places, streets and reviews pass through unchanged: only sentences Kite knows change.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
    /** Someone else's words (a place's name, an address, a review, its author): shown as written, so a
     *  shop called "Next" doesn't read "Siguiente". Only the few names Kite makes itself are translated. */
    name: Boolean = false,
    /** Shrinks the text (never grows it) so its longest word fits the width, or with [fitLine] the whole
     *  text on one line: a small phone at the biggest text sizes then never breaks "Overview" into "Overvi/ew". */
    fitWords: Boolean = false,
    fitLine: Boolean = false,
) {
    val shown = if (name && text !in kiteNames) text else I18n.tr(text)
    if (!fitWords && !fitLine) {
        androidx.compose.material3.Text(shown, modifier, color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily,
            letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight, overflow = overflow,
            softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout, style = style)
        return
    }
    // The width on offer is read while laying out and the size worked out from it on the next pass: no
    // subcomposition, so it also works inside rows that ask for their children's natural height.
    var room by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val base = style.merge(TextStyle(fontSize = fontSize, fontWeight = fontWeight, fontStyle = fontStyle, fontFamily = fontFamily, letterSpacing = letterSpacing))
    val size = if (room <= 0 || !base.fontSize.isSp) base.fontSize else {
        val parts = if (fitLine) listOf(shown) else shown.split(' ', '\n').filter { it.isNotEmpty() }
        fun widest(sp: Float) = parts.maxOfOrNull { measurer.measure(it, base.copy(fontSize = sp.sp), maxLines = 1, softWrap = false).size.width } ?: 0
        // Step down until it really fits: Android grows big text sizes less than in proportion, so one
        // proportional guess still came out a letter too wide. A hair of room to spare for rounding.
        var sp = base.fontSize.value
        val floor = sp * 0.4f
        // And the whole text within its lines: "Auf der Route suchen" lost "suchen" on two lines.
        fun tooTall(sp: Float) = maxLines != Int.MAX_VALUE && !fitLine && measurer.measure(shown, base.copy(fontSize = sp.sp),
            maxLines = maxLines, constraints = androidx.compose.ui.unit.Constraints(maxWidth = room)).hasVisualOverflow
        while (sp > floor && (widest(sp) * 1.03f > room || tooTall(sp))) sp = max(floor, sp * 0.93f)
        sp.sp
    }
    androidx.compose.material3.Text(shown, modifier.layout { m, c ->
        if (c.hasBoundedWidth && c.maxWidth != room) room = c.maxWidth
        val p = m.measure(c)
        layout(p.width, p.height) { p.place(0, 0) }
    }, color, fontSize = size, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily,
        letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight, overflow = overflow,
        softWrap = softWrap, maxLines = maxLines, minLines = minLines, onTextLayout = onTextLayout, style = style)
}

/** Names Kite gives places itself, which do follow the phone's language. */
private val kiteNames = setOf("Parked car", "Dropped pin", "Home", "Work", "Your location", "Car park", "Set")

/** A place's name as shown anywhere, the map too: as written, unless it's one Kite gave it itself. */
fun placeName(name: String): String = if (name in kiteNames) I18n.tr(name) else name

/**
 * Icons' spoken labels (VoiceOver, TalkBack) in the phone's language, like [Text]. Files that use
 * Material's star import pick this one up for every Icon with a vector picture.
 */
@Composable
fun Icon(
    imageVector: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = androidx.compose.material3.LocalContentColor.current,
) = androidx.compose.material3.Icon(imageVector, contentDescription?.let { I18n.tr(it) }, modifier, tint)
