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

    /**
     * The edge of the charged area as OpenStreetMap maps it (relation 3045928, 2027-01-02, to within 8 m), just
     * inside the Inner Ring Road: the ring itself is free. Latitude less 51.48 and longitude, in 1/100000 degree.
     */
    private val congestionZone: List<LatLng> by lazy {
        ("4357,-13731 4455,-13480 4548,-13572 4837,-12767 4970,-12426 5044,-12271 5049,-12195 5029,-12111 4851,-11956 4863,-11911 " +
            "4833,-11887 4842,-11847 4873,-11863 4933,-11565 4973,-11567 5003,-11546 5060,-11479 5045,-11447 5093,-11333 5133,-11343 " +
            "5132,-11172 5156,-11096 5174,-10977 5185,-10640 5171,-10572 4980,-10262 4983,-10240 5077,-10169 4852,-9304 4804,-9162 " +
            "4806,-9135 4736,-8883 4689,-8832 4599,-8791 4560,-8691 4615,-8491 4614,-8428 4593,-8348 4512,-8196 4466,-8205 4465,-8100 " +
            "4431,-8040 4358,-8044 4363,-7932 4289,-7810 4269,-7750 4094,-7522 4010,-7460 3847,-7461 3536,-7206 3526,-7208 3445,-7421 " +
            "3390,-7365 3344,-7346 3141,-7310 3129,-7325 3126,-7490 3113,-7519 3021,-7500 2982,-7465 2972,-7474 2920,-7402 2711,-7446 " +
            "2605,-7527 2599,-7563 2578,-7545 2536,-7574 2531,-7607 2511,-7589 2296,-7721 2289,-7738 2306,-7838 2297,-7857 2236,-7764 " +
            "1759,-8006 1643,-8252 1578,-8327 1487,-8475 1511,-8605 1498,-8617 1510,-8638 1438,-8670 1434,-8868 1451,-8888 1437,-8918 " +
            "1447,-8931 1431,-8953 1429,-9026 1455,-9035 1468,-9080 1467,-9093 1448,-9090 1447,-9114 1429,-9116 1422,-9421 1528,-9971 " +
            "1564,-9973 1573,-10098 1527,-10158 1453,-10095 1360,-10089 1279,-10126 1143,-10330 1084,-10608 988,-10815 906,-11078 " +
            "746,-11225 704,-11327 699,-11517 713,-11533 711,-11609 697,-11609 629,-12070 632,-12285 706,-12557 887,-12932 883,-12957 " +
            "1415,-14060 1521,-14165 1640,-14243 1652,-14160 1734,-14179 1769,-14213 1792,-14269 1822,-14418 1833,-14517 1829,-14676 " +
            "1841,-14702 1994,-14842 2166,-15104 2182,-15114 2192,-15092 2235,-14964 2309,-14956 2337,-15005 2341,-15078 2402,-15098 " +
            "2507,-15067 2552,-15082 2886,-15449 3054,-15666 3337,-15815 3347,-15864 3335,-15999 3456,-16201 3808,-16717 3926,-16563 " +
            "3942,-16583 3991,-16571 4052,-16533 4070,-16493 4159,-15963 4040,-15913 4086,-15684 4198,-15737 4216,-15652 4297,-15207 " +
            "4305,-15058 4339,-14793 4293,-14732 4281,-14613 4316,-14529 4387,-14502 4391,-14446 4343,-14426 4338,-14397 4378,-14320 " +
            "4469,-13820 4357,-13731")
            .split(" ").map { p -> val (a, b) = p.split(","); LatLng((5_148_000 + a.toInt()) / 1e5, b.toInt() / 1e5) }
    }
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
        if (entersCongestionZone(line)) found.add(congestion)
        if (line.any { insideManhattanZone(it) }) found.add(manhattan)
        return found
    }

    /** Every point of the route, and the road between points far apart (a straight road is only drawn at its ends). */
    private fun entersCongestionZone(line: List<LatLng>): Boolean {
        for (i in line.indices) {
            if (insideCongestionZone(line[i])) return true
            val a = line[i]; val b = line.getOrNull(i + 1) ?: break
            if (maxOf(a.lat, b.lat) < 51.486 || minOf(a.lat, b.lat) > 51.532 || maxOf(a.lng, b.lng) < -0.168 || minOf(a.lng, b.lng) > -0.072) continue
            val n = (a.distanceTo(b) / 40).toInt()
            for (k in 1 until n) if (insideCongestionZone(LatLng(a.lat + (b.lat - a.lat) * k / n, a.lng + (b.lng - a.lng) * k / n))) return true
        }
        return false
    }

    private fun nearCongestionZone(p: LatLng) = p.lat > 51.486 && p.lat < 51.532 && p.lng > -0.168 && p.lng < -0.072

    /** Inside the zone, more than 60 m from its edge: the ring road's own junctions reach up to 50 m in (Old Street), and are free. */
    fun insideCongestionZone(p: LatLng): Boolean {
        if (!nearCongestionZone(p)) return false
        val ring = congestionZone
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val a = ring[i]; val b = ring[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng) inside = !inside
            j = i
        }
        return inside && Geo.project(p, ring).offset > 60
    }
}
