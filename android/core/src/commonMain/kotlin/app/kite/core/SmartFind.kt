package app.kite.core

/**
 * Smart search: a wish typed in the person's own words ("quiet cafe with parking open now")
 * instead of a name or a category. Two ways to answer it:
 *  - [GeminiMaps]: Google's AI looks through Google Maps itself (the person's own free key);
 *  - [Wish]: on the phone, the wish is boiled down to a plain search plus the "Open now" and
 *    "4 stars and up" filters, by the phone's own AI where it has one, else by simple word rules.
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

/**
 * Google's AI answering from Google Maps ("Grounding with Google Maps" in the Gemini API), with
 * the person's own key from Google AI Studio. The key is typed into Settings on the phone and is
 * never part of the app or of a backup.
 */
object GeminiMaps {
    const val model = "gemini-2.5-flash-lite"
    const val base = "https://generativelanguage.googleapis.com/v1beta"
    val url get() = "$base/models/$model:generateContent"
    /** Where a free key is made. */
    const val keyPage = "https://aistudio.google.com/apikey"
    const val most = 6

    /** One place the AI chose: its name on Google Maps, why it fits, and Google's link to it. */
    data class Pick(val name: String, val reason: String?, val uri: String?, val placeId: String?)

    data class Answer(val picks: List<Pick>, val error: String? = null)

    fun body(wish: String, near: LatLng): String {
        val prompt = "A driver is looking for a place. Their wish: \"${wish.trim().take(200)}\".\n" +
            "Find up to $most real places on Google Maps that fit the wish best, close to where they are unless they name another town. " +
            "Check what matters in the wish (opening hours, parking, price, reviews).\n" +
            "Answer with one line per place, best first, written exactly like this:\n" +
            "Name as on Google Maps :: why it fits, in at most 12 plain words\n" +
            "No other text, no numbering, no bold."
        return Json.write(mapOf(
            "contents" to listOf(mapOf("role" to "user", "parts" to listOf(mapOf("text" to prompt)))),
            "tools" to listOf(mapOf("googleMaps" to emptyMap<String, Any?>())),
            "toolConfig" to mapOf("retrievalConfig" to mapOf("latLng" to mapOf("latitude" to near.lat, "longitude" to near.lng))),
        ))
    }

    /** Reads Google's answer. [code] is the HTTP code, so a refused key gets a plain message. */
    fun parse(data: ByteArray, code: Int = 200): Answer {
        val root = Json.obj(data)
        val err = root?.get("error").asMap()
        if (code !in 200..299 || err != null) return Answer(emptyList(), explain(code, err?.get("message").text(), err?.get("status").text()))
        val cand = root?.get("candidates").asMaps()?.firstOrNull() ?: return Answer(emptyList(), "Google's AI gave no answer. Try other words.")
        val text = (cand["content"].asMap()?.get("parts").asMaps() ?: emptyList()).mapNotNull { it["text"].text() }.joinToString("")
        val chunks = (cand["groundingMetadata"].asMap()?.get("groundingChunks").asMaps() ?: emptyList()).mapNotNull { it["maps"].asMap() }
            .mapNotNull { m -> m["title"].text()?.let { Pick(it, null, m["uri"].text(), (m["placeId"].text())?.removePrefix("places/")) } }
        val picks = mutableListOf<Pick>()
        for (raw in text.lines()) {
            val line = raw.trim().replace("**", "").replace(Regex("^(\\d+[.)]|[-*•])\\s*"), "").trim()
            if (!line.contains("::")) continue
            val name = line.substringBefore("::").trim().trim('"')
            val reason = line.substringAfter("::").trim().trimEnd('.').nilIfBlank()
            if (name.isEmpty() || picks.any { same(it.name, name) }) continue
            val chunk = chunks.firstOrNull { same(it.name, name) } ?: chunks.firstOrNull { loose(it.name, name) }
            picks.add(Pick(chunk?.name ?: name, reason, chunk?.uri, chunk?.placeId))
        }
        // An answer that didn't keep to the lines still names its places in the sources.
        if (picks.isEmpty()) picks.addAll(chunks.fold(mutableListOf<Pick>()) { out, c -> if (out.none { same(it.name, c.name) }) out.add(c); out })
        if (picks.isEmpty()) return Answer(emptyList(), "Google's AI found nothing for that. Try other words.")
        return Answer(picks.take(most))
    }

    private fun key(s: String) = Place.fold(s).filter { it.isLetterOrDigit() }
    private fun same(a: String, b: String) = key(a) == key(b)
    private fun loose(a: String, b: String): Boolean {
        val x = key(a); val y = key(b)
        return x.length >= 4 && y.length >= 4 && (x.contains(y) || y.contains(x))
    }

    fun explain(code: Int, message: String?, status: String? = null): String = when {
        code == 400 && (message?.contains("API key", ignoreCase = true) == true) -> "Google didn't accept your key. Check it in Settings, Smart search."
        code == 401 || code == 403 -> "Google didn't accept your key. Check it in Settings, Smart search."
        code == 429 || status == "RESOURCE_EXHAUSTED" -> "Your free asks with Google are used up for now. Try again later."
        code >= 500 -> "Google's AI is busy just now. Try again in a moment."
        else -> "Google's AI couldn't answer that."
    }

    suspend fun ask(apiKey: String, wish: String, near: LatLng): Answer {
        val r = try {
            Http.post(url, body(wish, near).encodeToByteArray(), "application/json", mapOf("x-goog-api-key" to apiKey.trim()), Http.client(40))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return Answer(emptyList(), "Google's AI didn't answer. Check your signal.")
        }
        return parse(r.body, r.code)
    }

    /** Whether Google takes [apiKey]: true, false, or null when there was no answer at all (no signal). */
    suspend fun keyWorks(apiKey: String): Boolean? {
        val r = Http.getOrNull("$base/models/$model", mapOf("x-goog-api-key" to apiKey.trim()), Http.client(15)) ?: return null
        return when {
            r.ok -> true
            r.code == 400 || r.code == 401 || r.code == 403 -> false
            else -> null
        }
    }

    /** Of [hits] (a search for the pick's name), the one that is the pick: the same Google place, else the same name. */
    fun match(pick: Pick, hits: List<Place>, near: LatLng): Place? {
        hits.firstOrNull { pick.placeId != null && it.placeId == pick.placeId }?.let { return it }
        val named = hits.filter { same(it.name, pick.name) }.ifEmpty { hits.filter { loose(it.name, pick.name) } }
        return named.minByOrNull { it.location.distanceTo(near) }
    }
}
