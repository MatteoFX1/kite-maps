package app.kite.core

import kotlinx.coroutines.CancellationException

/** A lenient URL, split the way the iPhone app's URL/URLComponents split one. */
data class Link(val raw: String) {
    val scheme: String? = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(raw)?.groupValues?.get(1)
    private val afterScheme = scheme?.let { raw.substring(it.length + 1) } ?: raw
    private val hasAuthority = afterScheme.startsWith("//")
    private val authorityEnd = if (hasAuthority) afterScheme.indexOfAny(charArrayOf('/', '?', '#'), 2).let { if (it < 0) afterScheme.length else it } else 0
    val host: String? = if (hasAuthority) afterScheme.substring(2, authorityEnd).substringAfter('@').substringBefore(':').ifEmpty { null } else null
    private val rest = afterScheme.substring(authorityEnd)
    /** The path, percent-decoded. */
    val rawPath: String = rest.substringBefore('#').substringBefore('?')
    val path: String = pct(rawPath)
    val query: String? = rest.substringBefore('#').let { if (it.contains('?')) it.substringAfter('?') else null }

    /** The query's items, first of each name kept, values percent-decoded ('+' left as is). */
    val queryItems: Map<String, String>
        get() {
            val out = LinkedHashMap<String, String>()
            for (part in (query ?: return out).split('&')) {
                if (part.isEmpty()) continue
                val k = pct(part.substringBefore('='))
                if (!part.contains('=')) continue
                if (k !in out) out[k] = pct(part.substringAfter('='))
            }
            return out
        }

    /**
     * The query's items decoded the way map sites write them: '+' is a space and "%2B" a real '+'
     * (a plus code "GV4C+CV" stays one), first of each name kept.
     */
    val formItems: Map<String, String>
        get() {
            val out = LinkedHashMap<String, String>()
            for (part in (query ?: return out).split('&')) {
                if (part.isEmpty() || !part.contains('=')) continue
                val k = form(part.substringBefore('='))
                if (k !in out) out[k] = form(part.substringAfter('='))
            }
            return out
        }

    /** The path's pieces, each decoded like [formItems] ('+' a space, "%2B" a '+'). */
    val formSegments: List<String> get() = rawPath.split('/').filter { it.isNotEmpty() }.map { form(it) }

    val absolute: String get() = raw

    /** [loc] (a redirect's Location) resolved against this link. */
    fun resolve(loc: String): Link? = try {
        Link(resolveUrl(raw.replace(" ", "%20").replace("|", "%7C"), loc.replace(" ", "%20").replace("|", "%7C")))
    } catch (e: Exception) {
        if (loc.startsWith("http")) Link(loc) else null
    }

    companion object {
        /** Percent-decoding that leaves '+' alone and bad escapes as they are. */
        fun pct(s: String): String {
            if (!s.contains('%')) return s
            return try { formDec(s.replace("+", "%2B")) } catch (e: Exception) { s }
        }

        /** Form decoding ('+' a space), a bad escape left as it is. */
        fun form(s: String): String = try { formDec(s) } catch (e: Exception) { s.replace('+', ' ') }
    }
}

/**
 * Map links pasted into the search bar: Google Maps (full and short links), Waze, Apple Maps,
 * geo: links and plain "51.5, -0.12" coordinates. Short links are followed to the full link first.
 */
object MapLinks {
    sealed class Target {
        data class Spot(val at: LatLng, val name: String?) : Target()
        data class Search(val text: String, val near: LatLng?) : Target()
    }

    private val linkRe = Regex(
        "(https?://)?[A-Za-z0-9.-]*(google\\.[a-z.]+/maps|maps\\.google\\.[a-z.]+|goo\\.gl|share\\.google|waze\\.com|maps\\.apple\\.com|maps\\.apple/)[^\\s]*",
        RegexOption.IGNORE_CASE,
    )

    /** The first link in [text] (share text often has the place's name before it), or null. */
    fun link(text: String): Link? {
        val t = text.trim()
        if (t.lowercase().startsWith("geo:")) return Link(t)
        val m = linkRe.find(t) ?: return null
        var s = m.value
        // "Meet here: https://maps.app.goo.gl/AbC123." : the full stop (or a closing bracket, quote…) isn't part of it.
        while (s.isNotEmpty() && s.last() in ".,;:!?\"'>]}" ) s = s.dropLast(1)
        if (s.endsWith(")") && s.count { it == '(' } < s.count { it == ')' }) s = s.dropLast(1)
        if (!s.lowercase().startsWith("http")) s = "https://$s"
        // Always the safe kind of link: these sites all answer on https.
        if (s.lowercase().startsWith("http://")) s = "https://" + s.substring(7)
        return Link(s)
    }

    fun looksLikeLink(text: String): Boolean = link(text) != null || coordinates(text) != null

    /** Plain coordinates typed or pasted: "51.50072, -0.12462" or "51.5 -0.12". */
    fun coordinates(text: String): LatLng? {
        decimalComma(text)?.let { return it }
        val parts = text.trim().split(',', ' ').filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lng = parts[1].toDoubleOrNull() ?: return null
        // "52, -1.5" is fine with its comma; without one both need a decimal point, so "M27 5" isn't a place.
        if (!text.contains(',') && !parts.all { it.contains('.') }) return null
        return valid(lat, lng)
    }

    /** "51,5072 -0,1276" or "51,5072; -0,1276": decimal commas, as written in most of Europe. */
    private fun decimalComma(text: String): LatLng? {
        val t = text.trim()
        if (t.contains('.')) return null
        val parts = t.split(';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size != 2 || !parts.all { it.count { c -> c == ',' } == 1 }) return null
        val lat = parts[0].replace(',', '.').toDoubleOrNull() ?: return null
        val lng = parts[1].replace(',', '.').toDoubleOrNull() ?: return null
        return valid(lat, lng)
    }

    /** Where [text] points, following short links over the network unless [offline]. */
    suspend fun resolve(text: String, offline: Boolean = false): Target? {
        coordinates(text)?.let { return Target.Spot(it, null) }
        val url = link(text) ?: return null
        parse(url)?.let { return it }
        if (offline) return null
        for (next in redirects(url)) parse(next)?.let { return it }
        return null
    }

    /** Where a long link points, with no network. */
    fun parse(url: Link): Target? = parse(url, 0)

    // A link wrapped in a link ("…?continue=https://…"): a few levels are real (a consent page around a
    // share link); thousands, in a pasted text, would only cost seconds and the stack.
    private fun parse(url: Link, depth: Int): Target? {
        if (url.scheme?.lowercase() == "geo") return parseGeo(url.raw)
        val host = url.host?.lowercase() ?: ""
        val q = url.queryItems
        val f = url.formItems
        if (depth < 4) for (key in listOf("continue", "link", "url")) {
            val inner = q[key] ?: continue
            val u = Link(inner)
            if (u.host != null && u.raw != url.raw) parse(u, depth + 1)?.let { return it }
        }
        if (host.contains("waze.com")) return parseWaze(url, f)
        if (host == "maps.apple.com" || host.endsWith(".maps.apple.com") || host == "maps.apple") return parseApple(f)
        if (host.contains("google.")) return parseGoogle(url, f)
        return null
    }

    fun parseGoogle(url: Link, q: Map<String, String>): Target? {
        val path = url.path
        val full = Link.pct(url.raw)
        val segments = url.formSegments
        var name: String? = null
        val pi = segments.indexOf("place")
        if (pi >= 0 && pi + 1 < segments.size && !segments[pi + 1].startsWith("@")) name = segments[pi + 1]
        // A directions link has a pin for each end: the destination is the last.
        match(full, "!3d(-?\\d+(?:\\.\\d+)?)!4d(-?\\d+(?:\\.\\d+)?)", last = "dir" in segments)?.let { m ->
            valid(m.first, m.second)?.let { return Target.Spot(it, name?.let { n -> nameIfNotCoordinates(n) }) }
        }
        val at = match(path, "@(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)")?.let { valid(it.first, it.second) }
        for (key in listOf("q", "query", "daddr", "destination")) {
            val v = q[key]?.trim()?.removePrefix("loc:")?.trim()
            if (v.isNullOrEmpty()) continue
            (coordinates(v) ?: latLngPair(v))?.let { return Target.Spot(it, null) }
            // Kite's own share link: the place's name, its Google id and where it is.
            if (q["query_place_id"] != null) q["center"]?.let { latLngPair(it) }?.let { return Target.Spot(it, v) }
            return Target.Search(v, at ?: q["ll"]?.let { latLngPair(it) } ?: q["center"]?.let { latLngPair(it) })
        }
        val si = segments.indexOf("search")
        if (si >= 0 && si + 1 < segments.size && !segments[si + 1].startsWith("@")) {
            val v = segments[si + 1]
            (coordinates(v) ?: latLngPair(v))?.let { return Target.Spot(it, null) }
            return Target.Search(v, at)
        }
        val di = segments.indexOf("dir")
        if (di >= 0) {
            val last = segments.drop(di + 1).lastOrNull { !it.startsWith("@") && !it.startsWith("data=") && it.isNotEmpty() }
            if (last != null) {
                val v = last
                (coordinates(v) ?: latLngPair(v))?.let { return Target.Spot(it, null) }
                return Target.Search(v, at)
            }
        }
        if (name != null && at != null) return Target.Spot(at, nameIfNotCoordinates(name))
        (q["ll"]?.let { latLngPair(it) } ?: q["center"]?.let { latLngPair(it) } ?: at)?.let { return Target.Spot(it, null) }
        return null
    }

    fun parseWaze(url: Link, q: Map<String, String>): Target? {
        for (key in listOf("ll", "latlng")) q[key]?.let { latLngPair(it) }?.let { return Target.Spot(it, q["q"]) }
        val to = q["to"] ?: q["from"]
        if (to != null && to.startsWith("ll.")) latLngPair(to.drop(3))?.let { return Target.Spot(it, null) }
        val parts = url.path.split('/').filter { it.isNotEmpty() }
        if (parts.size >= 2 && parts[parts.size - 2] == "ul" && parts.last().startsWith("h")) {
            geohash(parts.last().drop(1))?.let { return Target.Spot(it, null) }
        }
        q["q"]?.let { if (it.isNotEmpty()) return Target.Search(it, null) }
        return null
    }

    fun parseApple(q: Map<String, String>): Target? {
        // ll is the pin; sll is only where a search was made.
        val ll = q["ll"]?.let { latLngPair(it) }
        val sll = q["sll"]?.let { latLngPair(it) }
        // Directions: the destination, not wherever the map was.
        q["daddr"]?.takeIf { it.isNotEmpty() }?.let { d ->
            latLngPair(d)?.let { return Target.Spot(it, null) }
            return Target.Search(d, ll ?: sll)
        }
        (q["coordinate"]?.let { latLngPair(it) } ?: ll)?.let { return Target.Spot(it, q["q"] ?: q["name"]) }
        val v = q["q"] ?: q["address"]
        if (!v.isNullOrEmpty()) {
            latLngPair(v)?.let { return Target.Spot(it, null) }
            return Target.Search(v, sll)
        }
        sll?.let { return Target.Spot(it, null) }
        return null
    }

    fun parseGeo(s: String): Target? {
        val parts = s.drop(4).split("?", limit = 2)
        // "geo:51.5,-0.1,30": a height may follow; only the first two numbers are the spot.
        val head = parts.firstOrNull()?.let { h -> Link.pct(h).split(";").first().split(",").take(2).joinToString(",") }?.let { latLngPair(it) }
        if (parts.size > 1) {
            // Split before decoding, so "Fish %26 Chips" keeps its '&'.
            val qv = parts[1].split("&").firstOrNull { it.startsWith("q=") }
            if (qv != null) {
                var v = Link.form(qv.drop(2)).trim()
                var label: String? = null
                val open = v.indexOf('(')
                if (open >= 0 && v.endsWith(")")) {
                    label = v.substring(open + 1, v.length - 1)
                    v = v.substring(0, open)
                }
                latLngPair(v)?.let { return Target.Spot(it, label) }
                if (v.isNotEmpty()) return Target.Search(v, head?.takeIf { !(it.lat == 0.0 && it.lng == 0.0) })
            }
        }
        if (head != null && !(head.lat == 0.0 && head.lng == 0.0)) return Target.Spot(head, null)
        return null
    }

    /** Decodes a geohash ("gcpvj0d6") to the middle of its box. */
    fun geohash(s: String): LatLng? {
        val alphabet = "0123456789bcdefghjkmnpqrstuvwxyz"
        var lat0 = -90.0; var lat1 = 90.0
        var lng0 = -180.0; var lng1 = 180.0
        var even = true
        if (s.length < 4) return null
        for (ch in s.lowercase()) {
            val v = alphabet.indexOf(ch)
            if (v < 0) return null
            for (bit in 4 downTo 0) {
                val on = (v shr bit) and 1 == 1
                if (even) {
                    val mid = (lng0 + lng1) / 2
                    if (on) lng0 = mid else lng1 = mid
                } else {
                    val mid = (lat0 + lat1) / 2
                    if (on) lat0 = mid else lat1 = mid
                }
                even = !even
            }
        }
        return LatLng((lat0 + lat1) / 2, (lng0 + lng1) / 2)
    }

    fun latLngPair(s: String): LatLng? {
        val parts = s.replace("%2C", ",").split(",").map { it.trim() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lng = parts[1].toDoubleOrNull() ?: return null
        return valid(lat, lng)
    }

    fun match(s: String, pattern: String, last: Boolean = false): Pair<Double, Double>? {
        val m = (if (last) Regex(pattern).findAll(s).lastOrNull() else Regex(pattern).find(s)) ?: return null
        val x = m.groupValues[1].toDoubleOrNull() ?: return null
        val y = m.groupValues[2].toDoubleOrNull() ?: return null
        return x to y
    }

    fun valid(lat: Double, lng: Double): LatLng? {
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 || (lat == 0.0 && lng == 0.0)) return null
        return LatLng(lat, lng)
    }

    fun nameIfNotCoordinates(n: String): String? = if (latLngPair(n) == null && n.isNotEmpty()) n else null

    private val noRedirects = Http.client(10, followRedirects = false)

    private val linkSites = listOf("goo.gl", "share.google", "g.co", "waze.com", "apple.com", "maps.apple")
    private val googleSite = Regex("""(^|\.)google\.(com|[a-z]{2}|com?\.[a-z]{2})$""")

    /**
     * Whether [url] is on one of the map sites themselves (Google, Waze, Apple), over https. Kite
     * only ever goes to those to follow a short link: a look-alike address ("goo.gl.example.com")
     * or a short link that hops somewhere else is not fetched, so a pasted or shared link can't
     * make the phone call a stranger's server.
     */
    fun trusted(url: Link): Boolean {
        if (url.scheme?.lowercase() != "https") return false
        val host = url.host?.lowercase()?.trimEnd('.') ?: return false
        return linkSites.any { host == it || host.endsWith(".$it") } || googleSite.containsMatchIn(host)
    }

    /** Each place a short link redirects to, in order, up to six hops. */
    suspend fun redirects(start: Link): List<Link> {
        val out = mutableListOf<Link>()
        var url = start
        for (i in 0 until 6) {
            if (!trusted(url)) break
            val r = try {
                Http.get(url.raw, mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 16; Pixel 10 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/156.0.0.0 Mobile Safari/537.36"), noRedirects)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            val loc = r.headers["Location"]
            if (loc != null) {
                val next = url.resolve(loc) ?: break
                out.add(next)
                if (parse(next) != null) break
                url = next
                continue
            }
            val html = r.body.copyOf(minOf(r.body.size, 200_000)).decodeToString()
            Regex("https://www\\.google\\.[a-z.]+/maps/[^\"'\\s<>\\\\]+").find(html)?.let { out.add(Link(it.value.replace("&amp;", "&"))) }
            break
        }
        return out
    }
}
