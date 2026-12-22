package app.kite.core

/**
 * A place that shuts before (or just as) you'd get there. Kite already knows both halves, the
 * place's "Open · Closes 5 pm" line and the arrival time, and this puts them together.
 */
object ClosingCheck {
    /** [closes]: the closing time as the place's own line writes it. [before]: already shut on arriving (else it shuts within 15 minutes after). */
    data class Warning(val closes: String, val before: Boolean, /** Minutes after midnight (24:00 = midnight). */ val minutes: Int = -1)

    private val re = Regex("""closes(?:\s+soon)?[^0-9a-z]*(?:at\s+)?((\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?|midnight|noon)""", RegexOption.IGNORE_CASE)

    /** The closing time in a status line like "Open · Closes 10 pm" or "Closes soon · 5:30 pm": its words, and minutes after midnight. */
    fun closing(status: String?): Pair<String, Int>? {
        val m = re.find(status ?: return null) ?: return null
        val text = m.groupValues[1].trim()
        when (text.lowercase()) {
            "midnight" -> return text to 24 * 60
            "noon" -> return text to 12 * 60
        }
        var h = m.groupValues[2].toIntOrNull() ?: return null
        val min = m.groupValues[3].toIntOrNull() ?: 0
        val ampm = m.groupValues[4]
        if (ampm.isNotEmpty()) {
            if (h < 1 || h > 12) return null
            h = h % 12 + if (ampm.lowercase().startsWith("p")) 12 else 0
        }
        if (h > 24 || min >= 60) return null
        return text to h * 60 + min
    }

    /**
     * [nowMinutes] is the time now in minutes after midnight, [travelSeconds] how long the trip takes.
     * Null when the place has no closing time, or you'd be there with more than 15 minutes to spare.
     */
    fun warning(status: String?, nowMinutes: Int, travelSeconds: Double): Warning? {
        val c = closing(status) ?: return null
        var close = c.second
        // "Closes 1 am" read at 10 in the evening is tomorrow's 1 am.
        if (close <= nowMinutes) close += 24 * 60
        val arrive = nowMinutes + travelSeconds / 60
        if (arrive >= close) return Warning(c.first, true, c.second)
        if (arrive > close - 15) return Warning(c.first, false, c.second)
        return null
    }
}

/** A charge on the way that has no barrier to remind you: you pay online afterwards, or get a fine. */
data class RoadCharge(val name: String, val note: String, val zone: Boolean = false, val price: String? = null,
    /** A pass to buy for a country's motorways ([name] is the country), not a charge for one road. */
    val vignette: Boolean = false,
    /** An Italian-style limited traffic zone (ZTL): cameras fine cars without a permit. */
    val ztl: Boolean = false,
    /** A ferry crossing on the route (not a charge as such, but booked and paid for like one). */
    val ferry: Boolean = false)

/**
 * Britain's pay-later road charges. A short fixed list, not looked up live: each is a spot in the
 * middle of a river crossing (a route within a few hundred metres of it can only be on the
 * crossing), or for London's Congestion Charge the area inside the Inner Ring Road.
 * Prices only where they're set by law and rarely change (the Dart Charge went up once in 11 years);
 * the others move every year, so for those the point is only that you know to pay.
 */
const val AUSTRIA_SECTION_TOLL = "Extra toll on top of the vignette: pay at the booth."

object RoadCharges {
    private class Crossing(val name: String, val note: String, val at: List<LatLng>, val radius: Double, val price: String? = null)

    private val crossings = listOf(
        Crossing("Dartford Crossing", "No barriers. Charged 6 am to 10 pm. Pay the Dart Charge online by midnight the day after.",
            listOf(LatLng(51.4647, 0.2586)), 450.0, price = "£3.50"),
        Crossing("Mersey Gateway", "No barriers. Pay online by midnight the day after.", listOf(LatLng(53.3528, -2.7131)), 400.0),
        Crossing("Silver Jubilee Bridge", "No barriers. Pay online by midnight the day after.", listOf(LatLng(53.3467, -2.7378)), 250.0),
        Crossing("Tyne Tunnels", "No barriers. Pay online by midnight the day after.", listOf(LatLng(54.9877, -1.4859)), 300.0),
        Crossing("Blackwall Tunnel", "No barriers. Charged 6 am to 10 pm. Pay online afterwards.", listOf(LatLng(51.5044, -0.0031)), 250.0),
        Crossing("Silvertown Tunnel", "No barriers. Charged 6 am to 10 pm. Pay online afterwards.", listOf(LatLng(51.5047, 0.0081)), 250.0),
        // Mid-Channel on the tunnel's line (Folkestone to Coquelles), far from the Dover-Calais ferries.
        Crossing("Channel Tunnel", "A car train (Le Shuttle): book a crossing before you go at eurotunnel.com.", listOf(LatLng(51.008, 1.466)), 4_000.0),
        // Austria's special-toll stretches: the vignette doesn't cover them. Each spot is the toll station on
        // the motorway (OSM barrier=toll_booth, checked on the road it stands on), small enough that only
        // a route through the station counts. Prices change every year, so none are given.
        Crossing("Brenner motorway (A13)", AUSTRIA_SECTION_TOLL, listOf(LatLng(47.1841, 11.4052)), 200.0),
        Crossing("Tauern motorway (A10)", AUSTRIA_SECTION_TOLL, listOf(LatLng(47.0939, 13.6095)), 300.0),
        Crossing("Gleinalm Tunnel (A9)", AUSTRIA_SECTION_TOLL, listOf(LatLng(47.3235, 15.0302)), 250.0),
        Crossing("Bosruck Tunnel (A9)", AUSTRIA_SECTION_TOLL, listOf(LatLng(47.5772, 14.3181)), 250.0),
        Crossing("Karawanken Tunnel (A11)", AUSTRIA_SECTION_TOLL, listOf(LatLng(46.5271, 14.0305)), 250.0),
        Crossing("Arlberg Road Tunnel (S16)", AUSTRIA_SECTION_TOLL, listOf(LatLng(47.1415, 10.3155)), 250.0),
    )

    /** New York's congestion pricing: Manhattan below 60th Street, drawn a little inside the riverside highways (which are free). */
    private val manhattanZone = listOf(
        LatLng(40.7720, -73.9900), LatLng(40.7590, -73.9615), LatLng(40.7440, -73.9725), LatLng(40.7300, -73.9790),
        LatLng(40.7110, -73.9830), LatLng(40.7055, -74.0060), LatLng(40.7040, -74.0130), LatLng(40.7110, -74.0115),
        LatLng(40.7300, -74.0085), LatLng(40.7500, -74.0030), LatLng(40.7650, -73.9965),
    )
    private val manhattan = RoadCharge("Manhattan congestion pricing", "No booths: number plate cameras charge cars entering Manhattan below 60th Street. That's the peak price with E-ZPass; it costs more by mail.", price = "\$9")

    fun insideManhattanZone(p: LatLng): Boolean {
        if (p.lat <= 40.703 || p.lat >= 40.773 || p.lng <= -74.014 || p.lng >= -73.961) return false
        var inside = false
        var j = manhattanZone.size - 1
        for (i in manhattanZone.indices) {
            val a = manhattanZone[i]; val b = manhattanZone[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng) inside = !inside
            j = i
        }
        return inside
    }

    /** The Inner Ring Road, clockwise from Edgware Road. The ring itself is free; inside it is charged. */
    private val congestionZone = listOf(
        LatLng(51.5203, -0.1700), LatLng(51.5238, -0.1440), LatLng(51.5304, -0.1238), LatLng(51.5322, -0.1058),
        LatLng(51.5257, -0.0876), LatLng(51.5240, -0.0775), LatLng(51.5100, -0.0730), LatLng(51.5075, -0.0745),
        LatLng(51.4950, -0.0850), LatLng(51.4946, -0.1000), LatLng(51.4862, -0.1230), LatLng(51.4950, -0.1440),
        LatLng(51.5027, -0.1527), LatLng(51.5131, -0.1589), LatLng(51.5203, -0.1700),
    )
    private val congestion = RoadCharge("London Congestion Charge zone", "Charged in the daytime. Pay online.")

    /** The charges a route runs into, in the order above. Empty for nearly every route. */
    fun on(line: List<LatLng>): List<RoadCharge> {
        if (line.size < 2) return emptyList()
        val minLat = line.minOf { it.lat }; val maxLat = line.maxOf { it.lat }
        val minLng = line.minOf { it.lng }; val maxLng = line.maxOf { it.lng }
        fun near(p: LatLng) = p.lat > minLat - 0.01 && p.lat < maxLat + 0.01 && p.lng > minLng - 0.02 && p.lng < maxLng + 0.02
        val found = mutableListOf<RoadCharge>()
        var cum: DoubleArray? = null
        for (c in crossings) {
            if (c.at.none { near(it) }) continue
            val k = cum ?: Geo.cumulative(line).also { cum = it }
            if (c.at.any { near(it) && Geo.project(it, line, k).offset < c.radius }) found.add(RoadCharge(c.name, c.note, price = c.price))
        }
        if (line.any { insideCongestionZone(it) }) found.add(congestion)
        if (line.any { insideManhattanZone(it) }) found.add(manhattan)
        return found
    }

    /** Well inside the zone (300 m from its edge), so driving the ring road round it never counts. */
    fun insideCongestionZone(p: LatLng): Boolean {
        if (p.lat <= 51.486 || p.lat >= 51.533 || p.lng <= -0.171 || p.lng >= -0.072) return false
        val ring = congestionZone
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val a = ring[i]; val b = ring[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng) inside = !inside
            j = i
        }
        return inside && Geo.project(p, ring).offset > 300
    }
}
