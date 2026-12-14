package app.kite.core

/**
 * Smart search: a wish typed in the person's own words ("quiet cafe with parking open now")
 * instead of a name or a category. On the phone, the wish is boiled down to a plain search plus
 * the "Open now" and "4 stars and up" filters, by the phone's own AI where it has one, else by
 * simple word rules. (Google's AI was an option until 0.8.11: Google stopped letting new free
 * keys use it with Google Maps, so it was taken out in 0.8.12.)
 */
object Wish {
    /** A plain search and the filters to switch on. */
    data class Plan(val search: String, val openNow: Boolean = false, val topRated: Boolean = false)

    private val postcode = Regex("""\b[a-z]{1,2}\d[a-z\d]?\s*\d[a-z]{2}\b""")

    /** Whether [q] reads like a wish (a few words, not an address or a postcode), so "Ask" is worth offering. */
    fun looksLikeWish(q: String): Boolean {
        val t = q.trim().lowercase()
        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < 3 || t.length > 200) return false
        if (postcode.containsMatchIn(t)) return false
        // "12 High Street" is an address, "pizza for 12 people" isn't.
        if (words.first().firstOrNull()?.isDigit() == true) return false
        return true
    }

    private val openWords = listOf("open now", "open right now", "open late", "still open", "open tonight", "that is open", "that's open", "thats open", "open today")
    private val ratedWords = listOf("top rated", "best rated", "highly rated", "well rated", "good reviews", "great reviews", "best", "good", "great", "nice", "decent", "lovely", "top")
    private val fillers = listOf(
        "can you find me", "can you find", "find me", "show me", "take me to", "i am looking for", "i'm looking for", "im looking for", "looking for",
        "i want to go to", "i want", "i need", "i'd like", "id like", "i fancy", "where can i get", "where can i find", "where can i", "where is", "where's",
        "somewhere to", "somewhere for", "somewhere", "a place to", "a place for", "places to", "place to",
        "near me", "nearby", "near here", "around here", "close by", "close to me", "closest", "nearest", "please", "right now",
    )
    private val small = setOf("that's", "thats", "a", "an", "the", "some", "any", "that", "which", "is", "are", "and", "to", "for", "me", "my", "with", "has", "have", "of", "really", "very", "get", "go")

    /** The word-rule plan: no AI at all, so it works on every phone and with no signal to an AI. */
    fun plan(q: String): Plan {
        var t = " " + q.trim().lowercase().replace(Regex("[?!.,;]"), " ").replace(Regex("\\s+"), " ") + " "
        var open = false
        var rated = false
        for (w in openWords) if (t.contains(" $w ")) { open = true; t = t.replace(" $w ", " ") }
        for (w in ratedWords) if (t.contains(" $w ")) { rated = true; t = t.replace(" $w ", " ") }
        for (w in fillers) t = t.replace(" $w ", " ")
        val words = t.trim().split(" ").filter { it.isNotEmpty() }
        // "with parking" keeps its "with": it helps the search. The other small words go.
        val kept = words.filterIndexed { i, w -> w !in small || (w == "with" && i > 0 && i < words.size - 1) }
        val search = kept.joinToString(" ").trim().removePrefix("with ").trim()
        return Plan(search.ifEmpty { q.trim() }, open, rated)
    }

    /** What the phone's own AI is told. Its answer is three short lines, read by [fromAnswer]. */
    const val instructions = "You turn a driver's wish into a search for a maps app. Answer with exactly three lines and nothing else.\n" +
        "search: the shortest words to type into a maps search (kind of place, plus what matters such as parking or a town name)\n" +
        "open: yes if they want it open now, else no\n" +
        "rated: yes if they want somewhere good or well reviewed, else no"

    /** The plan in the phone AI's [answer]; the word rules when it said nothing usable. */
    fun fromAnswer(answer: String?, q: String): Plan {
        val rules = plan(q)
        if (answer.isNullOrBlank()) return rules
        var search: String? = null
        var open: Boolean? = null
        var rated: Boolean? = null
        for (raw in answer.lines()) {
            val line = raw.trim().trimStart('-', '*', ' ')
            val key = line.substringBefore(':', "").trim().lowercase()
            val value = line.substringAfter(':', "").trim().trim('"', '\'', '.', ' ')
            when (key) {
                "search" -> search = value.nilIfBlank()
                "open" -> open = value.lowercase().startsWith("y")
                "rated" -> rated = value.lowercase().startsWith("y")
            }
        }
        val s = search?.takeIf { it.length in 2..80 } ?: return rules
        return Plan(s, open ?: rules.openNow, rated ?: rules.topRated)
    }
}
