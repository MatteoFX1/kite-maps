package app.kite.core

/**
 * Kite in the phone's language (0.9.0): Spanish, French, German, Italian and Portuguese, besides
 * English. There's no picker in Kite: it follows the phone, or the per-app language the phone's
 * Settings allow (iPhone: Settings > Kite > Language; Android: Settings > Apps > Kite > Language).
 *
 * Kite's words stay written in English in the code, and every bit of text is turned into the
 * phone's language just before it's shown or spoken ([tr]): an exact sentence ("Settings"), or a
 * pattern with blanks ("In %s, turn left onto %s"), where each blank is translated again on its own
 * (a distance, a "turn left") and anything unknown, like a street name, is left as it is.
 * Google is still asked in English (Kite's readers know its English words); only what you see changes.
 */
object I18n {
    val supported = listOf("es", "fr", "de", "it", "pt")

    /** "en", or one of [supported]. Set from the phone at start; tests and screenshots can change it. */
    var lang: String = pick(appLanguage())
        set(v) { field = pick(v); cache.clear(); compiled = null }

    fun pick(code: String): String = code.lowercase().substringBefore('-').substringBefore('_').takeIf { it in supported } ?: "en"

    private fun table(): Map<String, String> = when (lang) {
        "es" -> TrEs.map
        "fr" -> TrFr.map
        "de" -> TrDe.map
        "it" -> TrIt.map
        "pt" -> TrPt.map
        else -> emptyMap()
    }

    private class Pattern(val regex: Regex, val out: String, val literal: Int, val startsBlank: Boolean)

    private var compiled: List<Pattern>? = null
    private val cache = HashMap<String, String>()

    private fun patterns(): List<Pattern> = compiled ?: table().entries.filter { it.key.contains("%s") }.map { (k, v) ->
        val parts = k.split("%s")
        val re = parts.joinToString("(.+?)") { Regex.escape(it) }
        Pattern(Regex("^$re$", RegexOption.DOT_MATCHES_ALL), v, parts.sumOf { it.length }, k.startsWith("%s"))
    }.sortedByDescending { it.literal }.also { compiled = it }

    /** [s] in the phone's language; [s] itself when Kite doesn't know it, or the phone is in English. */
    /** Words for the voice in Kite's language: translated, with a decimal comma ("2,5 kilómetros"). */
    fun spoken(s: String): String = tr(s).let {
        // Google's "toward Barcelona and Ronda de Dalt": the "and" in the voice's language too.
        if (lang == "en") it else it.replace(decimal, "$1,$2").replace(" and ", tr(" and "))
    }
    private val decimal = Regex("(\\d)\\.(\\d)")

    /** Place names joined by Google's English "and" ("Las Rozas sur and El Escorial"), with the "and" in Kite's language. */
    fun places(s: String): String = if (lang == "en") s else s.replace(" and ", tr(" and "))

    /**
     * The turn card's two lines in Kite's language: [english] is "Take the exit toward" and
     * "Las Rozas sur and El Escorial", split from [whole]. The whole step is translated first, then cut
     * where the place starts, so the small line is never half English ("Toma el exit toward").
     * Null when the translation doesn't end with the place: then the card shows the step on one line.
     */
    fun splitStep(whole: String, english: Pair<String, String>): Pair<String, String>? {
        if (lang == "en") return english
        val t = tr(whole)
        if (t == whole) return english.first to places(english.second)
        val place = english.second
        if (!t.endsWith(place)) return null
        val action = t.dropLast(place.length).trimEnd()
        if (action.length < 4) return null
        return action to places(place)
    }

    /** A price the local way: "€9.60" stays in English, "9,60 €" in the others; pounds stay as they are. */
    fun price(p: String): String {
        if (lang == "en") return p
        val m = priceRe.matchEntire(p.trim()) ?: return p
        val (sym, whole, cents) = m.destructured
        if (sym == "£") return p
        return whole + (if (cents.isEmpty()) "" else "," + cents.drop(1)) + "\u00A0" + sym.trim()
    }
    private val priceRe = Regex("(€|CHF ?|\\$|£)(\\d+)(\\.\\d{2})?")

    fun tr(s: String): String {
        if (lang == "en" || s.isEmpty()) return s
        cache[s]?.let { return it }
        val out = find(s, 0) ?: s
        if (cache.size > 5000) cache.clear()
        cache[s] = out
        return out
    }

    /** A pattern with blanks, filled: tr("%s reviews", "612"). The blanks are filled as given, not translated. */
    fun tr(pattern: String, vararg args: Any?): String {
        val p = if (lang == "en") pattern else table()[pattern] ?: pattern
        return fill(p, args.map { it?.toString() ?: "" })
    }

    private fun find(s: String, depth: Int): String? {
        val t = table()
        t[s]?.let { return it }
        val trimmed = s.trim()
        if (trimmed != s && trimmed.isNotEmpty()) {
            find(trimmed, depth)?.let { return s.substring(0, s.indexOf(trimmed)) + it + s.substring(s.indexOf(trimmed) + trimmed.length) }
        }
        // "Slight right." at the end of a spoken line: the table holds "Slight right".
        if (s.length > 1 && s.endsWith('.') && !s.endsWith("..")) t[s.dropLast(1)]?.let { return if (it.endsWith('.')) it else "$it." }
        // "turn left" inside "In 300 m, turn left": the table holds "Turn left".
        val first = s.firstOrNull()
        if (first != null && first.isLowerCase()) {
            t[first.uppercase() + s.substring(1)]?.let { return lowerFirst(it) }
        }
        if (depth > 3 || s.length > 400) return null
        // "Turn slight right onto Ronda del Guinardó, then turn left onto Carrer de Lepant": two steps,
        // each translated, so the first step's pattern doesn't swallow the second as a street name.
        val then = s.indexOf(", then ")
        if (then > 0) t["%s, then %s"]?.let { tpl ->
            val a = s.substring(0, then); val b = s.substring(then + 7)
            val ta = find(a, depth + 1); val tb = find(b, depth + 1)
            if (ta != null || tb != null) return fill(tpl, listOf(ta ?: a, tb ?: b))
        }
        match(s, depth)?.let { return it }
        if (first != null && first.isLowerCase()) match(first.uppercase() + s.substring(1), depth)?.let { return lowerFirst(it) }
        // "At the roundabout, take the 2nd exit." (a pattern, with the line's full stop), and
        // "Police reported ahead" (the table holds it with one).
        if (s.length > 1 && s.endsWith('.') && !s.endsWith("..")) match(s.dropLast(1), depth)?.let { return if (it.endsWith('.')) it else "$it." }
        if (!s.endsWith('.')) (t["$s."] ?: match("$s.", depth))?.let { return it.removeSuffix(".") }
        return null
    }

    /**
     * [s] translated with confidence: a sentence the table holds (give or take a capital or a full stop),
     * or a pattern with plenty of fixed words. Never a short pattern guessing at a phrase.
     */
    private fun strong(s: String, depth: Int): String? {
        val t = table()
        t[s]?.let { return it }
        t[s.trim()]?.let { return it }
        val first = s.firstOrNull() ?: return null
        if (first.isLowerCase()) t[first.uppercase() + s.substring(1)]?.let { return lowerFirst(it) }
        if (s.endsWith('.')) t[s.dropLast(1)]?.let { return if (it.endsWith('.')) it else "$it." }
        else t["$s."]?.let { return it.removeSuffix(".") }
        if (depth > 3) return null
        return match(s, depth + 1, minLiteral = 8) ?: (if (!s.endsWith('.')) match("$s.", depth + 1, minLiteral = 8)?.removeSuffix(".") else null)
    }

    /**
     * The first pattern that fits. A short pattern ("%s in %s") only counts when each blank is
     * something Kite knows or holds a number, so a place's name or a review is never half-translated.
     */
    private fun match(s: String, depth: Int, minLiteral: Int = 0): String? {
        for (p in patterns()) {
            if (p.literal < minLiteral) break
            val m = p.regex.matchEntire(s) ?: continue
            val caps = m.groupValues.drop(1)
            // A short pattern that starts with its blank ("%s left") takes only a blank Kite is sure of:
            // "In 300 meters, keep" is not the blank of "%s left" in "In 300 meters, keep left".
            if (p.literal < 8 && p.startsBlank) {
                val sure = caps.map { if (figure(it)) find(it, depth + 1) ?: it else strong(it, depth) }
                if (sure.any { it == null }) continue
                return fill(p.out, sure.map { it!! })
            }
            val done = caps.map { find(it, depth + 1) }
            // A number counts only as a short figure ("12 min", "3.5 km"), not a whole phrase that happens to
            // hold one: "In 850 meters, turn" isn't the blank of "%s left" ("850 m left").
            if (p.literal < 8 && caps.indices.any { done[it] == null && !figure(caps[it]) }) continue
            return fill(p.out, caps.indices.map { done[it] ?: caps[it] })
        }
        return null
    }

    private fun figure(s: String) = s.any(Char::isDigit) && s.length <= 20 && !s.hasLooseComma() && '·' !in s && s.count { it == ' ' } <= 3

    // A comma that isn't a decimal comma ("1,7 km" is a figure; "In 850 meters, turn" isn't).
    private fun String.hasLooseComma() = indices.any { this[it] == ',' && !(it > 0 && this[it - 1].isDigit() && it + 1 < length && this[it + 1].isDigit()) }

    // German nouns keep their capital, so only words that start a sentence are lowered.
    private fun lowerFirst(s: String): String =
        if (lang == "de" && !startsWithVerbOrSmallWord(s)) s else s.replaceFirstChar { it.lowercase() }

    private fun startsWithVerbOrSmallWord(s: String): Boolean {
        val w = s.substringBefore(' ')
        return w in setOf("Links", "Rechts", "Geradeaus", "Halten", "Fahren", "Biegen", "Wenden", "Nehmen", "Im", "In", "Am", "An", "Auf", "Leicht", "Scharf", "Weiter", "Dem", "Der", "Die", "Das", "Bei", "Nach", "Ziel", "Sie",
            "Nimm", "Nutze", "Folge", "Fahr", "Fahre", "Bleib", "Bleibe", "Verlasse", "Biege", "Halte", "Einfädeln", "Wende", "Zahle")
    }

    /** A table as stored in TrEs and the rest: entries split by \u0002, English and translation by \u0001. */
    internal fun parseTable(data: String): Map<String, String> {
        val out = HashMap<String, String>(1400)
        for (e in data.split('\u0002')) {
            val i = e.indexOf('\u0001')
            if (i > 0) out[e.substring(0, i)] = e.substring(i + 1)
        }
        return out
    }

    /** Fills %s blanks in order, or %1$s, %2$s… where a language puts them in another order. */
    fun fill(p: String, args: List<String>): String {
        val sb = StringBuilder()
        var i = 0
        var next = 0
        while (i < p.length) {
            val c = p[i]
            if (c == '%' && i + 1 < p.length) {
                if (p[i + 1] == 's') { sb.append(args.getOrElse(next++) { "" }); i += 2; continue }
                if (p[i + 1].isDigit() && i + 3 < p.length && p[i + 2] == '$' && p[i + 3] == 's') {
                    sb.append(args.getOrElse(p[i + 1] - '1') { "" }); i += 4; continue
                }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }
}

/** Shorthand for [I18n.tr]. */
fun tr(s: String): String = I18n.tr(s)

fun tr(pattern: String, vararg args: Any?): String = I18n.tr(pattern, *args)
