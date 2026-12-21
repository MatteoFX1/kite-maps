package app.kite.core

/**
 * Kite's backup file: every setting and saved place as one small JSON file the person keeps, and
 * can put back on this phone or the other one (iPhone and Android write the same file).
 */
object Backup {
    private const val MARK = "kite-backup"

    /** [values] are settings by their stored name: a Boolean, an Int, a String, or a Set of Strings. */
    fun encode(values: Map<String, Any?>, appVersion: String, atMillis: Long, drives: List<Map<String, Any?>> = emptyList()): String {
        val out = linkedMapOf<String, Any?>()
        for ((k, v) in values) out[k] = when (v) {
            is Boolean, is Int, is String -> v
            is Set<*> -> mapOf("set" to v.filterIsInstance<String>().sorted())
            else -> continue
        }
        return Json.write(linkedMapOf("file" to MARK, "version" to 1, "app" to appVersion, "madeAt" to atMillis, "settings" to out, "drives" to drives))
    }

    data class Contents(val settings: Map<String, Any>, val drives: List<Map<String, Any?>>, val madeAt: Long, val app: String?)

    /** What a backup file holds, or null when [text] isn't one of Kite's. */
    fun decode(text: String): Contents? {
        // Saved again in Notepad and the like: a byte-order mark in front.
        val m = Json.obj(text.removePrefix("\uFEFF")) ?: return null
        if (m["file"].text() != MARK) return null
        val raw = m["settings"].asMap() ?: return null
        val out = linkedMapOf<String, Any>()
        for ((k, v) in raw) when (v) {
            is Boolean, is String -> out[k] = v
            is Number -> out[k] = v.toInt()
            is Map<*, *> -> (v["set"] as? List<*>)?.let { out[k] = it.filterIsInstance<String>().toSet() }
            else -> {}
        }
        return Contents(out, m["drives"].asMaps() ?: emptyList(), m["madeAt"].long() ?: 0, m["app"].text())
    }

    fun looksLikeBackup(text: String): Boolean = text.contains("\"$MARK\"")
}

/**
 * Saved places out of a file from another maps app. Google's "Takeout" download gives two kinds:
 * `Saved Places.json` (the starred places, with coordinates) and one `.csv` per list (Favourites,
 * Want to go...), which only has each place's name and its Google Maps link.
 */
object PlaceImport {
    /** One place in the file. [at] is null when the file only gave a link: Kite then looks the place up. */
    data class Row(val name: String, val at: LatLng?, val url: String?, val address: String? = null, val note: String? = null) {
        /** Google's own id for the place, from its link ("0x4874...:0x1d0a..."), to check a lookup found the right one. */
        val featureId: String? get() = url?.let { Regex("!1s(0x[0-9a-fA-F]+:0x[0-9a-fA-F]+)").find(it)?.groupValues?.get(1) }

        fun place(found: LatLng? = at): Place? {
            val p = found ?: return null
            return Place(id = "import:" + (featureId ?: "${p.lat.plain()},${p.lng.plain()}"), name = name.ifBlank { address ?: "Saved place" },
                location = p, source = "import", address = address, featureId = featureId)
        }
    }

    /** The places in [text], or null when it isn't a file Kite can read. */
    fun parse(text: String): List<Row>? {
        val t = text.trimStart('﻿', ' ', '\n', '\r', '\t')
        if (t.startsWith("{") || t.startsWith("[")) return geoJson(t)
        return csvRows(t)
    }

    private fun geoJson(text: String): List<Row>? {
        val root = Json.parse(text)
        val features = (root.asMap()?.get("features") ?: root).asMaps() ?: return null
        val out = mutableListOf<Row>()
        for (f in features) {
            val props = f["properties"].asMap() ?: continue
            // Google has used two shapes over the years: "location": {"name", "address"} and "Location": {"Business Name", "Address", "Geo Coordinates"}.
            val loc = props["location"].asMap() ?: props["Location"].asMap() ?: emptyMap()
            val name = loc["name"].text() ?: loc["Business Name"].text() ?: props["Title"].text() ?: props["name"].text() ?: ""
            val address = loc["address"].text() ?: loc["Address"].text()
            val url = props["google_maps_url"].text() ?: props["Google Maps URL"].text()
            val c = f["geometry"].asMap()?.get("coordinates").asList()
            var at = if (c != null && c.size >= 2) ll(c[1].num(), c[0].num()) else null
            if (at == null) loc["Geo Coordinates"].asMap()?.let { g -> at = ll(dbl(g["Latitude"]), dbl(g["Longitude"])) }
            if (at == null && url != null) at = fromUrl(url)
            if (name.isBlank() && address.isNullOrBlank() && at == null) continue
            out.add(Row(name.ifBlank { address ?: "" }, at, url, address, props["Comment"].text()))
        }
        return out.takeIf { features.isEmpty() || it.isNotEmpty() || features.none { f -> f["properties"] != null } }
    }

    private fun csvRows(text: String): List<Row>? {
        val lines = csv(text)
        val head = lines.firstOrNull()?.map { it.trim().lowercase() } ?: return null
        val title = head.indexOf("title").takeIf { it >= 0 } ?: head.indexOf("name")
        val url = head.indexOf("url")
        if (title < 0 || url < 0) return null
        val note = head.indexOf("note")
        return lines.drop(1).mapNotNull { r ->
            val n = r.getOrNull(title)?.trim().orEmpty()
            val u = r.getOrNull(url)?.trim().orEmpty()
            if (n.isEmpty() && u.isEmpty()) null
            else Row(n, if (u.isEmpty()) null else fromUrl(u), u.ifEmpty { null }, note = r.getOrNull(note)?.trim()?.ifEmpty { null })
        }
    }

    /** Coordinates written into a Google Maps link, when it has any. */
    private fun fromUrl(url: String): LatLng? =
        (MapLinks.parse(Link(url)) as? MapLinks.Target.Spot)?.at

    private fun dbl(v: Any?): Double? = v.num() ?: v.text()?.toDoubleOrNull()

    /** A real spot: Google writes 0,0 for a place it only knows by link. */
    private fun ll(lat: Double?, lng: Double?): LatLng? {
        if (lat == null || lng == null || (lat == 0.0 && lng == 0.0)) return null
        return MapLinks.valid(lat, lng)
    }

    /** Comma-separated text with quoted cells ("a ""quoted"" word", commas and line breaks inside quotes). */
    fun csv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endRow() { row.add(cell.toString()); cell.clear(); if (row.any { it.isNotEmpty() }) rows.add(row); row = mutableListOf() }
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == ',' -> { row.add(cell.toString()); cell.clear() }
                !quoted && (ch == '\n' || ch == '\r') -> { if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++; endRow() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}
