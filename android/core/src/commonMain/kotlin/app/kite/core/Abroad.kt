package app.kite.core

/**
 * What a route abroad needs you to know before you set off (0.9.0): countries whose motorways need a
 * vignette (a pass bought before you drive on them), and countries whose motorways mostly have toll
 * booths. Worked out from which countries the route passes through ([Countries.along]).
 *
 * Prices only where the road authority sets them for the year and Kite has checked them (Austria and
 * Switzerland, 2026); elsewhere the note says where to buy, since those change with exchange rates.
 */
object Abroad {
    private class Vignette(val code: String, val country: String, val note: String, val price: String? = null)

    private val vignettes = listOf(
        Vignette("AT", "Austria", "Needed on motorways and expressways. Buy the digital vignette from ASFINAG (asfinag.at) or at a petrol station before the border. 1 day €9.80, 10 days €13.10 (2027 prices).", price = "€9.80"),
        Vignette("CH", "Switzerland", "Needed on motorways, for the whole year. Buy the e-vignette at via.admin.ch before you drive on one.", price = "CHF 40"),
        Vignette("CZ", "Czechia", "Needed on most motorways. Buy the e-vignette at edalnice.cz before you drive on them."),
        Vignette("SK", "Slovakia", "Needed on motorways and expressways. Buy the e-vignette at eznamka.sk before you drive on them."),
        Vignette("HU", "Hungary", "Needed on motorways. Buy the e-matrica at ematrica.nemzetiutdij.hu before you drive on them."),
        Vignette("SI", "Slovenia", "Needed on motorways and expressways. Buy the e-vignette at evinjeta.dars.si before you drive on them."),
        Vignette("BG", "Bulgaria", "Needed on motorways and most main roads. Buy the e-vignette at bgtoll.bg before you drive on them."),
        Vignette("RO", "Romania", "Needed on all national roads. Buy the rovinieta online at erovinieta.ro before you drive on them."),
        Vignette("MD", "Moldova", "Needed on all roads for cars from abroad. Buy it online or at the border."),
    )

    /** Countries where most motorways have toll booths (pay by card at the booth). */
    val tollCountries = mapOf(
        "FR" to "France", "IT" to "Italy", "ES" to "Spain", "PT" to "Portugal", "HR" to "Croatia",
        "GR" to "Greece", "PL" to "Poland", "RS" to "Serbia", "MK" to "North Macedonia",
        "TR" to "Turkey", "MX" to "Mexico",
    )

    /** Countries whose tolls have no booths: number plate cameras, paid online or with a tag. */
    val plateTollCountries = mapOf("IE" to "Ireland", "NO" to "Norway", "PT" to "Portugal", "US" to "the US")

    /**
     * Country name to code for the vignettes that cover only motorways and expressways, so a route kept
     * off them (Avoid tolls) doesn't need one. Not Bulgaria, Romania or Moldova, where main roads need it too.
     */
    fun vignetteCodes(): Map<String, String> =
        vignettes.filter { it.code in setOf("AT", "CH", "CZ", "SK", "HU", "SI") }.associate { it.country to it.code }

    /** Vignette notes for a route, in the order it reaches each country. */
    fun vignettes(countries: List<String>): List<RoadCharge> = countries.mapNotNull { c ->
        vignettes.firstOrNull { it.code == c }?.let { RoadCharge(it.country, it.note, zone = false, price = it.price, vignette = true) }
    }

    /** The toll countries a route passes through ("France", "Italy"). */
    fun tollCountriesOn(countries: List<String>): List<String> = countries.mapNotNull { tollCountries[it] }

    /** The booth-free toll countries a route passes through ("Ireland", "the US"). */
    fun plateTollCountriesOn(countries: List<String>): List<String> = countries.mapNotNull { plateTollCountries[it] }

    /**
     * The stretches of a route inside the countries in [codes] (checked about every [stepMeters]), so the
     * toll check abroad looks only there and doesn't list a UK pay-later road like Dartford as a booth.
     */
    fun stretchesIn(line: List<LatLng>, codes: Set<String>, stepMeters: Double = 2_000.0): List<List<LatLng>> {
        val out = mutableListOf<List<LatLng>>()
        var cur = mutableListOf<LatLng>()
        var inside = false
        var since = stepMeters
        var prev: LatLng? = null
        for (p in line) {
            prev?.let { since += it.distanceTo(p) }
            prev = p
            if (since >= stepMeters) { inside = Countries.at(p) in codes; since = 0.0 }
            if (inside) cur.add(p) else if (cur.isNotEmpty()) { if (cur.size >= 2) out.add(cur); cur = mutableListOf() }
        }
        if (cur.size >= 2) out.add(cur)
        return out
    }

    /** The countries along a route; the last answer is kept (the check walks the whole line). */
    private var last: Pair<List<LatLng>, List<String>>? = null

    fun countries(line: List<LatLng>): List<String> {
        if (line.size < 2) return emptyList()
        last?.let { (l, c) -> if (l === line) return c }
        val got = Countries.along(line)
        last = line to got
        return got
    }
}
