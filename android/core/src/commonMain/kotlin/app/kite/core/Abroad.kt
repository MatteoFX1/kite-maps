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
        Vignette("AT", "Austria", "Needed on motorways and expressways. Buy the digital vignette from ASFINAG (asfinag.at) or at a petrol station before the border. 1 day €9.60, 10 days €12.80.", price = "€9.60"),
        Vignette("CH", "Switzerland", "Needed on motorways, for the whole year. Buy the e-vignette at via.admin.ch before you cross.", price = "CHF 40"),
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
        "GR" to "Greece", "PL" to "Poland", "RS" to "Serbia", "MK" to "North Macedonia", "IE" to "Ireland",
        "NO" to "Norway", "TR" to "Turkey", "US" to "the US", "MX" to "Mexico",
    )

    /** Vignette notes for a route, in the order it reaches each country. */
    fun vignettes(countries: List<String>): List<RoadCharge> = countries.mapNotNull { c ->
        vignettes.firstOrNull { it.code == c }?.let { RoadCharge(it.country, it.note, zone = false, price = it.price, vignette = true) }
    }

    /** The toll countries a route passes through ("France", "Italy"). */
    fun tollCountriesOn(countries: List<String>): List<String> = countries.mapNotNull { tollCountries[it] }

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
